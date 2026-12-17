package remix.myplayer.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.core.content.edit
import androidx.documentfile.provider.DocumentFile
import kotlinx.coroutines.flow.MutableSharedFlow
import timber.log.Timber

/**
 * SAF 目录授权：早期 BYD-folia 用的就是这套方案。
 *
 * 与 MANAGE_EXTERNAL_STORAGE 相比：
 * - 点一下会弹**系统目录选择器**，用户选完即授予该目录（含子目录）读写权，体验明确；
 * - 授权可持久化（`takePersistableUriPermission`），重启后仍有效；
 * - 不依赖车机 ROM 是否提供「所有文件访问」设置页。
 *
 * 本应用用它替代「读写权限」页里那个跳系统设置的按钮。所有写文件操作统一走
 * [writeText]（按绝对路径写回歌曲目录）或 [writeTextToTree]（写到导出目录）。
 */
object SafFolderManager {

  const val WHICH_MAIN = "main"
  const val WHICH_EXPORT = "export"

  private const val PREF_NAME = "saf_folders"
  private const val KEY_MAIN = "tree_main"
  private const val KEY_EXPORT = "tree_export"

  /** 选择器要申请的权限（含 PREFIX 才能覆盖子目录） */
  const val PICKER_FLAGS =
    Intent.FLAG_GRANT_READ_URI_PERMISSION or
      Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
      Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
      Intent.FLAG_GRANT_PREFIX_URI_PERMISSION

  /** 授权完成事件，值为 [WHICH_MAIN] 或 [WHICH_EXPORT] */
  val pickEvents = MutableSharedFlow<String>(extraBufferCapacity = 1)

