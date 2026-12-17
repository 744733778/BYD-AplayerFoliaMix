package remix.myplayer.ui.screen

import android.media.AudioManager
import android.media.audiofx.AudioEffect
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.snapTo
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavBackStackEntry
import kotlinx.coroutines.launch
import remix.myplayer.R
import remix.myplayer.helper.EQHelper
import remix.myplayer.service.MusicServiceRemote
import remix.myplayer.ui.nav.ExtraRestorePlayingScreen
import remix.myplayer.ui.nav.LocalNavController
import remix.myplayer.ui.nav.MessageNotifier
import remix.myplayer.ui.theme.LocalTheme
import remix.myplayer.ui.widget.common.CommonAppBar
import remix.myplayer.ui.widget.common.LineSlider
import remix.myplayer.ui.widget.common.TextPrimary
import remix.myplayer.ui.widget.common.TextSecondary
import remix.myplayer.ui.widget.common.defaultLineSliderProperties
import remix.myplayer.util.ext.CenterInBox
import remix.myplayer.util.ext.clickWithRipple
import remix.myplayer.viewmodel.PlayingScreenValue
import remix.myplayer.viewmodel.mainViewModel
import java.text.DecimalFormat
import kotlin.math.roundToInt

@Composable
fun EQScreen(backStackEntry: NavBackStackEntry) {
  val context = LocalContext.current
  val nav = LocalNavController.current
  val scope = rememberCoroutineScope()
  val mainVM = mainViewModel

  // 从播放页浮窗跳转过来时浮窗已被收起；退出时先恢复浮窗再 popBackStack，避免闪现主页面。
  // sessionId/init 失败的早退分支不会走到这里，此时浮窗尚未收起，无需恢复。
  fun exitEq() {
    scope.launch {
      if (backStackEntry.savedStateHandle.get<Boolean>(ExtraRestorePlayingScreen) == true) {
        mainVM.playingScreenState.snapTo(PlayingScreenValue.Expanded)
      }
      nav.popBackStack()
    }
  }

  BackHandler { exitEq() }

  val sessionId = MusicServiceRemote.getAudioSessionId()
  // 上游修复 #438：音效由播放会话持有；页面只请求初始化，离开页面时不释放。
  // 用 LaunchedEffect 避免重组时重复 init，同时补上 AUDIO_SESSION_ID_GENERATE 校验。
  var initialized by remember(context, sessionId) { mutableStateOf(false) }
  LaunchedEffect(context, sessionId) {
    val errorMessage = when {
      sessionId == null || sessionId == AudioEffect.ERROR_BAD_VALUE ||
          sessionId == AudioManager.AUDIO_SESSION_ID_GENERATE -> R.string.no_audio_ID
      !EQHelper.init(context, sessionId, true) -> R.string.eq_initial_failed
      else -> null
    }
    if (errorMessage != null) {
      MessageNotifier.show(errorMessage)
      nav.popBackStack()
    } else {
      initialized = true
    }
  }
  if (!initialized) {
    return
  }

  // UI状态
  var enableEq by remember(sessionId) { mutableStateOf(EQHelper.enable) }
  val bandNumber = EQHelper.bandNumber.toInt()
  val minLevel = EQHelper.minLevel
  val maxLevel = EQHelper.maxLevel
  val levelRange = (maxLevel - minLevel).toFloat()

  // 频段显示的最小/最大文本
  val decimalFormat = remember { DecimalFormat("+#;-#") }
  val minLevelText = decimalFormat.format(minLevel / 100)
  val maxLevelText = decimalFormat.format(maxLevel / 100)

  // 频段滑条的当前值
  val bandProgress = remember(sessionId, bandNumber, minLevel) {
    mutableStateListOf<Float>().apply {
      repeat(bandNumber) { i ->
        add((EQHelper.getBandLevel(i) - minLevel).toFloat())
      }
    }
  }

  var bassStrength by remember(sessionId) { mutableFloatStateOf(EQHelper.bassBoostStrength.toFloat()) }

  // 当前选中的预设 id（稳定值，跨打开保持高亮）；手动拖动滑条后变为“自定义”
  var selectedPreset by remember { mutableStateOf(EQHelper.getEqPresetId()) }
  val customLabel = stringResource(R.string.eq_preset_custom)

  Scaffold(
    contentWindowInsets = WindowInsets.systemBars,
    topBar = {
      CommonAppBar(
        title = stringResource(R.string.eq),
        onBack = { exitEq() },
        actions = emptyList()
      )
    },
    containerColor = LocalTheme.current.mainBackground,
  ) { contentPadding ->
    Column(
      modifier = Modifier
        .padding(contentPadding)
        .fillMaxSize(),
      horizontalAlignment = Alignment.CenterHorizontally,
      verticalArrangement = Arrangement.SpaceBetween
    ) {
      Column(
        modifier = Modifier
          .fillMaxWidth()
          .padding(horizontal = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
      ) {
        // 开关
        Row(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
          horizontalArrangement = Arrangement.SpaceBetween,
          verticalAlignment = Alignment.CenterVertically
        ) {
          TextSecondary(stringResource(R.string.use_eq), fontSize = 14.sp)
          Switch(
            modifier = Modifier.scale(0.8f),
            checked = enableEq,
            colors = SwitchDefaults.colors().copy(
              checkedTrackColor = LocalTheme.current.secondary,
              uncheckedTrackColor = Color.Transparent
            ),
            onCheckedChange = { checked ->
              enableEq = checked
              EQHelper.updateEnable(checked)
              // 低音增强的可用性受 enable 和硬件支持影响
              if (!EQHelper.isBassBoostEnabled) {
                bassStrength = EQHelper.bassBoostStrength.toFloat()
              }
            }
          )
        }

        // 低音增强
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
        ) {
          TextSecondary(stringResource(R.string.bass_boost), fontSize = 14.sp)
          // 低音增强滑条
              LineSlider(
                modifier = Modifier
                  .fillMaxWidth()
                  .height(24.dp),
                value = bassStrength,
                onValueChange = { v ->
                  bassStrength = v
                  if (EQHelper.isBassBoostEnabled) {
                    EQHelper.bassBoostStrength = v.roundToInt()
                  }
                },
                valueRange = 0f..1000f,
                properties = defaultLineSliderProperties.copy(),
                enabled = EQHelper.isBassBoostEnabled
              )
        }

        // 预设方案（频率锚点映射，适配不同设备频段数量）
        Column(
          modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp)
        ) {
          TextSecondary(stringResource(R.string.eq_preset), fontSize = 14.sp)
          Row(
            modifier = Modifier
              .fillMaxWidth()
              .horizontalScroll(rememberScrollState())
              .padding(top = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
          ) {
            EQHelper.EQ_PRESETS.forEach { preset ->
              val name = stringResource(preset.nameRes)
              val selected = selectedPreset == preset.id
              Box(
                modifier = Modifier
                  .background(
                    if (selected) LocalTheme.current.primary else Color.Black.copy(alpha = 0.3f),
                    RoundedCornerShape(16.dp)
                  )
                  .padding(horizontal = 14.dp, vertical = 6.dp)
                  .clickWithRipple(false, enabled = true) {
                    EQHelper.applyEqPreset(preset)
                    if (!enableEq) {
                      enableEq = true
                      EQHelper.updateEnable(true)
                    }
                    repeat(bandNumber) { i ->
                      bandProgress[i] = (EQHelper.getBandLevel(i) - minLevel).toFloat()
                    }
                    if (EQHelper.isBassBoostEnabled) {
                      bassStrength = EQHelper.bassBoostStrength.toFloat()
                    }
                    selectedPreset = preset.id
                  }
              ) {
                TextPrimary(name, fontSize = 13.sp)
              }
            }
            // “自定义”：手动调过滑条/重置后进入此状态，可点选以明确当前为自定义
            val customSelected = selectedPreset == EQHelper.EQ_PRESET_CUSTOM
            Box(
              modifier = Modifier
                .background(
                  if (customSelected) LocalTheme.current.primary else Color.Black.copy(alpha = 0.3f),
                  RoundedCornerShape(16.dp)
                )
                .padding(horizontal = 14.dp, vertical = 6.dp)
                .clickWithRipple(false, enabled = true) {
                  selectedPreset = EQHelper.EQ_PRESET_CUSTOM
                  EQHelper.setCustomPreset()
                }
            ) {
              TextPrimary(customLabel, fontSize = 13.sp)
            }
          }
          // 当前状态提示，方便重新打开时确认处在哪个预设
          val currentName =
            if (selectedPreset == EQHelper.EQ_PRESET_CUSTOM) {
              customLabel
            } else {
              EQHelper.EQ_PRESETS.find { it.id == selectedPreset }?.let { stringResource(it.nameRes) }
                ?: customLabel
            }
          TextSecondary("当前：$currentName", fontSize = 12.sp)
        }

        // 频段列表
        repeat(bandNumber) { index ->
          Column(
            modifier = Modifier
              .fillMaxWidth()
              .padding(vertical = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
          ) {
            TextPrimary("${EQHelper.getCenterFreq(index)} mHz")
            Row(
              modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 4.dp),
              horizontalArrangement = Arrangement.spacedBy(8.dp),
              verticalAlignment = Alignment.CenterVertically
            ) {
              TextPrimary(minLevelText)
              // 频段滑条
              LineSlider(
                modifier = Modifier
                  .weight(1f)
                  .height(24.dp),
                value = bandProgress[index],
                onValueChange = { v ->
                  bandProgress[index] = v
                  if (enableEq) {
                    EQHelper.setBandLevel(index, (v + minLevel).roundToInt())
                  }
                  selectedPreset = EQHelper.EQ_PRESET_CUSTOM
                  EQHelper.setCustomPreset()
                },
                valueRange = 0f..levelRange,
                properties = defaultLineSliderProperties.copy(),
                enabled = enableEq
              )
              TextPrimary(maxLevelText)
            }
          }
        }
      }

      // 重置按钮
      Spacer(modifier = Modifier.height(16.dp))

      CenterInBox(
        modifier = Modifier
          .padding(bottom = 8.dp)
          .width(200.dp)
          .background(LocalTheme.current.primary, RoundedCornerShape(6.dp))
          .padding(vertical = 4.dp)
          .clickWithRipple(false, enabled = enableEq) {
            EQHelper.reset()
            repeat(bandNumber) { i ->
              bandProgress[i] = (EQHelper.getBandLevel(i) - minLevel).toFloat()
            }
            bassStrength = EQHelper.bassBoostStrength.toFloat()
            selectedPreset = EQHelper.EQ_PRESET_CUSTOM
            EQHelper.setCustomPreset()
          }
      ) {
        Text(
          stringResource(R.string.reset),
          textAlign = TextAlign.Center,
          color = Color.White
        )
      }
    }
  }
}