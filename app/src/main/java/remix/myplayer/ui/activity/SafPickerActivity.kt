package remix.myplayer.ui.activity

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import remix.myplayer.util.SafFolderManager

/**
 * 透明的目录选择器中转 Activity。
 *
 * 早期 BYD-folia 的实测结论：某些车机 ROM 上 `registerForActivityResult` 拿不到可用启动器，
 * 表现为「点了导入毫无反应」；传统 `startActivityForResult` 才稳定弹出系统目录选择器。
 * 所以这里专门用一个 Activity 承载，结果写进 [SafFolderManager] 并发事件通知界面。
 */
class SafPickerActivity : Activity() {

  private var which: String = SafFolderManager.WHICH_MAIN

  override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    which = intent.getStringExtra(EXTRA_WHICH) ?: SafFolderManager.WHICH_MAIN
    val picker = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
      .addFlags(SafFolderManager.PICKER_FLAGS)
    try {
      startActivityForResult(picker, REQUEST_PICK)
    } catch (t: Throwable) {
      // 设备没有文件管理器 / 车机裁掉了文档选择器
      finish()
    }
  }

  override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
    super.onActivityResult(requestCode, resultCode, data)
    if (requestCode != REQUEST_PICK) return
    if (resultCode == RESULT_OK) {
      data?.data?.let { SafFolderManager.save(this, which, it) }
    }
    finish()
  }

  companion object {
    const val EXTRA_WHICH = "extra_saf_which"
    private const val REQUEST_PICK = 30001
  }
}
