package moe.chenxy.fiilpods.f048

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.speech.ModelDownloadListener
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.google.mlkit.common.model.DownloadConditions
import com.google.mlkit.common.model.RemoteModelManager
import com.google.mlkit.nl.translate.TranslateLanguage
import com.google.mlkit.nl.translate.TranslateRemoteModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class ModelDownloadState(
    val activeModel: SherpaAsrModel? = null,
    val phase: String = "",
    val progress: Float = 0f,
    val downloadedMb: Float = 0f,
    val totalMb: Float = 0f,
    val error: String = "",
)

data class GoogleOfflineSpeechState(
    val packageInstalled: Boolean = false,
    val packageName: String = "",
    val serviceComponent: ComponentName? = null,
    val installedOfflineLangs: Set<String> = emptySet(),
    val supportedOfflineLangs: Set<String> = emptySet(),
    val checking: Boolean = false,
    val downloadingLang: String? = null,
    val statusNote: String = "点击「刷新检测」查看手机 Google 离线语音状态",
)

data class MlKitLangItem(
    val code: String,
    val label: String,
    val sizeDesc: String,
)

/**
 * 统一离线模型中心管理器：
 * 1. Google 官方离线语音（com.google.android.tts）检测、显式 ComponentName 定位与离线语音包下载触发
 * 2. SenseVoice-Small (230MB + Silero VAD 1.8MB) 高精度整句离线模型一键下载与删除
 * 3. Sherpa-ONNX 流式旗舰 fp32 (557MB) / 流式轻量 int8 (128MB) 一键下载与删除
 * 4. Google ML Kit 离线翻译语言包（中/英/日/韩）查询、单独下载与删除 + 本机总磁盘占用统计
 */
object SherpaModelManager {

    private const val INT8_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-punct-2026-06-05-int8.tar.bz2"
    private const val FP32_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-x-asr-480ms-streaming-zipformer-transducer-zh-en-punct-2026-06-05.tar.bz2"
    private const val SENSEVOICE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17.tar.bz2"
    private const val SILERO_VAD_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/silero_vad.onnx"

    private val MIRROR_PREFIXES = listOf(
        "",
        "https://gh-proxy.com/",
        "https://mirror.ghproxy.com/",
    )

