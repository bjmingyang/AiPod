package moe.chenxy.fiilpods.ui.fiilplus

import android.view.KeyEvent
import android.widget.Toast
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import moe.chenxy.fiilpods.f048.DirectBleF048Manager
import moe.chenxy.fiilpods.f048.F048DirectState
import moe.chenxy.fiilpods.f048.HeadsetProfileConfig
import top.yukonga.miuix.kmp.basic.Text

/**
 * 通用蓝牙耳机（山水 Sansui / Sony / AirPods / 小米 / 漫步者等所有非 FIIL 品牌）专属主页：
 * - 不显示任何 FIIL 品牌图、L/R/盒假三环电量或无效的 FIIL 私有硬件开关；
 * - 展示真实系统蓝牙电量（系统 HFP/BLE 实时广播 + 延迟复读 + 标准 BAS 0x180F 兜底）；
 * - 展示实时 A2DP/HFP 连接通道、真正生效的系统媒体音量条与播控键；
 * - 一键直达同声传译、三大场景录音、离线模型中心、系统蓝牙设置与系统音效均衡器。
 */
@Composable
internal fun GenericBluetoothHomeTab(
    state: F048DirectState,
    profile: HeadsetProfileConfig,
    onConnectClick: () -> Unit,
    onOpenInterpret: () -> Unit,
    onOpenScene: (RecordingScene) -> Unit,
    onOpenModelHub: () -> Unit,
) {
    val context = LocalContext.current
    val scroll = rememberScrollState()
    var volumePct by remember { mutableIntStateOf(DirectBleF048Manager.getMediaVolumePercent(context)) }

    LaunchedEffect(state.address, state.connected) {
        volumePct = DirectBleF048Manager.getMediaVolumePercent(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // ── Hero 卡片：通用蓝牙耳机矢量徽章 + 设备名 + 协议状态 ────────────────
        FiilCard(contentPadding = 16.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(FiilColors.Gold.copy(alpha = 0.16f))
                            .border(0.5.dp, FiilColors.Gold, RoundedCornerShape(8.dp))
                            .padding(horizontal = 8.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = profile.profileBadge,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            color = FiilColors.Gold,
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = profile.brandTitle,
                        fontSize = 22.sp,
                        fontWeight = FontWeight.Bold,
                        color = FiilColors.Gold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = state.address.ifBlank { "蓝牙音频设备" },
                        fontSize = 11.sp,
                        color = FiilColors.GoldDim,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ProtocolChip(label = "媒体音频 A2DP", active = state.a2dpConnected)
                        ProtocolChip(label = "通话音频 HFP", active = state.hfpConnected)
                    }
                }
                Spacer(Modifier.width(12.dp))
                GenericHeadsetEmblem(
                    connected = true,
                    onClick = onConnectClick,
                )
            }
        }

        // ── 真实系统蓝牙电量单环卡片（不伪造 L/R/盒三环）────────────────────────
        FiilCard(contentPadding = 16.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "蓝牙实时电量",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = FiilColors.Gold,
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(FiilColors.SurfaceDark)
                        .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(12.dp))
                        .clickable {
                            DirectBleF048Manager.refreshGenericStatus(context, probeBasFallback = true)
                            Toast.makeText(context, "正在从系统与标准 BLE 读取电量…", Toast.LENGTH_SHORT).show()
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(text = "重新读取", fontSize = 11.sp, color = FiilColors.Gold)
                }
            }
            Spacer(Modifier.height(8.dp))
            FiilGoldDivider()
            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SuperCircleBatteryRing(
                    percent = state.genericBattery,
                    symbol = "BT",
                    title = if (state.genericBattery != null) "整机电量" else "未上报",
                    subtitle1 = if (state.genericBattery != null) {
                        state.genericBatterySource.ifBlank { "系统蓝牙上报" }
                    } else {
                        "标准协议未返回"
                    },
                    subtitle2 = null,
                    modifier = Modifier.width(116.dp),
                )
                Spacer(Modifier.width(12.dp))
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = if (state.genericBattery != null) {
                            "已同步系统蓝牙真实电量：${state.genericBattery}%"
                        } else {
                            "该耳机未向系统上报标准电量"
                        },
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = FiilColors.TextWhite,
                    )
                    Text(
                        text = if (state.genericBattery != null) {
                            "当前通过 Android 标准蓝牙协议实时同步整机电量；已自动隐藏不兼容的 FIIL 分体电量与硬件设置。"
                        } else {
                            "部分第三方蓝牙耳机仅通过厂商私有协议上报左右耳/充电盒电量，系统标准接口返回空值。可在手机状态栏或耳机原厂 App 查看。"
                        },
                        fontSize = 11.sp,
                        color = FiilColors.TextMuted,
                        lineHeight = 16.sp,
                    )
                }
            }
        }

        // ── 系统媒体播控与音量条（对所有蓝牙耳机 100% 真实生效）──────────────────
        FiilCard(contentPadding = 16.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "媒体播放与音量控制",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = FiilColors.Gold,
                )
                Text(
                    text = "媒体音量 $volumePct%",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = FiilColors.TextWhite,
                )
            }
            Spacer(Modifier.height(8.dp))
            FiilGoldDivider()
            Spacer(Modifier.height(12.dp))

            // 媒体音量进度条
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(RoundedCornerShape(3.dp))
                    .background(FiilColors.GoldTrack),
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth((volumePct / 100f).coerceIn(0f, 1f))
                        .height(6.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(FiilColors.Gold),
                )
            }
            Spacer(Modifier.height(14.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceAround,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                GenericMediaBtn("−", "音量−") {
                    volumePct = DirectBleF048Manager.adjustMediaVolume(context, raise = false)
                }
                GenericMediaBtn("⏮", "上一曲") {
                    DirectBleF048Manager.dispatchSystemMediaKey(context, KeyEvent.KEYCODE_MEDIA_PREVIOUS)
                }
                GenericMediaBtn("⏯", "播放/暂停", primary = true) {
                    DirectBleF048Manager.dispatchSystemMediaKey(context, KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                }
                GenericMediaBtn("⏭", "下一曲") {
                    DirectBleF048Manager.dispatchSystemMediaKey(context, KeyEvent.KEYCODE_MEDIA_NEXT)
                }
                GenericMediaBtn("+", "音量+") {
                    volumePct = DirectBleF048Manager.adjustMediaVolume(context, raise = true)
                }
            }
        }

        // ── AI 核心能力快捷入口（通用蓝牙全功能支持）────────────────────────────
        FiilCard(contentPadding = 16.dp) {
            Text(
                text = "AI 语音助手（当前耳机全功能可用）",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = FiilColors.Gold,
            )
            Spacer(Modifier.height(8.dp))
            FiilGoldDivider()
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickFeatureTile(
                    glyph = "⇄",
                    title = "同声传译",
                    subtitle = "离线/双向互译",
                    highlighted = true,
                    onClick = onOpenInterpret,
                    modifier = Modifier.weight(1f),
                )
                QuickFeatureTile(
                    glyph = RecordingScene.MEETING.glyph,
                    title = "会议录音",
                    subtitle = "实时转写+纪要",
                    onClick = { onOpenScene(RecordingScene.MEETING) },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickFeatureTile(
                    glyph = RecordingScene.CALL.glyph,
                    title = "通话录音",
                    subtitle = "通话采集转写",
                    onClick = { onOpenScene(RecordingScene.CALL) },
                    modifier = Modifier.weight(1f),
                )
                QuickFeatureTile(
                    glyph = RecordingScene.LIVE.glyph,
                    title = "现场录音",
                    subtitle = "面对面拾音",
                    onClick = { onOpenScene(RecordingScene.LIVE) },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(FiilColors.SurfaceDark)
                    .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(8.dp))
                    .clickable { onOpenModelHub() }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "离线模型中心（Google 离线 / SenseVoice / Sherpa）",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = FiilColors.Gold,
                    )
                    Text(
                        text = "切换高精度离线识别引擎与翻译语言包",
                        fontSize = 10.sp,
                        color = FiilColors.TextMuted,
                    )
                }
                Text(text = "管理 ›", fontSize = 12.sp, color = FiilColors.Gold)
            }
        }

        // ── 系统级音频与蓝牙设置入口（真正生效的编码器/音效入口）─────────────────
        FiilCard(contentPadding = 16.dp) {
            Text(
                text = "系统蓝牙与音效入口",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = FiilColors.Gold,
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = "通用耳机的编码格式（AAC/SBC/LDAC）、通话音频与杜比/米音均衡器由系统接管，点此直达真正生效的系统设置。",
                fontSize = 11.sp,
                color = FiilColors.TextMuted,
                lineHeight = 16.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(FiilColors.SurfaceDark)
                        .border(0.6.dp, FiilColors.Gold, RoundedCornerShape(8.dp))
                        .clickable { DirectBleF048Manager.openSystemBluetoothSettings(context) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "系统蓝牙设置", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = FiilColors.Gold)
                }
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(38.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(FiilColors.SurfaceDark)
                        .border(0.6.dp, FiilColors.GoldTrack, RoundedCornerShape(8.dp))
                        .clickable {
                            if (!DirectBleF048Manager.openSystemAudioEffects(context)) {
                                Toast.makeText(context, "未找到系统音效面板", Toast.LENGTH_SHORT).show()
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(text = "系统音效 / 均衡器", fontSize = 12.sp, color = FiilColors.TextWhite)
                }
            }
        }
    }
}

