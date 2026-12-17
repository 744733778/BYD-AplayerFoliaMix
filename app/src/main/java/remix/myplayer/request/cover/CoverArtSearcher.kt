package remix.myplayer.request.cover

import remix.myplayer.data.model.audio.Album
import remix.myplayer.data.model.audio.Artist
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.data.prefs.SettingPrefs.Companion.DOWNLOAD_LASTFM
import remix.myplayer.lyric.provider.SearchScorer
import remix.myplayer.request.kugou.KuGouCoverClient
import remix.myplayer.request.netease.NetEaseClient
import remix.myplayer.request.netease.NetEaseWebClient
import remix.myplayer.request.network.LastFMApi
import remix.myplayer.util.SearchKeyUtil
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.runBlocking

/**
 * 统一的多接口封面搜索器。
 *
 * 背景：原先在线封面只走网易云 EAPI，而 EAPI 匿名登录偶发失败（code 400），
 * 一旦失败就直接返回空 URI，导致大量歌曲封面留空。这里改成"多接口兜底"：
 * 按优先级依次尝试多个平台，任一平台拿到有效封面 URL 就立即返回，全部失败才返回 null。
 *
 * 数据源优先级（可通过设置调整 Last.fm 是否优先）：
 *  1. 网易云 EAPI（原主源，登录成功时封面最准）
 *  2. 网易云 Web API（无需加密/登录，稳定性高，picId 本地拼图）
 *  3. 酷狗 Web 搜索（又一独立平台兜底）
 *  4. Last.fm（若设置里选了 Last.fm，作为补充兜底）
 *
 * 每个数据源都自带"严格匹配（打分）→ 宽松兜底（任意带封面候选）"两级策略，
 * 且各源独立 try-catch，任何一个平台挂掉都不影响其它平台。
 */