  private fun sp(context: Context) =
    context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)

  private fun keyOf(which: String) = if (which == WHICH_EXPORT) KEY_EXPORT else KEY_MAIN

  fun getUri(context: Context, which: String): Uri? {
    return sp(context).getString(keyOf(which), null)
      ?.let { runCatching { Uri.parse(it) }.getOrNull() }
  }

  fun save(context: Context, which: String, uri: Uri) {
    runCatching {
      context.contentResolver.takePersistableUriPermission(
        uri,
        Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
      )
    }.onFailure { Timber.tag(TAG).w(it, "takePersistableUriPermission failed") }
    sp(context).edit { putString(keyOf(which), uri.toString()) }
    pickEvents.tryEmit(which)
  }

  fun clear(context: Context, which: String) {
    getUri(context, which)?.let { uri ->
      runCatching {
        context.contentResolver.releasePersistableUriPermission(
          uri,
          Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
      }
    }
    sp(context).edit { remove(keyOf(which)) }
  }

  /** 读、写两项持久授权都在才算有效 */
  fun has(context: Context, which: String): Boolean {
    val uri = getUri(context, which) ?: return false
    return context.contentResolver.persistedUriPermissions.any {
      it.uri == uri && it.isReadPermission && it.isWritePermission
    }
  }

  /** 「读写权限」页只认主目录授权，单独选的导出目录不算 */
  fun hasMain(context: Context): Boolean = has(context, WHICH_MAIN)

  fun displayName(context: Context, which: String): String? {
    val uri = getUri(context, which) ?: return null
    return DocumentFile.fromTreeUri(context, uri)?.name
  }

  /** 把绝对路径映射到已授权目录树内的 DocumentFile 片段（相对路径） */
  private fun relativeSegments(
    context: Context,
    uri: Uri,
    root: DocumentFile,
    absolutePath: String,
  ): List<String>? {
    val parts = absolutePath.split('/').filter { it.isNotBlank() }
    val docId = runCatching { DocumentsContract.getTreeDocumentId(uri) }.getOrNull().orEmpty()
    val tail = docId.substringAfter(':', "")
    val rootName = root.name ?: tail.ifBlank { null }

    if (rootName.isNullOrBlank()) {
      // 用户选了存储根目录：跳过 /storage/emulated/0 或 /storage/<卷名>
      val emulated = parts.indexOf("emulated")
      if (emulated >= 0 && parts.getOrNull(emulated + 1) != null) {
        return parts.drop(emulated + 2)
      }
      val storage = parts.indexOf("storage")
      if (storage >= 0) return parts.drop(storage + 2)
      return null
    }

    val index = parts.indexOfLast { it.equals(rootName, ignoreCase = true) }
    if (index < 0) return null
    return parts.drop(index + 1)
  }

  /** 文件是否已存在于授权目录树内 */
  fun exists(context: Context, which: String, absolutePath: String): Boolean {
    val uri = getUri(context, which) ?: return false
    val root = DocumentFile.fromTreeUri(context, uri) ?: return false
    val segments = relativeSegments(context, uri, root, absolutePath) ?: return false
    var dir = root
    for (name in segments.dropLast(1)) {
      dir = dir.findFile(name) ?: return false
    }
    return segments.lastOrNull()?.let { dir.findFile(it) != null } ?: false
  }

  /**
   * 在授权目录里找同目录已有的 .lrc，匹配规则与 `LocalFileProvider` 一致：
   * 同名 > 歌名 > 文件名含歌名 > 含音频文件名。
   */
  fun findLrcName(
    context: Context,
    which: String,
    dirPath: String,
    baseName: String,
    title: String,
    audioBase: String,
  ): String? {
    val uri = getUri(context, which) ?: return null
    val root = DocumentFile.fromTreeUri(context, uri) ?: return null
    val segments = relativeSegments(context, uri, root, "$dirPath/.lrc") ?: return null
    var dir = root
    for (name in segments.dropLast(1)) {
      dir = dir.findFile(name) ?: return null
    }
    val lrcs = dir.listFiles().filter {
      it.isFile && it.name?.substringAfterLast('.', "")?.equals("lrc", true) == true
    }
    fun find(predicate: (String) -> Boolean) =
      lrcs.firstOrNull { predicate(it.name?.substringBeforeLast('.', "") ?: "") }?.name

    return find { it.equals(baseName, true) }
      ?: find { it.equals(title, true) }
      ?: find { title.isNotBlank() && it.contains(title, true) }
      ?: find { it.contains(audioBase, true) }
  }

  /** 按绝对路径写文件（用于写回歌曲目录）；目录不存在时自动创建 */
  fun writeText(
    context: Context,
    which: String,
    absolutePath: String,
    text: String,
  ): Boolean {
    val uri = getUri(context, which) ?: return false
    val root = DocumentFile.fromTreeUri(context, uri) ?: return false
    val segments = relativeSegments(context, uri, root, absolutePath) ?: run {
      Timber.tag(TAG).w("Path outside granted tree: %s", absolutePath)
      return false
    }
    if (segments.isEmpty()) return false

    var dir = root
    for (name in segments.dropLast(1)) {
      dir = dir.findFile(name) ?: dir.createDirectory(name) ?: return false
    }
    val fileName = segments.last()
    val target = dir.findFile(fileName) ?: dir.createFile("application/octet-stream", fileName)
      ?: return false
    return writeTo(context, target, text)
  }

  /** 直接在授权目录的根下写文件（用于导出） */
  fun writeTextToTree(
    context: Context,
    which: String,
    fileName: String,
    text: String,
  ): Boolean {
    val uri = getUri(context, which) ?: return false
    val root = DocumentFile.fromTreeUri(context, uri) ?: return false
    val target = root.findFile(fileName) ?: root.createFile("application/octet-stream", fileName)
      ?: return false
    return writeTo(context, target, text)
  }

  private fun writeTo(context: Context, file: DocumentFile, text: String): Boolean {
    return runCatching {
      val out = context.contentResolver.openOutputStream(file.uri, "wt") ?: return false
      out.use { it.write(text.toByteArray(Charsets.UTF_8)) }
      true
    }.getOrElse {
      Timber.tag(TAG).w(it, "SAF write failed: %s", file.name)
      false
    }
  }

  private const val TAG = "SafFolderManager"
}