/**
 * 未连接任何耳机时的首页引导页：不假装连着 FIIL 耳机，直接提供一键连接与离线 AI 工具入口。
 */
@Composable
internal fun DisconnectedHomeTab(
    onConnectClick: () -> Unit,
    onOpenInterpret: () -> Unit,
    onOpenScene: (RecordingScene) -> Unit,
    onOpenModelHub: () -> Unit,
) {
    val scroll = rememberScrollState()
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(scroll)
            .padding(horizontal = 12.dp, vertical = 14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        FiilCard(contentPadding = 18.dp) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "AiPod",
                        fontSize = 32.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 2.sp,
                        color = FiilColors.Gold,
                    )
                    Text(
                        text = "全品牌蓝牙耳机 AI 助手",
                        fontSize = 14.sp,
                        color = FiilColors.GoldDim,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "连上不同耳机将自动匹配专属配置页：FIIL 耳机开启原厂完整控制与内录，其他品牌自动切换通用蓝牙配置页。",
                        fontSize = 11.sp,
                        color = FiilColors.TextMuted,
                        lineHeight = 16.sp,
                    )
                }
                Spacer(Modifier.width(12.dp))
                GenericHeadsetEmblem(connected = false, onClick = onConnectClick)
            }
            Spacer(Modifier.height(14.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(42.dp)
                    .clip(RoundedCornerShape(21.dp))
                    .background(FiilColors.Gold)
                    .clickable { onConnectClick() },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "选择并连接蓝牙耳机",
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold,
                    color = FiilColors.DarkOnGold,
                )
            }
        }

        FiilCard(contentPadding = 16.dp) {
            Text(
                text = "免耳机本机即用功能",
                fontSize = 15.sp,
                fontWeight = FontWeight.Medium,
                color = FiilColors.Gold,
            )
            Spacer(Modifier.height(8.dp))
            FiilGoldDivider()
            Spacer(Modifier.height(12.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                QuickFeatureTile(
                    glyph = "⇄",
                    title = "同声传译",
                    subtitle = "离线/YouTube 内录",
                    highlighted = true,
                    onClick = onOpenInterpret,
                    modifier = Modifier.weight(1f),
                )
                QuickFeatureTile(
                    glyph = RecordingScene.MEETING.glyph,
                    title = "会议录音",
                    subtitle = "实时转写+AI 纪要",
                    onClick = { onOpenScene(RecordingScene.MEETING) },
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(8.dp))
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(FiilColors.SurfaceDark)
                    .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(8.dp))
                    .clickable { onOpenModelHub() }
                    .padding(horizontal = 12.dp, vertical = 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(text = "离线模型中心（管理识别与翻译模型）", fontSize = 12.sp, color = FiilColors.Gold)
                    Text(text = "进入 ›", fontSize = 12.sp, color = FiilColors.Gold)
                }
            }
        }
    }
}

