package remix.myplayer.ui.screen.setting.logic.storage

import android.content.Intent
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import remix.myplayer.R
import remix.myplayer.ui.activity.SafPickerActivity
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.ui.screen.setting.Preference
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.util.SafFolderManager

/**
 * 「读写权限」页首项：显示当前状态，点击弹出系统目录选择器（SAF）。
 *
 * 早期 BYD-folia 就是这么做的：选中的目录（含子目录）读写权会持久化，
 * 不需要 ROM 提供「所有文件访问」设置页，也不需要启动时申请任何额外权限。
 * 返回后由外层 `repeatOnLifecycle(RESUMED)` 刷新状态。
 */
@Composable
fun StoragePermissionLogic(granted: Boolean) {
  val context = LocalContext.current

  Preference(
    onClick = {
      if (!granted) {
        runCatching {
          context.startActivity(
            Intent(context, SafPickerActivity::class.java)
              .putExtra(SafPickerActivity.EXTRA_WHICH, SafFolderManager.WHICH_MAIN)
          )
        }.onFailure { MessageNotifier.show(R.string.storage_permission_unavailable) }
      }
    },
    title = stringResource(R.string.storage_permission),
    content = stringResource(
      if (granted) R.string.storage_permission_granted else R.string.storage_permission_denied
    ),
    trailing = {
      if (!granted) {
        Icon(
          painter = painterResource(R.drawable.ic_navigate_next_white_24dp),
          contentDescription = null,
          tint = LocalTheme.current.secondary
        )
      }
    }
  )
}
