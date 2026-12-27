package moe.chenxy.fiilpods.ui.fiilplus

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Process
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.chenxy.fiilpods.f048.DirectBleF048Manager
import moe.chenxy.fiilpods.f048.PlaybackCaptureService
import moe.chenxy.fiilpods.f048.SherpaAsrModel
import moe.chenxy.fiilpods.f048.resolveHeadsetProfile
import top.yukonga.miuix.kmp.basic.Text
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

enum class RecordingScene(
    val id: String,
    val title: String,
    val shortLabel: String,
    val filePrefix: String,
    val desc: String,
    val glyph: String,
    val defaultLiveText: Boolean,
) {
    MEETING(
        id = "meeting",
        title = "会议录音",
        shortLabel = "会议",
        filePrefix = "会议录音",
        desc = "长时会议收音 + 离线实时转文字 + AI 会议纪要",
        glyph = "✦",
        defaultLiveText = true,
    ),
    CALL(
        id = "call",
        title = "通话录音",
        shortLabel = "通话",
        filePrefix = "通话录音",
        desc = "耳机/本机通话采集 + 离线实时转文字 + 通话要点摘要",
        glyph = "☎",
        defaultLiveText = true,
    ),
    LIVE(
        id = "live",
        title = "现场录音",
        shortLabel = "现场",
        filePrefix = "现场录音",
        desc = "面对面/讲座/采访现场拾音 + 离线实时转文字",
        glyph = "◉",
        defaultLiveText = true,
    );

    companion object {
        fun detectFromFileName(name: String): RecordingScene? = when {
            name.startsWith("会议录音") -> MEETING
            name.startsWith("通话录音") -> CALL
            name.startsWith("现场录音") -> LIVE
            else -> null
        }
    }
}

/**
 * 1:1 复刻原版 FIIL+ F48SceneRecordingActivity / F48TelRecordingActivity 的黑金全屏场景录音页：
 * - 支持「会议录音 / 通话录音 / 现场录音」三大独立场景
 * - 耳机已连接时自动走 F048 蓝牙 Opus 实时流；耳机未连接时自动降级为本机 16kHz WAV 高清录音
 * - 支持边录边用 Sherpa-ONNX 纯离线流式转写实时出字（零网络延迟）
 * - 底部原版三键：转文本 / 重命名 / 结束录音；结束后一键生成 AI 会议纪要
 */