@Composable
private fun ProtocolChip(label: String, active: Boolean) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (active) FiilColors.Green.copy(alpha = 0.16f) else FiilColors.SurfaceDark)
            .border(
                0.5.dp,
                if (active) FiilColors.Green.copy(alpha = 0.7f) else FiilColors.CardBorder,
                RoundedCornerShape(10.dp),
            )
            .padding(horizontal = 8.dp, vertical = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(6.dp)
                .clip(CircleShape)
                .background(if (active) FiilColors.Green else FiilColors.TextMuted),
        )
        Spacer(Modifier.width(5.dp))
        Text(
            text = label,
            fontSize = 10.sp,
            color = if (active) FiilColors.TextWhite else FiilColors.TextMuted,
        )
    }
}

@Composable
private fun GenericHeadsetEmblem(
    connected: Boolean,
    onClick: () -> Unit,
) {
    val accent = if (connected) FiilColors.Gold else FiilColors.GoldDim
    Box(
        modifier = Modifier
            .size(96.dp)
            .clip(CircleShape)
            .background(FiilColors.SurfaceDark)
            .border(1.2.dp, accent.copy(alpha = if (connected) 0.85f else 0.45f), CircleShape)
            .clickable { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(56.dp)) {
            val w = size.width
            val h = size.height
            val stroke = Stroke(width = 3.6.dp.toPx(), cap = StrokeCap.Round)
            // 耳机头梁弧线
            drawArc(
                color = accent,
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = Offset(w * 0.14f, h * 0.14f),
                size = Size(w * 0.72f, h * 0.68f),
                style = stroke,
            )
            // 左耳罩
            drawRoundRect(
                color = accent,
                topLeft = Offset(w * 0.08f, h * 0.48f),
                size = Size(w * 0.22f, h * 0.36f),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )
            // 右耳罩
            drawRoundRect(
                color = accent,
                topLeft = Offset(w * 0.70f, h * 0.48f),
                size = Size(w * 0.22f, h * 0.36f),
                cornerRadius = CornerRadius(6.dp.toPx(), 6.dp.toPx()),
            )
            // 蓝牙信号小点
            if (connected) {
                drawCircle(
                    color = FiilColors.Green,
                    radius = 4.dp.toPx(),
                    center = Offset(w * 0.50f, h * 0.66f),
                )
            }
        }
    }
}

