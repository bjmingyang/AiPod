package moe.chenxy.fiilpods.ui.fiilplus

import android.widget.Toast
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import moe.chenxy.fiilpods.f048.SherpaAsrModel
import moe.chenxy.fiilpods.f048.SherpaModelManager
import moe.chenxy.fiilpods.f048.SimultaneousInterpreter
import top.yukonga.miuix.kmp.basic.Text
import java.util.Locale

/**
 * 独立黑金全屏「离线模型中心（Model Hub）」：
 * - 板块一：4 套离线语音识别引擎统一管理与单选激活
 *   1. Google 官方离线语音（com.google.android.tts，与 Google 翻译同款）
 *   2. SenseVoice-Small 离线高精度（230MB + Silero VAD，免 Google 最强）
 *   3. Sherpa 流式旗舰 fp32（557MB，零延迟流式出字）
 *   4. Sherpa 流式轻量 int8（128MB，省内存）
 * - 板块二：Google ML Kit 离线翻译语言包表格（中/英/日/韩，支持单语种下载与删除）
 */
@Composable
fun FiilPlusModelHubScreen(
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val interpState by SimultaneousInterpreter.state.collectAsState()
    val dlState by SherpaModelManager.downloadState.collectAsState()
    val googleState by SherpaModelManager.googleState.collectAsState()
    val mlKitBusyLang by SherpaModelManager.mlKitBusyLang.collectAsState()
    val totalMb by SherpaModelManager.totalStorageMb.collectAsState()
    val scroll = rememberScrollState()

    LaunchedEffect(Unit) {
        SimultaneousInterpreter.refreshDownloadedModels()
        SimultaneousInterpreter.refreshLocalAsrModels(context)
        SherpaModelManager.checkGoogleOfflineSpeech(context)
        SherpaModelManager.refreshStorageUsage(context)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FiilColors.Bg),
    ) {
        // ── 顶部黑金栏 ──────────────────────────────────────────────────────────
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(FiilColors.Card)
                .statusBarsPadding()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(14.dp))
                        .background(FiilColors.SurfaceDark)
                        .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(14.dp))
                        .clickable { onBack() }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(text = "‹ 返回", fontSize = 12.sp, color = FiilColors.Gold)
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "离线模型中心",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = FiilColors.Gold,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(14.dp))
                    .background(FiilColors.SurfaceDark)
                    .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(14.dp))
                    .clickable {
                        SimultaneousInterpreter.refreshDownloadedModels()
                        SimultaneousInterpreter.refreshLocalAsrModels(context)
                        SherpaModelManager.checkGoogleOfflineSpeech(context)
                        SherpaModelManager.refreshStorageUsage(context)
                        Toast.makeText(context, "已刷新全部离线模型状态", Toast.LENGTH_SHORT).show()
                    }
                    .padding(horizontal = 10.dp, vertical = 5.dp),
            ) {
                Text(text = "刷新状态", fontSize = 11.sp, color = FiilColors.Gold)
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(scroll)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // ── 顶部总览卡片 ────────────────────────────────────────────────────
            FiilCard(contentPadding = 14.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(text = "当前已选离线识别引擎", fontSize = 11.sp, color = FiilColors.TextMuted)
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = interpState.selectedAsrModel.label,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = FiilColors.Gold,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(text = "本地模型总占用", fontSize = 11.sp, color = FiilColors.TextMuted)
                        Spacer(Modifier.height(3.dp))
                        val mlKitMb = interpState.downloadedLangs.size * 30f
                        Text(
                            text = String.format(Locale.US, "%.0f MB", totalMb + mlKitMb),
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                            color = FiilColors.TextWhite,
                        )
                    }
                }
            }

            // ── 下载进度全局提示条 ───────────────────────────────────────────────
            if (dlState.activeModel != null || dlState.error.isNotBlank() || dlState.phase.startsWith("✓")) {
                FiilCard(contentPadding = 12.dp) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val txt = if (dlState.error.isNotBlank()) {
                                "下载失败：${dlState.error}"
                            } else {
                                val mbStr = if (dlState.totalMb > 0f && dlState.activeModel != null) {
                                    " (${String.format(Locale.US, "%.1f/%.0f MB", dlState.downloadedMb, dlState.totalMb)})"
                                } else ""
                                "${dlState.phase}$mbStr"
                            }
                            Text(
                                text = txt,
                                fontSize = 12.sp,
                                color = when {
                                    dlState.error.isNotBlank() -> FiilColors.Red
                                    dlState.phase.startsWith("✓") -> FiilColors.Green
                                    else -> FiilColors.Gold
                                },
                            )
                            if (dlState.activeModel != null) {
                                Spacer(Modifier.height(6.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(6.dp)
                                        .clip(RoundedCornerShape(3.dp))
                                        .background(FiilColors.SurfaceDeep),
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(dlState.progress.coerceIn(0.03f, 1f))
                                            .height(6.dp)
                                            .clip(RoundedCornerShape(3.dp))
                                            .background(FiilColors.Gold),
                                    )
                                }
                            }
                        }
                        if (dlState.activeModel != null) {
                            Spacer(Modifier.width(10.dp))
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(FiilColors.SurfaceDark)
                                    .border(0.5.dp, FiilColors.Red, RoundedCornerShape(10.dp))
                                    .clickable { SherpaModelManager.cancelDownload() }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                            ) {
                                Text(text = "取消", fontSize = 11.sp, color = FiilColors.Red)
                            }
                        }
                    }
                }
            }

            // ── 板块一：离线语音识别引擎表（4 选 1）─────────────────────────────────
            FiilCard(contentPadding = 14.dp) {
                Text(
                    text = "一、离线语音识别引擎（单选切换）",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = FiilColors.Gold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "有 Google 服务优先推荐「Google 官方离线」；国内无 Google 推荐「SenseVoice-Small」高精度整句识别。",
                    fontSize = 11.sp,
                    color = FiilColors.TextMuted,
                )
                Spacer(Modifier.height(10.dp))
                FiilGoldDivider()
                Spacer(Modifier.height(10.dp))

                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SherpaAsrModel.entries.forEach { model ->
                        val isSelected = interpState.selectedAsrModel == model
                        val isGoogle = model == SherpaAsrModel.GOOGLE_OFFLINE
                        val installed = if (isGoogle) {
                            googleState.packageInstalled
                        } else {
                            model in interpState.availableAsrModels
                        }
                        val isDownloadingThis = dlState.activeModel == model

                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(if (isSelected) FiilColors.Gold.copy(alpha = 0.14f) else FiilColors.SurfaceDark)
                                .border(
                                    if (isSelected) 1.dp else 0.5.dp,
                                    if (isSelected) FiilColors.Gold else FiilColors.GoldTrack,
                                    RoundedCornerShape(10.dp),
                                )
                                .padding(12.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            text = model.label,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) FiilColors.Gold else FiilColors.TextWhite,
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(4.dp))
                                                .background(
                                                    if (installed) FiilColors.Green.copy(alpha = 0.2f) else FiilColors.Card,
                                                )
                                                .padding(horizontal = 5.dp, vertical = 1.dp),
                                        ) {
                                            Text(
                                                text = when {
                                                    isSelected -> "使用中"
                                                    installed -> "已就绪"
                                                    else -> "未安装"
                                                },
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = when {
                                                    isSelected -> FiilColors.Gold
                                                    installed -> FiilColors.Green
                                                    else -> FiilColors.TextMuted
                                                },
                                            )
                                        }
                                    }
                                    Spacer(Modifier.height(3.dp))
                                    Text(
                                        text = "${model.sizeDesc} · ${model.desc}",
                                        fontSize = 11.sp,
                                        color = FiilColors.GoldDim,
                                    )
                                }

                                Spacer(Modifier.width(8.dp))

                                // 主动作按钮：启用 / 使用中 / 下载
                                if (installed) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (isSelected) FiilColors.Gold else FiilColors.Card)
                                            .border(0.6.dp, FiilColors.Gold, RoundedCornerShape(14.dp))
                                            .clickable(enabled = !isSelected) {
                                                SimultaneousInterpreter.selectAsrModel(model, context)
                                                Toast.makeText(context, "已切换为：${model.label}", Toast.LENGTH_SHORT).show()
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = if (isSelected) "✓ 当前" else "启用",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (isSelected) FiilColors.DarkOnGold else FiilColors.Gold,
                                        )
                                    }
                                } else if (!isGoogle) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .background(if (isDownloadingThis) FiilColors.GoldTrack else FiilColors.Gold)
                                            .clickable(enabled = dlState.activeModel == null) {
                                                SherpaModelManager.startDownload(context, model)
                                            }
                                            .padding(horizontal = 12.dp, vertical = 6.dp),
                                    ) {
                                        Text(
                                            text = if (isDownloadingThis) "${(dlState.progress * 100).toInt()}%" else "一键下载",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = FiilColors.DarkOnGold,
                                        )
                                    }
                                }
                            }

                            // ── Google 官方离线语音专属操作栏与明确指引 ──────────────
                            if (isGoogle) {
                                Spacer(Modifier.height(8.dp))
                                Text(
                                    text = googleState.statusNote,
                                    fontSize = 11.sp,
                                    color = if (googleState.packageInstalled) FiilColors.Green else FiilColors.Gold,
                                    lineHeight = 16.sp,
                                )
                                Spacer(Modifier.height(6.dp))
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(FiilColors.Card)
                                        .border(0.5.dp, FiilColors.CardBorder, RoundedCornerShape(8.dp))
                                        .padding(horizontal = 10.dp, vertical = 8.dp),
                                ) {
                                    Text(
                                        text = buildString {
                                            append("Google Play 商店安装指引：\n")
                                            append("• 中文搜：「Google 语音识别与合成」\n")
                                            append("• 英文搜：「Speech Recognition & Synthesis」\n")
                                            append("• 认准开发者：Google LLC（包名 com.google.android.tts）\n")
                                            if (!googleState.packageInstalled) {
                                                append("• 安装完成后回到本页点右上角「刷新」，再点「管理离线语音包」下载中/英文包即可。")
                                            } else {
                                                append("• 装好后可在「系统语音引擎设置」将首选引擎切为 Google 语音识别与合成，并点「离线语音语言包」下载中文/英文；如国产系统限制 Google 离线识别，推荐直接使用下方 SenseVoice-Small。")
                                            }
                                        },
                                        fontSize = 10.sp,
                                        color = FiilColors.TextMuted,
                                        lineHeight = 15.sp,
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                if (!googleState.packageInstalled) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1.4f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(FiilColors.Gold)
                                                .clickable {
                                                    if (!SherpaModelManager.openPlayStoreForGoogleSpeech(context)) {
                                                        Toast.makeText(context, "未找到 Play 商店，请手动搜索「Google 语音识别与合成」", Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "去 Play 商店安装",
                                                fontSize = 11.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = FiilColors.DarkOnGold,
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(FiilColors.Card)
                                                .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(8.dp))
                                                .clickable { SherpaModelManager.openVoiceInputSettings(context) }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(text = "系统语音设置", fontSize = 10.sp, color = FiilColors.GoldDim)
                                        }
                                    }
                                } else {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    ) {
                                        Box(
                                            modifier = Modifier
                                                .weight(1.2f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(FiilColors.Gold.copy(alpha = 0.18f))
                                                .border(0.6.dp, FiilColors.Gold, RoundedCornerShape(8.dp))
                                                .clickable {
                                                    if (!SherpaModelManager.openGoogleOfflineLanguageManager(context)) {
                                                        Toast.makeText(context, "未找到离线语言页，请点右侧「系统语音设置」", Toast.LENGTH_SHORT).show()
                                                    }
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "离线语音语言包",
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                                color = FiilColors.Gold,
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(1.1f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(FiilColors.Card)
                                                .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(8.dp))
                                                .clickable {
                                                    SherpaModelManager.openVoiceInputSettings(context)
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "系统语音引擎设置",
                                                fontSize = 10.sp,
                                                color = FiilColors.Gold,
                                            )
                                        }
                                        Box(
                                            modifier = Modifier
                                                .weight(0.9f)
                                                .clip(RoundedCornerShape(8.dp))
                                                .background(FiilColors.Card)
                                                .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(8.dp))
                                                .clickable {
                                                    if (!SherpaModelManager.openPlayStoreForGoogleSpeech(context)) {
                                                        Toast.makeText(context, "请在 Play 商店搜索「Google 语音识别与合成」", Toast.LENGTH_LONG).show()
                                                    }
                                                }
                                                .padding(vertical = 7.dp),
                                            contentAlignment = Alignment.Center,
                                        ) {
                                            Text(
                                                text = "Play 商店",
                                                fontSize = 10.sp,
                                                color = FiilColors.GoldDim,
                                            )
                                        }
                                    }
                                }
                            } else if (installed && !interpState.running) {
                                Spacer(Modifier.height(6.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    Text(
                                        text = "✕ 删除本地文件释放空间",
                                        fontSize = 10.sp,
                                        color = FiilColors.Red.copy(alpha = 0.85f),
                                        modifier = Modifier
                                            .clickable {
                                                SherpaModelManager.deleteModel(context, model)
                                                Toast.makeText(context, "已删除 ${model.label}", Toast.LENGTH_SHORT).show()
                                            }
                                            .padding(horizontal = 4.dp, vertical = 2.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // ── 板块二：ML Kit 离线翻译语言包管理表 ──────────────────────────────
            FiilCard(contentPadding = 14.dp) {
                Text(
                    text = "二、离线翻译语言包（Google ML Kit）",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = FiilColors.Gold,
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "与 Google 翻译离线包同源（约 30 MB/语种），首次下载后永久断网可用。",
                    fontSize = 11.sp,
                    color = FiilColors.TextMuted,
                )
                Spacer(Modifier.height(10.dp))
                FiilGoldDivider()
                Spacer(Modifier.height(8.dp))

                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    SherpaModelManager.MLKIT_LANGS.forEach { item ->
                        val ready = item.code in interpState.downloadedLangs
                        val busy = mlKitBusyLang == item.code
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(FiilColors.SurfaceDark)
                                .border(0.5.dp, FiilColors.CardBorder, RoundedCornerShape(8.dp))
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column {
                                Text(
                                    text = item.label,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = FiilColors.TextWhite,
                                )
                                Text(
                                    text = if (ready) "✓ 已就绪 · ${item.sizeDesc}" else "未下载 · ${item.sizeDesc}",
                                    fontSize = 10.sp,
                                    color = if (ready) FiilColors.Green else FiilColors.TextMuted,
                                )
                            }
                            if (ready) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(FiilColors.Card)
                                        .border(0.5.dp, FiilColors.Red.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                                        .clickable(enabled = mlKitBusyLang == null) {
                                            SherpaModelManager.deleteMlKitLang(item.code) { ok ->
                                                Toast.makeText(
                                                    context,
                                                    if (ok) "已删除 ${item.label} 离线翻译包" else "删除失败",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                        .padding(horizontal = 10.dp, vertical = 5.dp),
                                ) {
                                    Text(text = if (busy) "处理中…" else "删除", fontSize = 11.sp, color = FiilColors.Red)
                                }
                            } else {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (busy) FiilColors.GoldTrack else FiilColors.Gold)
                                        .clickable(enabled = mlKitBusyLang == null) {
                                            SherpaModelManager.downloadMlKitLang(item.code) { ok, msg ->
                                                Toast.makeText(
                                                    context,
                                                    if (ok) "✓ ${item.label} 下载完成" else "${item.label} $msg",
                                                    Toast.LENGTH_SHORT,
                                                ).show()
                                            }
                                        }
                                        .padding(horizontal = 12.dp, vertical = 5.dp),
                                ) {
                                    Text(
                                        text = if (busy) "下载中…" else "下载",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        color = FiilColors.DarkOnGold,
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