    val MLKIT_LANGS: List<MlKitLangItem> = listOf(
        MlKitLangItem(TranslateLanguage.CHINESE, "中文 (zh)", "约 30 MB"),
        MlKitLangItem(TranslateLanguage.ENGLISH, "英文 (en)", "约 30 MB"),
        MlKitLangItem(TranslateLanguage.JAPANESE, "日文 (ja)", "约 30 MB"),
        MlKitLangItem(TranslateLanguage.KOREAN, "韩文 (ko)", "约 30 MB"),
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val checkExecutor = Executors.newSingleThreadExecutor()
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .followRedirects(true)
        .build()

    private val _downloadState = MutableStateFlow(ModelDownloadState())
    val downloadState: StateFlow<ModelDownloadState> = _downloadState.asStateFlow()

    private val _googleState = MutableStateFlow(GoogleOfflineSpeechState())
    val googleState: StateFlow<GoogleOfflineSpeechState> = _googleState.asStateFlow()

    private val _mlKitBusyLang = MutableStateFlow<String?>(null)
    val mlKitBusyLang: StateFlow<String?> = _mlKitBusyLang.asStateFlow()

    private val _totalStorageMb = MutableStateFlow(0f)
    val totalStorageMb: StateFlow<Float> = _totalStorageMb.asStateFlow()

    @Volatile
    private var currentJob: Job? = null

    fun isModelFilesReady(context: Context, model: SherpaAsrModel): Boolean {
        if (model == SherpaAsrModel.GOOGLE_OFFLINE) {
            return findGoogleRecognitionComponent(context) != null
        }
        val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
        val dir = File(baseDir, model.folderRel)
        return model.requiredFiles.all { File(dir, it).exists() && File(dir, it).length() > 0L }
    }

    fun refreshStorageUsage(context: Context) {
        scope.launch {
            val baseDir = context.getExternalFilesDir(null) ?: context.filesDir
            var bytes = 0L
            SherpaAsrModel.entries.filter { it.folderRel.isNotEmpty() }.forEach { m ->
                val d = File(baseDir, m.folderRel)
                if (d.exists()) {
                    d.walkTopDown().filter { it.isFile }.forEach { bytes += it.length() }
                }
            }
            _totalStorageMb.value = bytes / (1024f * 1024f)
        }
    }

    // ========================================================================
    // 1. Google 官方离线语音服务检测与离线包触发下载 (com.google.android.tts)
    // ========================================================================

    fun findGoogleRecognitionComponent(context: Context): ComponentName? {
        val pm = context.packageManager
        val intent = Intent("android.speech.RecognitionService")
        val services = runCatching { pm.queryIntentServices(intent, 0) }.getOrDefault(emptyList())
        val preferredPkgs = listOf("com.google.android.tts", "com.google.android.googlequicksearchbox")
        for (pkg in preferredPkgs) {
            val match = services.firstOrNull { it.serviceInfo?.packageName == pkg }
            if (match != null) {
                return ComponentName(match.serviceInfo.packageName, match.serviceInfo.name)
            }
        }
        // 兜底：若包已装但未出现在 queryIntentServices
        val hasTts = runCatching { pm.getPackageInfo("com.google.android.tts", 0) }.isSuccess
        if (hasTts) {
            return ComponentName(
                "com.google.android.tts",
                "com.google.android.apps.speech.tts.googletts.service.GoogleTTSRecognitionService",
            )
        }
        return null
    }

    fun checkGoogleOfflineSpeech(context: Context) {
        val appCtx = context.applicationContext
        val comp = findGoogleRecognitionComponent(appCtx)
        if (comp == null) {
            _googleState.value = GoogleOfflineSpeechState(
                packageInstalled = false,
                statusNote = "未检测到「Google 语音识别与合成 (com.google.android.tts)」，请先从 Play 商店安装",
            )
            return
        }
        _googleState.update {
            it.copy(
                packageInstalled = true,
                packageName = comp.packageName,
                serviceComponent = comp,
                checking = true,
                statusNote = "已检测到 Google 语音服务 (${comp.packageName})，正在检测离线语言包…",
            )
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            _googleState.update {
                it.copy(checking = false, statusNote = "已检测到 Google 语音服务，可在系统语音设置中管理离线包")
            }
            return
        }
        mainHandler.post {
            val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(appCtx, comp) }.getOrNull()
            if (sr == null) {
                _googleState.update {
                    it.copy(checking = false, statusNote = "已安装 Google 语音服务（绑定检测跳过，可直接切换使用）")
                }
                return@post
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, "en-US")
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            val checkSettled = AtomicBoolean(false)
            val checkWatchdog = Runnable {
                if (checkSettled.compareAndSet(false, true)) {
                    runCatching { sr.destroy() }
                    _googleState.update {
                        it.copy(
                            checking = false,
                            statusNote = "已安装 Google 语音服务 (${comp.packageName})；本机国行系统限制自动查询离线包（如启动同传无响应，推荐直接使用下方 SenseVoice-Small）",
                        )
                    }
                }
            }
            mainHandler.postDelayed(checkWatchdog, 3500L)
            runCatching {
                sr.checkRecognitionSupport(
                    intent,
                    checkExecutor,
                    object : RecognitionSupportCallback {
                        override fun onSupportResult(support: RecognitionSupport) {
                            mainHandler.removeCallbacks(checkWatchdog)
                            if (!checkSettled.compareAndSet(false, true)) return
                            val installed = support.installedOnDeviceLanguages.toSet()
                            val supported = support.supportedOnDeviceLanguages.toSet()
                            val zhOk = installed.any { it.startsWith("zh", ignoreCase = true) }
                            val enOk = installed.any { it.startsWith("en", ignoreCase = true) }
                            val note = buildString {
                                append("Google 官方引擎就绪 · ")
                                append("中文离线：").append(if (zhOk) "✓已装" else "未装")
                                append(" · 英文离线：").append(if (enOk) "✓已装" else "未装")
                            }
                            _googleState.update {
                                it.copy(
                                    checking = false,
                                    installedOfflineLangs = installed,
                                    supportedOfflineLangs = supported,
                                    statusNote = note,
                                )
                            }
                            mainHandler.post { runCatching { sr.destroy() } }
                        }

                        override fun onError(error: Int) {
                            mainHandler.removeCallbacks(checkWatchdog)
                            if (!checkSettled.compareAndSet(false, true)) return
                            val desc = if (error == SpeechRecognizer.ERROR_CANNOT_CHECK_SUPPORT) {
                                "已安装 Google 语音服务（本机系统限制自动查询离线包列表；若启动同传无响应，推荐改用下方 SenseVoice-Small）"
                            } else {
                                "已检测到 Google 语音服务（状态码=$error；如无法启动，推荐改用下方 SenseVoice-Small）"
                            }
                            _googleState.update {
                                it.copy(
                                    checking = false,
                                    statusNote = desc,
                                )
                            }
                            mainHandler.post { runCatching { sr.destroy() } }
                        }
                    },
                )
            }.onFailure {
                mainHandler.removeCallbacks(checkWatchdog)
                if (checkSettled.compareAndSet(false, true)) {
                    _googleState.update {
                        it.copy(checking = false, statusNote = "已检测到 Google 语音服务，可直接切换测试")
                    }
                }
                runCatching { sr.destroy() }
            }
        }
    }

