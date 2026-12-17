package remix.myplayer.viewmodel

import android.content.Context
import androidx.compose.foundation.gestures.AnchoredDraggableState
import androidx.compose.runtime.Stable
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import remix.myplayer.data.model.audio.APlayerModel
import remix.myplayer.data.prefs.LyricPrefs
import remix.myplayer.util.Util
import remix.myplayer.util.ext.updateIf
import javax.inject.Inject

@HiltViewModel
class MainViewModel @Inject constructor(
  @param:ApplicationContext private val context: Context,
  val lyricPrefs: LyricPrefs
) : ViewModel() {

  val playingScreenState = AnchoredDraggableState(
    initialValue = PlayingScreenValue.Hidden
  )

  /**
   * 当前是否停在全屏歌词（特效）界面。
   *
   * 在该界面时播放页浮窗是收起的（见 rememberNavigateFromPlayingScreen），
   * 因此不能用浮窗状态判断「用户是否在播放相关界面」，需要这个独立标记，
   * 避免持久化界面状态时被误写成 none。
   */
  val onLyricScreen = MutableStateFlow(false)

  private val _multiSelectState = MutableStateFlow(MultiSelectState())
  val multiSelectState = _multiSelectState.asStateFlow()

  fun showMultiSelect(
    context: Context,
    where: MultiSelectState.Where,
    initialSelect: APlayerModel
  ) {
    _multiSelectState.updateIf(
      condition = { it.where != where && !it.isShowing() },
      transform = {
        Util.vibrate(context, 50)
        it.copy(
          where = where,
          selectedModels = listOf(initialSelect)
        )
      }
    )
  }

  fun closeMultiSelect() {
    _multiSelectState.update {
      it.copy(
        where = MultiSelectState.Where.None,
        selectedModels = emptyList()
      )
    }
  }

  fun updateMultiSelectModel(model: APlayerModel) {
    _multiSelectState.update {
      val modelKey = model.getKey()
      val selectedModels = it.selectedModels.toMutableList()
      val removed = selectedModels.removeAll { selected ->
        selected.getKey() == modelKey
      }
      if (!removed) {
        selectedModels.add(model)
      }

      if (selectedModels.isEmpty()) {
        MultiSelectState()
      } else {
        it.copy(selectedModels = selectedModels)
      }
    }
  }

  fun updateMultiSelectModelsAll(models: List<APlayerModel>) {
    _multiSelectState.update {
      it.copy(selectedModels = models.distinctBy { model -> model.getKey() })
    }
  }
}

@Stable
data class MultiSelectState(
  val where: Where = Where.None,
  val selectedModels: List<APlayerModel> = emptyList()
) {

  fun isShowing() = where != Where.None

  fun isShowInLibrary() =
    where == Where.Song || where == Where.Album || where == Where.Artist || where == Where.Genre ||
        where == Where.PlayList || where == Where.Folder

  fun isShowInDetail() = where == Where.Detail

  fun isShowInLastAdded() = where == Where.LastAdded

  fun isShowInSearch() = where == Where.Search

  fun selectedModels(target: Where): Set<String> {
    return if (target == where) {
      selectedModels.map { it.getKey() }.toSet()
    } else {
      emptySet()
    }
  }

  enum class Where {
    None,
    Song,
    Album,
    Artist,
    Genre,
    PlayList,
    Folder,
    Detail,
    LastAdded,
    Search
  }
}

enum class PlayingScreenValue { Hidden, Expanded }
