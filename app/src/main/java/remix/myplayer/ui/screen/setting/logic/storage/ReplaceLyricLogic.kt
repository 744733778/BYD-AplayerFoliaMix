package remix.myplayer.ui.screen.setting.logic.storage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import kotlinx.coroutines.launch
import remix.myplayer.R
import remix.myplayer.ui.dialog.NormalDialog
import remix.myplayer.ui.dialog.rememberDialogState
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.ui.screen.setting.NormalPreference
import remix.myplayer.viewmodel.settingViewModel

/**
 * 批量用缓存歌词覆盖歌曲目录里的 `.lrc`（原内容丢弃）。
 * 只在「读写权限」页出现，需要「所有文件访问」。
 */
@Composable
fun ReplaceLyricLogic(granted: Boolean) {
  val viewModel = settingViewModel
  val scope = rememberCoroutineScope()
  val dialogState = rememberDialogState()
  var running by remember { mutableStateOf(false) }

  NormalPreference(
    stringResource(R.string.replace_lyric),
    stringResource(R.string.replace_lyric_tip)
  ) {
    if (!granted) {
      MessageNotifier.show(R.string.storage_need_permission)
    } else if (!running) {
      dialogState.show()
    }
  }

  NormalDialog(
    dialogState = dialogState,
    titleRes = R.string.replace_lyric,
    contentRes = R.string.replace_lyric_confirm,
    positiveRes = R.string.confirm,
    onPositive = {
      running = true
      scope.launch {
        val summary = runCatching { viewModel.replaceLyrics() }.getOrNull()
        running = false
        if (summary == null || summary.replaced + summary.created == 0) {
          MessageNotifier.show(R.string.replace_lyric_none)
        } else {
          MessageNotifier.show(
            R.string.replace_lyric_done,
            summary.replaced,
            summary.created,
            summary.failed
          )
        }
      }
    }
  )
}