    fun triggerGoogleOfflinePackDownload(context: Context, langTag: String) {
        val appCtx = context.applicationContext
        val comp = findGoogleRecognitionComponent(appCtx)
        if (comp == null) {
            _googleState.update {
                it.copy(
                    downloadingLang = null,
                    statusNote = "未检测到 Google 语音服务，请先点下方「去 Play 商店安装」安装 Google 语音识别与合成",
                )
            }
            return
        }
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            openGoogleOfflineLanguageManager(appCtx)
            return
        }
        _googleState.update {
            it.copy(downloadingLang = langTag, statusNote = "正在向 Google 语音服务请求下载 $langTag 离线语音包…")
        }
        mainHandler.post {
            val sr = runCatching { SpeechRecognizer.createSpeechRecognizer(appCtx, comp) }.getOrNull()
            if (sr == null) {
                _googleState.update { it.copy(downloadingLang = null, statusNote = "无法绑定 Google 服务，请点「管理离线包」手动下载") }
                return@post
            }
            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, langTag)
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                val settled = AtomicBoolean(false)
                val watchdog = Runnable {
                    if (settled.compareAndSet(false, true)) {
                        runCatching { sr.destroy() }
                        val opened = openGoogleOfflineLanguageManager(appCtx)
                        _googleState.update {
                            it.copy(
                                downloadingLang = null,
                                statusNote = if (opened) {
                                    "Google 后台静默下载被系统限制（Noop），已为你打开 Google 官方离线语音包管理页，请直接勾选下载中/英文包"
                                } else {
                                    "Google 后台静默下载无响应（被系统 flag 禁用），请点下方「管理离线包」或「系统语音设置」手动下载，或改用 SenseVoice-Small"
                                },
                            )
                        }
                    }
                }
                mainHandler.postDelayed(watchdog, 4500L)
                runCatching {
                    sr.triggerModelDownload(
                        intent,
                        checkExecutor,
                        object : ModelDownloadListener {
                            override fun onProgress(completedPercent: Int) {
                                mainHandler.removeCallbacks(watchdog)
                                _googleState.update {
                                    it.copy(statusNote = "Google 离线语音包 ($langTag) 下载中：$completedPercent%")
                                }
                            }

                            override fun onSuccess() {
                                mainHandler.removeCallbacks(watchdog)
                                if (settled.compareAndSet(false, true)) {
                                    _googleState.update {
                                        it.copy(downloadingLang = null, statusNote = "✓ Google $langTag 离线语音包下载完成！")
                                    }
                                    mainHandler.post {
                                        runCatching { sr.destroy() }
                                        checkGoogleOfflineSpeech(appCtx)
                                    }
                                }
                            }

                            override fun onScheduled() {
                                mainHandler.removeCallbacks(watchdog)
                                if (settled.compareAndSet(false, true)) {
                                    _googleState.update {
                                        it.copy(downloadingLang = null, statusNote = "已加入系统后台下载队列 ($langTag)，请保持网络畅通")
                                    }
                                    mainHandler.post { runCatching { sr.destroy() } }
                                }
                            }

                            override fun onError(error: Int) {
                                mainHandler.removeCallbacks(watchdog)
                                if (settled.compareAndSet(false, true)) {
                                    _googleState.update {
                                        it.copy(downloadingLang = null, statusNote = "后台下载返回码=$error，请点「管理离线包」手动下载")
                                    }
                                    mainHandler.post { runCatching { sr.destroy() } }
                                }
                            }
                        },
                    )
                }.onFailure { err ->
                    mainHandler.removeCallbacks(watchdog)
                    if (settled.compareAndSet(false, true)) {
                        _googleState.update { it.copy(downloadingLang = null, statusNote = "触发下载异常：${err.message}") }
                        runCatching { sr.destroy() }
                    }
                }
            } else {
                runCatching { sr.triggerModelDownload(intent) }
                _googleState.update { it.copy(downloadingLang = null, statusNote = "已请求系统下载 $langTag 离线语音包") }
                runCatching { sr.destroy() }
            }
        }
    }

    /**
     * 直达 Play 商店安装「Google 语音识别与合成」(com.google.android.tts)。
     */
    fun openPlayStoreForGoogleSpeech(context: Context): Boolean {
        val uris = listOf(
            "market://details?id=com.google.android.tts",
            "https://play.google.com/store/apps/details?id=com.google.android.tts",
        )
        for (u in uris) {
            val intent = Intent(Intent.ACTION_VIEW, android.net.Uri.parse(u)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (runCatching { context.startActivity(intent) }.isSuccess) return true
        }
        return false
    }

    /**
     * 拉起真正可见且 exported=true 的 Google 离线语音语言包管理页：
     * 1) Google 主应用「离线语音识别语言包」(com.google.android.speech.embedded.MANAGE_LANGUAGES)
     * 2) Google 语音识别与合成「语音数据安装页」(android.speech.tts.engine.INSTALL_TTS_DATA)
     * 3) Android 系统「文字转语音(TTS)输出设置」(com.android.settings.TTS_SETTINGS)
     * （刻意跳过未导出或会静默退出的 legacy DownloadActivity，避免点击毫无反应）
     */
    fun openGoogleOfflineLanguageManager(context: Context): Boolean {
        val pm = context.packageManager
        val intents = listOf(
            Intent("com.google.android.speech.embedded.MANAGE_LANGUAGES")
                .setPackage("com.google.android.googlequicksearchbox"),
            Intent("android.speech.tts.engine.INSTALL_TTS_DATA")
                .setPackage("com.google.android.tts"),
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (i in intents) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching { pm.resolveActivity(i, 0) }.getOrNull()
            if (resolved != null && resolved.activityInfo?.exported == true) {
                if (runCatching { context.startActivity(i) }.isSuccess) return true
            }
        }
        return openVoiceInputSettings(context)
    }

    fun openVoiceInputSettings(context: Context): Boolean {
        val intents = listOf(
            Intent("com.android.settings.TTS_SETTINGS"),
            Intent(Settings.ACTION_VOICE_INPUT_SETTINGS),
            Intent(Settings.ACTION_SETTINGS),
        )
        for (i in intents) {
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            if (runCatching { context.startActivity(i) }.isSuccess) return true
        }
        return false
    }

    // ========================================================================
    // 2. Sherpa-ONNX / SenseVoice + Silero VAD 离线模型下载与删除
    // ========================================================================

    private fun downloadWithMirrorFallback(
        rawUrl: String,
        outFile: File,
        labelPrefix: String,
        progressStart: Float,
        progressEnd: Float,
    ) {
        var downloaded = false
        var lastErr: Exception? = null
        for ((idx, prefix) in MIRROR_PREFIXES.withIndex()) {
            val tryUrl = if (prefix.isEmpty()) rawUrl else "$prefix$rawUrl"
            val srcLabel = if (prefix.isEmpty()) "GitHub 官方源" else "加速镜像 #$idx"
            try {
                _downloadState.update {
                    it.copy(phase = "$labelPrefix ($srcLabel)…", error = "")
                }
                val req = Request.Builder().url(tryUrl).build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) throw RuntimeException("HTTP ${resp.code}")
                    val body = resp.body ?: throw RuntimeException("空响应体")
                    val totalBytes = body.contentLength().coerceAtLeast(1L)
                    val totalMb = totalBytes / (1024f * 1024f)
                    outFile.parentFile?.mkdirs()
                    body.byteStream().use { input ->
                        FileOutputStream(outFile).use { out ->
                            val buf = ByteArray(64 * 1024)
                            var sum = 0L
                            var lastEmit = 0L
                            while (true) {
                                val n = input.read(buf)
                                if (n <= 0) break
                                out.write(buf, 0, n)
                                sum += n
                                val now = System.currentTimeMillis()
                                if (now - lastEmit >= 250L) {
                                    lastEmit = now
                                    val frac = (sum.toFloat() / totalBytes).coerceIn(0f, 1f)
                                    _downloadState.update {
                                        it.copy(
                                            phase = "$labelPrefix ($srcLabel)…",
                                            progress = progressStart + frac * (progressEnd - progressStart),
                                            downloadedMb = sum / (1024f * 1024f),
                                            totalMb = totalMb,
                                        )
                                    }
                                }
                            }
                        }
                    }
                    downloaded = true
                }
                if (downloaded) break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastErr = e
                outFile.delete()
            }
        }
        if (!downloaded) {
            throw RuntimeException("下载失败（官方源与镜像均不可达）：${lastErr?.message}")
        }
    }

    fun startDownload(context: Context, model: SherpaAsrModel) {
        if (model == SherpaAsrModel.GOOGLE_OFFLINE) {
            checkGoogleOfflineSpeech(context)
            return
        }
        if (currentJob?.isActive == true) return
        val appCtx = context.applicationContext
        currentJob = scope.launch {
            val baseDir = appCtx.getExternalFilesDir(null) ?: appCtx.filesDir
            val targetDir = File(baseDir, model.folderRel)
            val tmpArchive = File(appCtx.cacheDir, "sherpa_${model.id}.tar.bz2")
            val tmpVad = File(appCtx.cacheDir, "silero_vad.onnx")
            val tmpExtractDir = File(appCtx.cacheDir, "sherpa_extract_${model.id}")
            try {
                _downloadState.value = ModelDownloadState(
                    activeModel = model,
                    phase = "正在连接模型源…",
                    progress = 0f,
                )

                val archiveUrl = when (model) {
                    SherpaAsrModel.SENSEVOICE_VAD -> SENSEVOICE_URL
                    SherpaAsrModel.X_ASR_FP32 -> FP32_URL
                    SherpaAsrModel.X_ASR_INT8 -> INT8_URL
                    SherpaAsrModel.GOOGLE_OFFLINE -> return@launch
                }

                downloadWithMirrorFallback(
                    rawUrl = archiveUrl,
                    outFile = tmpArchive,
                    labelPrefix = "下载 ${model.label}",
                    progressStart = 0f,
                    progressEnd = if (model == SherpaAsrModel.SENSEVOICE_VAD) 0.82f else 0.88f,
                )

                if (model == SherpaAsrModel.SENSEVOICE_VAD) {
                    downloadWithMirrorFallback(
                        rawUrl = SILERO_VAD_URL,
                        outFile = tmpVad,
                        labelPrefix = "下载 Silero VAD 断句模型",
                        progressStart = 0.82f,
                        progressEnd = 0.88f,
                    )
                }

                _downloadState.update {
                    it.copy(phase = "下载完成，正在流式解压模型文件…", progress = 0.90f)
                }

                val archiveNeeded = model.requiredFiles.filter { it != "silero_vad.onnx" }.toSet()
                tmpExtractDir.deleteRecursively()
                tmpExtractDir.mkdirs()

                var extractedCount = 0
                FileInputStream(tmpArchive).use { fis ->
                    BufferedInputStream(fis, 64 * 1024).use { bis ->
                        BZip2CompressorInputStream(bis, true).use { bzis ->
                            TarArchiveInputStream(bzis).use { tar ->
                                val buf = ByteArray(64 * 1024)
                                while (true) {
                                    val entry = tar.nextEntry ?: break
                                    if (entry.isDirectory) continue
                                    val baseName = File(entry.name).name
                                    if (baseName in archiveNeeded) {
                                        val outFile = File(tmpExtractDir, baseName)
                                        FileOutputStream(outFile).use { fos ->
                                            while (true) {
                                                val n = tar.read(buf)
                                                if (n <= 0) break
                                                fos.write(buf, 0, n)
                                            }
                                        }
                                        extractedCount++
                                    }
                                }
                            }
                        }
                    }
                }

                if (extractedCount < archiveNeeded.size) {
                    throw RuntimeException("解压不完整（找到 $extractedCount/${archiveNeeded.size} 个核心文件）")
                }

                targetDir.mkdirs()
                archiveNeeded.forEach { name ->
                    val src = File(tmpExtractDir, name)
                    val dst = File(targetDir, name)
                    if (dst.exists()) dst.delete()
                    if (!src.renameTo(dst)) {
                        src.copyTo(dst, overwrite = true)
                        src.delete()
                    }
                }
                if (model == SherpaAsrModel.SENSEVOICE_VAD && tmpVad.exists()) {
                    val dstVad = File(targetDir, "silero_vad.onnx")
                    if (dstVad.exists()) dstVad.delete()
                    if (!tmpVad.renameTo(dstVad)) {
                        tmpVad.copyTo(dstVad, overwrite = true)
                        tmpVad.delete()
                    }
                }

                tmpArchive.delete()
                tmpExtractDir.deleteRecursively()

                SimultaneousInterpreter.refreshLocalAsrModels(appCtx)
                SimultaneousInterpreter.selectAsrModel(model, appCtx)
                refreshStorageUsage(appCtx)

                _downloadState.value = ModelDownloadState(
                    activeModel = null,
                    phase = "✓ ${model.label} 已安装并切换为当前引擎",
                    progress = 1f,
                )
            } catch (e: CancellationException) {
                tmpArchive.delete()
                tmpVad.delete()
                tmpExtractDir.deleteRecursively()
                _downloadState.value = ModelDownloadState(phase = "已取消下载")
            } catch (e: Exception) {
                tmpArchive.delete()
                tmpVad.delete()
                tmpExtractDir.deleteRecursively()
                _downloadState.value = ModelDownloadState(
                    activeModel = null,
                    phase = "",
                    error = e.message ?: "模型下载或解压失败",
                )
            }
        }
    }

    fun cancelDownload() {
        currentJob?.cancel()
        currentJob = null
    }

    fun deleteModel(context: Context, model: SherpaAsrModel) {
        if (model.folderRel.isEmpty()) return
        val appCtx = context.applicationContext
        val baseDir = appCtx.getExternalFilesDir(null) ?: appCtx.filesDir
        val targetDir = File(baseDir, model.folderRel)
        if (targetDir.exists()) {
            targetDir.deleteRecursively()
        }
        SimultaneousInterpreter.refreshLocalAsrModels(appCtx)
        refreshStorageUsage(appCtx)
    }

    // ========================================================================
    // 3. ML Kit 离线翻译语言包单语种下载与删除
    // ========================================================================

    fun downloadMlKitLang(langCode: String, onDone: (Boolean, String) -> Unit = { _, _ -> }) {
        if (_mlKitBusyLang.value != null) return
        _mlKitBusyLang.value = langCode
        val mgr = RemoteModelManager.getInstance()
        val model = TranslateRemoteModel.Builder(langCode).build()
        mgr.download(model, DownloadConditions.Builder().build())
            .addOnSuccessListener {
                _mlKitBusyLang.value = null
                SimultaneousInterpreter.refreshDownloadedModels()
                onDone(true, "下载完成")
            }
            .addOnFailureListener { e ->
                _mlKitBusyLang.value = null
                onDone(false, e.message ?: "下载失败")
            }
    }

    fun deleteMlKitLang(langCode: String, onDone: (Boolean) -> Unit = {}) {
        if (_mlKitBusyLang.value != null) return
        _mlKitBusyLang.value = langCode
        val mgr = RemoteModelManager.getInstance()
        val model = TranslateRemoteModel.Builder(langCode).build()
        mgr.deleteDownloadedModel(model)
            .addOnSuccessListener {
                _mlKitBusyLang.value = null
                SimultaneousInterpreter.refreshDownloadedModels()
                onDone(true)
            }
            .addOnFailureListener {
                _mlKitBusyLang.value = null
                onDone(false)
            }
    }
}
