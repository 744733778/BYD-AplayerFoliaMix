package remix.myplayer.service.playback

import android.content.Context
import com.bumptech.glide.Glide
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.lyric.LyricSearcher
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 播放满 [TRIGGER_POSITION_MS] 后，预载下一曲的歌词 / 封面 / 响度，
 * 让自然切歌时不必再临时读文件、解析歌词、扫描响度，从而减少切歌瞬间的卡顿。
 *
 * 设计要点：
 * - 自带自适应轮询（常态 4s / 临近触发点 1s），不依赖亮屏进度推送
 *   （updateProgressTicker 在熄屏时不跑），也不依赖「断点播放」开关。
 *   远离触发点或本曲已预载完时降频，避免常驻后台任务持续占用调度。
 * - 每首歌只触发一次；切歌自动重置，60s 前手动切歌仍走原有即时加载路径，不会更慢。
 * - 三项预载彼此隔离、全部静默兜底：任一项失败不影响播放，也不影响其余两项。
 * - 全部在后台协程执行，不占用主线程与播放线程。
 *
 * 预载之所以能生效，是因为三处消费点本身都带缓存：
 * - 歌词：[LyricSearcher.getLyricsAndOffset] 会把解析结果写入缓存文件，
 *   切歌时 [remix.myplayer.lyric.LyricManager.updateLyrics] 直接命中。
 * - 封面：Glide 以 Song 为 key 缓存位图，预载尺寸与全屏歌词页一致以保证缓存键相同。
 * - 响度：[LoudnessGainStore.analyzeIfNeeded] 命中已存库结果时直接返回，不重复扫描。
 */
@Singleton
class NextSongPrefetcher @Inject constructor(
  @param:ApplicationContext
  private val context: Context,
  private val lyricSearcher: LyricSearcher,
  private val loudnessGainStore: LoudnessGainStore,
  private val settingPrefs: SettingPrefs,
) {

  private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

  private var tickerJob: Job? = null
  private var prefetchJob: Job? = null

  /** 上一次轮询看到的歌曲标识，用于检测切歌 */
  @Volatile
  private var lastSongKey: String? = null

  /** 已经为哪首歌触发过预载，保证每曲只触发一次 */
  @Volatile
  private var prefetchedKey: String? = null

  /**
   * 启动轮询。三个 provider 都是轻量的即时读取（不做事、不切线程），由调用方保证
   * playback 未初始化时返回安全值。
   */
  fun start(
    positionProvider: () -> Long,
    songProvider: () -> Song?,
    nextProvider: () -> Song?,
  ) {
    if (tickerJob?.isActive == true) return
    tickerJob = scope.launch {
      // 自适应轮询间隔：绝大多数时间（离触发点远 / 本曲已预载完）用低频，
      // 只在临近触发点的窗口内用 1s 高频，显著降低常驻后台唤醒次数。
      var interval = CHECK_INTERVAL_IDLE_MS
      while (isActive) {
        try {
          val song = songProvider()
          val key = keyOf(song)
          if (key != lastSongKey) {
            // 切歌：重置本曲预载状态，并取消上一曲尚未完成的预载
            lastSongKey = key
            prefetchedKey = null
            prefetchJob?.cancel()
            prefetchJob = null
          }
          val position = if (song != null) positionProvider() else 0L
          if (song != null && key != null && song.valid() &&
            prefetchedKey != key && position >= TRIGGER_POSITION_MS
          ) {
            val next = nextProvider()
            if (next != null && next.valid() && keyOf(next) != key) {
              // 先置位再启动，避免 tick 期间重复触发
              prefetchedKey = key
              prefetchJob = scope.launch { prefetch(next) }
            }
          }
          interval = when {
            // 本曲已预载完，只需低频检测下一次切歌
            key != null && prefetchedKey == key -> CHECK_INTERVAL_IDLE_MS
            // 临近触发窗口，用高频保证及时触发
            position >= TRIGGER_POSITION_MS - NEAR_TRIGGER_WINDOW_MS -> CHECK_INTERVAL_MS
            // 离触发点还远，低频即可
            else -> CHECK_INTERVAL_IDLE_MS
          }
        } catch (t: Throwable) {
          Timber.tag(TAG).w(t, "prefetch tick failed")
        }
        delay(interval)
      }
    }
  }

  fun stop() {
    tickerJob?.cancel()
    prefetchJob?.cancel()
    tickerJob = null
    prefetchJob = null
    lastSongKey = null
    prefetchedKey = null
  }

  private suspend fun prefetch(next: Song) {
    Timber.tag(TAG).d("prefetch next song: ${next.title}")

    // 1) 歌词：解析并落缓存，切歌时 updateLyrics 直接命中。
    // clearCacheOnFailure=false：预载失败（多为网络抖动）不清掉旧缓存，避免切歌重复联网。
    runCatching { lyricSearcher.getLyricsAndOffset(next, null, clearCacheOnFailure = false) }
      .onFailure { Timber.tag(TAG).w(it, "prefetch lyrics failed") }

    // 每一步之间检查取消：切歌后立即停止后续工作，避免旧预载与新歌预载/播放叠加抢资源
    currentCoroutineContext().ensureActive()

    // 2) 封面：预热 Glide 位图缓存，尺寸与全屏歌词页一致。
    // 用 preload() 异步提交，不再用 submit().get(timeout) 阻塞 IO 线程：
    // 阻塞式 get 会让协程线程空等最多 3s，且其底层请求在切歌时无法取消。
    runCatching {
      Glide.with(context)
        .asBitmap()
        .load(next)
        .preload(COVER_SIZE, COVER_SIZE)
    }.onFailure { Timber.tag(TAG).w(it, "prefetch cover failed") }

    currentCoroutineContext().ensureActive()

    // 3) 响度：仅本地歌曲且开启自动分析时才有意义；已缓存的结果会自动跳过。
    // 未传 maxAnalyzeMs 时使用默认 45s 上限，算法与结果不变；
    // 但 LoudnessAnalyzer 现在运行在后台优先级且每帧响应取消，不会卡住播放。
    if (next.isLocal() && settingPrefs.replayGainEnabled &&
      settingPrefs.loudnessAutoAnalyzeEnabled
    ) {
      runCatching { loudnessGainStore.analyzeIfNeeded(next) }
        .onFailure { Timber.tag(TAG).w(it, "prefetch loudness failed") }
    }
  }

  /** Song.Local / Remote 不是 data class，用稳定字段做标识避免依赖引用相等 */
  private fun keyOf(song: Song?): String? = song?.let { "${it.id}:${it.data}" }

  private companion object {
    const val TAG = "NextSongPrefetcher"

    /** 播放满 1 分钟即认为进入稳定收听，可以放心占用后台 IO */
    const val TRIGGER_POSITION_MS = 60_000L
    /** 临近触发点的窗口：进入该窗口才用高频轮询 */
    const val NEAR_TRIGGER_WINDOW_MS = 5_000L
    /** 临近触发点的高频间隔 */
    const val CHECK_INTERVAL_MS = 1_000L
    /** 常态低频间隔：离触发点远或已预载完时，降低常驻唤醒 */
    const val CHECK_INTERVAL_IDLE_MS = 4_000L

    /** 与 FullscreenLyricScreen 的封面请求保持一致 */
    const val COVER_SIZE = 256
  }
}