@Composable
fun FiilPlusSceneRecordScreen(
    scene: RecordingScene,
    onBack: () -> Unit,
    onSummarizeFile: (File) -> Unit,
    onSummarizeTranscript: (String) -> Unit,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val bleState by DirectBleF048Manager.state.collectAsState()

    var recordTitle by remember(scene) { mutableStateOf(scene.title) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameDraft by remember { mutableStateOf(scene.title) }

    var liveTextEnabled by remember(scene) { mutableStateOf(scene.defaultLiveText) }
    var capturePlaybackAudio by remember(scene) { mutableStateOf(scene == RecordingScene.MEETING) }
    var isRecordingLocal by remember { mutableStateOf(false) }
    var useHeadphoneBle by remember { mutableStateOf(false) }
    var startTimeText by remember { mutableStateOf("--") }
    var elapsedSec by remember { mutableLongStateOf(0L) }
    var audioLevel by remember { mutableFloatStateOf(0f) }
    var committedTranscript by remember { mutableStateOf("") }
    var partialTranscript by remember { mutableStateOf("") }
    var statusTip by remember { mutableStateOf("选择音源后，点击下方红色按钮开始${scene.title}") }
    var savedFile by remember { mutableStateOf<File?>(null) }

    val activeFlag = remember { AtomicBoolean(false) }
    val pcmBuffer = remember { ByteArrayOutputStream() }
    val scrollState = rememberScrollState()

    val isRecordingNow = isRecordingLocal || (useHeadphoneBle && bleState.liveRecording)

    // 监听耳机 BLE 录音保存完成
    LaunchedEffect(bleState.lastSavedLiveFile) {
        val f = bleState.lastSavedLiveFile
        if (useHeadphoneBle && f != null) {
            savedFile = f
            statusTip = "耳机蓝牙录音已保存：${f.name}"
        }
    }

    // 录音计时器
    LaunchedEffect(isRecordingNow) {
        if (isRecordingNow) {
            while (true) {
                delay(1000L)
                elapsedSec += 1L
            }
        }
    }

    // 实时字幕自动滚动
    LaunchedEffect(committedTranscript, partialTranscript) {
        scrollState.animateScrollTo(scrollState.maxValue)
    }

    fun sanitizeTitle(raw: String): String {
        val t = raw.trim().replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
        return if (t.startsWith(scene.filePrefix)) t else "${scene.filePrefix}_$t"
    }

    @SuppressLint("MissingPermission")
    fun startAudioCaptureAndAsr(recordToWav: Boolean, projection: MediaProjection? = null) {
        activeFlag.set(true)
        if (recordToWav) pcmBuffer.reset()
        scope.launch(Dispatchers.IO) {
            var recognizer: OnlineRecognizer? = null
            var audioRecord: AudioRecord? = null
            try {
                // 尝试加载本地 Sherpa-ONNX 离线流式识别模型（优先 fp32，回退 int8）
                val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
                val modelChoice = listOf(SherpaAsrModel.X_ASR_FP32, SherpaAsrModel.X_ASR_INT8).firstOrNull { m ->
                    val d = File(baseDir, m.folderRel)
                    File(d, m.encoderFile).exists() && File(d, m.decoderFile).exists() &&
                        File(d, m.joinerFile).exists() && File(d, "tokens.txt").exists()
                }
                if (modelChoice != null) {
                    withContext(Dispatchers.Main) {
                        statusTip = "正在加载离线转写模型 ${modelChoice.label}…"
                    }
                    val d = File(baseDir, modelChoice.folderRel)
                    val cfg = OnlineRecognizerConfig(
                        featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80),
                        modelConfig = OnlineModelConfig(
                            transducer = OnlineTransducerModelConfig(
                                encoder = File(d, modelChoice.encoderFile).absolutePath,
                                decoder = File(d, modelChoice.decoderFile).absolutePath,
                                joiner = File(d, modelChoice.joinerFile).absolutePath,
                            ),
                            tokens = File(d, "tokens.txt").absolutePath,
                            numThreads = 4,
                            debug = false,
                            provider = "cpu",
                        ),
                        endpointConfig = EndpointConfig(
                            rule1 = EndpointRule(false, 2.2f, 0f),
                            rule2 = EndpointRule(true, 0.7f, 0f),
                            rule3 = EndpointRule(false, 0f, 10f),
                        ),
                        enableEndpoint = true,
                        decodingMethod = "greedy_search",
                    )
                    recognizer = OnlineRecognizer(assetManager = null, config = cfg)
                    withContext(Dispatchers.Main) {
                        statusTip = "● 录音中 · ${modelChoice.label} 离线实时转写已就绪"
                    }
                } else if (liveTextEnabled) {
                    withContext(Dispatchers.Main) {
                        statusTip = "录音中（未检测到本机 Sherpa 离线模型，请到同声传译页下载模型以开启实时转文字）"
                    }
                }

                val sampleRate = 16000
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(3200)

                audioRecord = if (projection != null) {
                    val capCfg = AudioPlaybackCaptureConfiguration.Builder(projection)
                        .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                        .addMatchingUsage(AudioAttributes.USAGE_GAME)
                        .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                        .excludeUid(Process.myUid())
                        .build()
                    AudioRecord.Builder()
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                                .build(),
                        )
                        .setBufferSizeInBytes(minBuf * 2)
                        .setAudioPlaybackCaptureConfig(capCfg)
                        .build()
                } else {
                    val source = if (scene == RecordingScene.CALL) {
                        MediaRecorder.AudioSource.VOICE_COMMUNICATION
                    } else {
                        MediaRecorder.AudioSource.VOICE_RECOGNITION
                    }
                    AudioRecord(
                        source,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2,
                    )
                }
                if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
                    withContext(Dispatchers.Main) {
                        statusTip = "音频采集初始化失败"
                        isRecordingLocal = false
                    }
                    return@launch
                }

                audioRecord.startRecording()
                val stream = recognizer?.createStream()
                val shortBuf = ShortArray(1600) // 100ms
                val floatBuf = FloatArray(1600)
                val byteBuf = ByteArray(3200)

                while (activeFlag.get()) {
                    val n = audioRecord.read(shortBuf, 0, shortBuf.size)
                    if (n <= 0) continue
                    var sumSq = 0.0
                    for (i in 0 until n) {
                        val v = shortBuf[i] / 32768.0f
                        floatBuf[i] = v
                        sumSq += (v * v).toDouble()
                    }
                    val rms = kotlin.math.sqrt(sumSq / n).toFloat()
                    withContext(Dispatchers.Main) {
                        audioLevel = (rms * 5.5f).coerceIn(0f, 1f)
                    }
                    if (recordToWav) {
                        var bi = 0
                        for (i in 0 until n) {
                            val s = shortBuf[i].toInt()
                            byteBuf[bi++] = (s and 0xFF).toByte()
                            byteBuf[bi++] = ((s shr 8) and 0xFF).toByte()
                        }
                        pcmBuffer.write(byteBuf, 0, n * 2)
                    }
                    if (liveTextEnabled && recognizer != null && stream != null) {
                        stream.acceptWaveform(floatBuf.copyOf(n), sampleRate)
                        while (recognizer.isReady(stream)) {
                            recognizer.decode(stream)
                        }
                        val txt = recognizer.getResult(stream).text.trim()
                        val isEnd = recognizer.isEndpoint(stream)
                        if (isEnd) {
                            if (txt.isNotEmpty()) {
                                val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
                                withContext(Dispatchers.Main) {
                                    committedTranscript = if (committedTranscript.isBlank()) {
                                        "[$ts] $txt"
                                    } else {
                                        "$committedTranscript\n[$ts] $txt"
                                    }
                                    partialTranscript = ""
                                }
                            }
                            recognizer.reset(stream)
                        } else if (txt.isNotEmpty()) {
                            withContext(Dispatchers.Main) {
                                partialTranscript = txt
                            }
                        }
                    }
                }

                runCatching { audioRecord.stop() }
                runCatching { audioRecord.release() }
                runCatching { stream?.release() }
                runCatching { recognizer?.release() }
                if (projection != null) {
                    PlaybackCaptureService.stop(context)
                }

                withContext(Dispatchers.Main) { audioLevel = 0f }

                if (recordToWav && pcmBuffer.size() > 0) {
                    val pcm = pcmBuffer.toByteArray()
                    pcmBuffer.reset()
                    val dir = DirectBleF048Manager.recordingsDir(context)
                    val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val out = File(dir, "${sanitizeTitle(recordTitle)}_$ts.wav")
                    writePcmAsWav(pcm, out, 16000, 1, 16)
                    DirectBleF048Manager.refreshLocalRecordings()
                    withContext(Dispatchers.Main) {
                        savedFile = out
                        statusTip = "录音已保存：${out.name} (${pcm.size / 32000}秒)"
                    }
                }
            } catch (e: Exception) {
                runCatching { audioRecord?.release() }
                runCatching { recognizer?.release() }
                if (projection != null) PlaybackCaptureService.stop(context)
                withContext(Dispatchers.Main) {
                    audioLevel = 0f
                    statusTip = "录音异常：${e.message}"
                    isRecordingLocal = false
                }
            }
        }
    }

    fun beginMicRecording() {
        savedFile = null
        elapsedSec = 0L
        committedTranscript = ""
        partialTranscript = ""
        startTimeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())

        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO,
        ) == PackageManager.PERMISSION_GRANTED

        val canUseF048BleRecord = bleState.connected && resolveHeadsetProfile(bleState).hasOnboardRecording
        if (canUseF048BleRecord) {
            useHeadphoneBle = true
            isRecordingLocal = true
            statusTip = "正在通过 FIIL 耳机麦克风采集「${scene.title}」…"
            DirectBleF048Manager.startLiveRecord(sanitizeTitle(recordTitle))
            if (hasMicPerm) {
                startAudioCaptureAndAsr(recordToWav = false, projection = null)
            }
        } else {
            useHeadphoneBle = false
            isRecordingLocal = true
            statusTip = if (bleState.isGenericHeadset) {
                "通用蓝牙模式：正在通过麦克风采集「${scene.title}」…"
            } else {
                "正在通过本机麦克风采集「${scene.title}」…"
            }
            startAudioCaptureAndAsr(recordToWav = true, projection = null)
        }
    }

    fun beginPlaybackRecording(projection: MediaProjection) {
        savedFile = null
        elapsedSec = 0L
        committedTranscript = ""
        partialTranscript = ""
        startTimeText = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date())
        useHeadphoneBle = false
        isRecordingLocal = true
        statusTip = "正在内录耳机/手机播放的声音（支持 YouTube / 线上会议 / 语音）并实时转写…"
        startAudioCaptureAndAsr(recordToWav = true, projection = projection)
    }

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { res ->
        if (res.resultCode == Activity.RESULT_OK && res.data != null) {
            PlaybackCaptureService.start(context, res.resultCode, res.data!!) { proj ->
                scope.launch(Dispatchers.Main) {
                    if (proj != null) {
                        beginPlaybackRecording(proj)
                    } else {
                        statusTip = "获取系统音频捕获权限失败，请重试"
                    }
                }
            }
        } else {
            Toast.makeText(context, "已取消系统声音内录授权", Toast.LENGTH_SHORT).show()
        }
    }

    fun triggerStart() {
        if (capturePlaybackAudio) {
            val existingProj = PlaybackCaptureService.activeProjection
            if (existingProj != null) {
                beginPlaybackRecording(existingProj)
            } else {
                val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
                projectionLauncher.launch(mpm.createScreenCaptureIntent())
            }
        } else {
            beginMicRecording()
        }
    }

    fun finishRecording() {
        activeFlag.set(false)
        isRecordingLocal = false
        if (partialTranscript.isNotBlank()) {
            val ts = SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date())
            committedTranscript = if (committedTranscript.isBlank()) {
                "[$ts] $partialTranscript"
            } else {
                "$committedTranscript\n[$ts] $partialTranscript"
            }
            partialTranscript = ""
        }
        if (useHeadphoneBle && bleState.liveRecording) {
            DirectBleF048Manager.stopLiveRecord()
            statusTip = "正在保存耳机录音文件…"
        }
    }

    val micPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted || (bleState.connected && resolveHeadsetProfile(bleState).hasOnboardRecording)) {
            triggerStart()
        } else {
            Toast.makeText(context, "请授予麦克风权限后再开始录音", Toast.LENGTH_SHORT).show()
        }
    }

    DisposableEffect(Unit) {
        onDispose {
            if (activeFlag.get() || isRecordingLocal) {
                finishRecording()
            }
        }
    }

    val pulse = rememberInfiniteTransition(label = "scene_pulse")
    val pulseScale by pulse.animateFloat(
        initialValue = 1.0f,
        targetValue = 1.18f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "scene_scale",
    )

    fun fmtDur(sec: Long): String {
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return String.format(Locale.US, "%02d:%02d:%02d", h, m, s)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(FiilColors.Bg),
    ) {
        // ── 顶部黑金导航栏 ───────────────────────────────────────────────────────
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
                        .clickable {
                            if (isRecordingNow) finishRecording()
                            onBack()
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                ) {
                    Text(text = "‹ 返回", fontSize = 12.sp, color = FiilColors.Gold)
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "${scene.glyph} ${scene.title}",
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    color = FiilColors.Gold,
                )
            }
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(12.dp))
                    .background(FiilColors.SurfaceDark)
                    .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(12.dp))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
            ) {
                Text(
                    text = if (bleState.connected) "FIIL 耳机采集" else "手机麦克风",
                    fontSize = 10.sp,
                    color = if (bleState.connected) FiilColors.Green else FiilColors.GoldDim,
                )
            }
        }

        // ── 主体黑曜石录音卡片（复刻 activity_f48_recording_scene.xml）───────────────
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            FiilCard(
                modifier = Modifier.weight(1f),
                contentPadding = 10.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = recordTitle,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = FiilColors.Gold,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = "开始时间：$startTimeText",
                            fontSize = 11.sp,
                            color = FiilColors.TextMuted,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = fmtDur(elapsedSec),
                            fontSize = 22.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (isRecordingNow) FiilColors.Red else FiilColors.Gold,
                        )
                        Text(
                            text = if (isRecordingNow) "● 正在录音" else "待机中",
                            fontSize = 10.sp,
                            color = if (isRecordingNow) FiilColors.Red else FiilColors.TextMuted,
                        )
                    }
                }

                Spacer(Modifier.height(8.dp))
                FiilGoldDivider()
                Spacer(Modifier.height(8.dp))

                // ── 音源切换（耳机播放声音内录 vs 现场麦克风）────────────────────────
                FiilSegmentedPill(
                    options = listOf("耳机/手机播放声音（内录）", "麦克风（人声/现场）"),
                    selectedIndex = if (capturePlaybackAudio) 0 else 1,
                    onSelect = { idx ->
                        if (!isRecordingNow) {
                            capturePlaybackAudio = (idx == 0)
                        } else {
                            Toast.makeText(context, "请先停止当前录音再切换音源", Toast.LENGTH_SHORT).show()
                        }
                    },
                )
                Spacer(Modifier.height(8.dp))

                // ── 状态提示 + 实时音频电平条 ────────────────────────────────────
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = statusTip,
                        fontSize = 11.sp,
                        color = FiilColors.GoldDim,
                        modifier = Modifier.weight(1f),
                    )
                    if (isRecordingNow) {
                        Spacer(Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .width(56.dp)
                                .height(6.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(FiilColors.SurfaceDeep),
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth(audioLevel.coerceIn(0.05f, 1f))
                                    .height(6.dp)
                                    .clip(RoundedCornerShape(3.dp))
                                    .background(if (audioLevel > 0.15f) FiilColors.Green else FiilColors.GoldTrack),
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))

                // ── 实时离线转文字显示区 ──────────────────────────────────────────
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(FiilColors.SurfaceDeep)
                        .border(0.5.dp, FiilColors.GoldTrack, RoundedCornerShape(8.dp))
                        .padding(12.dp),
                ) {
                    if (!liveTextEnabled) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "「实时转文本」当前已关闭\n可点击底部「转文本」随时开启离线实时出字",
                                fontSize = 12.sp,
                                color = FiilColors.TextMuted,
                            )
                        }
                    } else if (committedTranscript.isBlank() && partialTranscript.isBlank()) {
                        Box(
                            modifier = Modifier.fillMaxSize(),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (isRecordingNow) {
                                    "正在实时聆听并离线转写（Sherpa-ONNX）…\n说话内容将自动显示在这里"
                                } else {
                                    "${scene.desc}\n\n点击下方按钮开始录音"
                                },
                                fontSize = 12.sp,
                                color = FiilColors.TextMuted,
                            )
                        }
                    } else {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .verticalScroll(scrollState),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (committedTranscript.isNotBlank()) {
                                Text(
                                    text = committedTranscript,
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp,
                                    color = FiilColors.TextWhite,
                                )
                            }
                            if (partialTranscript.isNotBlank()) {
                                Text(
                                    text = "▸ $partialTranscript",
                                    fontSize = 13.sp,
                                    lineHeight = 20.sp,
                                    color = FiilColors.Gold,
                                )
                            }
                        }
                    }
                }

                // ── 录音完成后的一键生成 AI 会议纪要栏 ────────────────────────────
                if (!isRecordingNow && (savedFile != null || committedTranscript.isNotBlank())) {
                    Spacer(Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(FiilColors.Gold)
                                .clickable {
                                    val f = savedFile
                                    if (f != null && f.exists()) {
                                        onSummarizeFile(f)
                                    } else if (committedTranscript.isNotBlank()) {
                                        onSummarizeTranscript(committedTranscript)
                                    }
                                }
                                .padding(vertical = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "✦ 一键生成 AI 会议纪要",
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                color = FiilColors.DarkOnGold,
                            )
                        }
                        if (committedTranscript.isNotBlank() && savedFile != null) {
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(FiilColors.SurfaceDark)
                                    .border(0.5.dp, FiilColors.Gold, RoundedCornerShape(8.dp))
                                    .clickable { onSummarizeTranscript(committedTranscript) }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = "仅总结文稿",
                                    fontSize = 12.sp,
                                    color = FiilColors.Gold,
                                )
                            }
                        }
                    }
                }
            }

            // ── 底部原版三键黑曜石控制栏（转文本 / 开始或结束 / 重命名）──────────────
            FiilCard(
                modifier = Modifier
                    .fillMaxWidth()
                    .navigationBarsPadding(),
                contentPadding = 8.dp,
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    // 左键：转文本开关
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable { liveTextEnabled = !liveTextEnabled }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (liveTextEnabled) "文✓" else "文",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = if (liveTextEnabled) FiilColors.Gold else FiilColors.TextMuted,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = if (liveTextEnabled) "转文本·开" else "转文本·关",
                            fontSize = 11.sp,
                            color = if (liveTextEnabled) FiilColors.Gold else FiilColors.TextMuted,
                        )
                    }

                    // 中键：大红录音/停止键
                    Box(contentAlignment = Alignment.Center) {
                        if (isRecordingNow) {
                            Box(
                                modifier = Modifier
                                    .size(64.dp)
                                    .scale(pulseScale)
                                    .clip(CircleShape)
                                    .background(FiilColors.RedGlow),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .size(56.dp)
                                .clip(CircleShape)
                                .background(FiilColors.SurfaceDark)
                                .border(
                                    2.dp,
                                    if (isRecordingNow) FiilColors.Red else FiilColors.Gold,
                                    CircleShape,
                                )
                                .clickable {
                                    if (isRecordingNow) {
                                        finishRecording()
                                    } else {
                                        val granted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO,
                                        ) == PackageManager.PERMISSION_GRANTED
                                        if (granted) {
                                            triggerStart()
                                        } else {
                                            micPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
                                        }
                                    }
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            if (isRecordingNow) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(FiilColors.Red),
                                )
                            } else {
                                Box(
                                    modifier = Modifier
                                        .size(32.dp)
                                        .clip(CircleShape)
                                        .background(FiilColors.Red),
                                )
                            }
                        }
                    }

                    // 右键：重命名
                    Column(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .clickable {
                                renameDraft = recordTitle
                                showRenameDialog = true
                            }
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "✎",
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            color = FiilColors.Gold,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            text = "重命名",
                            fontSize = 11.sp,
                            color = FiilColors.Gold,
                        )
                    }
                }
            }
        }
    }

    // ── 重命名弹窗 ────────────────────────────────────────────────────────────────
    if (showRenameDialog) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(FiilColors.Bg.copy(alpha = 0.78f))
                .clickable { showRenameDialog = false },
            contentAlignment = Alignment.Center,
        ) {
            FiilCard(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .clickable(enabled = false) {},
                contentPadding = 16.dp,
            ) {
                Text(
                    text = "重命名本次录音",
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold,
                    color = FiilColors.Gold,
                )
                Spacer(Modifier.height(10.dp))
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(FiilColors.SurfaceDeep)
                        .border(0.8.dp, FiilColors.Gold, RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    BasicTextField(
                        value = renameDraft,
                        onValueChange = { renameDraft = it },
                        singleLine = true,
                        textStyle = TextStyle(color = FiilColors.TextWhite, fontSize = 14.sp),
                        cursorBrush = SolidColor(FiilColors.Gold),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.height(12.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(FiilColors.SurfaceDark)
                            .clickable { showRenameDialog = false }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(text = "取消", fontSize = 12.sp, color = FiilColors.GoldDim)
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(FiilColors.Gold)
                            .clickable {
                                val trimmed = renameDraft.trim()
                                if (trimmed.isNotEmpty()) {
                                    recordTitle = trimmed
                                    DirectBleF048Manager.setLiveFilePrefix(sanitizeTitle(trimmed))
                                }
                                showRenameDialog = false
                            }
                            .padding(horizontal = 14.dp, vertical = 7.dp),
                    ) {
                        Text(
                            text = "确定",
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            color = FiilColors.DarkOnGold,
                        )
                    }
                }
            }
        }
    }
}

private fun writePcmAsWav(pcm: ByteArray, outFile: File, sampleRate: Int, channels: Int, bitsPerSample: Int) {
    val byteRate = sampleRate * channels * bitsPerSample / 8
    val blockAlign = (channels * bitsPerSample / 8).toShort()
    val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
        put("RIFF".toByteArray())
        putInt(36 + pcm.size)
        put("WAVE".toByteArray())
        put("fmt ".toByteArray())
        putInt(16)
        putShort(1) // PCM
        putShort(channels.toShort())
        putInt(sampleRate)
        putInt(byteRate)
        putShort(blockAlign)
        putShort(bitsPerSample.toShort())
        put("data".toByteArray())
        putInt(pcm.size)
    }.array()
    FileOutputStream(outFile).use { fos ->
        fos.write(header)
        fos.write(pcm)
    }
}
