package remix.myplayer.ui.screen.setting.logic.storage

import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import remix.myplayer.R
import remix.myplayer.ui.activity.SafPickerActivity
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.ui.screen.setting.NormalPreference
import remix.myplayer.util.SafFolderManager
import remix.myplayer.viewmodel.settingViewModel

/**
 * 导出歌词到用户手动指定的文件夹（系统目录选择器 → 逐首写 `歌曲文件名.lrc`）。
 * 只在「读写权限」页出现，需要先在本页拿到读写授权。
 */
@Composable
fun ExportLyricLogic(granted: Boolean) {
  val context = LocalContext.current
  val viewModel = settingViewModel
  var running by remember { mutableStateOf(false) }

  NormalPreference(
    stringResource(R.string.export_lyric),
    stringResource(R.string.export_lyric_tip)
  ) {
    if (!granted) {
      MessageNotifier.show(R.string.storage_need_permission)
    } else if (!running) {
      runCatching {
        context.startActivity(
          Intent(context, SafPickerActivity::class.java)
            .putExtra(SafPickerActivity.EXTRA_WHICH, SafFolderManager.WHICH_EXPORT)
        )
      }.onFailure { MessageNotifier.show(R.string.storage_permission_unavailable) }
    }
  }

  // SAF 目录选完，SafPickerActivity 会发事件；这里直接续上导出，不用再点一次
  LaunchedEffect(Unit) {
    SafFolderManager.pickEvents.collect { which ->
      if (which != SafFolderManager.WHICH_EXPORT || running) return@collect
      running = true
      val summary = runCatching { viewModel.exportLyricsTo() }.getOrNull()
      running = false
      if (summary == null || summary.exported == 0) {
        MessageNotifier.show(R.string.export_lyric_none)
      } else {
        MessageNotifier.show(R.string.export_lyric_done, summary.exported, summary.dir)
      }
    }
  }
}
