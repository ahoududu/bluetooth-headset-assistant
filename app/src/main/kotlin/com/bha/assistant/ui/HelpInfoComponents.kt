package com.bha.assistant.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.HelpOutline
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.bha.assistant.ui.theme.StatusWarningAccent

data class HelpTopic(
    val title: String,
    val summary: String,
    val bullets: List<String> = emptyList()
)

@Composable
fun HelpInfoButton(
    topic: HelpTopic,
    modifier: Modifier = Modifier
) {
    var open by remember { mutableStateOf(false) }

    IconButton(
        onClick = { open = true },
        modifier = modifier.size(28.dp)
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.HelpOutline,
            contentDescription = "${topic.title}说明",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(18.dp)
        )
    }

    if (open) {
        AlertDialog(
            onDismissRequest = { open = false },
            title = { Text(topic.title) },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = topic.summary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                    if (topic.bullets.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(2.dp))
                        Surface(
                            color = MaterialTheme.colorScheme.surfaceContainerHigh,
                            shape = MaterialTheme.shapes.medium,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                topic.bullets.forEach { line ->
                                    Row(
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                        verticalAlignment = Alignment.Top
                                    ) {
                                        Text(
                                            text = "•",
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Bold,
                                            color = MaterialTheme.colorScheme.primary
                                        )
                                        Text(
                                            text = line,
                                            style = MaterialTheme.typography.bodyMedium
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { open = false }) {
                    Text("我知道了")
                }
            }
        )
    }
}

@Composable
fun AdaptiveSamplingPriorityHint(
    adaptiveSamplingEnabled: Boolean,
    modifier: Modifier = Modifier
) {
    if (!adaptiveSamplingEnabled) return
    Text(
        text = "提示：当前已开启「自适应音源采样率」，播放 96/48 kHz 等音轨时会在 1.5s 内按音源采样率覆盖此处的 192 kHz（可在「设置与诊断」关闭）",
        style = MaterialTheme.typography.labelMedium,
        color = StatusWarningAccent,
        modifier = modifier
    )
}

object CodecHelpTopics {
    val lhdcQuality = HelpTopic(
        title = "LHDC 播放质量档位说明",
        summary = "对应系统开发者选项中的 LHDC 码率策略（codecSpecific1: 0x8000~0x8009）。已在小米平板实测前 5 项的真实含义：",
        bullets = listOf(
            "Option 1 (32768 / 0x8000)：低延迟优先，约 256 kbps，适合游戏和视频防音画不同步。",
            "Option 2 (32769 / 0x8001)：连接优先，约 400 kbps，地铁/商场等强干扰环境更不易断音。",
            "Option 3 (32770 / 0x8002)：均衡模式，约 500/560 kbps，兼顾音质与连接稳定性。",
            "Option 4 (32771 / 0x8003)：音质优先，固定 900 kbps，适合室内近距离欣赏无损音乐。",
            "Option 5 (32772 / 0x8004)：最佳效果 / 自适应码率（Best effort），依据蓝牙信号强度自动升降码率，通常为系统默认档。",
            "Option 6~10：仅用于兼容少数其他厂商扩展 ROM，小米等仅定义 5 档的系统或耳机可能会忽略或自动回退。"
        )
    )

    val lhdcLatency = HelpTopic(
        title = "LHDC 延迟模式说明",
        summary = "对应系统配置 49152~49154（0xC000~0xC002），控制蓝牙音频端到端缓冲时间：",
        bullets = listOf(
            "低延迟 (50~100ms / 0xC000)：缩短音频缓冲区以降低音画延迟，但在信号较差时更容易卡顿。",
            "中延迟 (150~200ms / 0xC001)：日常观影和听歌的折中缓冲。",
            "高延迟 (300~500ms / 0xC002)：增大抗抖动缓冲，抗干扰更稳，但游戏/视频延迟更明显。",
            "注：部分机型 HAL（如开启硬件 offload 时）会忽略此项或由耳机固件自行接管，若切换后显示仍为默认则表示当前系统底层未启用独立延迟控制。"
        )
    )

    val ldacQuality = HelpTopic(
        title = "LDAC 比特率档位说明",
        summary = "LDAC 支持三档固定码率与一档自适应码率（不同采样率基准下实际 kbps 略有差异）：",
        bullets = listOf(
            "音质优先 (990/909 kbps)：96/48 kHz 下为 990 kbps，88.2/44.1 kHz 下为 909 kbps；需较好蓝牙信号。",
            "均衡质量 (660/606 kbps)：音质与稳定性平衡，日常推荐。",
            "连接优先 (330/303 kbps)：高干扰环境下抗断音最稳。",
            "自适应比特率 (Best Effort)：系统随信号质量在 303~990 kbps 间动态调节。"
        )
    )

    val sampleRate = HelpTopic(
        title = "蓝牙采样率 (Sample Rate)",
        summary = "决定每秒采集/传输的音频样本数，常见有 44.1 kHz、48 kHz、96 kHz 和 192 kHz。",
        bullets = listOf(
            "CD 与主流流媒体常为 44.1 kHz / 48 kHz；Hi-Res 母带常为 96 kHz / 192 kHz。",
            "若音源采样率与蓝牙输出一致（源码匹配），可避免 Android SRC 重采样带来的额外失真。",
            "注意：部分耳机切到 192 kHz 时若信号或固件握手异常可能出现无声，此时可点击“安全默认 48kHz”快速恢复。",
            "优先级冲突提示：若「设置与诊断 -> 自适应音源采样率 (需 DUMP 权限)」保持开启，后台每 1.5 秒会自动把蓝牙输出对齐为当前播放音轨的采样率——即使此处手动切换或「自动规则」锁定了 192 kHz，播放 96 kHz / 48 kHz 音乐时仍会被自动改回 96 kHz / 48 kHz。如需长期固定为 192 kHz，请关闭该自适应开关。"
        )
    )

    val bitsAndChannel = HelpTopic(
        title = "采样精度（位深）与声道模式",
        summary = "位深决定动态范围，声道模式控制左右声道传输方式：",
        bullets = listOf(
            "16 bit：CD 标准精度（约 96 dB 动态范围），功耗与带宽最低。",
            "24 bit / 32 bit：Hi-Res 高动态精度，配合 LDAC / LHDC 发挥更高解析力。",
            "立体声 (Stereo)：常规耳机默认；单声道/双声道一般仅在特定助听或测试场景使用。"
        )
    )

    val sourceTrackAndSrc = HelpTopic(
        title = "多音源探测与 SRC 重采样说明",
        summary = "通过 DUMP 权限读取系统 AudioFlinger 中蓝牙 A2DP 输出线程的所有活跃音轨：",
        bullets = listOf(
            "播放中有声 (S=A, 非 -inf)：当前正在真实发声的音频应用与采样率。",
            "暂停/静音 (S=P 或 G db=-inf)：播放器切歌/暂停后尚未释放的残留轨道，不代表当前实际听到的声音。",
            "SRC 重采样：当播放器音源（如 44.1kHz 或 96kHz）与蓝牙输出采样率不一致时，系统会进行采样率转换（SRC）。",
            "开启“自适应音源采样率”后，本应用仅采纳有声播放音轨中的最高采样率进行匹配，不会被残留静音 44.1kHz 轨道拉低。",
            "优先级与覆盖提醒：「连接自动规则」仅在耳机连上时执行一次，而开启「自适应音源采样率」后后台每 1.5 秒都会持续按当前有声音轨最高采样率对齐输出——会覆盖手动切换以及连接自动规则里锁定的 192 kHz（例如播放 96 kHz 歌曲时会把 192 kHz 拉回 96 kHz）。如需固定输出 192 kHz，请关闭此开关。"
        )
    )

    val alternativeMethod = HelpTopic(
        title = "Alternative Method（非零参数回填）",
        summary = "部分手机 ROM 在收到某个字段为 0（默认）的配置请求时，会忽略整次切换或把其他参数一起重置。",
        bullets = listOf(
            "开启后，当同一编码下仅修改单一选项（例如只改采样率），应用会自动把当前生效的位深、声道与质量参数一并回填下发。",
            "如果你发现单独改采样率会把原本选好的 24 bit 或 990 kbps 重置掉，建议开启此开关。"
        )
    )

    val preventDuplicate = HelpTopic(
        title = "防止重复下发相同配置",
        summary = "在下发前比对目标配置与系统当前生效配置（含 LHDC 高位兼容掩码），若完全一致则跳过下发，防止无意义的音频断流卡顿。"
    )

    val twoStepSwitch = HelpTopic(
        title = "两步切换 (2-Step)",
        summary = "部分蓝牙耳机刚连接并从 AAC 切换到 LDAC / LHDC 时，固件首次握手会把高码率重置为自适应；开启两步切换会在首次下发 2 秒后再补发一次目标配置以确保稳定生效。"
    )

    val cdmAuth = HelpTopic(
        title = "CDM 伴侣设备授权（免 Root 原理）",
        summary = "Android 13/14+ 限制普通 App 直接调用蓝牙编码切换接口（会报 Need BLUETOOTH PRIVILEGED）。通过系统 CompanionDeviceManager 将你的耳机与本应用绑定后，系统会豁免该限制，无需 Root 即可读写编码参数。"
    )

    val dumpPermission = HelpTopic(
        title = "ADB DUMP 权限说明",
        summary = "Android 不向普通 App 公开实时音源采样率，授权 DUMP 后应用才能读取系统 media.audio_flinger 服务中的活跃音轨信息。只需通过电脑执行一次 adb grant，重启手机后依然保留，卸载应用才会失效。"
    )

    val appAutoSwitch = HelpTopic(
        title = "按前台应用自动切换 (UsageStats)",
        summary = "需要授予“使用情况访问权限”后才可感知当前前台 App。适合“打开音乐 App 自动切 Hi-Res、打开游戏自动切低延迟”的场景；仅在屏幕点亮且已连接蓝牙耳机时按 1.5s 周期检测。"
    )

    val visualizerPermission = HelpTopic(
        title = "实时频谱可视化（录音权限说明）",
        summary = "Android 的 Visualizer 频谱接口要求声明 RECORD_AUDIO 权限才能读取系统全局混音（audio session 0）的 FFT 频谱数据。本应用不会录制、保存或上传任何麦克风/音频文件；若暂不授权，首页与桌面小组件仍会自动降级为音频采样率与码率静态卡片。"
    )

    val earProtection = HelpTopic(
        title = "连接防炸耳保护说明",
        summary = "开启后，每当蓝牙耳机连接瞬间检测到系统媒体音量高于设定的安全阈值，应用会在约 0.5 秒内分步平稳压低音量至安全上限，避免高音量突响伤害听力。"
    )

    val eqAndSpatializer = HelpTopic(
        title = "AudioFX 均衡器与空间音频",
        summary = "优先使用 Android 9+ 高精度 10 段 DynamicsProcessing（不可用时自动回退标准 5 段 Equalizer），搭配响度增强与 Android 13+ 空间音频（Spatializer）状态读取。",
        bullets = listOf(
            "不同手机 ROM 对全局混音 session 0 的音效开放程度不同，如提示受限可尝试在系统音效设置中关闭冲突音效后重试。",
            "Harman 风格微抬低频与高频并保持中频清澈；人声清晰适合播客与通话类内容。"
        )
    )

    val testToneAndAvSync = HelpTopic(
        title = "内置音源发生器与视听延迟校准",
        summary = "无需切换第三方音乐 App，直接在应用内生成高解析音频流与高精度节拍脉冲：",
        bullets = listOf(
            "测试音源：支持 44.1~192kHz / 16-24bit 输出，可立即验证 AudioFlinger 音源采样率探测与左右声道分离/反相。",
            "视听延迟校准：系统发出“滴”声脉冲后，延迟设定的毫秒数在屏幕中心高亮闪烁。拖动延迟补偿滑块直到耳朵听到的声音与眼睛看到的闪光完全重合，此时滑块读数即为真实蓝牙音频端到端延迟。"
        )
    )

    val externalAutomation = HelpTopic(
        title = "外部自动化联动广播 (Tasker / MacroDroid)",
        summary = "开启“允许外部控制广播”后，Tasker、MacroDroid 或小米自动连招可通过发送显式/隐式广播一键切换编码预设、触发设备规则或切换 EQ 曲线。",
        bullets = listOf(
            "切换编码预设：Action = com.bha.assistant.action.APPLY_PRESET，Extra: preset = HI_RES / STABLE_COMMUTE / LOW_LATENCY / SAFE_FALLBACK",
            "应用设备规则：Action = com.bha.assistant.action.APPLY_DEVICE_RULE，可选 Extra: mac",
            "切换 EQ 预设：Action = com.bha.assistant.action.SET_EQ_PRESET，Extra: eq_preset = FLAT / BASS_BOOST / VOCAL_CLEAR / HARMAN"
        )
    )
}
