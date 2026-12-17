# BYD-AplayerFoliaMix

一个基于 [APlayer](https://github.com/rRemix/APlayer) 魔改的 Android 本地音乐播放器，把 [folia](https://github.com/chthollyphile/folia-major) 的「全屏沉浸式歌词」视觉搬到了 Android 端，并重做了联网歌词匹配 / 封面匹配流程。

> 安装到设备后显示的应用名为 **AFMplayer**。
>
> 当前发布版本：**v2.1.5** · 详见 [Releases](https://github.com/744733778/BYD-AplayerFoliaMix/releases)。

---

## 上游 / Upstream

本仓库是一个「混合改版」，代码主要来自以下两个上游项目：

| 上游 | 仓库 | 协议 | 与本仓库的关系 |
| --- | --- | --- | --- |
| **APlayer** | [rRemix/APlayer](https://github.com/rRemix/APlayer) | GPL-3.0 | 基础：Android 音乐播放器（Jetpack Compose），本项目的整体骨架与播放逻辑 |
| **folia** | [chthollyphile/folia-major](https://github.com/chthollyphile/folia-major) | AGPL-3.0 | 视觉参考：Web / React 的全屏歌词播放器；本项目的逐字歌词渲染特效（扫光卡拉OK / 词弹辉光 / 光室点亮）移植、参考自它 |

- 本项目继承 APlayer 的 **GPL-3.0** 协议（见仓库根目录 `LICENSE`）。
- folia 为 **AGPL-3.0**，仅作为视觉与算法参考；相关效果以 Android `Canvas` 重新编写，**未直接包含其源代码**。

---

## 主要改动

### 全屏逐字歌词渲染器（纯 Canvas）
文件：`app/src/main/java/remix/myplayer/ui/widget/lyric/folia/FoliaLyricCanvasView.kt`

- **扫光卡拉OK（CLASSIC）**：整词高亮 + 软边扫光填充。
- **词弹辉光（GLOW_WORD）**：整词弹入 + 逐字辉光脉冲。
- **光室点亮（LUMIERE）**：字形点亮 + 闪点 + 崩解。
- 歌词整行**水平居中**，多行折行时每行各自居中。

### 联网歌词手动匹配
文件：`app/src/main/java/remix/myplayer/ui/screen/lyric/LyricMatchScreen.kt`

- 支持网易云 / 酷狗 / QQ 搜索；预览面板**动态跟随播放进度**高亮当前行。
- **应用歌词时同步匹配并写入对应封面**（网易云候选自带封面；QQ / 酷狗候选按标题 / 歌手回退搜索网易云封面）。

### 封面加载回退修复
文件：`app/src/main/java/remix/myplayer/glide/UriFetcher.kt`

- 优先探测文件内嵌 APIC，再回退网络；重新启用自定义封面（裁剪 / 匹配封面）读取逻辑，保存封面后自增 `albumVersion` 强制刷新。

### 全屏页左下角信息
- 方形封面小图标 + 歌名 / 歌手（二者行距已收紧）。

### 改名 / 换图标
- 应用名改为 **AFMplayer**，启动图标替换为 folia 风格图标。

### 等响度归一化（设备端自动分析，参考 mp3gain）
文件：`app/src/main/java/remix/myplayer/service/playback/LoudnessAnalyzer.kt` 等

- 设置 → 播放 新增「等响度归一化」开关；ReplayGain 详情页可「扫描曲库响度」。
- 在设备端用 `MediaExtractor` + `MediaCodec` 解码 PCM，过 K-weighting 频率加权，按窗口 RMS 的 95 百分位测算每首歌的感知响度，再算出各自增益并应用——**没有 ReplayGain 标签的歌也能统一响度**。
- 后台扫描整库、可取消、带进度；结果存入 Room 表（`LoudnessGain`），按文件大小/修改时间失效重算；播放时若有标签优先标签，无标签且开启自动分析则用本机测算增益。

### 均衡器预设方案
文件：`app/src/main/java/remix/myplayer/helper/EQHelper.kt`、`ui/screen/EQScreen.kt`

- 均衡器界面新增 **平直 / 摇滚 / 流行 / 古典 / 爵士 / 人声 / 低音增强 / 高音增强** 预设。
- 所有预设统一同步低音增强滑条；选中状态持久化，下次打开仍高亮并显示「当前：xxx」。

### 车机适配
- 全屏歌词：右下角设置按钮与播放条上移避让车机底部状态栏，黑色圆按键改为透明；左下角封面图标上移露出歌名（隐藏歌手）。
- 切歌后联网匹配歌词自动刷新，无需手动返回重进。
- 修复无标签歌曲共享 albumId 导致封面「串图」的问题；未匹配到封面时按歌名/歌手/文件名回退匹配，不再留空。

---

## 构建

### 环境要求
- **Android SDK**（在 `local.properties` 中设置 `sdk.dir`）
- **JDK 21**
- **Gradle 9.5.1**（仓库自带 Gradle Wrapper，无需手动安装）

### 第三方依赖
- `third-party/taglib`：**源码已随仓库内置**（C++ 元数据解析，CMake 编译），无需拉取子模块。
- `androidx.media3`（ExoPlayer）：通过 Maven 依赖引入。原上游的 `third-party/media3` 子模块在本改版中未使用，已移除。

### 构建命令
```bash
./gradlew :app:assembleNormalDebug      # 普通版 debug 包
```
产物位置：`app/build/outputs/apk/normal/debug/app-normal-debug.apk`

> 说明：`local.properties` 与 `local.properties.bak` 已被 `.gitignore` 忽略，请在本机自行配置 `sdk.dir`。

---

## 协议

- 整体协议：**GPL-3.0**（继承自 APlayer）。
- 第三方组件：
  - **taglib**（内置）：请参阅 `third-party/taglib/LICENSE`。
  - **folia**：AGPL-3.0，仅作视觉 / 算法参考，本项目以其为灵感用 Android `Canvas` 重新实现，未包含其源代码。

---

## 更新日志 / Changelog

### v2.1.5（2026-12-17）
- **移除内置应用更新**：删掉从 GitHub 检查版本 → 下载 APK → 调起安装的整条链路（含 WorkManager 依赖与 `ENABLE_UPDATE` 字段），不再有启动时联网检查与误导性的版本提示。
- **歌词写回改为按需 + SAF 读写权限页**：日常「应用」歌词只写应用内缓存，不改动 Music 里的原文件；设置 → 读写权限 可 SAF 授权目录、替换原歌词、导出歌词、添加其他音乐文件夹，写出增强型 LRC（含逐字）。手动匹配歌词改为「只保留最后一次」（单份缓存 + 原子写入 + 幂等保护）。
- **在线封面多接口兜底**：新增 `CoverArtSearcher`，按网易云 EAPI → 网易云 Web → 酷狗 Web → 可选 Last.fm 逐个尝试，每个数据源独立兜错且先严格打分再宽松兜底，解决单接口鉴权抖动导致整批封面留空；Song / Album / Artist 三类封面与歌词匹配后的封面解析统一接入。
- **歌词接口修复**：QQ 搜索改走 `client_search_cp`（取词仍用 QRC 逐字）；网易云搜索/取词加 Web 接口兜底；酷狗取词先试 `/search` 再回退 `/v1/search`。
- **同步上游 APlayer bug 修复**：均衡器重复初始化与频段参数丢失（#438）、失效 MediaStore Uri 与隐式 Intent 崩溃（#425/#437）、拖动歌词时自动定位抢滚动（#432/#433）。
- **车机高负载卡顿优化**：响度分析线程降后台优先级且响应协程取消、封面预载改非阻塞 `preload`、轮询改 4s/1s 自适应、预载各步可取消；响度算法与已有增益数据完全不变，无需重装或清除数据。
- 一并包含 11-15 之后已合入的优化：等响度安全增益、播放满 1 分钟预载下一曲、全屏歌词左右滑动切歌与单击播放暂停、控制栏精简及「音效」按钮、播放列表面板、歌词搜索框固定浅底黑字。

### v2.1.4（2026-10-29）
- **主题色「根据封面生成」**：设置 → 色彩 的主色调 / 强调色各新增「根据封面生成」开关。开启后主题色随当前播放歌曲的封面自动提取（基于 `androidx.palette`），每首歌都能拥有适合自己的配色；手动设定的颜色作为回落值保留，关闭开关立即恢复，手动调色会自动关闭对应开关。
- **动态歌词对比度自适应**：全屏歌词页背景本就由封面生成，当歌词色与背景色过于接近时，按 WCAG 2.1 对比度模型（基于「文字按绘制透明度合成到背景上的实际观感」判断，而非前景原色）只对歌词的明度做最小必要调整，保证可读；绝大多数情况下画面与原来完全一致，仅在真正撞色时才微调。
- **全屏歌词排版优化**：每一行歌词获得独立纵向槽位，已唱 / 正在唱 / 即将唱不再堆叠重叠；行距按屏幕高度自适应封顶，矮屏也能完整显示三行。左下角封面缩略图 + 歌名、右下角菜单键上移「封面尺寸的一半」。

### v2.1.3（2026-10-24）
- 等响度归一化（设备端自动分析，参考 mp3gain）、均衡器预设方案、多项车机适配与封面加载修复。
