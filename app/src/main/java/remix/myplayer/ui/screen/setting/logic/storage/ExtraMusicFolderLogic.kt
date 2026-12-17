package remix.myplayer.ui.screen.setting.logic.storage

import android.os.Environment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.launch
import remix.myplayer.R
import remix.myplayer.misc.MediaScanner
import remix.myplayer.ui.dialog.FolderDialog
import remix.myplayer.ui.dialog.NormalDialog
import remix.myplayer.ui.dialog.rememberDialogState
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.ui.screen.setting.NormalPreference
import remix.myplayer.viewmodel.libraryViewModel
import remix.myplayer.viewmodel.settingViewModel
import java.io.File

/**
 * 指定其它音乐文件夹：把额外目录扫进 MediaStore，从而出现在曲库里。
 *
 * 只在「读写权限」页出现——扫描需要能列出目录内容（Android 11+ 需要「所有文件访问」）。
 * 已添加的目录可在弹窗里点选移除（只从列表移除，不删文件、不清已入库的歌曲）。
 */
@Composable
fun ExtraMusicFolderLogic(granted: Boolean) {
  val viewModel = settingViewModel
  val libraryVM = libraryViewModel
  val context = LocalContext.current
  val scope = rememberCoroutineScope()

  val settingState by viewModel.settingsState.collectAsStateWithLifecycle()
  val folders = settingState.common.extraMusicFolders

  val listDialog = rememberDialogState()
  val pickerDialog = rememberDialogState()
  val removeDialog = rememberDialogState()

  var folder by remember {
    mutableStateOf(Environment.getExternalStorageDirectory().absolutePath)
  }
  var pendingRemove by remember { mutableStateOf<String?>(null) }

  NormalPreference(
    stringResource(R.string.extra_music_folder),
    stringResource(R.string.extra_music_folder_tip, folders.size)
  ) {
    if (!granted) {
      MessageNotifier.show(R.string.storage_need_permission)
    } else {
      listDialog.show()
    }
  }

  // 已添加目录列表：点条目 = 移除
  NormalDialog(
    dialogState = listDialog,
    title = stringResource(R.string.extra_music_folder),
    content = if (folders.isEmpty()) stringResource(R.string.extra_music_folder_none) else null,
    items = folders.toList(),
    itemsCallback = { _, text: String ->
      pendingRemove = text
      removeDialog.show()
    },
    positive = stringResource(R.string.extra_music_folder_add),
    onPositive = {
      pickerDialog.show()
    },
    negative = stringResource(R.string.cancel)
  )

  // 选择要添加的目录
  FolderDialog(
    dialogState = pickerDialog,
    initialFolder = folder,
    onFolderSelection = { folder = it.absolutePath },
    onPositive = { path ->
      pickerDialog.dismiss()
      val dir = File(path)
      if (!dir.exists() || !dir.isDirectory) {
        MessageNotifier.show(R.string.extra_music_folder_invalid)
      } else {
        viewModel.setExtraMusicFolders(folders + path)
        scope.launch {
          runCatching { MediaScanner(context).scan(dir) }
          libraryVM.fetchMedia(true)
        }
      }
    }
  )

  // 移除确认
  NormalDialog(
    dialogState = removeDialog,
    title = stringResource(R.string.extra_music_folder_remove),
    content = pendingRemove,
    onPositive = {
      pendingRemove?.let { path ->
        viewModel.setExtraMusicFolders(folders - path)
      }
      pendingRemove = null
    },
    onNegative = {
      pendingRemove = null
    }
  )
}
