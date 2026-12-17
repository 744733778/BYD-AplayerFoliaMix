package remix.myplayer.request.kugou

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import timber.log.Timber
import java.net.URLEncoder
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 酷狗音乐的封面兜底数据源。
 *
 * 使用无需签名的 web 搜索接口 `songsearch.kugou.com/song_search_v2`，
 * 从结果的 `Image` 字段取封面（形如 `.../stdmusic/{size}/...jpg`），
 * 把 `{size}` 替换为 500 得到大图。作为网易云拿不到封面时的兜底。
 */
@Singleton
class KuGouCoverClient @Inject constructor(
  private val okHttpClient: OkHttpClient
) {

  data class CoverCandidate(
    val coverUrl: String,
    val title: String?,
    val artist: String?,
    val album: String?,
    val durationMs: Long?
  )

  fun searchSongs(keyword: String): List<CoverCandidate> {
    return try {
      val url = "$BASE_URL?keyword=${URLEncoder.encode(keyword, "UTF-8")}" +
          "&page=1&pagesize=$LIMIT&area_code=1&platform=Web"
      val req = Request.Builder()
        .url(url)
        .header("User-Agent", USER_AGENT)
        .header("Referer", "https://www.kugou.com/")
        .build()
      okHttpClient.newCall(req).execute().use { resp ->
        if (!resp.isSuccessful) {
          Timber.v("KuGouCover: HTTP ${resp.code} for keyword=$keyword")
          return emptyList()
        }
        val body = resp.body?.string() ?: return emptyList()
        val lists = JSONObject(body).optJSONObject("data")?.optJSONArray("lists")
          ?: JSONArray()
        parse(lists)
      }
    } catch (e: Exception) {
      Timber.v(e, "KuGouCover request failed")
      emptyList()
    }
  }

  private fun parse(lists: JSONArray): List<CoverCandidate> {
    val result = ArrayList<CoverCandidate>()
    for (i in 0 until lists.length()) {
      val song = lists.optJSONObject(i) ?: continue
      val image = normalizeImage(song.optString("Image")) ?: continue
      val singers = song.optJSONArray("Singers")
      val artist = (0 until (singers?.length() ?: 0)).mapNotNull {
        singers?.optJSONObject(it)?.optString("name")?.takeIf { n -> n.isNotEmpty() }
      }.joinToString(", ").ifEmpty {
        song.optString("SingerName").takeIf { it.isNotEmpty() }
      }
      result.add(
        CoverCandidate(
          coverUrl = image,
          title = song.optString("SongName").takeIf { it.isNotEmpty() },
          artist = artist?.takeIf { it.isNotEmpty() },
          album = song.optString("AlbumName").takeIf { it.isNotEmpty() },
          // 酷狗 Duration 字段单位是秒
          durationMs = song.optLong("Duration").takeIf { it > 0 }?.times(1000)
        )
      )
    }
    return result
  }

  /** 把 {size} 占位符替换为具体尺寸，并把 http 升级为 https。 */
  private fun normalizeImage(raw: String?): String? {
    if (raw.isNullOrBlank()) return null
    val withSize = raw.replace("{size}", IMAGE_SIZE)
    return if (withSize.startsWith("http://")) {
      "https://" + withSize.removePrefix("http://")
    } else {
      withSize
    }
  }

  companion object {
    private const val BASE_URL = "https://songsearch.kugou.com/song_search_v2"
    private const val LIMIT = 20
    private const val IMAGE_SIZE = "500"
    private const val USER_AGENT =
      "Mozilla/5.0 (Windows NT 10.0; WOW64) AppleWebKit/537.36 (KHTML, like Gecko) " +
          "Chrome/120.0.0.0 Safari/537.36"
  }
}
