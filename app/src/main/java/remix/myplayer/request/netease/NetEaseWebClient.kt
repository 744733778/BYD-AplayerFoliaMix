package remix.myplayer.request.netease

import android.util.Base64
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.net.URLEncoder
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 网易云音乐的 Web 搜索接口（无需加密、无需登录）。
 *
 * EAPI（[NetEaseClient]）偶发匿名登录失败（code 400），会导致在线封面大面积留空。
 * 这里用更稳定的 web 接口 `music.163.com/api/search/get/web` 作为兜底数据源：
 * - 歌曲搜索结果只带 `album.picId`（picUrl 为 null），需要本地拼出封面直链；
 * - 专辑/歌手搜索结果直接带 picUrl。
 */
@Singleton
class NetEaseWebClient @Inject constructor(
  private val okHttpClient: OkHttpClient
) {

  /** 统一的候选：封面 URL + 用于匹配打分的元数据。 */
  data class CoverCandidate(
    val coverUrl: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long?
  )

  fun searchSongs(keyword: String): List<CoverCandidate> {
    val obj = request(keyword, TYPE_SONG) ?: return emptyList()
    val songs = obj.optJSONObject("result")?.optJSONArray("songs") ?: JSONArray()
    val result = ArrayList<CoverCandidate>()
    for (i in 0 until songs.length()) {
      val song = songs.optJSONObject(i) ?: continue
      val album = song.optJSONObject("album")
      val picId = album?.optLong("picId") ?: 0L
      // 优先用服务端返回的 picUrl；没有时用 picId 本地拼出封面直链
      val url = album?.optString("picUrl")?.takeIf { it.isNotEmpty() }
        ?: picIdToUrl(picId)
        ?: continue
      val artists = song.optJSONArray("artists")
      val artist = (0 until (artists?.length() ?: 0)).mapNotNull {
        artists?.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotEmpty() }
      }.joinToString(", ")
      result.add(
        CoverCandidate(
          coverUrl = url,
          title = song.optString("name").takeIf { it.isNotEmpty() },
          artist = artist.takeIf { it.isNotEmpty() },
          album = album?.optString("name")?.takeIf { it.isNotEmpty() },
          durationMs = song.optLong("duration").takeIf { it > 0 }
        )
      )
    }
    return result
  }

  fun searchAlbums(keyword: String): List<CoverCandidate> {
    val obj = request(keyword, TYPE_ALBUM) ?: return emptyList()
    val albums = obj.optJSONObject("result")?.optJSONArray("albums") ?: JSONArray()
    val result = ArrayList<CoverCandidate>()
    for (i in 0 until albums.length()) {
      val album = albums.optJSONObject(i) ?: continue
      val picId = album.optLong("picId")
      val url = album.optString("picUrl").takeIf { it.isNotEmpty() }
        ?: picIdToUrl(picId)
        ?: continue
      val artist = album.optJSONObject("artist")?.optString("name")
      result.add(
        CoverCandidate(
          coverUrl = url,
          title = album.optString("name").takeIf { it.isNotEmpty() },
          artist = artist?.takeIf { it.isNotEmpty() },
          album = album.optString("name").takeIf { it.isNotEmpty() },
          durationMs = null
        )
      )
    }
    return result
  }

  fun searchArtists(keyword: String): List<CoverCandidate> {
    val obj = request(keyword, TYPE_ARTIST) ?: return emptyList()
    val artists = obj.optJSONObject("result")?.optJSONArray("artists") ?: JSONArray()
    val result = ArrayList<CoverCandidate>()
    for (i in 0 until artists.length()) {
      val artist = artists.optJSONObject(i) ?: continue
      val picId = artist.optLong("picId")
      val url = artist.optString("picUrl").takeIf { it.isNotEmpty() }
        ?: picIdToUrl(picId)
        ?: continue
      result.add(
        CoverCandidate(
          coverUrl = url,
          title = null,
          artist = artist.optString("name").takeIf { it.isNotEmpty() },
          album = null,
          durationMs = null
        )
      )
    }
    return result
  }

  private fun request(keyword: String, type: Int): JSONObject? {
    return try {
      val url = "$BASE_URL?s=${URLEncoder.encode(keyword, "UTF-8")}" +
          "&type=$type&offset=0&limit=$LIMIT"
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Referer", "https://music.163.com/")
        .build()
      okHttpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          Timber.v("NetEaseWeb: HTTP ${resp.code} for keyword=$keyword type=$type")
          return null
        }
        val body = resp.body?.string() ?: return null
        JSONObject(body)
      }
    } catch (e: Exception) {
      Timber.v(e, "NetEaseWeb request failed")
      null
    }
  }

  /**
   * 由网易云 picId 拼出封面直链。算法与官方一致：
   * 逐字符异或固定密钥 → MD5 → Base64（/ 换 _，+ 换 -）。
   */
  private fun picIdToUrl(picId: Long): String? {
    if (picId <= 0) return null
    try {
      val s = picId.toString()
      val bytes = ByteArray(s.length) { i ->
        (s[i].code xor XOR_KEY[i % XOR_KEY.length].code).toByte()
      }
      val md5 = MessageDigest.getInstance("MD5").digest(bytes)
      val enc = Base64.encodeToString(md5, Base64.NO_WRAP)
        .replace('/', '_').replace('+', '-')
      return "https://p1.music.126.net/$enc/$picId.jpg"
    } catch (e: Exception) {
      Timber.v(e, "picIdToUrl failed")
      return null
    }
  }

  companion object {
    private const val BASE_URL = "https://music.163.com/api/search/get/web"
    private const val TYPE_SONG = 1
    private const val TYPE_ALBUM = 10
    private const val TYPE_ARTIST = 100
    private const val LIMIT = 20
    private const val USER_AGENT =
      "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) " +
          "Chrome/120.0.0.0 Safari/537.36"
    private const val XOR_KEY = "3go8&$8*3*3h0k(2)2"
  }
}
