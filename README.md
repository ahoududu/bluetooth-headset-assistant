# 蓝牙耳机助手（BluetoothHeadsetAssistant）

一款纯 Kotlin + Jetpack Compose（Material 3）编写的 Android 蓝牙 A2DP 编解码器监控、切换、AudioFX 调音自测与 Foobar 风格音频可视化助手（包名：`com.bha.assistant`）。支持 Android 10–16+（`minSdk = 29`，`targetSdk = 36`，`compileSdk = 36`），在 Android 13/14+ 上通过 `CompanionDeviceManager` **免 Root** 获取蓝牙编码控制授权，全面适配手机竖屏（含 `369dp` 窄屏）与平板横屏双栏界面。

- 安装包下载：[GitHub Releases](https://github.com/ahoududu/bluetooth-headset-assistant/releases)
- 底层原理与系统架构：[docs/蓝牙编解码器实现原理与开发方案.md](./docs/蓝牙编解码器实现原理与开发方案.md)

---

## 实机界面预览

### 手机端（Xiaomi 15 · `369dp` 窄屏实测）

针对窄屏手机自适应收紧顶部控件与底部导航（`状态 / 频谱 / 调音 / 规则 / 设置`），工作台默认收起预设抽屉以保留最大可视化画布面积，并支持一键全屏悬浮 HUD：

| 状态与切换（编码详情 / SRC 探测） | Foobar 工作台（折叠单行顶栏） | 工作台全屏模式（悬浮 HUD） |
| :---: | :---: | :---: |
| <img src="./docs/screenshots/phone/01-dashboard.png" width="240" alt="手机端状态与切换" /> | <img src="./docs/screenshots/phone/02-visualizer-studio.png" width="240" alt="手机端频谱工作台" /> | <img src="./docs/screenshots/phone/02b-visualizer-fullscreen.png" width="240" alt="手机端工作台全屏 HUD" /> |

| 调音与自测实验室 | 自动规则与备份 | 设置与全链路诊断 |
| :---: | :---: | :---: |
| <img src="./docs/screenshots/phone/03-audio-lab.png" width="240" alt="手机端调音与自测" /> | <img src="./docs/screenshots/phone/04-rules.png" width="240" alt="手机端自动规则" /> | <img src="./docs/screenshots/phone/05-settings.png" width="240" alt="手机端设置与诊断" /> |

| 桌面多实例透明小组件与组合控制台（遥测 + 信息/快切组合台 + 流光粒子频谱 + 瀑布热力图） |
| :---: |
| <img src="./docs/screenshots/phone/06-desktop-widgets.png" width="280" alt="小米 15 桌面多实例透明小组件实况" /> |

### 平板端（Xiaomi Pad / Samsung SM-T510 大屏横屏）

| 状态与切换（双栏控制台 / SRC 源码匹配） | Foobar 可视化工作台（28 款模块 / 20–240 FPS） |
| :---: | :---: |
| ![平板端状态与切换](./docs/screenshots/01-dashboard.png) | ![平板端 Foobar 可视化工作台](./docs/screenshots/02-visualizer-studio.png) |

| 调音与自测实验室（AudioFX EQ / 高解析测试音 / 延迟校准） | 自动规则与备份（设备规则 / 应用规则 / JSON 导入导出） |
| :---: | :---: |
| ![平板端调音与自测](./docs/screenshots/03-audio-lab.png) | ![平板端自动规则](./docs/screenshots/04-rules.png) |

| 设置、刷新率调节与全链路诊断 |
| :---: |
| ![平板端设置与诊断](./docs/screenshots/05-settings.png) |

| 全屏简洁多模块频谱拼装（Samsung SM-T510 实况） | 单效全屏霓虹音乐喷泉（对称抛落水帘落地与池面涟漪） |
| :---: | :---: |
| <img src="./docs/screenshots/06-tablet-visualizer-pure.png" width="460" alt="平板端全屏简洁多模块频谱拼装" /> | <img src="./docs/screenshots/07-fountain-solo.png" width="460" alt="单效全屏霓虹音乐喷泉实况" /> |

---

## 核心功能

### 1. 蓝牙音频状态读取与全链路感知
- **设备与链路信息**：实时展示已连接耳机名称、MAC 地址、伴侣设备关联（CDM）状态、耳机电量、媒体音量（支持滑块调节），支持多设备同时连接时切换活跃设备。
- **生效编解码器详情**：解析当前 A2DP 链路生效的编码格式（兼容标准与 OEM 扩展编码，如 `SBC`、`AAC`、`aptX`、`aptX HD`、`aptX Adaptive`、`LDAC`、`LHDC V2/V3/V5`、`LC3`）、采样率、位深、声道模式，以及 `LDAC` 比特率档位 / `LHDC` 音质（Option 1–10，兼容高位扩展位）与延迟档位。
- **HFP 通话与 LE Audio 感知**：绑定 `BluetoothProfile.HEADSET` 监听通话/语音会议链路状态，高清编码暂挂时自动提示并在通话结束后复核恢复；在 Android 13+ 支持 `BluetoothProfile.LE_AUDIO` / `LC3` 链路信息展示。
- **协商审计日志与异常重置**：记录下发请求 vs `200ms` 回读实际协商结果，高亮标记耳机固件降级或回退；出现蓝牙异常无声时可一键触发「异常无声重置」安全路由恢复。

### 2. 编解码器控制、场景预设与免 Root 授权
- **单点即切 / 组合编辑**：支持点击单参数立即生效，或组合编辑编码、采样率、位深、声道与 LDAC/LHDC 扩展档位后一次性合并下发；**场景预设与安全恢复**支持 **Hi-Res 音质 / 通勤稳连 / 游戏低延迟 / 安全默认 48kHz** 一键切换，并基于当前生效配置动态高亮对应命中预设。
- **兼容性策略**：
  - **Alternative Method（非零参数回填）**：仅改单一参数时保留同编码现行参数，避免部分 ROM 忽略默认值 `0`。
  - **防重复下发**：比对目标配置与当前生效配置（兼容 LHDC 高位掩码），一致时跳过下发避免音频断流。
  - **状态对账**：由 `CodecViewModel` 统一托管切换及 `200ms`/`350ms` 延迟回读对账，并监听 `CODEC_CONFIG_CHANGED` 广播实时同步按钮选中状态。
- **免 Root 伴侣设备授权（Android 13/14+）**：内置 `CompanionDeviceManager` 关联弹窗引导，无需 Root 即可读写系统蓝牙编码配置。

### 3. 多音源采样率探测与自适应（可选 `DUMP` 权限）
- 通过 ADB 授予 `android.permission.DUMP` 后，解析 `media.audio_flinger` 蓝牙 A2DP 活跃输出线程：
  - 保留并去重列出所有活跃音轨的应用名称、采样率及播放/暂停/静音状态（`S=A` 有声音轨优先），对比蓝牙输出采样率并给出 **源码匹配（无 SRC）/ 存在 SRC 升频或降频** 提示。
  - 开启**自适应音源采样率**后，后台每 1.5 秒自动以有声活跃音轨中的最高采样率为准对齐蓝牙输出采样率（会优先覆盖手动或连接自动规则设置的 192 kHz；若需固定 192 kHz 输出请在设置中关闭此开关）。

### 4. Foobar 风格音频可视化工作台与全套桌面小组件
- **多端自适应工作台（20–240 FPS 可调 + 2D Bento 多行拼装 + 单效全屏独奏）**：
  - 大屏（`>= 720dp`）平铺完整工具栏与 12 列天际线 Bento 网格（高组件自然纵向跨行，支持长按拖拽重排）；手机竖屏（`< 720dp`）默认将控制栏折叠为单行（`FPS + 加号 + 预设▾ + 布局 + 全屏`），点击「预设」平滑展开工具抽屉，支持「简洁模式」、**单个特效直接全屏独奏**（HUD 内直接切上下特效/配色/实时调参）与「全屏」沉浸欣赏模式（屏幕常亮）。
  - 内置 **33 款** 可自由拼装与精细调校的可视化模块：
    - 经典对数频谱仪、音阶和声频谱、镜像律动声波柱、迟滞锁相示波器、李萨如相位声场仪、像素级精细频谱瀑布热力图（横/纵双模式）、模拟指针 / LED VU 表、环形雷达频谱、滚动时间波形包络、编码与多音源看板、圆环声波轨道（Orbit Wave）、三频能量与动态余量仪（Low/Mid/High + Crest）、流光粒子星尘频谱、3D 山脊地形频谱、**彩虹桥频谱穹顶**、**流光抛洒彩虹桥**、**霓虹极光流彩丝带**、**赛博矩阵瀑布雨**、**星环万花筒脉冲**、**双螺旋光子脉冲**、**星云旋涡吸积盘**、**极光垂幕波动流**、**星海极光倒影**、**赛博霓虹穿梭隧道**、**霓虹音乐喷泉（物理抛物线流体+涟漪）**、**声浪花火礼花**、**声波共振水漪**、**等离子音频电弧**、Android 13+ GPU 着色器特效 **AGSL 流体星云光场** / **AGSL 液态金属极光**，以及物理艺术新效 **克拉尼声学驻波阵**、**3D 球面经纬音场** 与 **东方水墨晕染声景**。
  - 支持 **10 套配色主题**（含 **专辑封面动态取色**、「幻彩极光彩虹」、霓虹紫晶、翡翠矩阵、落日鎏金、极光冰蓝）、**4 种画布底色**（含纯黑 OLED 与星夜幽青玻璃底）、**17 套非破坏性内置工作台预置 + 最多 32 套个人收藏组合**、**16–128 连续可调柱数**、**20–20000 Hz 自定义频段上下限滑块**、**实时主峰频率 + 十二平均律音名识别（如 `A#5` / `E5`）**、**柱体圆角 / 柱距 / 辉光强度调节**、最高 `4096pt` 硬件采样点数与时间步长自适应平滑，并支持全屏 OLED 防烧屏时钟、全屏幻灯轮播、切歌换效、无弹窗 MP4 导出、系统动态壁纸及 MediaSession 封面/LRC 歌词叠显。
- **5 个全尺寸自适应桌面小组件入口（按实例独立配置 + 可自由组合）**：
  - **1. 全能频谱（单入口自适应 + 多实例独立参数）**：保留唯一频谱入口并通过 `WidgetSizeResolver` 自动适配 `2×1` / `4×1` / `4×2` / `4×3+`；支持向桌面添加多个全能频谱，每个 `appWidgetId` 可通过专属配置页（`WidgetConfigureActivity`）或桌面 `⚙` 分别设置不同的 **33 款样式**、**10 套配色**、**自定义频段**、**增益**、**柱数**、**圆角/柱距/辉光**、**2–120 Hz 刷新率**、**简洁全画布模式（支持右下角点击热区秒切下一样式）**、**歌名进度叠显** 与 **0%–100% 背景不透明度**。
  - **2. 耳机状态（单入口全尺寸自适应）**：自动在迷你（`2×1`）、横条（`4×1`）、标准（`4×2`）与控制台（`4×3+` 6 格详参 + 双排快切）之间切换布局。
  - **3. 音频链路与音源看板** / **4. 快捷开关控制台** / **5. 信息与快切组合台**：由 `CompositeHubWidgetProvider` 统一驱动并配备专属高清预览图，支持针对每个实例自由勾选组合 **4 类信息展示块**（编码码率、多音源 & SRC、AudioFX & 空间音频、链路与电量）与 **14 项快捷设置切换**（Hi-Res、低延迟、安全 48k、应用规则、EQ 开关/预设轮换、A/B 盲听、重低音、自适应采样、防炸耳保护、音量 `+/-`、声路重置、刷新），支持浅/深色卡片主题与透明度调节。

### 5. AudioFX 10 段专业调音与空间音频自测实验室
- **10 段单行垂直推子台与专业链路**：基于 `DynamicsProcessing`（单行横排 10 路垂直推子 `31Hz–16kHz`、`0.5 dB` 步进与双击归零 + 前级增益 Pre-Amp + 左右声道平衡 + 3 段多段动态压缩 MBC + `-0.8 dBFS` 防削波硬限幅器 Limiter）与对数插值 `Equalizer` 回退，内置 **12 套调音风格预设**、自定义个人方案保存/删除、`BassBoost` 重低音增强、`LoudnessEnhancer`、**A/B 原声直通盲听对比** 以及 **连接防炸耳安全音量保护**。
- **高解析音源与空间音频 / 头部追踪自测（`AudioTrack`）**：支持 `44.1 / 48 / 96 / 192 kHz`（16/24-bit）正弦波、对数扫频、粉红噪声、左右声道/反相测试音，新增 Android 13+ `Spatializer`（5.1/7.1 通道掩码与头部追踪能力探测）及 **360° 空间环绕旋转、5.1 多声道逐点位（FL/C/FR/RR/RL）、头部追踪锚点音** 实测工具与视听同步延迟校准仪。

### 6. 后台守护、规则管理与系统级联动
- **自动化规则**：按耳机 MAC 持久化 `DeviceAutoRule`（编码参数、执行延迟、目标音量、两步切换 `twoStepSwitch`、独立绑定 EQ/响度）；支持按前台应用自动切编码（`AppCodecProfile`）以及规则 JSON 导入导出。
- **系统入口**：支持 `connectedDevice` 前台服务与开机自启（`BootCompletedReceiver`）、状态栏快捷磁贴（`CodecQuickTileService`）、桌面长按图标快捷方式（`shortcuts.xml`：直达 Hi-Res、低延迟、频谱工作台）及受全局开关保护的外部自动化广播（`ExternalCommandReceiver`，供 Tasker / MacroDroid / 小米自动连招调用）。

---

## 权限说明与使用提示

| 权限 / 能力 | 用途 | 备注 |
| :--- | :--- | :--- |
| 蓝牙连接（`BLUETOOTH_CONNECT`） | 读取已连接耳机、电量、HFP / LE Audio 及切换编码 | 必需 |
| 伴侣设备关联（CDM） | Android 13/14+ 免 Root 读写蓝牙编码参数 | 建议在应用引导弹窗完成关联 |
| `DUMP` 权限（通过 ADB 授予） | 探测 `media.audio_flinger` 多音源采样率与开启自适应采样率 | 可选；不授予仍可正常手动/规则切编码 |
| 录音权限（`RECORD_AUDIO`） | 使用系统 `Visualizer` 采集播放频谱（或工作台开「演示信号」预览） | 仅工作台/频谱小组件需要 |
| 使用情况访问（`PACKAGE_USAGE_STATS`） | 「按前台应用切换编码」识别当前音乐/游戏 App | 仅启用应用规则时需要 |
| 通知权限（`POST_NOTIFICATIONS`） | 前台守护服务常驻通知显示与快速状态感知 | Android 13+ 建议开启 |

> **提示**：开启「自适应音源采样率」后，系统会每隔 1.5 秒依据当前有声音轨（`S=A`）最高采样率动态覆盖输出采样率；如果您希望将某副耳机长期固定在 `192 kHz`，请在「设置与诊断」关闭该开关。

---

## 版本记录

- **`v1.5.0`（当前）**：系统动态壁纸、MP4 无弹窗导出、声学 THD/串扰实验室、85dB 听力档案、全局显示缩放（`55%–135%`）、3 款物理新特效及全仓深度稳定性加固（`versionCode = 20`）——
  - **桌面与全屏沉浸再进化**：
    - 新增 **Android 系统动态壁纸引擎 (`VisualizerWallpaperService`)**：支持自选壁纸特效、配色（含封面取色）与护眼压暗亮度，播放时高刷律动、息屏自动省电停帧；
    - 新增 **无弹窗纯特效 MP4 短视频导出 (`VisualizerVideoExporter`)**：通过 `MediaCodec` + `MediaMuxer` 恒定帧率离屏编码为 `1280×720 H.264` 片段，自动叠显歌名与同步 LRC 歌词并存入系统相册 `Movies/BluetoothHeadsetAssistant`；
    - 新增全屏 **幻灯片定时轮播（15/30/60/120s）与切歌自动换效**、桌面纯享模式 **右下角切效隐形热区**，以及物理艺术新效 **「克拉尼声学驻波阵」「3D 球面经纬音场」「东方水墨晕染声景」**（合计 **33 款特效 / 17 套内置预置**）。
  - **小屏平板信息密度优化（同款 FramePad 引擎）**：
    - 在 `GlobalSettings`、顶栏快捷弹窗与设置页接入 **全局界面缩放 (`uiScale` 55%–135%)**（`58% 超密 / 68% 高密 / 78% 紧凑 / 100% 标准 / 115% / 128%` + 无极滑块），小屏平板调小缩放即可提前触发宽屏双栏/多列 Bento 布局；已在 `SM-T510` 真机 `68% 高密` 下验证。
  - **发烧声学实验室、蓝牙协议与听力防护**：
    - 新增 **`Headphone Crossfeed` 耳机声场交叉馈送**（缓解头中效应）与 **闭环 `1kHz` 谐波失真 (THD/SINAD) & 双声道串扰 (`Crosstalk`) 麦克风实测仪 (`AcousticLoopbackAnalyzer`)**；
    - 新增 **每日 85dB NIOSH 听力健康累计剂量** & **分耳机 30 天连接质量档案 (`HearingDoseAndProfileTracker`)**；
    - 新增 **BLE 厂商广播三电量回退识别**（Apple Proximity `0x004C` / Google Fast Pair `0xFE2C` + `BLUETOOTH_SCAN` 声明）与 **Android 13+ Auracast 硬件广播支持探测**。
  - **全端联动与多控制入口**：
    - 局域网/Web 遥控新增 **播放器上/下一首、播停切换、全屏轮播、预置直切** 与 **组合二维码/局域网短链 (`GET /api/preset/share/latest`) 秒传**；
    - `DeviceAutoRule` 扩展联动 **PEQ、Crossfeed、悬浮歌词胶囊开关与工作台预置**；下拉控制中心扩充至 **3 枚独立磁贴**（蓝牙编码 / 悬浮歌词频谱 / A-B 原声盲听）。
  - **20 项全仓深度逻辑审查修复**：修复 `QrCodeGenerator` 格式位越位与防静默截断、`VisualizerVideoExporter` 恒定 PTS 与句柄释放、`PlaybackCaptureService` 停录原生竞态、`FloatingOverlayService` `specialUse` 前台服务与 `appScope` 落盘、`LanAudioStreamEngine` 单线程序列化与乱序过滤、`LanSyncAndRemoteManager` `errorStream`/NSD 串行队列/Origin 校验、`WebDavSyncClient` 原生 Socket `MKCOL`、`CodecViewModel` 规则全联动统一、`SettingsRepository` 新列表逐元素容错、UI 滑块本地防抖及 3 款新特效阻尼/网格/辉光打通；全部 **81 项单元测试**、`lintDebug` 与统一正式签名 `assembleRelease` 验证通过。
- **`v1.4.1`**：频谱工作台无损预置保护、16 套精选与场景化预置扩展、我的组合自定义收藏与可视化预置中心（`versionCode = 19`）——
  - **非破坏性预置切换与双重保护**：
    - 只要对工作台做过任何手调（改模块/调宽高/换配色/改段数），系统会自动沉淀进「最近一次自定义手调草稿 (`autoSavedCustomModules`)」；之后连续点击浏览切换任意内置预置都不会覆盖那份手调草稿，可随时一键「恢复最近手调」；
    - 每次切换预置会在工具条下方弹出即时「撤回恢复」提示条（全屏 HUD 同步提供「撤回切换」快捷按钮），可一键退回切换前的原始方案。
  - **我的自定义组合库与跨端同步**：
    - 新增「存为我的组合 / 另存组合」弹窗，支持新建或覆盖保存最多 32 套个人收藏方案，独立存放并支持通过局域网 / WebDAV 全量同步；空画布界面同步提供直达预置中心与草稿恢复入口。
  - **16 套优化与新增预置方案 + 全新「预置中心」抽屉**：
    - **原 9 套参数全面精调**：扩容 FFT 柱数（48~128 段）、下探底频至 20–25Hz、统一 OLED 纯黑对比画布与辉光/增益曲线，补全「赛博 3D 山脊」(4 组件) 与「母带全析台」(满 6 组件)；
    - **新增 7 套场景预置**：「AGSL 液态全息剧场」「专辑封面动感取色」「极光夜听台历」「电音重低音节奏」「人声黑胶胆机」「平板 7 模块 Bento 墙」「极简单屏大喷泉」；
    - **交互与展示升级**：顶部工具栏改用单行横向滑动 `QuickPresetStrip` 高亮当前选中项与 `*` 微调标记，点开独立「预置中心」支持按「全部 / 我的组合 / 专业监听 / 光影舞台 / 桌面摆台」分类与关键词搜索，并用结构跨度与色卡预览条展示每套组合构成。
  - 全部 **77 项单元测试**、`lintDebug` 与统一正式签名 `assembleRelease`（含三星 `SM-T510` 实机安装启动）验证通过。
- **`v1.4.0`**：全端沉浸摆台、专业调音实验室（PEQ / AutoEQ / Bode / ABX / 测延迟）、深度无损链路诊断与局域网无线协同大版本（`versionCode = 18`）——
  - **平板 / 电视摆台全能沉浸化**：
    - 新增可选「通知使用权」媒体监听 `MediaSessionMonitorService`，提取正在播放歌名/歌手/封面并量化出 **第 10 套「专辑封面动态取色 (`ALBUM_DYNAMIC`)」**，全屏与桌面小组件可叠显极简歌名进度；
    - 新增 `LyricsEngine` LRC 动态滚动歌词、`VisualizerDreamService` 系统级充电屏保与 `FloatingOverlayService` 全局可拖动悬浮迷你歌词频谱胶囊；
    - 全屏舞台新增 **OLED 防烧屏像素微移时钟屏保**、**`BeatOnsetDetector` 低频瞬态鼓点检测器**，以及 **小米盒子 TV 遥控器 D-Pad 快捷键适配**（左右切特效 / 上换配色 / 下开时钟 / 确认显隐 HUD）；
    - 新增 Android 13+ GPU `RuntimeShader` 原生像素着色器特效：**AGSL 流体星云光场** 与 **AGSL 液态金属极光**（共 30 款特效，Android 10–12 自动平滑降级）。
  - **音质与发烧调音进阶（AudioLab）**：
    - `DynamicsProcessing` 升级为 `PreEq`(10 段图形) + `Mbc` + **`PostEq`(24 段左右独立)** + `Limiter`，内置 RBJ 参数化均衡器 `PeqEngine`、**AutoEQ / Squiglink / Wavelet `.txt` 导入**、**GitHub AutoEQ 型号在线直搜 (`AutoEqDirectoryClient`)**、**ISO 226 动态等响度补偿**、**8 频点左右耳偏音独立补偿** 与 **20Hz–20kHz 实时合成 Bode 频响曲线图**；
    - 新增 **蓝牙端到端脉冲麦克风实测延迟仪 (`LatencyProbeEngine`)** 与多编码延迟对比表，以及 **ABX 双盲听测实验室 (`AbxStatsHelper` 二项式 $p$ 值检验)**。
  - **蓝牙链路深度诊断与场景联动**：
    - 扩展 **TWS 三电量（左/右/仓）**、`LE Audio / LC3` 帧长/码率细节、**USB Type-C 小尾巴 DAC 识别**、**BLE GATT 实时信号 RSSI (`BleRssiMonitor`)**、**LDAC/LHDC 降档稳定性统计与稳连回退**、**断连记忆 + 高穿透找耳机提示音** 与 **全链路无损/SRC 一键体检报告 (`LosslessAuditEngine`)**；
    - 新增 **Wi-Fi Hi-Res / 户外稳连** 与 **深夜柔听保护 (23:00–07:00)** 场景联动。
  - **多设备无线协同与 OTA 强校验**：
    - 新增 **局域网零配置同步 (`NsdManager`) + WebDAV 云同步 + 手机远程遥控平板/盒子 + UDP 49189 局域网实时频谱无线镜像**，并在端口 `49188` 内置 **HTML5 网页遥控控制台 + 纯 Kotlin 二维码扫码即控 (`QrCodeGenerator`)**；
    - 应用内更新 `AppUpdateHelper` 增加 `SHA256SUMS.txt` 摘要强校验，桌面组合台新增 **PEQ 开关 / 时钟屏保 / 遥控器** 快捷动作。
  - 全部 **76 项单元测试**、`lintDebug` 与统一正式签名 `assembleRelease`（及三星 `SM-T510` 真机）验证通过。
- **`v1.3.9`**：应用内 OTA 更新加入 HTTP Range 断点续传与智能自动重试（`versionCode = 17`）——
  - **断点续传与防串包校验（`AppUpdateHelper`）**：针对 GitHub Release CDN 下载中断问题，未完成切片 `bha-update.apk.tmp` 自动通过 `Range: bytes=<offset>-` + `206 Partial Content` 断点续传，配合 `.meta` 元数据校验防止跨版本拼包；若服务端忽略 `Range` 返回 `200 OK` 自动覆盖防重复拼接，并适配 `HTTP 416`、截断流检测与 `PK` ZIP 魔数校验。
  - **有进展快速续传 + 退避自动重试**：单段只要有新增字节即重置零进展计数并短暂间隔后自动续传（最多 10 段），遇瞬时 `IOException` / `408` / `429` / `5xx` 按 `0.8s → 1.6s → 3.0s → 5.0s` 自动退避重试；耗尽重试仍失败时保留 `.tmp` 断点缓存，再次点击下载可无缝接着下。`checkLatestRelease` 元数据检查同步增加自动重试。
  - **设置页与弹窗实时状态提示**：设置页更新卡片与启动弹窗实时展示续传与重试进度及已缓存断点大小；新增本地 `ServerSocket` 单测覆盖（`AppUpdateHelperTest` 6 项全通），`testDebugUnitTest`、`lintDebug` 与 `assembleRelease` 验证通过。
- **`v1.3.8`**：重构「霓虹音乐喷泉」全粒子物理水景（`versionCode = 16`）——
  - **去实心光柱，纯水丝与飘散微雾**：移除原本生硬的实体多边形水柱与硬边光锥，改用受真实重力/空气阻力驱动的多股细水丝喷射与水面贴水柔光/碎波倒影（App 工作台 `MusicFountainCanvas` 与桌面小组件 `drawMusicFountain` 同步升级）。
  - **顶部凝聚晶莹大水珠 + 自由落体不半路消失**：扩大粒子槽位至 `6400` 且禁止覆盖空中活跃水滴，喷顶失速区凝聚出带偏心高光的晶莹大水珠并顺速度拉长下坠，完整落回水面激起水花弹跳与双环涟漪。
  - **动态风场左右摆动 + 收束水束**：引入缓慢左右摆动的阵风场 `windBias`，呈现「往一侧歪、一边水多一边水少、忽左忽右」的自然风吹效果，同时收窄散射角使每股喷泉股股分明。
  - 已在三星平板 `SM-T510` 实机部署验收，全部单元测试、`lintDebug` 与正式签名 `assembleRelease` 验证通过。
- **`v1.3.7`**：三模音频采集引擎彻底攻克外放空间音效无频谱问题（`versionCode = 15`）——
  - **无弹窗音轨直连 `Visualizer(activeSessionId)`（推荐主力）**：新增 `AudioFlingerProbe.queryActiveAudibleSessions()` 扫描全部活跃输出线程（优先 `SPATIALIZER` / `OFFLOAD` / `DEEP_BUFFER`），当全局 `Visualizer(0)` 持续静音时自动直连正在发声的音轨 `sessionId`（零授权弹窗、零「屏幕共享中」胶囊，工作台与桌面小组件同步支持，切歌/停播自动重探与回退）。已在小米 15（HyperOS `OS4.0` / Android 17）实测挂载 `SPATIALIZER` 线程 `miSpatializer` 前置效果链并满血跳动。
  - **内录真立体声采集 `AudioPlaybackCapture`（高画质 / 兜底）**：新增独立 `PlaybackCaptureService`（`mediaProjection` 前台服务）与纯 Kotlin Hann 窗 FFT 立体声引擎；Android 14+ 默认选择整个屏幕（`MediaProjectionConfig.createConfigForDefaultDisplay()`），开启时李萨如相位图升级为真实 `TRUE L/R` 立体声 XY。
  - **空间音效 / Offload 异常诊断横幅**：结合 `Spatializer` 状态与 `AudioFlinger` 输出线程诊断，播放持续无信号时自动提示原因并提供一键切换内录、直达声音设置或开启演示信号。
  - 全部 **53 项单元测试**、`lintDebug` 与正式签名 `assembleRelease` 验证通过。
- **`v1.3.5`**：全特效深度美化、音乐喷泉抛落到地物理重构、全参数受控打通与全代码审查逻辑修复（`versionCode = 13`）——
  - **喷泉落地物理与特效质感升级**：重构「霓虹音乐喷泉」，改用连续高压水柱、顶部泡沫水冠、按真实时间步长节流的 1800 槽无提前消失双侧对称水帘与池面回弹水花涟漪（彻底消除高刷截断与烟花散射感）；同步升级「声浪花火礼花」（多弹壳升空尾迹、三花型与流行尾迹）、「声波共振水漪」（多频段共振中心与谐波内环）、「等离子音频电弧」（双电极电晕尖刺与二次分叉）及彩虹桥/极光/旋涡/双螺旋等共 28 款特效细节，并全面打通工作台与桌面小组件全部自定义参数（包括采样段位 `barCount`、`showGrid`、`showPeakHold`、`glowIntensity`、`lineWidthDp`、`cornerRadiusDp` 及 96k/192kHz 高采样率频率边界切片映射）。
  - **全仓深度审计与稳定性加固**：修复 `AppUpdateHelper` Debug 更新包选择与 SemVer 解析、逐项 JSON 容错防止单条不兼容枚举清零工作台/调音配置、蓝牙活跃 A2DP 设备同步与空活跃设备处理、Android 14+ 连入瞬时防炸耳保护与 CDM 授权后自动续跑规则、HFP 非活跃设备过滤与多段通话恢复、AudioFlinger `0x` 列容错及 BLE Audio 识别、`CodecViewModel` 对账死锁与「同步到桌面」多实例覆盖、`CodecAutoSwitchService` / 小组件冷启动持久化异步重刷及 `ARGB_8888` 高刷 IPC 尺寸限幅；增补多项回归单测（48 项单测全绿）。
- **`v1.3.4`**：首个由 GitHub Actions CI + 仓库 Secrets 自动化签名校验并发布的正式版本（`versionCode = 12`）——云端自动校验 45 项单测与 Lint、使用统一 `bha-release.jks` 正式证书签名校验并仅分发唯一正式版 APK + `SHA256SUMS.txt` 校验文件，彻底杜绝 Debug/Release 多证书混淆。
- **`v1.3.3`**：特效宇宙大扩展（14 → **28 款**）、单独特效直接全屏展示与 GitHub 应用内自动更新统一正式签名升级——
  - **新增 14 款细腻物理/几何音频特效与「幻彩极光彩虹」配色（全工作台 + 桌面小组件全同步）**：新增**彩虹桥频谱穹顶**、**流光抛洒彩虹桥**（从左下角斜抛至右上角的连续贝塞尔霓虹丝带 + 高密度微米级星尘）、**霓虹极光流彩丝带**、**赛博矩阵瀑布雨**、**星环万花筒脉冲**、**双螺旋光子脉冲**、**星云旋涡吸积盘**、**极光垂幕波动流**（无缝渐变幕布）、**星海极光倒影**、**赛博霓虹穿梭隧道**、**霓虹音乐喷泉**（真实重力抛物线上升拉丝水柱、顶点白沫水花、落水涟漪与水下射灯锥形光束）、**声浪花火礼花**、**声波共振水漪** 与 **等离子音频电弧**，配合顶栏 3 套新一键预设（**彩虹幻彩特效 / 梦幻星空剧场 / 喷泉花火水景**）。
  - **单独特效直接全屏展示（Solo 全屏模式）**：每张卡片右上角、简洁模式单击、参数调校弹层及网格全屏悬浮栏均支持一键让单个特效 100% 铺满屏幕并保持常亮，支持悬浮 HUD 上一键切换上下特效、换配色、直接调参及切回多模块网格。
  - **应用内 GitHub 自动更新与专用正式签名体系**：接入 `AppUpdateHelper`、`FileProvider` 与设置页/启动自动更新检测卡片（支持「安装未知应用」权限闭环与安装前 12 位 SHA-256 证书指纹比对防误装）；统一对标 FramePad 签名规范（`ANDROID_KEYSTORE_*` 环境变量 / 本地 `.gitignore` 隔离 `signing.properties` 签名专用正式 `.jks` 证书库，产约 `3.9 MB` 已签名 R8 `app-release.apk`），已在三星 `SM-T510`、小米平板与小米盒子实机验收通过。
- **`v1.3.2`**：修复 Android 10–12（实测三星 `SM-T510` / Android 11）蓝牙编解码器读写误报受限的问题——因 `compileSdk = 36` 在 Android 13+ 将 `BluetoothCodecStatus.getCodecsSelectableCapabilities()` / `getCodecsLocalCapabilities()` 返回值由数组 `BluetoothCodecConfig[]` 升级为 `List`，直接属性访问在 Android 10–12 会触发 `NoSuchMethodError` 并被误判为「ROM 屏蔽了 `getCodecStatus` 反射入口」。本次通过 `BluetoothReflection` 反射兼容层按系统版本统一转换数组与列表，实测三星 Android 11 已正常识别并支持切换 `LDAC 96kHz / 32-bit / 990 kbps`；同时补充 `NoSuchMethodError/Exception` 具体提示，并在 Android 13 以下系统隐藏冗余的红色伴侣授权警示卡与角标（显示「免伴侣授权」）。
- **`v1.3.1`**：全项目代码逻辑深度审查与 17 项缺陷修复——系统性梳理并修复蓝牙全链路感知、AudioFX、音频捕获与测试音源、桌面小组件、Compose 状态对账及持久化容错问题：
  - **蓝牙、后台服务与广播联动**：为 `BluetoothCodecRepository` 增补协程异常兜底与断开/关闭清理、`getProfileProxy` 失败状态重置、HFP 无关设备与重复断连过滤、`scheduleAutoSwitchForDevice` 延迟后重读最新规则（并与设备音量规则协同跳过防炸耳覆盖）、`AudioFlingerProbe` 主线程即时校验与读写退避；修复 `CodecAutoSwitchService` 空帧高占用自旋及刷新率配置字段同步、`ExternalCommandReceiver` 未匹配指定设备时中止规则与 EQ 预设联动。
  - **音频采集、音效与自测音源**：修复 `AudioSpectrumMonitor.computeWaveformSamples` 触发偏移导致波形截断、`AudioFxManager` 在关闭 EQ 状态下漏记受限状态、`TestToneGenerator` 回退释放与阻塞解除。
  - **桌面小组件与频谱渲染**：修复 `AudioVisualizerWidgetProvider` / `CompositeHubWidgetProvider` 多实例 `PendingIntent` 冲突与刷新并发锁（UI 刷新不重跑 IIR 平滑）、高刷粒子与 3D 山脊地形透明模式对齐、`SpectrogramCanvas` 位图生命周期释放、`WidgetConfigureActivity` 冷启动异步配置竞态与 `maxFreq` 下限一致性。
  - **ViewModel、持久化与界面状态**：为 `CodecViewModel` 增加切码对账保护与完整规则下发（音量/EQ/响度）；`SettingsRepository` 改用逐条容错解码防止单条 JSON 异常清空整份规则；`MainActivity` 持久化快捷方式/权限回调待办动作并异步查询 CDM 设备；全面修复工作台拖拽 `key`/手势消费、10 段 EQ 推子双击防冲突与滑块防回跳，并新增 2 项回归单测（43/43 通过）。
- **`v1.3.0`**：精简重组桌面小组件与完善 `DUMP` 权限引导——将 18 个桌面入口整合为 **5 个全尺寸自适应入口**（「全能频谱」「耳机状态」「音频链路与音源看板」「快捷开关控制台」「信息与快切组合台」）；为「全能频谱」接入 `WidgetConfigureActivity` 实现多实例按 `appWidgetId` 独立持久化样式/配色/频段/增益/圆角/柱距/辉光/透明度/简洁模式；实现信息块与 14 项快捷控制按钮自由组合、配备专属预览图；修复「耳机状态」大尺寸布局加载异常、链路卡片文字防截断与 `AUDIO_TELEMETRY` 无 `DUMP` 误报，并新增开启「自适应音源采样率」时的 `DUMP` 权限拦截指引弹窗与首页检测入口（已在小米 15 真机完整验证）。
- **`v1.2.2`**：全面优化桌面频谱小组件画质与高刷推进手感——为瀑布热力图、3D 山脊地形与时间波包引入按真实物理时间（`24ms`/列、180 列覆盖 ~4.3 秒时间窗）的节流推进，解决 60/120Hz 高刷下瀑布图过快与重复复制同帧形成横向色块的问题；升级热力图为 **`160×72`** 纹理 + 48 段平滑频谱 + 256 级 5 段平滑渐变 LUT；放宽 >30Hz 高刷画布像素上限（`380×212`），补齐波形时域平滑与重力峰值帽下落，并加密柱状/雷达/粒子/3D 山脊渲染细节，已在小米 15 真机验证通过。
- **`v1.2.1`**：将十段图形均衡器升级为**单行横排 10 路垂直推子控制台**（支持上下拖动、`±12 dB` `0.5 dB` 步进、点击落位、双击单段归零 `0 dB` 与双向能量高亮填充，大幅减少纵向占屏与操作杂乱感，已在小米 15 真机实测验证）。
- **`v1.2.0`**：全面升级调音、空间音频自测与频谱引擎——调音扩展为 **10 段 Pre-EQ + 12 套预设 + Pre-Amp / Limiter / L-R 平衡 / 3 段 MBC / BassBoost / 自定义方案 + A/B 盲听对比**；新增 Android 13+ `Spatializer` 能力诊断及 **360° 空间环绕 / 5.1 逐点位 / 头部追踪锚点** 自测音源；频谱工作台扩充至 **14 款视觉模块 / 8 套配色 / 4 套底色 / 6 套预设 / 20–20000Hz 全频映射**、支持 **16–128 连续柱数、自定义频段上下限、圆角/柱距/辉光细调、实时主峰频率+音名识别、2D Bento 多行跨度拖拽与像素级瀑布热力图**；开放 **20–240 FPS** 工作台帧率与 **2–120 Hz** 桌面小组件刷新率，并优化 `2×1`–`4×3+` 多尺寸桌面小组件自适应布局。
- **`v1.1.2`**：修复未完成 CDM 伴侣授权的新耳机接入时偶发误显「当前没有已连接的蓝牙耳机」的问题（增补 `AudioDeviceInfo` 与 `isConnected()` 代理兜底同步，并支持先展示已连设备再引导授权）；桌面频谱小组件新增**简洁模式**（全画布纯净频谱，支持单击浮层展开 HUD 表头/按钮及 10 秒自动收起）与全部 18 款小组件 **0%–100% 背景透明度调节**。
- **`v1.1.1`**：全面适配窄屏手机（小米 15 `369dp` 实测），新增 `< 600dp` 紧凑短标签底栏、频谱工作台默认单行折叠顶栏与全屏悬浮 HUD `FlowRow` 重排、全页面按钮/卡片换行防挤压优化、状态页场景预设动态高亮匹配修复，并补充手机端实机截图。
- **`v1.1.0`**：新增 `targetSdk = 36` 适配、自适应采样率优先提醒、`CodecViewModel` 切换对账与 `CODEC_CONFIG_CHANGED` 实时同步、`SharedVisualizerHub` 高刷零分配平滑、`AudioFxManager` 对数插值、`WidgetSizeResolver` / `WidgetActionReceiver` 及 R8 Release 构建与 CI 归档。
- **`v1.0.0`**：首个完整版，包含蓝牙编码控制、Foobar 频谱工作台、AudioFX 调音与自测、自动化规则及 18 款桌面小组件。

---

## 技术栈与项目结构

- **语言与 UI**：Kotlin `2.3.20` + Jetpack Compose（Material 3，Compose BOM `2026.03.01`）
- **异步与持久化**：Kotlin Coroutines / `StateFlow` + Jetpack DataStore + `kotlinx.serialization`
- **构建与 CI**：Gradle `9.1.0` Wrapper + AGP `9.0.1` + Release R8 混淆压缩 + GitHub Actions CI（[android-ci.yml](./.github/workflows/android-ci.yml)）

```text
app/src/main/kotlin/com/bha/assistant/
├── BluetoothHeadsetAssistantApp.kt     # Application 单例仓库与 AudioFX/TestTone 入口
├── MainActivity.kt                     # 响应式 5 栏导航主界面、快捷方式与权限/CDM 回调
├── audio/                              # AudioSpectrumMonitor、AudioFxManager、TestToneGenerator
├── bluetooth/                          # BluetoothCodecRepository、BluetoothReflection、CodecConstants、CodecTranslator、AudioFlingerProbe、CompanionAuthHelper
├── data/                               # model/(AutoSwitchModels, CodecModels, VisualizerModels) & store/SettingsRepository
├── receiver/                           # BootCompletedReceiver、ExternalCommandReceiver
├── service/                            # CodecAutoSwitchService 前台守护 & CodecQuickTileService 快捷磁贴
├── ui/                                 # CodecViewModel、DashboardScreen、VisualizerStudioScreen、VisualizerRenderers、AudioLabScreen、RulesScreen、SettingsScreen、HelpInfoComponents & theme/
├── util/                               # PermissionHelper、AppUsageMonitor、AppUpdateHelper
└── widget/                             # HeadsetStatusWidgetProvider、AudioVisualizerWidgetProvider、VisualizerWidgetProviders、WidgetVisualizerRenderer、WidgetActionReceiver、WidgetSizeResolver
```

---

## 构建与测试

### 环境要求
- **JDK 19**（构建需指定 `JAVA_HOME` 为 JDK 19）
- **Android SDK**（包含 `platforms/android-36` 与 `build-tools/36.0.0`）

### 全量校验与打包（Windows PowerShell）

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-19.0.1"
$env:ANDROID_HOME = "D:\soft\AndroidSdk"
.\gradlew.bat testDebugUnitTest lintDebug assembleDebug assembleRelease --no-daemon --console=plain
```

构建产物位置：
- Debug APK（已使用调试密钥签名，可直接安装）：`app/build/outputs/apk/debug/app-debug.apk`
- Release R8 APK（已开启 `isMinifyEnabled` 与 `isShrinkResources`；配置 `ANDROID_KEYSTORE_*` 或本地 `signing.properties` 后产出已签名安装包）：`app/build/outputs/apk/release/app-release.apk`（未配置签名时输出 `app-release-unsigned.apk`）

---

## 真机安装、ADB 授权与外部广播

1. 安装 Debug 安装包：

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

2. （可选）授予 `DUMP` 权限以开启 `media.audio_flinger` 多音源采样率探测与自适应采样率：

```powershell
adb shell pm grant com.bha.assistant android.permission.DUMP
```

3. （可选）外部自动化广播示例（需先在应用「设置与诊断」中开启外部广播控制开关）：

```powershell
# 应用预设：HI_RES / STABLE_COMMUTE / LOW_LATENCY / SAFE_FALLBACK
adb shell am broadcast -a com.bha.assistant.action.APPLY_PRESET -n com.bha.assistant/.receiver.ExternalCommandReceiver --es preset HI_RES

# 应用指定设备自动规则或 EQ 预设
adb shell am broadcast -a com.bha.assistant.action.APPLY_DEVICE_RULE -n com.bha.assistant/.receiver.ExternalCommandReceiver
adb shell am broadcast -a com.bha.assistant.action.SET_EQ_PRESET -n com.bha.assistant/.receiver.ExternalCommandReceiver --es eq_preset HARMAN
```
