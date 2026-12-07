# 蓝牙耳机助手（BluetoothHeadsetAssistant）

一款纯 Kotlin 编写的 Android 蓝牙 A2DP 编解码器监控、切换与自动化管理助手（包名：`com.bha.assistant`）。支持 Android 10–16+（`minSdk = 29`，`targetSdk = 35`，`compileSdk = 36`），在 Android 13/14+ 上通过 `CompanionDeviceManager` **免 Root** 获取蓝牙编码控制授权。

> 技术实现与协议细节可参阅：[蓝牙编解码器实现原理与开发方案.md](./蓝牙编解码器实现原理与开发方案.md)

---

## 核心功能

### 1. 蓝牙音频状态与编码能力读取
- **设备与链路信息**：实时展示已连接蓝牙耳机名称、MAC 地址、伴侣设备关联状态、耳机电量、媒体音量（支持滑块调节）。
- **生效编解码器详情**：解析当前 A2DP 链路生效的编码格式（兼容标准与 OEM 扩展编码，如 `SBC`、`AAC`、`aptX`、`aptX HD`、`aptX Adaptive`、`LDAC`、`LHDC V2/V3/V5`、`LC3`）、采样率、位深、声道模式，以及 `LDAC` 比特率档位 / `LHDC` 音质与延迟档位。
- **支持能力清单**：分别列出当前耳机与本机支持的编解码器及各编码可选参数。

### 2. 编解码器与参数切换控制
- **单点即切 / 组合编辑**：支持点击单参数立即生效，或先编辑编码、采样率、位深、声道与 LDAC/LHDC 扩展档位后一次性合并下发（减少部分耳机固件单独改动时重置其他参数的问题）。
- **兼容性策略**：
  - **Alternative Method（非零参数回填）**：仅调整单一参数时自动保留同编码下的其余现行配置，避免部分 ROM 忽略 `0` 默认值。
  - **防重复下发**：比对目标配置与当前生效配置，一致时跳过下发避免音频断流。
  - **200ms 延迟回读校验**：下发后异步回读协议栈最终协商结果，以实际生效状态更新界面。
  - **一键预设与安全回退**：支持快捷切换预设及安全档位回退。
- **免 Root 伴侣设备授权（Android 13/14+）**：内置 `CompanionDeviceManager` 关联引导流程，完成伴侣设备关联即可突破系统对普通应用的 `BLUETOOTH_PRIVILEGED` 限制。

### 3. 音源采样率探测与自适应（可选 `DUMP` 权限）
- 通过 ADB 授予 `android.permission.DUMP` 后，应用可转储 `media.audio_flinger` 定位蓝牙 A2DP 输出线程：
  - 提取活跃音轨采样率（区分正在播放的有声音轨与暂停/静音音轨），提示当前是否存在 SRC 重采样。
  - 开启**自适应音源采样率**后，当耳机与当前编码支持音源采样率时自动对齐输出采样率。

### 4. 后台守护、自动规则与系统扩展入口
- **按设备连接自动切换**：基于 DataStore 按耳机 MAC 持久化 `DeviceAutoRule`（编码参数、执行延迟、目标音量、两步切换 `twoStepSwitch`），配合 `connectedDevice` 类型前台服务（`CodecAutoSwitchService`）与开机/更新恢复（`BootCompletedReceiver`）在耳机连接后自动应用。
- **按前台应用切换（可选）**：授予使用情况访问权限后，支持为不同 App（如音乐/游戏/会议）配置独立的 `AppCodecProfile`。
- **规则备份与恢复**：支持规则列表 JSON 导入与导出（`RulesBackupPayload`）。
- **快捷设置磁贴与桌面小组件**：
  - **Quick Settings 快捷磁贴**（`CodecQuickTileService`）：在系统下拉控制中心查看当前编码并一键应用规则或切换预设。
  - **耳机状态小组件**（`HeadsetStatusWidgetProvider`）：桌面直接查看耳机电量与当前编码参数，提供快捷切换按钮。
  - **音频频谱小组件**（`AudioVisualizerWidgetProvider`）：授予 `RECORD_AUDIO` 权限后支持桌面频谱可视化，未授权或无播放时自动降级展示静态音频状态卡片。

---

## 技术栈与项目结构

- **语言与 UI**：Kotlin `2.3.20` + Jetpack Compose（Material 3，Compose BOM `2026.03.01`）
- **异步与持久化**：Kotlin Coroutines / `StateFlow` + Jetpack DataStore + `kotlinx.serialization`
- **构建工具**：Gradle `9.1.0` Wrapper + Android Gradle Plugin `9.0.1`

```text
app/src/main/kotlin/com/bha/assistant/
├── BluetoothHeadsetAssistantApp.kt     # Application 单例仓库入口
├── MainActivity.kt                     # 主界面三栏导航与权限 / CDM 回调
├── audio/                              # AudioSpectrumMonitor 音频频谱采集
├── bluetooth/                          # BluetoothCodecRepository、BluetoothReflection、CodecTranslator、AudioFlingerProbe、CompanionAuthHelper
├── data/                               # 数据模型与 SettingsRepository (DataStore)
├── receiver/                           # BootCompletedReceiver 开机/更新服务恢复
├── service/                            # CodecAutoSwitchService 前台服务 & CodecQuickTileService 快捷磁贴
├── ui/                                 # CodecViewModel、DashboardScreen、RulesScreen、SettingsScreen、HelpInfoComponents、theme
├── util/                               # PermissionHelper、AppUsageMonitor
└── widget/                             # HeadsetStatusWidgetProvider & AudioVisualizerWidgetProvider 桌面小组件
```

---

## 构建与测试

### 环境要求
- **JDK 19**（推荐用于 Gradle 9.1.0 构建，如系统默认 JDK 版本更高需显式指定 `JAVA_HOME`）
- **Android SDK**（包含 `platforms/android-36` 与 `build-tools/36.0.0`）

### 编译、单元测试与打包

在 Windows PowerShell 中执行：

```powershell
$env:JAVA_HOME = "C:\Program Files\Java\jdk-19.0.1"
$env:ANDROID_HOME = "D:\soft\AndroidSdk"
.\gradlew.bat clean testDebugUnitTest assembleDebug --no-daemon
```

构建成功后，Debug 安装包输出至：

```text
app/build/outputs/apk/debug/app-debug.apk
```

---

## 真机安装与可选 ADB 授权

1. 连接开启 USB 调试的 Android 设备并安装 APK：

```powershell
adb install -r app/build/outputs/apk/debug/app-debug.apk
```

2. （可选）授予 `DUMP` 权限以启用 `media.audio_flinger` 音源采样率探测与自适应功能：

```powershell
adb shell pm grant com.bha.assistant android.permission.DUMP
```

3. 打开「蓝牙耳机助手」，授予蓝牙连接与通知权限；在 Android 14+ 设备上按提示完成一次伴侣设备关联弹窗授权，即可切换编码或配置连接自动切换规则。
