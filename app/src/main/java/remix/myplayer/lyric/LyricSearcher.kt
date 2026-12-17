package remix.myplayer.lyric

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.model.misc.LyricOrder
import remix.myplayer.data.prefs.LyricPrefs
import remix.myplayer.data.prefs.delegate
import remix.myplayer.lyric.provider.ILyricsProvider
import remix.myplayer.util.ext.checkWorkerThread
import timber.log.Timber
import java.io.File
import java.io.FileNotFoundException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.min

@OptIn(ExperimentalSerializationApi::class)
@Singleton
class LyricSearcher @Inject constructor(
  @param:ApplicationContext
  private val context: Context,
  private val lyricPrefs: LyricPrefs,
  private val providers: Set<@JvmSuppressWildcards ILyricsProvider>
) {

  private fun getCacheFile(storageKey: String, persistent: Boolean): File {
    val dir = getCacheDir(persistent)
    dir.mkdirs()
    return File(dir, "$storageKey.json")
  }

  private fun getCacheDir(persistent: Boolean): File {
    val baseDir: File = context.run {
      if (persistent) getExternalFilesDir(null) ?: filesDir
      else externalCacheDir ?: cacheDir
    }
    return File(baseDir, CACHE_DIRECTORY_NAME)
  }

  /** 读取已有缓存（先持久后临时）；导出功能也会用，故不是 private */
  internal fun getCachedOrNull(song: Song): Pair<List<LyricLine>, Long>? {
    val key = getStorageKey(song)
    listOf(true, false).map { getCacheFile(key, it) }.forEach {
      try {
        var offset by lyricPrefs.sp.delegate("${LyricPrefs.KEY_OFFSET_PREFIX}${key}", 0L)
        return Pair(Json.decodeFromStream<List<LyricLine>>(it.inputStream()), offset)
      } catch (_: FileNotFoundException) {
      } catch (t: Throwable) {
        Timber.tag(TAG).i(t, "Failed to get lyrics from cache $it")
      }
    }
    return null
  }

  internal fun clearCache(song: Song) {
    val key = getStorageKey(song)
    listOf(true, false).map { getCacheFile(key, it) }.forEach {
      it.delete()
    }
  }

  internal fun clearAllCache(includePersistent: Boolean) {
    checkWorkerThread()
    getCacheDir(false).deleteRecursively()
    if (includePersistent) {
      getCacheDir(true).deleteRecursively()
    }
  }

  private fun saveLyrics(song: Song, lyrics: List<LyricLine>, persistent: Boolean) {
    if (song == Song.EMPTY_SONG) {
      Timber.tag(TAG).e("Trying to save lyrics for empty song")
      return
    }
    Timber.tag(TAG).v("Saving lyrics to cache, song: $song")
    val key = getStorageKey(song)
    lyricPrefs.remove("${LyricPrefs.KEY_OFFSET_PREFIX}${key}")

    val target = getCacheFile(key, persistent)
    // 手动选择是唯一权威结果：同曲的持久/临时缓存只能有一份。
    //  - 手动（persistent=true）保存时顺手清掉临时缓存，避免持久文件万一丢失后
    //    又回退到早先自动抓取的旧歌词
    //  - 自动（persistent=false）保存时清掉持久缓存，用户改回默认顺序即可覆盖手动结果
    getCacheFile(key, !persistent).delete()

    target.parentFile?.mkdirs()
    // 先写 .tmp 再改名：写入失败时旧缓存仍在，不会出现“旧文件已删、新文件没写成”
    val tmp = File(target.parentFile, "${target.name}.tmp")
    try {
      tmp.delete()
      tmp.outputStream().use { Json.encodeToStream(lyrics, it) }
      if (!tmp.renameTo(target)) {
        // 少数文件系统不支持覆盖式改名，退回“删旧→改名 / 直写”
        target.delete()
        if (!tmp.renameTo(target)) {
          target.writeBytes(tmp.readBytes())
        }
      }
      tmp.delete()
    } catch (t: Throwable) {
      Timber.tag(TAG).e(t, "Failed to save lyrics to cache")
      tmp.delete()
    }
  }

  /**
   * 手动选择歌词成功后，将其写入持久缓存（跨会话保留），并清除旧偏移。
   */
  internal fun saveManualLyrics(song: Song, lyrics: List<LyricLine>) {
    if (song == Song.EMPTY_SONG) {
      Timber.tag(TAG).e("Trying to save manual lyrics for empty song")
      return
    }
    saveLyrics(song, lyrics, persistent = true)
  }

  fun saveOffset(song: Song, offset: Long) {
    if (song == Song.EMPTY_SONG) {
      Timber.tag(TAG).e("Trying to save offset for empty song")
      return
    }
    Timber.tag(TAG).v("Saving offset: song=$song, offset=$offset")

    var delegate by lyricPrefs.sp.delegate(
      "${LyricPrefs.KEY_OFFSET_PREFIX}${getStorageKey(song)}",
      0L
    )
    delegate = offset
  }

  /**
   * 针对某一首歌曲，解析出搜索顺序
   * 一般情况是使用默认配置的顺序（通过 DefProvider）
   * 如果用户手动选择了，则只搜索用户选择的
   */
  private fun resolveProvider(song: Song): ILyricsProvider {
    val key = getStorageKey(song)
    val select by lyricPrefs.sp.delegate(
      "${LyricPrefs.KEY_SONG_PREFIX}${key}",
      LyricOrder.Def.toString()
    )

    return providers.first { it.id == select }
  }

  /**
   * @param specifyProvider 由用户指定的歌词源或 null（默认）
   * @param clearCacheOnFailure 网络失败时是否清除已有缓存。前台手动/自动加载传 true，
   *   预载场景传 false：网络抖动导致的预载失败不应删除已有的旧歌词缓存，
   *   否则切歌时还要再联网重搜一遍，反而增加负载与首屏等待。
   */
  internal suspend fun getLyricsAndOffset(
    song: Song,
    specifyProvider: ILyricsProvider?,
    clearCacheOnFailure: Boolean = true,
  ): Pair<List<LyricLine>, Long> {
    if (song == Song.EMPTY_SONG) {
      return Pair(listOf(), 0)
    }
    if (specifyProvider == null) {
      getCachedOrNull(song)?.let {
        Timber.tag(TAG).v("Got lyrics from cache, song: $song")
        return it
      }
    }
    Timber.tag(TAG).v("Searching lyrics for song: $song")

    (specifyProvider ?: resolveProvider(song)).let { p ->
      Timber.tag(TAG).v("Trying provider: ${p.id}")
      try {
        val ret = p.getLyrics(song)
        if (specifyProvider != null || ret.providerId != LyricOrder.Ignore.toString()) {
          // Fallback 到 ignored 可能是因为网络等问题，如果缓存将会导致以后需要手动点击才能获取到歌词
          saveLyrics(song, ret.data, specifyProvider != null)
        }
        return Pair(ret.data, 0)
      } catch (t: Throwable) {
        Timber.tag(TAG).v(t, "Failed to get lyrics from provider `${p.id}`")
      }
    }

    if (clearCacheOnFailure) {
      clearCache(song)
    }
    Timber.tag(TAG).i("Failed to get lyrics from any provider, returning empty list")
    return Pair(listOf(), 0)
  }

  companion object {

    internal const val TAG = "LyricSearcher"

    private const val CACHE_DIRECTORY_NAME = "lyric"

    fun getStorageKey(song: Song): String {
      require(song != Song.EMPTY_SONG)
      val rawKey = Json.encodeToString(
        listOf(
          when (song) {
            is Song.Local -> "local"
            is Song.Remote -> "remote"
          },
          if (song is Song.Local) song.id.toString() else song.data,
          song.title,
          song.artist,
          song.album
        )
      )
      val msg = (if (song.album.isNotBlank()) "%1\$s-%2\$s-%3\$s" else "%1\$s-%3\$s").format(
        buildValidFilename(song.artist, 8),
        buildValidFilename(song.album, 8),
        buildValidFilename(song.title, 16)
      )
      val digest = MessageDigest.getInstance("SHA-1")
        .digest(rawKey.toByteArray())
        .fold("") { str, it -> str + "%02x".format(it) }
      return "$msg-$digest"
    }

    // See isValidFatFilenameChar in frameworks/base/core/java/android/os/FileUtils.java
    private fun isValidFilenameChar(c: Char): Boolean {
      return !(c.code in 0x00..0x1f || c.code == 0x7f || listOf(
        '"', '*', '/', ':', '<', '>', '?', '\\', '|'
      ).contains(c))
    }

    private fun buildValidFilename(name: String, maxLength: Int): String {
      val builder = StringBuilder(min(name.length, maxLength))
      for (c in name) {
        if (builder.length == maxLength) {
          builder.replace(maxLength - 1, maxLength, "~")
          break
        }
        builder.append(if (isValidFilenameChar(c) && !c.isWhitespace() && c != '-') c else '_')
      }
      return builder.toString()
    }
  }
}
