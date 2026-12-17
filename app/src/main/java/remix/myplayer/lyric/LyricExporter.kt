package remix.myplayer.lyric

import android.content.Context
import remix.myplayer.data.model.audio.Song
import remix.myplayer.util.SafFolderManager
import timber.log.Timber
import java.io.File

/**
 * 歌词文件的批量操作，入口全部在「设置 → 读写权限」页；
 * 日常搜索歌词后点「应用」只写应用内缓存，不会碰原文件。
 *
 * - [replaceAll]：用缓存歌词**完全替换**歌曲目录里已有的 `.lrc`（原内容直接丢弃），
 *   目录里没有 `.lrc` 的才新建「歌曲文件名.lrc」。
 * - [exportTo]：把缓存歌词导出到用户手动指定的文件夹，文件名与歌曲文件同名。
 *
 * 两者输出内容一致，都是增强型 LRC（含逐字时间轴），见 [LyricFileWriter.buildLrc]。
 */
object LyricExporter {

  private const val TAG = "LyricExporter"

  /** 替换结果 */
  data class ReplaceSummary(
    /** 覆盖了已有 .lrc 的数量 */
    val replaced: Int,
    /** 原本没有 .lrc、新建的数量 */
    val created: Int,
    /** 有权限但写入失败 */
    val failed: Int,
  )

  /** 导出结果 */
  data class ExportSummary(
    val exported: Int,
    val failed: Int,
    val dir: String,
  )

  /**
   * 批量替换原歌词：同目录的 `.lrc` 直接覆盖，没有则新建。
   *
   * @param loader 按歌曲取缓存歌词（含偏移量）；null 表示该曲没有可写的歌词
   */
  fun replaceAll(
    context: Context,
    songs: List<Song>,
    loader: (Song) -> Pair<List<LyricLine>, Long>?,
  ): ReplaceSummary {
    var replaced = 0
    var created = 0
    var failed = 0

    songs.forEach { song ->
      if (song !is Song.Local || song.data.isBlank()) return@forEach
      val cached = loader(song) ?: return@forEach
      if (cached.first.isEmpty()) return@forEach

      val result = LyricFileWriter.write(context, song, cached.first, cached.second)
      when (result.reason) {
        LyricFileWriter.Reason.OK -> if (result.created) created++ else replaced++
        LyricFileWriter.Reason.FAILED, LyricFileWriter.Reason.NO_PERMISSION -> failed++
        LyricFileWriter.Reason.SKIPPED -> Unit
      }
    }

    Timber.tag(TAG)
      .i("Replace finished: replaced=%d, created=%d, failed=%d", replaced, created, failed)
    return ReplaceSummary(replaced, created, failed)
  }

  /**
   * 导出到用户通过 SAF 选中的文件夹（文件名 = 歌曲文件名.lrc；同名直接覆盖，重复导出不会堆副本）。
   * 目标目录的 URi 权限由 [SafFolderManager] 持久化保存，这里只认 WHICH_EXPORT。
   */
  fun exportTo(
    context: Context,
    songs: List<Song>,
    loader: (Song) -> Pair<List<LyricLine>, Long>?,
  ): ExportSummary {
    var exported = 0
    var failed = 0

    songs.forEach { song ->
      if (song !is Song.Local || song.data.isBlank()) return@forEach
      val audio = File(song.data)
      if (audio.nameWithoutExtension.isBlank()) return@forEach

      val cached = loader(song) ?: return@forEach
      if (cached.first.isEmpty()) return@forEach

      val text = runCatching {
        LyricFileWriter.buildLrc(song, cached.first, cached.second)
      }.getOrNull() ?: return@forEach

      val fileName = "${audio.nameWithoutExtension}.lrc"
      val ok = SafFolderManager.writeTextToTree(
        context, SafFolderManager.WHICH_EXPORT, fileName, text
      )

      if (ok) {
        exported++
      } else {
        failed++
        Timber.tag(TAG).w("Failed to export lyric for %s", song.data)
      }
    }

    val dir = SafFolderManager.displayName(context, SafFolderManager.WHICH_EXPORT) ?: "lyric-export"
    Timber.tag(TAG).i("Export finished: exported=%d, failed=%d, dir=%s", exported, failed, dir)
    return ExportSummary(exported, failed, dir)
  }
}
