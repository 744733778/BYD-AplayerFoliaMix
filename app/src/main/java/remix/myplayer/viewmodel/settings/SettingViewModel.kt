package remix.myplayer.viewmodel.settings

import android.app.Activity
import android.content.Context
import android.content.Intent
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.bumptech.glide.Glide
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import remix.myplayer.R
import remix.myplayer.data.db.room.entity.PlayList
import remix.myplayer.data.model.audio.APlayerModel
import remix.myplayer.data.model.audio.Song
import remix.myplayer.data.model.misc.Library
import remix.myplayer.data.model.misc.Library.Companion.TAG_SONG
import remix.myplayer.data.model.misc.LyricOrder
import remix.myplayer.data.prefs.LyricPrefs
import remix.myplayer.data.prefs.SettingPrefs
import remix.myplayer.helper.ShakeDetector
import remix.myplayer.lyric.LyricExporter
import remix.myplayer.lyric.LyricManager
import remix.myplayer.lyric.LyricSearcher
import remix.myplayer.lyric.LyricManager.Companion.ACTION_LYRIC
import remix.myplayer.lyric.LyricManager.Companion.CHANGE_LYRIC
import remix.myplayer.lyric.LyricManager.Companion.EXTRA_LYRIC
import remix.myplayer.lyric.manual.LyricManualSearcher
import remix.myplayer.repo.SongRepository
import remix.myplayer.repo.usecase.DeleteSongUseCase
import remix.myplayer.ui.activity.base.BaseActivity
import remix.myplayer.ui.dialog.DeleteSongState
import remix.myplayer.ui.dialog.DialogState
import remix.myplayer.ui.dialog.ImportPlayListState
import remix.myplayer.ui.dialog.ReNamePlayListState
import remix.myplayer.ui.dialog.SongDetailState
import remix.myplayer.ui.dialog.runWithLoading
import remix.myplayer.ui.screen.playing.PlayingCoverAnimationStyle
import remix.myplayer.ui.theme.CoverThemeExtractor
import remix.myplayer.ui.theme.ThemeController
import remix.myplayer.util.Util.sendLocalBroadcast
import remix.myplayer.util.ext.updateIf
import javax.inject.Inject