@Composable
private fun GenericMediaBtn(
    glyph: String,
    label: String,
    primary: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .clip(RoundedCornerShape(10.dp))
            .clickable { onClick() }
            .padding(4.dp),
    ) {
        Box(
            modifier = Modifier
                .size(if (primary) 46.dp else 38.dp)
                .clip(CircleShape)
                .background(if (primary) FiilColors.Gold else FiilColors.SurfaceDark)
                .border(0.6.dp, FiilColors.Gold, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = glyph,
                fontSize = if (primary) 19.sp else 15.sp,
                color = if (primary) FiilColors.DarkOnGold else FiilColors.Gold,
            )
        }
        Spacer(Modifier.height(4.dp))
        Text(text = label, fontSize = 10.sp, color = FiilColors.GoldDim, textAlign = TextAlign.Center)
    }
}

@Composable
private fun QuickFeatureTile(
    glyph: String,
    title: String,
    subtitle: String,
    highlighted: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(10.dp))
            .background(if (highlighted) FiilColors.Gold.copy(alpha = 0.16f) else FiilColors.SurfaceDark)
            .border(
                0.7.dp,
                if (highlighted) FiilColors.Gold else FiilColors.GoldTrack,
                RoundedCornerShape(10.dp),
            )
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 12.dp),
    ) {
        Text(
            text = "$glyph  $title",
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            color = FiilColors.Gold,
        )
        Spacer(Modifier.height(3.dp))
        Text(
            text = subtitle,
            fontSize = 10.sp,
            color = if (highlighted) FiilColors.TextWhite else FiilColors.TextMuted,
        )
    }
}