@Singleton
class CoverArtSearcher @Inject constructor(
  private val neClient: NetEaseClient,
  private val webClient: NetEaseWebClient,
  private val kugouClient: KuGouCoverClient,
  private val lastFMApi: LastFMApi,
  private val settingPrefs: SettingPrefs
) {

  private data class Hit(
    val url: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long?
  )

  /** 搜索歌曲封面，返回 URL；全部数据源失败返回 null。 */
  fun searchSong(song: Song): String? {
    val keys = SearchKeyUtil.getSearchKeys(song)
    if (keys.isEmpty()) return null

    if (settingPrefs.downloadSource == SettingPrefs.DOWNLOAD_LASTFM) {
      searchSongLastFm(song)?.let { return it }
    }

    for (key in keys) {
      // 严格匹配：每个数据源对本关键词打分，取全局最佳
      val hits = collectSongHits(key.value)
      val best = bestSongHit(song, hits, key)
      if (best != null) return best
      // 宽松兜底：任意数据源返回的第一个带封面候选
      firstCoverUrl(hits)?.let { return it }
    }
    return null
  }

  /** 搜索专辑封面。 */
  fun searchAlbum(album: Album): String? {
    val keys = SearchKeyUtil.getSearchKeys(album)
    if (keys.isEmpty()) return null

    if (settingPrefs.downloadSource == SettingPrefs.DOWNLOAD_LASTFM) {
      searchAlbumLastFm(album)?.let { return it }
    }

    for (key in keys) {
      val hits = collectAlbumHits(key.value)
      val best = hits
        .map { it to SearchScorer.calculateAlbumScore(album, it.album, it.artist) }
        .filter { it.second.isValid }
        .maxByOrNull { it.second.score }
        ?.first?.url
      if (best != null) return best
      firstCoverUrl(hits)?.let { return it }
    }
    return null
  }

  /** 搜索歌手封面。 */
  fun searchArtist(artist: Artist): String? {
    val keys = SearchKeyUtil.getSearchKeys(artist)
    if (keys.isEmpty()) return null

    if (settingPrefs.downloadSource == SettingPrefs.DOWNLOAD_LASTFM) {
      searchArtistLastFm(artist)?.let { return it }
    }

    for (key in keys) {
      val hits = collectArtistHits(key.value)
      val best = hits
        .map { it to SearchScorer.calculateArtistScore(artist, it.artist) }
        .filter { it.second.isValid }
        .maxByOrNull { it.second.score }
        ?.first?.url
      if (best != null) return best
      firstCoverUrl(hits)?.let { return it }
    }
    return null
  }

  // ---------------- 数据源聚合（各源独立 try-catch） ----------------

  private fun collectSongHits(keyword: String): List<Hit> {
    val all = ArrayList<Hit>()
    // 1) 网易云 EAPI
    runCatching {
      neClient.searchSongList(keyword).map { ne ->
        Hit(
          url = ne.al?.picUrl.orEmpty(),
          title = ne.name,
          artist = ne.ar?.joinToString(", ") { it.name ?: "" },
          album = ne.al?.name,
          durationMs = ne.dt.takeIf { it > 0 }
        )
      }
    }.onFailure { Timber.v(it, "CoverArtSearcher: EAPI song failed") }
      .onSuccess { all.addAll(it.filter { h -> h.url.isNotEmpty() }) }
    // 2) 网易云 Web
    runCatching {
      webClient.searchSongs(keyword).map { it.toHit() }
    }.onFailure { Timber.v(it, "CoverArtSearcher: NetEase Web song failed") }
      .onSuccess { all.addAll(it.filter { h -> h.url.isNotEmpty() }) }
    // 3) 酷狗
    runCatching {
      kugouClient.searchSongs(keyword).map { it.toHit() }
    }.onFailure { Timber.v(it, "CoverArtSearcher: Kugou song failed") }
      .onSuccess { all.addAll(it.filter { h -> h.url.isNotEmpty() }) }
    return all
  }

  private fun collectAlbumHits(keyword: String): List<Hit> {
    val all = ArrayList<Hit>()
    runCatching {
      neClient.searchAlbumList(keyword).map {
        Hit(it.picUrl.orEmpty(), it.name, null, it.name, null)
      }
    }.onFailure { Timber.v(it, "CoverArtSearcher: EAPI album failed") }
      .onSuccess { all.addAll(it.filter { h -> h.url.isNotEmpty() }) }
    runCatching {
      webClient.searchAlbums(keyword).map { it.toHit() }
    }.onFailure { Timber.v(it, "CoverArtSearcher: NetEase Web album failed") }
      .onSuccess { all.addAll(it.filter { h -> h.url.isNotEmpty() }) }
    return all
  }

  private fun collectArtistHits(keyword: String): List<Hit> {
    val all = ArrayList<Hit>()
    runCatching {
      neClient.searchArtistList(keyword).map {
        Hit(it.picUrl.orEmpty(), null, it.name, null, null)
      }
    }.onFailure { Timber.v(it, "CoverArtSearcher: EAPI artist failed") }
      .onSuccess { all.addAll(it.filter { h -> h.url.isNotEmpty() }) }
    runCatching {
      webClient.searchArtists(keyword).map { it.toHit() }
    }.onFailure { Timber.v(it, "CoverArtSearcher: NetEase Web artist failed") }
      .onSuccess { all.addAll(it.filter { h -> h.url.isNotEmpty() }) }
    return all
  }

  // ---------------- 打分/兜底 ----------------

  private fun bestSongHit(song: Song, hits: List<Hit>, key: SearchKeyUtil.SearchKey): String? {
    return hits
      .map { it to SearchScorer.calculateSongScoreWithKeyKind(
        targetSong = song,
        candidateTitle = it.title,
        candidateArtist = it.artist,
        candidateAlbum = it.album,
        candidateDuration = it.durationMs,
        keyword = key.value,
        keyKind = key.kind
      ) }
      .filter { it.second.isValid }
      .maxByOrNull { it.second.score }
      ?.first?.url
  }

  private fun firstCoverUrl(hits: List<Hit>): String? =
    hits.firstOrNull { it.url.isNotEmpty() }?.url

  // ---------------- Last.fm 兜底（设置里选择时才用） ----------------

  private fun searchSongLastFm(song: Song): String? = runCatching {
    runBlocking {
      val album = lastFMApi.searchLastFMAlbum(song.album, song.artist, null)
      largestLastFmImage(album.album?.image?.map { it.text.orEmpty() })
    }
  }.onFailure { Timber.v(it, "CoverArtSearcher: Last.fm song failed") }
    .getOrNull()

  private fun searchAlbumLastFm(album: Album): String? = runCatching {
    runBlocking {
      val result = lastFMApi.searchLastFMAlbum(album.album, album.artist, null)
      largestLastFmImage(result.album?.image?.map { it.text.orEmpty() })
    }
  }.onFailure { Timber.v(it, "CoverArtSearcher: Last.fm album failed") }
    .getOrNull()

  private fun searchArtistLastFm(artist: Artist): String? = runCatching {
    runBlocking {
      val result = lastFMApi.searchLastFMArtist(artist.artist, null)
      largestLastFmImage(result.artist?.image?.map { it.text.orEmpty() })
    }
  }.onFailure { Timber.v(it, "CoverArtSearcher: Last.fm artist failed") }
    .getOrNull()

  private fun largestLastFmImage(urls: List<String>?): String? =
    urls?.filter { it.isNotEmpty() }?.lastOrNull()

  // ---------------- 类型转换 ----------------

  private fun NetEaseWebClient.CoverCandidate.toHit() = Hit(coverUrl, title, artist, album, durationMs)
  private fun KuGouCoverClient.CoverCandidate.toHit() = Hit(coverUrl, title, artist, album, durationMs)

  companion object {
    // 保持与 UriFetcher 一致：只有第一个关键词走严格匹配，其余关键词走宽松兜底。
    // 这里对每个关键词都先尝试严格再兜底，能在更多歌曲上拿到准确封面。
  }
}
