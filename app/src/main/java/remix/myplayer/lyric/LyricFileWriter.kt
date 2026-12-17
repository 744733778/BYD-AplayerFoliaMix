package remix.myplayer.lyric

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaScannerConnection
import android.os.Build
import android.os.Environment
import androidx.core.content.ContextCompat
import remix.myplayer.data.model.audio.Song
import remix.myplayer.util.SafFolderManager
import timber.log.Timber
import java.io.File
import java.nio.charset.Charset
import java.util.Locale

/**
 * 把缓存歌词写进歌曲所在目录，直接替换（或新建）同名 .lrc。
 *
 * 只被「设置 → 读写权限 → 替换原歌词」调用；日常搜索歌词后点「应用」**不会**写文件。
 *
 * 设计要点：
 * - 只处理本地歌曲；写文件失败**不影响**应用内歌词（调用方已先写入持久缓存）。
 * - 优先覆盖已存在的歌词文件，匹配规则与 [remix.myplayer.lyric.provider.LocalFileProvider] 对齐
 *   （同名 > 歌名 > 文件名包含歌名 > 包含音频文件名），都没有才用「音频文件名.lrc」新建。
 * - 输出**增强型 LRC**：`[mm:ss.xx]<mm:ss.xx|mm:ss.xx>词<...>`，逐字时间轴完整保留。
 *   这类 `<...>` 标签多数第三方播放器会当正文显示，但本应用主打逐字效果、且只要求自己可读，
 *   因此不做「只写行级」的妥协（[LrcParser] 同时兼容「标签在词前」「标签在词后」两种写法）。
 * - Android 11+ 写共享目录需要「所有文件访问」权限；没有权限时返回 [Reason.NO_PERMISSION]，
 *   由界面引导用户授权后再重试，或退回「只存应用内」。
 */
object LyricFileWriter {

  private const val TAG = "LyricFileWriter"
  private const val LRC_SUFFIX = ".lrc"
  private val UTF8 = Charset.forName("UTF-8")

  enum class Reason {
    /** 写入成功 */
    OK,

    /** 不适用：远程歌曲、没有文件路径或歌词为空 */
    SKIPPED,

    /** 缺少「所有文件访问」权限 */
    NO_PERMISSION,

    /** 有权限但写失败（只读介质、路径不存在等） */
    FAILED,
  }

  data class Result(
    val reason: Reason,
    val path: String? = null,
    val created: Boolean = false,
  )