@HiltViewModel
class SettingViewModel @Inject constructor(
  private val savedStateHandle: SavedStateHandle,
  @param:ApplicationContext private val context: Context,
  private val songRepo: SongRepository,
  val settingPrefs: SettingPrefs,
  val lyricPrefs: LyricPrefs,
  val themeController: ThemeController,
  private val coverThemeExtractor: CoverThemeExtractor,
  val lyricManager: LyricManager,
  val manualSearcher: LyricManualSearcher,
  private val lyricSearcher: LyricSearcher,
) : ViewModel() {

  @Inject
  lateinit var deleteSongUseCase: DeleteSongUseCase

  private val _currentLibrary = MutableStateFlow(Library(TAG_SONG))
  val currentLibrary = _currentLibrary.asStateFlow()

  private val _enabledLibraries = MutableStateFlow(Library.default)
  val enabledLibraries = _enabledLibraries.asStateFlow()

  private val _libraryConfig = MutableStateFlow(Library.default)
  val libraryConfig = _libraryConfig.asStateFlow()

  // 设置状态
  private val _settingsState = MutableStateFlow(loadState())
  val settingsState = _settingsState.asStateFlow()

  private fun loadState(): SettingsState = SettingsState(
    common = CommonSettings(
      scanSize = settingPrefs.scanSize,
      lockScreen = settingPrefs.lockScreen,
      manualScanFolder = settingPrefs.manualScanFolder,
      extraMusicFolders = settingPrefs.extraMusicFolders,
      blacklist = settingPrefs.blacklist,
      deleteIds = settingPrefs.deleteIds,
      language = settingPrefs.language,
      uiFontScale = SettingPrefs.normalizeUiFontScale(settingPrefs.uiFontScale),
      shake = settingPrefs.shake,
      showDisplayName = settingPrefs.showDisplayName
    ),
    play = PlaySettings(
      ignoreAudioFocus = settingPrefs.ignoreAudioFocus,
      decoderMode = settingPrefs.decoderMode,
      playAtBreakPoint = settingPrefs.playAtBreakPoint,
      crossFade = settingPrefs.crossFade,
      autoPlay = settingPrefs.autoPlay,
      speed = settingPrefs.speed,
      listLoop = settingPrefs.listLoop,
      searchPlaybackAction = settingPrefs.searchPlaybackAction,
      replayGainEnabled = settingPrefs.replayGainEnabled,
      replayGainMode = settingPrefs.replayGainMode,
      replayGainPeakProtection = settingPrefs.replayGainPeakProtection,
      replayGainAllowBoost = settingPrefs.replayGainAllowBoost,
      replayGainPreampDb = SettingPrefs.normalizeReplayGainGainDb(settingPrefs.replayGainPreampDb),
      replayGainMissingGainDb = SettingPrefs.normalizeReplayGainGainDb(
        settingPrefs.replayGainMissingGainDb
      ),
      loudnessAutoAnalyzeEnabled = settingPrefs.loudnessAutoAnalyzeEnabled,
    ),
    color = ColorSettings(
      primaryColor = themeController.appTheme.primary,
      secondaryColor = themeController.appTheme.secondary,
      darkTheme = themeController.dark,
      blackTheme = themeController.black,
      coloredNaviBar = themeController.appTheme.coloredNaviBar,
      primaryFromCover = themeController.primaryFromCover,
      secondaryFromCover = themeController.secondaryFromCover
    ),
    library = LibrarySettings(
      songSortOrder = settingPrefs.songSortOrder,
      albumSortOrder = settingPrefs.albumSortOrder,
      artistSortOrder = settingPrefs.artistSortOrder,
      playlistSortOrder = settingPrefs.playlistSortOrder,
      genreSortOrder = settingPrefs.genreSortOrder,
      folderSortOrder = settingPrefs.folderSortOrder,
      historySortOrder = settingPrefs.historySortOrder,
      albumDetailSortOrder = settingPrefs.albumDetailSortOrder,
      artistDetailSortOrder = settingPrefs.artistDetailSortOrder,
      playListDetailSortOrder = settingPrefs.playListDetailSortOrder,
      genreDetailSortOrder = settingPrefs.genreDetailSortOrder,
      folderDetailSortOrder = settingPrefs.folderDetailSortOrder,
      albumMode = settingPrefs.albumMode,
      artistMode = settingPrefs.artistMode,
      genreMode = settingPrefs.genreMode,
      playlistMode = settingPrefs.playlistMode
    ),
    playingScreen = PlayingScreenSettings(
      background = settingPrefs.playingScreenBackground,
      bottom = settingPrefs.playingScreenBottom,
      keepScreenOn = settingPrefs.keepScreenOn
    ),
    cover = CoverSettings(
      ignoreMediaStore = settingPrefs.ignoreMediaStore,
      autoDownloadCover = settingPrefs.autoDownloadCover,
      downloadSource = settingPrefs.downloadSource,
      coverAnimationStyle = PlayingCoverAnimationStyle.fromPrefValue(settingPrefs.playingCoverAnimationStyle),
      coverAnimationSpeed = settingPrefs.playingCoverAnimationSpeed
    ),
    lyric = LyricSettings(
      desktopLyricEnabled = lyricPrefs.desktopLyricEnabled,
      statusBarLyricEnabled = lyricPrefs.statusBarLyricEnabled,
      translationEnabled = lyricPrefs.translationEnabled,
      fontScale = lyricPrefs.fontScale,
      generalLyricOrder = lyricPrefs.generalLyricOrderList
    ),
    notification = NotificationSettings(
      classicNotify = settingPrefs.classicNotify,
      notifyUseSystemBackground = settingPrefs.notifyUseSystemBackground
    )
  )

  init {
    // load libraries
    val libraries = try {
      Json.decodeFromString<List<Library>>(settingPrefs.libraryJson)
        .ifEmpty { Library.default }
    } catch (_: Exception) {
      Library.default
    }

    updateAllLibraries(libraries)
    changeLibrary(enabledLibraries.value[0])
  }

  fun updateAllLibraries(libraries: List<Library>) {
    _libraryConfig.value = libraries
    settingPrefs.libraryJson = Json.encodeToString(libraries)
    _enabledLibraries.value = libraries.filter { it.enable }
  }

  fun changeLibrary(library: Library) {
    _currentLibrary.value = library
  }

  // -------- Common 分组 ----------
  fun setScanSize(kb: Int) {
    settingPrefs.scanSize = kb
    _settingsState.update { it.copy(common = it.common.copy(scanSize = kb)) }
  }

  fun setLockScreen(mode: Int) {
    settingPrefs.lockScreen = mode
    _settingsState.update { it.copy(common = it.common.copy(lockScreen = mode)) }
  }

  fun setManualScanFolder(path: String) {
    settingPrefs.manualScanFolder = path
    _settingsState.update { it.copy(common = it.common.copy(manualScanFolder = path)) }
  }

  /** 额外加入媒体库的音乐文件夹：只记录路径，扫描动作由界面侧调用 MediaScanner 完成 */
  fun setExtraMusicFolders(paths: Set<String>) {
    settingPrefs.extraMusicFolders = paths
    _settingsState.update { it.copy(common = it.common.copy(extraMusicFolders = paths)) }
  }

  fun setBlacklist(values: Set<String>) {
    settingPrefs.blacklist = values
    _settingsState.update { it.copy(common = it.common.copy(blacklist = values)) }
  }

  fun setDeleteIds(values: Set<String>) {
    settingPrefs.deleteIds = values
    _settingsState.update { it.copy(common = it.common.copy(deleteIds = values)) }
  }

  fun setShake(enabled: Boolean) {
    settingPrefs.shake = enabled
    _settingsState.update { it.copy(common = it.common.copy(shake = enabled)) }

    if (enabled) {
      ShakeDetector.getInstance().beginListen()
    } else {
      ShakeDetector.getInstance().stopListen()
    }
  }

  fun setShowDisplayName(enabled: Boolean) {
    settingPrefs.showDisplayName = enabled
    _settingsState.update { it.copy(common = it.common.copy(showDisplayName = enabled)) }
  }

  fun setUiFontScale(scale: Float) {
    val normalized = SettingPrefs.normalizeUiFontScale(scale)
    if (_settingsState.value.common.uiFontScale == normalized) return
    settingPrefs.uiFontScale = normalized
    _settingsState.update { it.copy(common = it.common.copy(uiFontScale = normalized)) }
  }

  // -------- Play 分组 ----------
  fun setIgnoreAudioFocus(enabled: Boolean) {
    settingPrefs.ignoreAudioFocus = enabled
    _settingsState.update { it.copy(play = it.play.copy(ignoreAudioFocus = enabled)) }
  }

  fun setDecoderMode(mode: Int) {
    settingPrefs.decoderMode = mode
    _settingsState.update { it.copy(play = it.play.copy(decoderMode = mode)) }
  }

  fun setPlayAtBreakPoint(enabled: Boolean) {
    settingPrefs.playAtBreakPoint = enabled
    _settingsState.update { it.copy(play = it.play.copy(playAtBreakPoint = enabled)) }
  }

  fun setCrossFade(enabled: Boolean) {
    settingPrefs.crossFade = enabled
    _settingsState.update { it.copy(play = it.play.copy(crossFade = enabled)) }
  }

  fun setAutoPlay(mode: Int) {
    settingPrefs.autoPlay = mode
    _settingsState.update { it.copy(play = it.play.copy(autoPlay = mode)) }
  }

  fun setSpeed(speed: String) {
    settingPrefs.speed = speed
    _settingsState.update { it.copy(play = it.play.copy(speed = speed)) }
  }

  fun setReplayGain(enabled: Boolean, mode: Int) {
    settingPrefs.replayGainMode = mode
    settingPrefs.replayGainEnabled = enabled
    _settingsState.update {
      it.copy(play = it.play.copy(replayGainEnabled = enabled, replayGainMode = mode))
    }
  }

  fun setReplayGainPeakProtection(enabled: Boolean) {
    settingPrefs.replayGainPeakProtection = enabled
    _settingsState.update { it.copy(play = it.play.copy(replayGainPeakProtection = enabled)) }
  }

  fun setReplayGainAllowBoost(enabled: Boolean) {
    settingPrefs.replayGainAllowBoost = enabled
    _settingsState.update { it.copy(play = it.play.copy(replayGainAllowBoost = enabled)) }
  }

  fun setReplayGainPreamp(gainDb: Float) {
    val normalized = SettingPrefs.normalizeReplayGainGainDb(gainDb)
    settingPrefs.replayGainPreampDb = normalized
    _settingsState.update { it.copy(play = it.play.copy(replayGainPreampDb = normalized)) }
  }

  fun setReplayGainMissingGain(gainDb: Float) {
    val normalized = SettingPrefs.normalizeReplayGainGainDb(gainDb)
    settingPrefs.replayGainMissingGainDb = normalized
    _settingsState.update { it.copy(play = it.play.copy(replayGainMissingGainDb = normalized)) }
  }

  fun setLoudnessAutoAnalyze(enabled: Boolean) {
    settingPrefs.loudnessAutoAnalyzeEnabled = enabled
    _settingsState.update { it.copy(play = it.play.copy(loudnessAutoAnalyzeEnabled = enabled)) }
  }

  fun setListLoop(enabled: Boolean) {
    settingPrefs.listLoop = enabled
    _settingsState.update { it.copy(play = it.play.copy(listLoop = enabled)) }
  }

  fun setSearchPlaybackAction(action: Int) {
    settingPrefs.searchPlaybackAction = action
    _settingsState.update { it.copy(play = it.play.copy(searchPlaybackAction = action)) }
  }

  // -------- Color 分组 ----------
  fun setPrimaryColor(color: Color) {
    themeController.setPrimary(color)
    _settingsState.update {
      it.copy(color = it.color.copy(primaryColor = color, primaryFromCover = false))
    }
  }

  fun setSecondaryColor(color: Color) {
    themeController.setSecondary(color)
    _settingsState.update {
      it.copy(color = it.color.copy(secondaryColor = color, secondaryFromCover = false))
    }
  }

  /** 主色调跟随当前播放歌曲封面自动生成 */
  fun setPrimaryFromCover(enabled: Boolean) {
    themeController.setPrimaryFromCover(enabled)
    _settingsState.update {
      it.copy(
        color = it.color.copy(
          primaryFromCover = enabled,
          // 关闭时主题回落到手动设置的主色调，同步刷新预览色块
          primaryColor = themeController.appTheme.primary
        )
      )
    }
    if (enabled) coverThemeExtractor.refresh()
  }

  /** 强调色跟随当前播放歌曲封面自动生成 */
  fun setSecondaryFromCover(enabled: Boolean) {
    themeController.setSecondaryFromCover(enabled)
    _settingsState.update {
      it.copy(
        color = it.color.copy(
          secondaryFromCover = enabled,
          secondaryColor = themeController.appTheme.secondary
        )
      )
    }
    if (enabled) coverThemeExtractor.refresh()
  }

  fun setDarkTheme(option: String) {
    themeController.dark = option
    _settingsState.update { it.copy(color = it.color.copy(darkTheme = option)) }
  }

  fun setBlackTheme(enabled: Boolean) {
    themeController.black = enabled
    _settingsState.update { it.copy(color = it.color.copy(blackTheme = enabled)) }
  }

  fun setColoredNaviBar(enabled: Boolean) {
    themeController.setColoredNaviBar(enabled)
    _settingsState.update { it.copy(color = it.color.copy(coloredNaviBar = enabled)) }
  }

  // 统一设置排序
  fun setSortOrder(category: SortCategory, order: String, playlistId: Long? = null): Boolean {
    if (category.saveOrder(order, settingPrefs, playlistId)) {
      if (category == SortCategory.PLAYLIST_DETAIL && playlistId != null) {
        return true
      }
      _settingsState.update {
        val lib = it.library
        it.copy(
          library = when (category) {
            SortCategory.SONG -> lib.copy(songSortOrder = order)
            SortCategory.ALBUM -> lib.copy(albumSortOrder = order)
            SortCategory.ARTIST -> lib.copy(artistSortOrder = order)
            SortCategory.PLAYLIST -> lib.copy(playlistSortOrder = order)
            SortCategory.GENRE -> lib.copy(genreSortOrder = order)
            SortCategory.FOLDER -> lib.copy(folderSortOrder = order)
            SortCategory.HISTORY -> lib.copy(historySortOrder = order)
            SortCategory.ALBUM_DETAIL -> lib.copy(albumDetailSortOrder = order)
            SortCategory.ARTIST_DETAIL -> lib.copy(artistDetailSortOrder = order)
            SortCategory.PLAYLIST_DETAIL -> lib.copy(playListDetailSortOrder = order)
            SortCategory.GENRE_DETAIL -> lib.copy(genreDetailSortOrder = order)
            SortCategory.FOLDER_DETAIL -> lib.copy(folderDetailSortOrder = order)
          }
        )
      }
      return true
    }

    return false
  }

  fun setAlbumMode(mode: Int) {
    if (_settingsState.value.library.albumMode == mode) return
    settingPrefs.albumMode = mode
    _settingsState.update { it.copy(library = it.library.copy(albumMode = mode)) }
  }

  fun setArtistMode(mode: Int) {
    if (_settingsState.value.library.artistMode == mode) return
    settingPrefs.artistMode = mode
    _settingsState.update { it.copy(library = it.library.copy(artistMode = mode)) }
  }

  fun setGenreMode(mode: Int) {
    if (_settingsState.value.library.genreMode == mode) return
    settingPrefs.genreMode = mode
    _settingsState.update { it.copy(library = it.library.copy(genreMode = mode)) }
  }

  fun setPlaylistMode(mode: Int) {
    if (_settingsState.value.library.playlistMode == mode) return
    settingPrefs.playlistMode = mode
    _settingsState.update { it.copy(library = it.library.copy(playlistMode = mode)) }
  }

  // -------- PlayingScreen 分组 ----------
  fun setPlayingScreenBackground(bg: Int) {
    settingPrefs.playingScreenBackground = bg
    _settingsState.update { it.copy(playingScreen = it.playingScreen.copy(background = bg)) }
  }

  fun setPlayingScreenBottom(bottom: Int) {
    settingPrefs.playingScreenBottom = bottom
    _settingsState.update { it.copy(playingScreen = it.playingScreen.copy(bottom = bottom)) }
  }

  fun setKeepScreenOn(enabled: Boolean) {
    settingPrefs.keepScreenOn = enabled
    _settingsState.update { it.copy(playingScreen = it.playingScreen.copy(keepScreenOn = enabled)) }
  }

  // -------- Cover 分组 ----------
  fun setIgnoreMediaStore(enabled: Boolean) {
    settingPrefs.ignoreMediaStore = enabled
    _settingsState.update { it.copy(cover = it.cover.copy(ignoreMediaStore = enabled)) }
  }

  fun setAutoDownloadCover(mode: Int) {
    settingPrefs.autoDownloadCover = mode
    _settingsState.update { it.copy(cover = it.cover.copy(autoDownloadCover = mode)) }
  }

  fun setDownloadSource(source: Int) {
    settingPrefs.downloadSource = source
    _settingsState.update { it.copy(cover = it.cover.copy(downloadSource = source)) }
  }

  fun setCoverAnimationStyle(style: PlayingCoverAnimationStyle) {
    settingPrefs.playingCoverAnimationStyle = style.prefValue
    _settingsState.update { it.copy(cover = it.cover.copy(coverAnimationStyle = style)) }
  }

  fun setCoverAnimationSpeed(speed: Float) {
    settingPrefs.playingCoverAnimationSpeed = speed
    _settingsState.update { it.copy(cover = it.cover.copy(coverAnimationSpeed = speed)) }
  }

  // -------- Lyric 分组 ----------
  fun setDesktopLyricEnabled(enabled: Boolean, activity: Activity?) {
    lyricManager.setDesktopLyricEnabled(enabled, activity)
    _settingsState.update { it.copy(lyric = it.lyric.copy(desktopLyricEnabled = enabled)) }
  }

  fun setStatusBarLyricEnabled(enabled: Boolean) {
    lyricManager.isStatusBarLyricEnabled = enabled
    _settingsState.update { it.copy(lyric = it.lyric.copy(statusBarLyricEnabled = enabled)) }
  }

  fun setLyricTranslationEnabled(enabled: Boolean) {
    lyricManager.isTranslationEnabled = enabled
    viewModelScope.launch(Dispatchers.IO) {
      sendLocalBroadcast(Intent(ACTION_LYRIC).putExtra(EXTRA_LYRIC, CHANGE_LYRIC))
    }
    _settingsState.update { it.copy(lyric = it.lyric.copy(translationEnabled = enabled)) }
  }

  fun setLyricFontScale(scale: Float) {
    lyricPrefs.fontScale = scale
    _settingsState.update { it.copy(lyric = it.lyric.copy(fontScale = scale)) }
  }

  fun setGeneralLyricOrder(orderList: List<LyricOrder>) {
    viewModelScope.launch(Dispatchers.IO) {
      // 清除歌词相关配置和缓存
      lyricPrefs.clearUserSave()
      lyricPrefs.generalLyricOrder = Json.encodeToString(orderList)
      lyricManager.clearAllCache(includePersistent = true)
      // 重新获取歌词
      sendLocalBroadcast(Intent(ACTION_LYRIC).putExtra(EXTRA_LYRIC, CHANGE_LYRIC))
    }
    _settingsState.update { it.copy(lyric = it.lyric.copy(generalLyricOrder = orderList)) }
  }

  // -------- Notification 分组 ----------
  fun setClassicNotify(enabled: Boolean) {
    settingPrefs.classicNotify = enabled
    _settingsState.update { it.copy(notification = it.notification.copy(classicNotify = enabled)) }
  }

  fun setNotifyUseSystemBackground(enabled: Boolean) {
    settingPrefs.notifyUseSystemBackground = enabled
    _settingsState.update {
      it.copy(notification = it.notification.copy(notifyUseSystemBackground = enabled))
    }
  }

  private val _addSongToPlayListState =
    MutableStateFlow(ImportPlayListState(DialogState(false), DialogState(false)))
  val addSongToPlayListState = _addSongToPlayListState.asStateFlow()

  fun showAddSongToPlayListDialog(songIds: List<Long>, initialText: String = "") {
    _addSongToPlayListState.updateIf(
      condition = { !it.rootDialogState.isOpen },
      transform = {
        it.rootDialogState.show()
        it.copy(
          inputText = initialText,
          songIds = songIds
        )
      }
    )
  }

  fun updateImportPlayListState(text: String) {
    _addSongToPlayListState.update {
      it.copy(inputText = text)
    }
  }

  private val _deleteSongState =
    MutableStateFlow(DeleteSongState(deleteSource = settingPrefs.deleteSource))
  val deleteSongState = _deleteSongState.asStateFlow()

  fun showDeleteSongDialog(
    models: List<APlayerModel>,
    titleRes: Int = R.string.confirm_delete_from_library,
    parent: APlayerModel? = null
  ) {
    _deleteSongState.updateIf(
      condition = { !it.dialogState.isOpen },
      transform = {
        it.dialogState.show()
        it.copy(
          models = models,
          titleRes = titleRes,
          parent = parent
        )
      }
    )
  }

  fun updateDeleteSongState(deleteSource: Boolean) {
    _deleteSongState.update {
      it.copy(deleteSource = deleteSource)
    }
  }

  fun deleteSongs(
    activity: BaseActivity?,
    models: List<APlayerModel>,
    deleteSource: Boolean,
    parent: APlayerModel?
  ) =
    viewModelScope.runWithLoading {
      deleteSongUseCase(activity, models, deleteSource, parent)
    }

  private val _reNamePlayListState = MutableStateFlow(ReNamePlayListState(DialogState()))
  val reNamePlayListState = _reNamePlayListState.asStateFlow()

  fun showReNamePlayListDialog(playList: PlayList) {
    _reNamePlayListState.updateIf(
      condition = { !it.dialogState.isOpen },
      transform = {
        it.dialogState.show()
        it.copy(playList = playList)
      }
    )
  }

  private val _songDetailState = MutableStateFlow(SongDetailState(DialogState()))
  val songDetailState = _songDetailState.asStateFlow()

  fun showSongDetailDialog(song: Song) {
    _songDetailState.updateIf(
      condition = { !it.dialogState.isOpen },
      transform = {
        it.dialogState.show()
        it.copy(song = song)
      }
    )
  }

  /**
   * 用缓存歌词完全替换歌曲目录里已有的 .lrc（设置 → 读写权限 → 替换原歌词）。
   * 需要「所有文件访问」；没有权限时写入会失败并计入 failed。
   */
  suspend fun replaceLyrics(): LyricExporter.ReplaceSummary = withContext(Dispatchers.IO) {
    val songs = runCatching { songRepo.allSongs() }.getOrDefault(emptyList())
    LyricExporter.replaceAll(context, songs) { song -> lyricSearcher.getCachedOrNull(song) }
  }

  /**
   * 把应用内已匹配的歌词导出到指定文件夹（文件名与歌曲文件同名）。
   */
  suspend fun exportLyricsTo(): LyricExporter.ExportSummary =
    withContext(Dispatchers.IO) {
      val songs = runCatching { songRepo.allSongs() }.getOrDefault(emptyList())
      LyricExporter.exportTo(context, songs) { song -> lyricSearcher.getCachedOrNull(song) }
    }

  fun clearCache(context: Context, andThen: () -> Unit = {}) {
    viewModelScope.launch(Dispatchers.IO) {
      context.cacheDir.deleteRecursively()
      context.externalCacheDir?.deleteRecursively()
      Glide.get(context).clearDiskCache()
      // 只清除非持久化歌词缓存，保留用户手动选择的歌词
      lyricManager.clearAllCache(includePersistent = false)
      andThen()
    }
  }
}