  /**
   * 当前能否直接写共享存储：SAF 目录授权（首选）、「所有文件访问」或旧版 WRITE_EXTERNAL_STORAGE。
   * 应用启动时不申请其中任何一项；由「设置 → 读写权限」页主动触发。
   */
  fun canWriteDirectly(context: Context): Boolean {
    if (SafFolderManager.hasMain(context)) return true
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      Environment.isExternalStorageManager()
    } else {
      ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.WRITE_EXTERNAL_STORAGE
      ) == PackageManager.PERMISSION_GRANTED
    }
  }

  /**
   * SAF 模式下走 DocumentFile；有 MANAGE_EXTERNAL_STORAGE（或旧版 WRITE_EXTERNAL_STORAGE）
   * 时仍走直写 File，避免改变已验证的行为。
   */
  private fun useSaf(context: Context): Boolean {
    if (!SafFolderManager.hasMain(context)) return false
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
      !Environment.isExternalStorageManager()
    } else {
      ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.WRITE_EXTERNAL_STORAGE
      ) != PackageManager.PERMISSION_GRANTED
    }
  }

  /**
   * @param offset 该歌曲当前的歌词偏移（ms，正数表示歌词提前）。非 0 时写入 `[offset:xxx]` 头，
   *   保证导出的文件在别的播放器/重装后重新读取时，时序与当前一致。
   */
  fun write(
    context: Context,
    song: Song,
    lines: List<LyricLine>,
    offset: Long = 0L,
  ): Result {
    if (song !is Song.Local || song.data.isBlank() || lines.isEmpty()) {
      return Result(Reason.SKIPPED)
    }
    val audio = File(song.data)
    if (!audio.exists()) {
      Timber.tag(TAG).w("Audio file not found: %s", song.data)
      return Result(Reason.SKIPPED)
    }
    val saf = useSaf(context)
    val target = resolveTargetFile(context, song, audio, saf) ?: return Result(Reason.SKIPPED)
    val existed = if (saf) {
      SafFolderManager.exists(context, SafFolderManager.WHICH_MAIN, target.absolutePath)
    } else {
      target.exists()
    }
    val text = buildLrc(song, lines, offset)

    val written = if (saf) {
      SafFolderManager.writeText(
        context, SafFolderManager.WHICH_MAIN, target.absolutePath, text
      )
    } else {
      runCatching {
        target.writeBytes(text.toByteArray(UTF8))
      }.onFailure {
        Timber.tag(TAG).w(it, "Failed to write %s", target.absolutePath)
      }.isSuccess
    }

    if (!written) {
      return Result(
        reason = if (canWriteDirectly(context)) Reason.FAILED else Reason.NO_PERMISSION,
        path = target.absolutePath,
        created = false
      )
    }

    scan(context, target)
    Timber.tag(TAG).i("Lyric written: %s, created=%s", target.absolutePath, !existed)
    return Result(Reason.OK, target.absolutePath, created = !existed)
  }

  /**
   * 目标文件：优先复用同目录下已存在的歌词文件，没有则「音频文件名.lrc」。
   * 目录不可列（无权限）时直接返回同名路径，写入多半会在下一步因权限失败。
   */
  private fun resolveTargetFile(
    context: Context,
    song: Song,
    audio: File,
    saf: Boolean,
  ): File? {
    val dir = audio.parentFile ?: return null
    val baseName = audio.nameWithoutExtension
    val title = song.title.ifBlank { song.displayName }

    if (saf) {
      val name = SafFolderManager.findLrcName(
        context,
        SafFolderManager.WHICH_MAIN,
        dir.absolutePath,
        baseName,
        title,
        baseName
      )
      if (name != null) return File(dir, name)
      return File(dir, "$baseName$LRC_SUFFIX")
    }

    val siblings = runCatching {
      dir.listFiles { f -> f.isFile && f.extension.equals("lrc", ignoreCase = true) }
    }.getOrNull().orEmpty()

    siblings.firstOrNull { it.nameWithoutExtension.equals(baseName, true) }?.let { return it }
    if (title.isNotBlank()) {
      siblings.firstOrNull { it.nameWithoutExtension.equals(title, true) }?.let { return it }
      siblings.firstOrNull { it.name.contains(title, ignoreCase = true) }?.let { return it }
    }
    siblings.firstOrNull { it.name.contains(baseName, ignoreCase = true) }?.let { return it }

    return File(dir, "$baseName$LRC_SUFFIX")
  }

  /**
   * 生成增强型 LRC 文本（UTF-8 无 BOM，\n 换行）。
   *
   * 逐字行形如：`[00:12.34]<00:12.34|00:12.56>你<00:12.56|00:12.80>好`；
   * 词缺少精确结束时间时退化为 `<00:12.56>`（结束时间由下一个词推导，与 [LrcParser] 一致）。
   * 翻译另起一行、复用同一时间戳。
   */
  fun buildLrc(song: Song, lines: List<LyricLine>, offset: Long = 0L): String {
    val sb = StringBuilder(4096)
    sb.append("[ti:").append(cleanTag(song.title.ifBlank { song.displayName })).append("]\n")
    if (song.artist.isNotBlank()) {
      sb.append("[ar:").append(cleanTag(song.artist)).append("]\n")
    }
    if (song.album.isNotBlank()) {
      sb.append("[al:").append(cleanTag(song.album)).append("]\n")
    }
    sb.append("[by:APlayerFoliaMix]\n")
    if (offset != 0L) {
      sb.append("[offset:").append(offset).append("]\n")
    }

    lines.sortedBy { it.time }.forEach { line ->
      val stamp = "[" + formatTime(line.time) + "]"
      sb.append(stamp).append(renderContent(line)).append('\n')
      val translation = line.translation?.trim()
      if (!translation.isNullOrEmpty() && translation != line.content.trim()) {
        // 同时间戳的第二行：本应用与常见播放器都会把它当作翻译
        sb.append(stamp).append(cleanInline(translation)).append('\n')
      }
    }
    return sb.toString()
  }

  /** 逐字行输出 `<start|end>词`，普通行输出原始文本 */
  private fun renderContent(line: LyricLine): String {
    if (line !is PerWordLyricLine) {
      return cleanInline(line.content)
    }
    val sb = StringBuilder(line.content.length * 2 + 32)
    var lastStart = line.time
    line.words.forEach { word ->
      // 同一行内时间必须单调不减，否则回读时会被夹紧导致错位
      val start = word.time.coerceAtLeast(lastStart)
      lastStart = start
      sb.append('<').append(formatTime(start))
      word.end?.takeIf { it > start }?.let { sb.append('|').append(formatTime(it)) }
      sb.append('>').append(cleanInline(word.content))
    }
    return sb.toString()
  }

  private fun formatTime(ms: Long): String {
    val t = ms.coerceAtLeast(0)
    val minutes = t / 60_000
    val seconds = (t % 60_000) / 1000
    val hundredths = (t % 1000) / 10
    return String.format(Locale.US, "%02d:%02d.%02d", minutes, seconds, hundredths)
  }

  /** 头部标签：去掉会破坏 `[xx:yy]` 结构的字符 */
  private fun cleanTag(raw: String): String {
    return raw.replace('\r', ' ').replace('\n', ' ').replace(']', ' ').trim()
  }

  /** 正文：只压平换行，保留 `<` `>` 之外的原始字符 */
  private fun cleanInline(raw: String): String {
    return raw.replace('\r', ' ').replace("\n", " ")
  }

  /** 通知 MediaStore：新写的 .lrc 需要被索引，否则本应用的 LocalFileProvider 可能查不到 */
  internal fun scan(context: Context, file: File) {
    runCatching {
      MediaScannerConnection.scanFile(
        context,
        arrayOf(file.absolutePath),
        arrayOf("text/plain"),
        null
      )
    }
  }

  /** 对外暴露的 UTF-8 常量，供导出模块复用 */
  internal val CHARSET_UTF8: Charset = UTF8
}
