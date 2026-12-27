package moe.chenxy.fiilpods.f048

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.media.MediaPlayer
import android.os.Build
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

data class ScannedBleDevice(
    val address: String,
    val name: String,
    val rssi: Int,
    val isFiil: Boolean,
)

data class F048DirectState(
    val connected: Boolean = false,
    val isGenericHeadset: Boolean = false,
    val earType: Int = -1,
    val genericBattery: Int? = null,
    val genericBatterySource: String = "",
    val a2dpConnected: Boolean = false,
    val hfpConnected: Boolean = false,
    val connecting: Boolean = false,
    val scanning: Boolean = false,
    val address: String = "",
    val deviceName: String = "",
    val firmware: String = "",
    val statusText: String = "未连接 · 点击右上角「连接耳机」选择已配对蓝牙设备",
    val batteryLeft: Int? = null,
    val batteryRight: Int? = null,
    val batteryCase: Int? = null,
    val lowLatency: Int? = null,
    val multipoint: Boolean? = null,
    val toneVolume: Int? = null,
    val eqState: F048RecordingProtocol.F048EqState = F048RecordingProtocol.F048EqState(),
    val touchKeys: Map<Int, Int> = emptyMap(),
    val surplusLeftMin: Int? = null,
    val surplusRightMin: Int? = null,
    val storageMode: Int? = null,
    val pilotLamp: Boolean? = null,
    val callAutoRecord: Boolean? = null,
    val liveRecording: Boolean = false,
    val recordingStatus: String = "空闲",
    val lastSavedLiveFile: File? = null,
    val downloadProgress: String = "",
    val scannedDevices: List<ScannedBleDevice> = emptyList(),
    val deviceFiles: List<F048RecordingProtocol.DeviceAudioFile> = emptyList(),
    val localRecordings: List<File> = emptyList(),
    val playingFileName: String? = null,
    val logs: List<String> = emptyList(),
)

/**
 * 免 Root App 内直连 BLE GATT 控制器（专为未 Root 小米 HyperOS 等 Android 12+ 设备设计）。
 *
 * 完整支持：
 * - BLE 扫描 / 记住地址一键直连（含经典蓝牙 MAC 首字节 B0 -> FF 自动提示）
 * - setUnlock 握手 + Mate 全状态同步（电量/固件/EQ/触控按键/低延迟/畅连/提示音/AI录音设置）
 * - 0x55AA 实时 BLE Opus 录音（subCmd=0x18）与板载 Flash 文件列表/分包下载（0x1E/0x1F/0x14/0x20/0x21）
 * - 纯 Kotlin 封装标准 RFC 7845 .ogg Opus 文件 + Android 原生 MediaPlayer 播放
 */
@SuppressLint("MissingPermission")
object DirectBleF048Manager {

    private const val TAG = "DirectBleF048"
    private const val PREFS_NAME = "f048_direct_prefs"
    private const val KEY_LAST_ADDR = "last_ble_addr"

    private val UUID_FIIL_SPP = UUID.fromString("d52b47bc-2dea-42c4-b26d-20252fceeeb3")
    private val UUID_SERVICE = UUID.fromString("0000fdb3-0000-1000-8000-00805f9b34fb")
    private val UUID_WRITE = UUID.fromString("0000ff17-0000-1000-8000-00805f9b34fb")
    private val UUID_NOTIFY = UUID.fromString("0000ff18-0000-1000-8000-00805f9b34fb")
    private val UUID_CCCD = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    private val UUID_BAS_SERVICE = UUID.fromString("0000180f-0000-1000-8000-00805f9b34fb")
    private val UUID_BAS_LEVEL = UUID.fromString("00002a19-0000-1000-8000-00805f9b34fb")
    private const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
    private const val EXTRA_BATTERY_LEVEL = "android.bluetooth.device.extra.BATTERY_LEVEL"

    private val FIIL_OUIS = setOf("B0:F1:A3", "FF:F1:A3")

    private val _state = MutableStateFlow(F048DirectState())
    val state: StateFlow<F048DirectState> = _state.asStateFlow()

    private val ioExec = Executors.newSingleThreadExecutor { r -> Thread(r, "F048BleIo").apply { isDaemon = true } }
    private val writeExec = Executors.newSingleThreadExecutor { r -> Thread(r, "F048BleWrite").apply { isDaemon = true } }

    @Volatile private var appCtx: Context? = null
    @Volatile private var gatt: BluetoothGatt? = null
    @Volatile private var writeChar: BluetoothGattCharacteristic? = null
    @Volatile private var rfcommSocket: android.bluetooth.BluetoothSocket? = null
    @Volatile private var rfcommOut: java.io.OutputStream? = null
    @Volatile private var rfcommReadThread: Thread? = null
    @Volatile private var connectToken: Long = 0L

    private var mateSeq = 0
    private var f048MsgId = 0
    @Volatile private var f048Inited = false

    private val rxLock = Any()
    private var rx55aaBuf = ByteArray(0)
    private var rxMateBuf = ByteArray(0)
    private val reassembler = F048RecordingProtocol.SplitReassembler()

    private var liveBuf = ByteArrayOutputStream()
    private var liveLastEmitMs = 0L
    @Volatile
    private var liveFilePrefix: String = "f048_live"

    @Volatile private var downloadingFile: F048RecordingProtocol.DeviceAudioFile? = null
    private var dlBuf = ByteArrayOutputStream()
    @Volatile private var fileListLatch: CountDownLatch? = null

    private var scanCallback: ScanCallback? = null
    private val scanMap = LinkedHashMap<String, ScannedBleDevice>()
    private var mediaPlayer: MediaPlayer? = null
    @Volatile private var btReceiverRegistered = false

    private val btSystemReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: Context, intent: android.content.Intent) {
            val action = intent.action ?: return
            when (action) {
                ACTION_BATTERY_LEVEL_CHANGED -> {
                    val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val level = intent.getIntExtra(EXTRA_BATTERY_LEVEL, -1)
                    val devAddr = dev?.address?.uppercase(Locale.US)
                    val cur = _state.value
                    if (devAddr != null && cur.connected && cur.isGenericHeadset &&
                        cur.address.equals(devAddr, ignoreCase = true)
                    ) {
                        if (level in 0..100) {
                            logLine("收到系统蓝牙电量广播：${dev.name ?: devAddr} -> $level%")
                            _state.update {
                                it.copy(
                                    genericBattery = level,
                                    genericBatterySource = "系统蓝牙实时上报",
                                )
                            }
                        }
                    }
                }
                BluetoothDevice.ACTION_ACL_CONNECTED,
                android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED,
                android.bluetooth.BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED,
                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    logLine("收到系统蓝牙变更事件：$action，自动刷新设备列表")
                    syncWithSystemBluetooth(context.applicationContext, allowSwitch = true)
                }
                BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val dev = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
                    } else {
                        @Suppress("DEPRECATION")
                        intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
                    }
                    val discAddr = dev?.address?.uppercase(Locale.US)
                    logLine("收到蓝牙断开事件：${dev?.name ?: discAddr}")
                    if (discAddr != null && _state.value.address.equals(discAddr, ignoreCase = true) && _state.value.isGenericHeadset) {
                        disconnect()
                    }
                    syncWithSystemBluetooth(context.applicationContext, allowSwitch = true)
                }
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val st = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    if (st == BluetoothAdapter.STATE_OFF) {
                        disconnect()
                    } else if (st == BluetoothAdapter.STATE_ON) {
                        syncWithSystemBluetooth(context.applicationContext, allowSwitch = true)
                    }
                }
            }
        }
    }

    fun init(context: Context) {
        val ctx = context.applicationContext
        appCtx = ctx
        if (!btReceiverRegistered) {
            btReceiverRegistered = true
            runCatching {
                val filter = android.content.IntentFilter().apply {
                    addAction(ACTION_BATTERY_LEVEL_CHANGED)
                    addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
                    addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
                    addAction(android.bluetooth.BluetoothA2dp.ACTION_CONNECTION_STATE_CHANGED)
                    addAction(android.bluetooth.BluetoothHeadset.ACTION_CONNECTION_STATE_CHANGED)
                    addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                    addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                }
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ctx.registerReceiver(btSystemReceiver, filter, Context.RECEIVER_EXPORTED)
                } else {
                    ctx.registerReceiver(btSystemReceiver, filter)
                }
            }
        }
        val lastAddr = ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getString(KEY_LAST_ADDR, "") ?: ""
        _state.update { s ->
            s.copy(
                address = s.address.ifEmpty { lastAddr },
                localRecordings = listLocalRecordings(ctx),
            )
        }
    }

    fun recordingsDir(context: Context? = appCtx): File {
        val base = context?.getExternalFilesDir("recordings") ?: File(context?.filesDir, "recordings")
        if (!base.exists()) base.mkdirs()
        return base
    }

    fun refreshLocalRecordings() {
        val ctx = appCtx ?: return
        _state.update { it.copy(localRecordings = listLocalRecordings(ctx)) }
    }

    fun renameLocalRecording(file: File, newBaseName: String): Result<File> {
        val clean = newBaseName.trim().replace(Regex("[\\\\/:*?\"<>|]+"), "_")
        if (clean.isEmpty()) return Result.failure(IllegalArgumentException("文件名不能为空"))
        val ext = file.extension.ifBlank { "ogg" }
        val finalName = if (clean.endsWith(".$ext", ignoreCase = true)) clean else "$clean.$ext"
        val target = File(file.parentFile, finalName)
        if (target.absolutePath == file.absolutePath) return Result.success(file)
        if (target.exists()) return Result.failure(IllegalStateException("已存在同名录音文件"))
        if (_state.value.playingFileName == file.name) {
            stopPlayback()
        }
        val ok = file.renameTo(target)
        return if (ok) {
            refreshLocalRecordings()
            Result.success(target)
        } else {
            Result.failure(RuntimeException("重命名失败"))
        }
    }

    fun deleteLocalRecording(file: File): Boolean {
        if (_state.value.playingFileName == file.name) {
            stopPlayback()
        }
        val ok = runCatching { file.delete() }.getOrDefault(false)
        refreshLocalRecordings()
        return ok
    }

    fun shareLocalRecording(context: Context, file: File): Result<Unit> = runCatching {
        val uri = androidx.core.content.FileProvider.getUriForFile(
            context,
            "${context.packageName}.logs",
            file,
        )
        val mime = when (file.extension.lowercase(Locale.US)) {
            "wav" -> "audio/wav"
            "mp3" -> "audio/mpeg"
            "m4a" -> "audio/mp4"
            else -> "audio/ogg"
        }
        val intent = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
            type = mime
            putExtra(android.content.Intent.EXTRA_STREAM, uri)
            putExtra(android.content.Intent.EXTRA_SUBJECT, file.name)
            addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val chooser = android.content.Intent.createChooser(intent, "分享录音：${file.name}").apply {
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(chooser)
    }

    private fun listLocalRecordings(ctx: Context): List<File> {
        val dir = recordingsDir(ctx)
        return (dir.listFiles()?.filter { it.isFile && (it.name.endsWith(".ogg") || it.name.endsWith(".wav")) }
            ?.sortedByDescending { it.lastModified() } ?: emptyList())
    }

    private fun logLine(msg: String) {
        Log.d(TAG, msg)
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { s ->
            val next = (s.logs + "[$ts] $msg").takeLast(120)
            s.copy(logs = next)
        }
    }

    private fun nextMateSeq(): Int {
        val s = mateSeq and 0x0F
        mateSeq = (mateSeq + 1) and 0x0F
        return s
    }

    private fun nextMsgId(): Int {
        f048MsgId = (f048MsgId + 1) and 0xFFFF
        if (f048MsgId == 0) f048MsgId = 1
        return f048MsgId
    }

    private fun buildMateFrame(cid: Int, cmd: Int, payload: ByteArray = ByteArray(0)): ByteArray {
        val seq = nextMateSeq()
        val plen = payload.size
        val out = ByteArrayOutputStream()
        out.write(seq)
        out.write(cid and 0xFF)
        out.write(0x01) // REQUEST
        out.write(0x00)
        if (cmd != 0) {
            out.write((plen + 2) and 0xFF)
            out.write(cmd and 0xFF)
        }
        out.write(plen and 0xFF)
        if (plen > 0) out.write(payload)
        return out.toByteArray()
    }

    // ------------------------------------------------------------------------
    // BLE 权限检查、扫描与连接
    // ------------------------------------------------------------------------

    fun hasBleConnectPermission(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_CONNECT) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun hasBleScanPermission(context: Context): Boolean =
        context.checkSelfPermission(android.Manifest.permission.BLUETOOTH_SCAN) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    fun missingBlePermissions(context: Context): Array<String> = buildList {
        if (!hasBleConnectPermission(context)) add(android.Manifest.permission.BLUETOOTH_CONNECT)
        if (!hasBleScanPermission(context)) add(android.Manifest.permission.BLUETOOTH_SCAN)
    }.toTypedArray()

    private fun isDeviceConnectedNow(dev: BluetoothDevice): Boolean {
        return runCatching {
            val m = dev.javaClass.getMethod("isConnected")
            (m.invoke(dev) as? Boolean) == true
        }.getOrDefault(false)
    }

    /**
     * 查找已配对与当前正在连接的全部蓝牙耳机：
     * 排序优先级：① 当前系统正在连接的设备 → ② 已配对 FIIL 耳机 → ③ 其他已配对蓝牙设备（不漏掉非标准 BluetoothClass 耳机）。
     */
    fun findPairedFiilDevices(context: Context): List<ScannedBleDevice> {
        if (!hasBleConnectPermission(context)) return emptyList()
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return emptyList()
        val adapter = bm.adapter ?: return emptyList()
        val connectedNow = LinkedHashMap<String, ScannedBleDevice>()
        val fiilPaired = LinkedHashMap<String, ScannedBleDevice>()
        val otherPaired = LinkedHashMap<String, ScannedBleDevice>()

        val activeAudioAddresses = runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager
            am?.getDevices(android.media.AudioManager.GET_DEVICES_OUTPUTS)
                ?.filter {
                    it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                        it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == android.media.AudioDeviceInfo.TYPE_BLE_HEADSET
                }
                ?.mapNotNull { it.address?.uppercase(Locale.US)?.takeIf { a -> a.length == 17 } }
                ?.toSet()
                ?: emptySet()
        }.getOrDefault(emptySet())

        fun isLikelyNonHeadset(dev: BluetoothDevice, name: String): Boolean {
            val major = runCatching { dev.bluetoothClass?.majorDeviceClass }.getOrNull()
            if (major == android.bluetooth.BluetoothClass.Device.Major.AUDIO_VIDEO) return false
            return major == android.bluetooth.BluetoothClass.Device.Major.COMPUTER ||
                major == android.bluetooth.BluetoothClass.Device.Major.PHONE ||
                major == android.bluetooth.BluetoothClass.Device.Major.IMAGING ||
                major == android.bluetooth.BluetoothClass.Device.Major.PERIPHERAL ||
                major == android.bluetooth.BluetoothClass.Device.Major.WEARABLE ||
                name.contains("Mouse", ignoreCase = true) ||
                name.contains("Keyboard", ignoreCase = true) ||
                name.contains("Watch", ignoreCase = true) ||
                name.contains("Band", ignoreCase = true) ||
                name.contains("手环", ignoreCase = true) ||
                name.contains("手表", ignoreCase = true)
        }

        fun classifyAndAdd(dev: BluetoothDevice, forceConnected: Boolean) {
            val addr = dev.address?.uppercase(Locale.US) ?: return
            val name = dev.name?.trim().orEmpty()
            val isFiil = name.contains("FIIL", ignoreCase = true) || FIIL_OUIS.any { addr.startsWith(it) }
            val isActiveAudio = addr in activeAudioAddresses
            if (!isFiil && !isActiveAudio && isLikelyNonHeadset(dev, name)) return
            val active = isActiveAudio || forceConnected || isDeviceConnectedNow(dev)

            val displayBase = if (isFiil) name.removePrefix("LE-").ifBlank { "FIIL GS Links" } else name.ifBlank { addr }
            val tag = when {
                active && isFiil -> "当前在连 · FIIL"
                active -> "当前在连 · 通用蓝牙"
                isFiil -> "已配对 · FIIL"
                else -> "已配对 · 通用蓝牙"
            }
            val rssiRank = when {
                isActiveAudio -> -20
                active -> -35
                else -> -55
            }
            val item = ScannedBleDevice(addr, "$displayBase · $tag", rssiRank, isFiil)
            when {
                active -> {
                    connectedNow[addr] = item
                    fiilPaired.remove(addr)
                    otherPaired.remove(addr)
                }
                isFiil -> if (!connectedNow.containsKey(addr)) fiilPaired[addr] = item
                else -> if (!connectedNow.containsKey(addr)) otherPaired[addr] = item
            }
        }

        runCatching {
            bm.getConnectedDevices(BluetoothProfile.GATT).forEach { dev ->
                classifyAndAdd(dev, forceConnected = true)
            }
        }
        runCatching {
            adapter.bondedDevices?.forEach { dev ->
                classifyAndAdd(dev, forceConnected = false)
            }
        }
        val activeSorted = connectedNow.values.sortedByDescending { it.rssi }
        return activeSorted + fiilPaired.values.toList() + otherPaired.values.toList()
    }

    /**
     * 同步手机当前系统蓝牙状态：
     * - 刷新已配对/在连设备列表
     * - 若检测到手机当前正在连接的新耳机，自动切换过去（FIIL 走满血直连，其他品牌走通用蓝牙模式）
     */
    fun syncWithSystemBluetooth(context: Context, allowSwitch: Boolean = true) {
        init(context)
        if (!hasBleConnectPermission(context)) return
        val devices = findPairedFiilDevices(context)
        _state.update { it.copy(scannedDevices = devices) }
        if (!allowSwitch) return

        val activeDevice = devices.firstOrNull { it.name.contains("当前在连") }
        if (activeDevice != null) {
            val cur = _state.value
            val sameAddr = cur.address.equals(activeDevice.address, ignoreCase = true)
            if (cur.connected && sameAddr) {
                // 已连同一设备：若为通用蓝牙，顺手刷新一次标准电量与 A2DP/HFP 连接态
                if (cur.isGenericHeadset) {
                    refreshGenericStatus(context)
                }
                return
            }
            if (cur.connecting && sameAddr) return
            logLine("检测到系统当前在连耳机：${activeDevice.name} (${activeDevice.address})，自动切换")
            if (activeDevice.isFiil) {
                connect(context, activeDevice.address)
            } else {
                connectGeneric(context, activeDevice.address, activeDevice.name)
            }
        }
    }

    private fun readStandardBtBattery(dev: BluetoothDevice): Int? = runCatching {
        val m = dev.javaClass.getMethod("getBatteryLevel")
        val v = m.invoke(dev) as? Int ?: -1
        if (v in 0..100) v else null
    }.getOrNull()

    /**
     * 刷新通用蓝牙耳机的真实电量与 A2DP/HFP 协议连接状态：
     * 1) 读取系统 BluetoothDevice.getBatteryLevel()（融合 HFP AT 与 BLE BAS）；
     * 2) 探测 A2DP（媒体音频）与 HEADSET（通话音频）真实在连态；
     * 3) 若系统尚未读到电量，1.5s / 3.5s 补读两次并在必要时做一次轻量标准 BLE 电池服务 (0x180F/0x2A19) 探测。
     */
    fun refreshGenericStatus(context: Context, probeBasFallback: Boolean = false) {
        if (!hasBleConnectPermission(context)) return
        val cur = _state.value
        if (!cur.connected || !cur.isGenericHeadset || cur.address.isBlank()) return
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager ?: return
        val adapter = bm.adapter ?: return
        val dev = runCatching { adapter.getRemoteDevice(cur.address) }.getOrNull() ?: return
        val token = connectToken

        // 1. 立即同步读取系统标准电量
        val batNow = readStandardBtBattery(dev)
        if (batNow != null) {
            _state.update {
                it.copy(
                    genericBattery = batNow,
                    genericBatterySource = if (it.genericBatterySource.isBlank()) "系统蓝牙 HFP/BLE" else it.genericBatterySource,
                )
            }
            logLine("通用蓝牙电量刷新：${cur.deviceName} = $batNow%")
        }

        // 2. 探测 A2DP / HFP 协议连接状态
        queryProfileConnectionForDevice(context.applicationContext, adapter, BluetoothProfile.A2DP, cur.address, token) { on ->
            _state.update { it.copy(a2dpConnected = on) }
        }
        queryProfileConnectionForDevice(context.applicationContext, adapter, BluetoothProfile.HEADSET, cur.address, token) { on ->
            _state.update { it.copy(hfpConnected = on) }
        }

        // 3. 延迟补读（HFP 连接后 AT 电量上报常延迟 1~3 秒）+ 可选标准 BLE BAS 0x180F 探测
        if (batNow == null) {
            ioExec.execute {
                for (delayMs in listOf(1500L, 2000L)) {
                    Thread.sleep(delayMs)
                    if (connectToken != token) return@execute
                    val retryBat = readStandardBtBattery(dev)
                    if (retryBat != null) {
                        logLine("延迟复读系统蓝牙电量成功：${cur.deviceName} = $retryBat%")
                        _state.update {
                            it.copy(
                                genericBattery = retryBat,
                                genericBatterySource = "系统蓝牙 HFP/BLE",
                            )
                        }
                        return@execute
                    }
                }
                if (probeBasFallback && connectToken == token && _state.value.genericBattery == null) {
                    probeStandardBleBatteryService(context.applicationContext, dev, token)
                }
            }
        }
    }

    private fun queryProfileConnectionForDevice(
        ctx: Context,
        adapter: BluetoothAdapter,
        profile: Int,
        targetAddr: String,
        token: Long,
        onResult: (Boolean) -> Unit,
    ) {
        runCatching {
            adapter.getProfileProxy(
                ctx,
                object : BluetoothProfile.ServiceListener {
                    override fun onServiceConnected(p: Int, proxy: BluetoothProfile) {
                        val connected = runCatching {
                            proxy.connectedDevices.any { it.address.equals(targetAddr, ignoreCase = true) }
                        }.getOrDefault(false)
                        if (connectToken == token) {
                            onResult(connected)
                        }
                        runCatching { adapter.closeProfileProxy(p, proxy) }
                    }

                    override fun onServiceDisconnected(p: Int) = Unit
                },
                profile,
            )
        }
    }

    /**
     * 标准 BLE GATT Battery Service (0x180F / 0x2A19) 轻量一次性探测：
     * 仅在系统 getBatteryLevel() 返回 -1 时尝试一次，读完立刻断开关闭 GATT，5 秒超时保护，绝不干扰音频播放。
     */
    private fun probeStandardBleBatteryService(ctx: Context, dev: BluetoothDevice, token: Long) {
        if (!hasBleConnectPermission(ctx)) return
        logLine("尝试标准 BLE 电池服务 (0x180F) 一次性读取：${dev.address}")
        val done = java.util.concurrent.atomic.AtomicBoolean(false)
        var probeGatt: BluetoothGatt? = null
        fun finish() {
            if (done.compareAndSet(false, true)) {
                runCatching { probeGatt?.disconnect() }
                runCatching { probeGatt?.close() }
                probeGatt = null
            }
        }
        val cb = object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
                if (newState == BluetoothProfile.STATE_CONNECTED && connectToken == token) {
                    runCatching { g.discoverServices() }.onFailure { finish() }
                } else {
                    finish()
                }
            }

            override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
                if (status != BluetoothGatt.GATT_SUCCESS || connectToken != token) {
                    finish()
                    return
                }
                val basChar = g.getService(UUID_BAS_SERVICE)?.getCharacteristic(UUID_BAS_LEVEL)
                if (basChar == null) {
                    logLine("设备未暴露标准 BLE 电池服务 (0x180F)")
                    finish()
                    return
                }
                val ok = runCatching { g.readCharacteristic(basChar) }.getOrDefault(false)
                if (!ok) finish()
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                value: ByteArray,
                status: Int,
            ) {
                if (status == BluetoothGatt.GATT_SUCCESS && value.isNotEmpty() && connectToken == token) {
                    val pct = value[0].toInt() and 0xFF
                    if (pct in 0..100) {
                        logLine("通过标准 BLE 电池服务 (0x180F) 读到电量：$pct%")
                        _state.update {
                            it.copy(
                                genericBattery = pct,
                                genericBatterySource = "标准 BLE 电池服务",
                            )
                        }
                    }
                }
                finish()
            }

            @Deprecated("Deprecated in API 33")
            override fun onCharacteristicRead(
                g: BluetoothGatt,
                characteristic: BluetoothGattCharacteristic,
                status: Int,
            ) {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    @Suppress("DEPRECATION")
                    val v = characteristic.value ?: ByteArray(0)
                    onCharacteristicRead(g, characteristic, v, status)
                }
            }
        }
        probeGatt = runCatching {
            dev.connectGatt(ctx, false, cb, BluetoothDevice.TRANSPORT_LE)
        }.getOrNull()
        if (probeGatt == null) {
            finish()
            return
        }
        Thread {
            Thread.sleep(5000)
            finish()
        }.apply { name = "BasProbeTimeout"; isDaemon = true; start() }
    }

    // ------------------------------------------------------------------------
    // 系统级通用音频操控（对所有品牌蓝牙耳机 100% 生效）
    // ------------------------------------------------------------------------

    fun dispatchSystemMediaKey(context: Context, keyCode: Int) {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return
        val now = android.os.SystemClock.uptimeMillis()
        runCatching {
            am.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_DOWN, keyCode, 0))
            am.dispatchMediaKeyEvent(android.view.KeyEvent(now, now, android.view.KeyEvent.ACTION_UP, keyCode, 0))
        }
    }

    fun getMediaVolumePercent(context: Context): Int {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return 50
        val max = am.getStreamMaxVolume(android.media.AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(android.media.AudioManager.STREAM_MUSIC).coerceIn(0, max)
        return (cur * 100) / max
    }

    fun adjustMediaVolume(context: Context, raise: Boolean): Int {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? android.media.AudioManager ?: return 50
        val dir = if (raise) android.media.AudioManager.ADJUST_RAISE else android.media.AudioManager.ADJUST_LOWER
        runCatching {
            am.adjustStreamVolume(
                android.media.AudioManager.STREAM_MUSIC,
                dir,
                android.media.AudioManager.FLAG_SHOW_UI,
            )
        }
        return getMediaVolumePercent(context)
    }

    fun openSystemBluetoothSettings(context: Context) {
        runCatching {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_BLUETOOTH_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
        }
    }

    fun openSystemAudioEffects(context: Context): Boolean {
        val eqIntent = android.content.Intent(android.media.audiofx.AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
            putExtra(android.media.audiofx.AudioEffect.EXTRA_PACKAGE_NAME, context.packageName)
            putExtra(android.media.audiofx.AudioEffect.EXTRA_CONTENT_TYPE, android.media.audiofx.AudioEffect.CONTENT_TYPE_MUSIC)
            addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val launched = runCatching {
            context.startActivity(eqIntent)
            true
        }.getOrDefault(false)
        if (launched) return true
        return runCatching {
            context.startActivity(
                android.content.Intent(android.provider.Settings.ACTION_SOUND_SETTINGS)
                    .addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            true
        }.getOrDefault(false)
    }

    fun connectGeneric(context: Context, address: String, displayName: String? = null) {
        init(context)
        if (!hasBleConnectPermission(context)) {
            _state.update { it.copy(statusText = "缺少「附近设备」蓝牙权限，请授权后重试") }
            return
        }
        disconnect()
        val myToken = ++connectToken
        val upperAddr = address.uppercase(Locale.US)
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val dev = runCatching { bm?.adapter?.getRemoteDevice(upperAddr) }.getOrNull()
        val cleanName = (displayName ?: dev?.name ?: "通用蓝牙耳机")
            .substringBefore(" · ")
            .ifBlank { "通用蓝牙耳机" }
        val bat = dev?.let { readStandardBtBattery(it) }
        logLine("已切换至通用蓝牙配置：$cleanName ($upperAddr) 系统电量=${bat?.let { "$it%" } ?: "未上报"}")
        _state.update {
            it.copy(
                connected = true,
                isGenericHeadset = true,
                earType = -1,
                genericBattery = bat,
                genericBatterySource = if (bat != null) "系统蓝牙 HFP/BLE" else "",
                connecting = false,
                address = upperAddr,
                deviceName = cleanName,
                firmware = "通用蓝牙",
                statusText = "已连接通用蓝牙耳机 · 已切换至通用配置页",
            )
        }
        if (connectToken == myToken) {
            refreshGenericStatus(context, probeBasFallback = true)
        }
    }

    /**
     * 启动时自动同步手机当前系统正在连接的耳机：
     * - 优先自动切换至当前真正在连的蓝牙耳机（无论 FIIL 还是其他品牌）
     * - 若当前没有任何在连耳机，再尝试回连上次连过的 FIIL 耳机
     */
    fun autoConnectIfPossible(context: Context) {
        init(context)
        if (!hasBleConnectPermission(context)) return
        syncWithSystemBluetooth(context, allowSwitch = true)
        if (_state.value.connected || _state.value.connecting) return
        val pairedFiil = _state.value.scannedDevices.firstOrNull { it.isFiil }
        val targetAddr = pairedFiil?.address ?: _state.value.address
        if (targetAddr.isNotBlank()) {
            logLine("自动连接已配对 FIIL 耳机：$targetAddr")
            connect(context, targetAddr)
        }
    }

    fun startScan(context: Context) {
        init(context)
        if (!hasBleScanPermission(context) || !hasBleConnectPermission(context)) {
            _state.update { it.copy(scanning = false, statusText = "缺少「附近设备」蓝牙权限，请授权后重试") }
            logLine("扫描被拦截：缺少 BLUETOOTH_SCAN / BLUETOOTH_CONNECT 权限")
            return
        }
        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        val scanner = adapter?.bluetoothLeScanner
        if (adapter == null || !adapter.isEnabled || scanner == null) {
            _state.update { it.copy(statusText = "请先打开手机蓝牙并授予蓝牙权限") }
            return
        }
        stopScan(context)
        scanMap.clear()
        // 把已配对设备中的 FIIL 与其他品牌蓝牙耳机预置进列表
        findPairedFiilDevices(context).forEach { dev ->
            scanMap[dev.address] = dev
        }
        _state.update {
            it.copy(
                scanning = true,
                scannedDevices = scanMap.values.toList(),
                statusText = "正在扫描 BLE 设备（8 秒）…",
            )
        }
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val dev = result.device ?: return
                val addr = dev.address?.uppercase(Locale.US) ?: return
                val name = result.scanRecord?.deviceName ?: dev.name ?: ""
                val isFiil = name.contains("FIIL", ignoreCase = true) || FIIL_OUIS.any { addr.startsWith(it) }
                val label = name.ifEmpty { if (isFiil) "FIIL 设备" else "(无名设备)" }
                scanMap[addr] = ScannedBleDevice(addr, label, result.rssi, isFiil)
                val sorted = scanMap.values.sortedWith(compareByDescending<ScannedBleDevice> { it.isFiil }.thenByDescending { it.rssi })
                _state.update { it.copy(scannedDevices = sorted) }
            }
        }
        scanCallback = cb
        runCatching {
            scanner.startScan(null, ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(), cb)
        }.onFailure { e ->
            _state.update { it.copy(scanning = false, statusText = "扫描失败：${e.message}") }
            return
        }
        ioExec.execute {
            Thread.sleep(8000)
            stopScan(context)
        }
    }

    fun stopScan(context: Context? = appCtx) {
        val ctx = context ?: return
        val cb = scanCallback ?: return
        scanCallback = null
        runCatching {
            val bm = ctx.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            bm?.adapter?.bluetoothLeScanner?.stopScan(cb)
        }
        _state.update {
            it.copy(
                scanning = false,
                statusText = if (it.connected) it.statusText else "扫描结束，发现 ${it.scannedDevices.size} 个设备",
            )
        }
    }

    fun connect(context: Context, rawAddress: String) {
        init(context)
        if (!hasBleConnectPermission(context)) {
            _state.update { it.copy(connecting = false, connected = false, statusText = "缺少「附近设备」蓝牙连接权限，请授权后重试") }
            logLine("连接被拦截：缺少 BLUETOOTH_CONNECT 权限")
            return
        }
        stopScan(context)
        val cleaned = rawAddress.uppercase(Locale.US).filter { it in '0'..'9' || it in 'A'..'F' }
        if (cleaned.length != 12) {
            _state.update { it.copy(statusText = "BLE 地址格式不正确（需 12 位十六进制）") }
            return
        }
        val addr = cleaned.chunked(2).joinToString(":")
        disconnect()

        val bm = context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val adapter = bm?.adapter
        if (adapter == null || !adapter.isEnabled) {
            _state.update { it.copy(statusText = "蓝牙未开启") }
            return
        }
        val device = runCatching { adapter.getRemoteDevice(addr) }.getOrNull()
        if (device == null) {
            _state.update { it.copy(statusText = "无法解析地址：$addr") }
            return
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_LAST_ADDR, addr).apply()
        val myToken = ++connectToken
        val guessedName = runCatching { device.name?.trim().orEmpty() }.getOrDefault("")
        val guessedEarType = moe.chenxy.fiilpods.pods.FiilModels.earTypeOfName(guessedName).takeIf { it > 0 } ?: 48
        _state.update {
            it.copy(
                connecting = true,
                connected = false,
                isGenericHeadset = false,
                earType = guessedEarType,
                address = addr,
                deviceName = guessedName.ifBlank { "FIIL 耳机" },
                statusText = "正在连接 $addr …",
            )
        }
        logLine("连接 $addr (earType=$guessedEarType) …")

        val preferSpp = !addr.startsWith("FF:")
        if (preferSpp) {
            ioExec.execute {
                connectViaRfcommOrFallbackBle(context.applicationContext, adapter, device, addr, myToken)
            }
        } else {
            connectViaBleGatt(context.applicationContext, device, addr, myToken)
        }
    }

    /**
     * 与原版 FIIL+ 安卓端完全一致的连接方式：
     * 耳机已通过经典蓝牙连着手机时，直接走自定义 SPP RFCOMM UUID (d52b47bc-2dea-42c4-b26d-20252fceeeb3)，
     * 无需断开音频、无需暂停播放，0.5 秒内秒连且同时承载 Mate 控制帧与 0x55AA 录音流；
     * 若 SPP 建连失败再自动回退 BLE GATT。
     */
    private fun connectViaRfcommOrFallbackBle(
        ctx: Context,
        adapter: android.bluetooth.BluetoothAdapter,
        device: BluetoothDevice,
        addr: String,
        token: Long,
    ) {
        logLine("尝试原厂 SPP RFCOMM 连接 ($addr) …")
        runCatching { adapter.cancelDiscovery() }
        var sock: android.bluetooth.BluetoothSocket? = null
        var lastErr: Throwable? = null
        for (secure in listOf(true, false)) {
            if (connectToken != token) return
            try {
                val s = if (secure) {
                    device.createRfcommSocketToServiceRecord(UUID_FIIL_SPP)
                } else {
                    device.createInsecureRfcommSocketToServiceRecord(UUID_FIIL_SPP)
                }
                s.connect()
                sock = s
                break
            } catch (e: Throwable) {
                lastErr = e
                runCatching { sock?.close() }
                sock = null
            }
        }

        if (connectToken != token) {
            runCatching { sock?.close() }
            return
        }

        if (sock != null) {
            rfcommSocket = sock
            rfcommOut = sock.outputStream
            val input = sock.inputStream
            _state.update {
                it.copy(
                    connected = true,
                    connecting = false,
                    address = addr,
                    statusText = "已通过经典蓝牙 SPP 连接，正在同步状态…",
                )
            }
            logLine("SPP RFCOMM 已连通 ($addr)，启动读线程与 setUnlock 握手")

            val reader = Thread {
                val buf = ByteArray(4096)
                try {
                    while (connectToken == token && sock.isConnected) {
                        val n = input.read(buf)
                        if (n <= 0) break
                        onRxBytes(buf.copyOf(n))
                    }
                } catch (e: Throwable) {
                    if (connectToken == token) logLine("SPP 读通道断开：${e.message}")
                } finally {
                    if (connectToken == token) {
                        disconnect()
                    }
                }
            }.apply {
                name = "F048SppReader"
                isDaemon = true
                start()
            }
            rfcommReadThread = reader
            runInitialHandshake()
            return
        }

        logLine("SPP RFCOMM 连接未成功（${lastErr?.message}），回退 BLE GATT …")
        val bleAddr = if (addr.startsWith("B0:F1:A3")) "FF" + addr.substring(2) else addr
        val bleDev = runCatching { adapter.getRemoteDevice(bleAddr) }.getOrNull() ?: device
        connectViaBleGatt(ctx, bleDev, bleAddr, token)
    }

    private fun connectViaBleGatt(ctx: Context, device: BluetoothDevice, addr: String, token: Long) {
        if (connectToken != token) return
        logLine("尝试 BLE GATT 连接 ($addr) …")
        gatt = try {
            device.connectGatt(ctx, false, gattCallback, BluetoothDevice.TRANSPORT_LE)
        } catch (se: SecurityException) {
            _state.update { it.copy(connecting = false, connected = false, statusText = "蓝牙连接权限被系统拒绝，请在系统设置中开启「附近设备」权限") }
            logLine("connectGatt SecurityException: ${se.message}")
            null
        } catch (e: Throwable) {
            _state.update { it.copy(connecting = false, connected = false, statusText = "连接异常：${e.message}") }
            logLine("connectGatt 异常: ${e.message}")
            null
        }
        // 10 秒建连超时保护，避免永远停留在「正在连接」
        Thread {
            Thread.sleep(10_000)
            if (connectToken == token && _state.value.connecting && !_state.value.connected) {
                logLine("BLE GATT 连接超时（10s），自动取消")
                disconnect()
                _state.update { it.copy(statusText = "连接超时 · 请确认耳机已开盖并连上手机蓝牙后重试") }
            }
        }.apply { isDaemon = true; start() }
    }

    fun disconnect() {
        connectToken++
        f048Inited = false
        downloadingFile = null
        writeChar = null
        rfcommOut = null
        runCatching { rfcommReadThread?.interrupt() }
        rfcommReadThread = null
        runCatching { rfcommSocket?.close() }
        rfcommSocket = null
        synchronized(rxLock) {
            rx55aaBuf = ByteArray(0)
            rxMateBuf = ByteArray(0)
            reassembler.clear()
        }
        runCatching {
            gatt?.disconnect()
            gatt?.close()
        }
        gatt = null
        _state.update {
            it.copy(
                connected = false,
                isGenericHeadset = false,
                earType = -1,
                genericBattery = null,
                genericBatterySource = "",
                a2dpConnected = false,
                hfpConnected = false,
                connecting = false,
                deviceName = "",
                firmware = "",
                batteryLeft = null,
                batteryRight = null,
                batteryCase = null,
                lowLatency = null,
                multipoint = null,
                toneVolume = null,
                eqState = F048RecordingProtocol.F048EqState(),
                touchKeys = emptyMap(),
                surplusLeftMin = null,
                surplusRightMin = null,
                storageMode = null,
                pilotLamp = null,
                callAutoRecord = null,
                liveRecording = false,
                recordingStatus = "空闲",
                downloadProgress = "",
                deviceFiles = emptyList(),
                statusText = "未连接",
            )
        }
    }

    private val gattCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                logLine("GATT 已建连，请求 MTU 512 …")
                _state.update { it.copy(statusText = "已建连，协商 MTU 与服务…") }
                g.requestMtu(512)
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                logLine("GATT 已断开 (status=$status)")
                f048Inited = false
                writeChar = null
                _state.update {
                    it.copy(
                        connected = false,
                        connecting = false,
                        liveRecording = false,
                        statusText = "已断开 (status=$status)",
                    )
                }
                runCatching { g.close() }
                if (gatt === g) gatt = null
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            logLine("MTU=$mtu (status=$status)，开始发现服务…")
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) {
                logLine("发现服务失败 status=$status")
                disconnect()
                return
            }
            val svc = g.getService(UUID_SERVICE)
            val wChar = svc?.getCharacteristic(UUID_WRITE)
            val nChar = svc?.getCharacteristic(UUID_NOTIFY)
            if (wChar == null || nChar == null) {
                logLine("未找到 F048 GATT 服务 0000fdb3 (ff17/ff18)")
                _state.update { it.copy(connecting = false, statusText = "未找到 FIIL GATT 服务（请确认使用 FF: 开头的 BLE 地址）") }
                disconnect()
                return
            }
            writeChar = wChar
            g.setCharacteristicNotification(nChar, true)
            val cccd = nChar.getDescriptor(UUID_CCCD)
            if (cccd != null) {
                runCatching {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        g.writeDescriptor(cccd, BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE)
                    } else {
                        @Suppress("DEPRECATION")
                        cccd.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                        @Suppress("DEPRECATION")
                        g.writeDescriptor(cccd)
                    }
                }
            }
            _state.update { it.copy(connected = true, connecting = false, statusText = "已连接，正在握手同步…") }
            logLine("Notify 已订阅，开始 setUnlock 握手")
            ioExec.execute { runInitialHandshake() }
        }

        @Deprecated("Deprecated in API 33")
        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                @Suppress("DEPRECATION")
                val bytes = characteristic.value ?: return
                onRxBytes(bytes)
            }
        }

        override fun onCharacteristicChanged(
            g: BluetoothGatt,
            characteristic: BluetoothGattCharacteristic,
            value: ByteArray,
        ) {
            onRxBytes(value)
        }
    }

    private fun sendRaw(label: String, frame: ByteArray, delayMs: Long = 35L) {
        writeExec.execute {
            val out = rfcommOut
            if (out != null) {
                val ok = runCatching {
                    out.write(frame)
                    out.flush()
                    true
                }.getOrDefault(false)
                if (!ok) logLine("SPP TX 失败: $label")
                if (delayMs > 0) Thread.sleep(delayMs)
                return@execute
            }
            val g = gatt ?: return@execute
            val c = writeChar ?: return@execute
            val writeType = if ((c.properties and BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE) != 0) {
                BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            } else {
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
            }
            val code = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    g.writeCharacteristic(c, frame, writeType)
                } else {
                    @Suppress("DEPRECATION")
                    c.writeType = writeType
                    @Suppress("DEPRECATION")
                    c.value = frame
                    @Suppress("DEPRECATION")
                    if (g.writeCharacteristic(c)) 0 else -1
                }
            }.getOrDefault(-2)
            if (code != 0) logLine("BLE TX 失败($code): $label")
            if (delayMs > 0) Thread.sleep(delayMs)
        }
    }

    private fun runInitialHandshake() {
        Thread.sleep(350)
        // setUnlock: 00 27 01 00 04 FF 02 02 34
        sendRaw("setUnlock", buildMateFrame(39, 0xFF, byteArrayOf(0x02, 0x34)), 400)
        queryAllStates()
    }

    fun queryAllStates() {
        ioExec.execute {
            val list = listOf(
                "GET_VERSION" to buildMateFrame(39, 2),
                "GET_DEVICE_NAME" to buildMateFrame(39, 3),
                "GET_BATTERY" to buildMateFrame(39, 1),
                "GET_EQ" to buildMateFrame(39, 4),
                "GET_KEY" to buildMateFrame(39, 5),
                "GET_LOW_LATENCY" to buildMateFrame(39, 8),
                "GET_MULTIPOINT" to buildMateFrame(39, 128),
                "GET_TONE" to buildMateFrame(39, 130),
                "F048_GET_SURPLUS" to buildMateFrame(3, 2),
                "F048_GET_STORAGE" to buildMateFrame(3, 6),
                "F048_GET_PILOT_LAMP" to buildMateFrame(3, 16),
                "F048_GET_CALL_AUTO" to buildMateFrame(3, 17),
                "F048_GET_AUDIO_STATE" to buildMateFrame(3, 1),
            )
            for ((lbl, fr) in list) {
                if (!_state.value.connected) return@execute
                sendRaw(lbl, fr, 180)
            }
        }
    }

    // ------------------------------------------------------------------------
    // 控制指令（写入 + 回读）
    // ------------------------------------------------------------------------

    fun setLowLatency(on: Boolean) {
        sendRaw("SET_LOW_LATENCY", buildMateFrame(37, 0, byteArrayOf(if (on) 1 else 0)), 250)
        sendRaw("GET_LOW_LATENCY", buildMateFrame(39, 8), 100)
    }

    fun setMultipoint(on: Boolean) {
        sendRaw("SET_MULTIPOINT", buildMateFrame(1, 1, byteArrayOf(if (on) 1 else 0)), 200)
        _state.update { it.copy(statusText = "已切换蓝牙畅连，耳机可能会短暂重连…") }
    }

    fun setToneVolume(level: Int) {
        sendRaw("SET_TONE", buildMateFrame(1, 3, byteArrayOf((level and 0xFF).toByte())), 250)
        sendRaw("GET_TONE", buildMateFrame(39, 130), 100)
    }

    fun setEq(eqState: F048RecordingProtocol.F048EqState) {
        sendRaw("SET_EQ", buildMateFrame(32, 0, eqState.toBytes()), 250)
        sendRaw("GET_EQ", buildMateFrame(39, 4), 100)
    }

    fun setTouchKey(keyIndex: Int, actionId: Int) {
        sendRaw("SET_KEY", buildMateFrame(34, keyIndex, byteArrayOf((actionId and 0xFF).toByte())), 250)
        sendRaw("GET_KEY", buildMateFrame(39, 5), 100)
    }

    fun setStorageMode(mode: Int) {
        sendRaw("SET_STORAGE", buildMateFrame(2, 6, byteArrayOf((mode and 0xFF).toByte())), 250)
        sendRaw("GET_STORAGE", buildMateFrame(3, 6), 100)
    }

    fun setPilotLamp(on: Boolean) {
        sendRaw("SET_PILOT_LAMP", buildMateFrame(2, 16, byteArrayOf(if (on) 1 else 0)), 250)
        sendRaw("GET_PILOT_LAMP", buildMateFrame(3, 16), 100)
    }

    fun setCallAutoRecord(on: Boolean) {
        sendRaw("SET_CALL_AUTO", buildMateFrame(2, 17, byteArrayOf(if (on) 1 else 0)), 250)
        sendRaw("GET_CALL_AUTO", buildMateFrame(3, 17), 100)
    }

    fun sendMedia(action: String) {
        val frame = when (action) {
            "play", "play_pause" -> buildMateFrame(33, 2)
            "pause" -> buildMateFrame(33, 3)
            "prev" -> buildMateFrame(33, 4)
            "next" -> buildMateFrame(33, 5)
            "vol_up" -> buildMateFrame(33, 1, byteArrayOf(1))
            "vol_down" -> buildMateFrame(33, 1, byteArrayOf(0))
            else -> return
        }
        sendRaw("MEDIA_$action", frame, 80)
    }

    fun deleteAllEarbudRecordings() {
        sendRaw("F048_DELETE_ALL", buildMateFrame(2, 5, byteArrayOf(0x02)), 300)
        sendRaw("F048_GET_SURPLUS", buildMateFrame(3, 2), 150)
        _state.update { it.copy(deviceFiles = emptyList(), statusText = "已发送清空耳机录音指令") }
    }

    fun factoryReset() {
        sendRaw("SET_RESET", buildMateFrame(36, 0), 200)
    }

    // ------------------------------------------------------------------------
    // F048 0x55AA 实时录音 & 板载文件拉取/下载
    // ------------------------------------------------------------------------

    private fun ensure55aaHandshake() {
        if (f048Inited) return
        sendRaw("F048_55AA_INIT", F048RecordingProtocol.build55aaHandshake(nextMsgId()), 350)
        f048Inited = true
    }

    fun setLiveFilePrefix(prefix: String) {
        val clean = prefix.trim().replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
        if (clean.isNotEmpty()) liveFilePrefix = clean
    }

    fun startLiveRecord(filePrefix: String = "f048_live") {
        setLiveFilePrefix(filePrefix)
        _state.update { it.copy(lastSavedLiveFile = null) }
        ioExec.execute {
            ensure55aaHandshake()
            liveBuf.reset()
            liveLastEmitMs = 0L
            sendRaw("F048_START_RECORD", F048RecordingProtocol.buildStartRecord(nextMsgId()), 100)
        }
    }

    fun stopLiveRecord() {
        ioExec.execute {
            ensure55aaHandshake()
            sendRaw("F048_STOP_RECORD", F048RecordingProtocol.buildStopRecord(nextMsgId()), 100)
        }
    }

    fun refreshDeviceFileList() {
        ioExec.execute {
            ensure55aaHandshake()
            _state.update { it.copy(deviceFiles = emptyList(), downloadProgress = "正在拉取左右耳文件列表…") }
            for (ch in listOf(1, 2)) {
                val latch = CountDownLatch(1)
                fileListLatch = latch
                sendRaw("F048_LIST(ch=$ch)", F048RecordingProtocol.buildGetFileList(ch, nextMsgId()), 60)
                latch.await(2500, TimeUnit.MILLISECONDS)
                Thread.sleep(200)
            }
            val cnt = _state.value.deviceFiles.size
            _state.update {
                it.copy(downloadProgress = if (cnt > 0) "共找到 $cnt 条耳机板载录音" else "耳机板载存储暂无录音文件")
            }
        }
    }

    fun downloadDeviceFile(file: F048RecordingProtocol.DeviceAudioFile) {
        ioExec.execute {
            ensure55aaHandshake()
            downloadingFile = file
            dlBuf.reset()
            _state.update { it.copy(downloadProgress = "请求下载 ${file.name} …") }
            sendRaw("F048_DL(${file.name})", F048RecordingProtocol.buildDownloadFile(file, nextMsgId()), 60)
        }
    }

    // ------------------------------------------------------------------------
    // 接收与解析（混合 0x55AA + Mate 流）
    // ------------------------------------------------------------------------

    private fun onRxBytes(chunk: ByteArray) {
        val inners: List<ByteArray>
        val mateBytes: ByteArray
        synchronized(rxLock) {
            val combined = rx55aaBuf + chunk
            val (extracted, non55aa) = F048RecordingProtocol.extract55aaFromBuffer(combined)
            inners = extracted
            val idx = findSubArray(non55aa, F048RecordingProtocol.HEADER_55AA)
            if (idx >= 0) {
                mateBytes = non55aa.copyOfRange(0, idx)
                rx55aaBuf = non55aa.copyOfRange(idx, non55aa.size)
            } else {
                mateBytes = non55aa
                rx55aaBuf = ByteArray(0)
            }
        }
        for (inner in inners) handle55aaInner(inner)
        if (mateBytes.isNotEmpty()) handleMateBytes(mateBytes)
    }

    private fun findSubArray(haystack: ByteArray, needle: ByteArray): Int {
        outer@ for (i in 0..(haystack.size - needle.size)) {
            for (j in needle.indices) {
                if (haystack[i + j] != needle[j]) continue@outer
            }
            return i
        }
        return -1
    }

    private fun handle55aaInner(inner: ByteArray) {
        val parsed = F048RecordingProtocol.parseInnerFrame(inner) ?: return
        val full = synchronized(rxLock) { reassembler.feed(parsed) } ?: return
        if (full.cmdType == F048RecordingProtocol.CMD_TYPE_INIT) {
            f048Inited = true
            logLine("0x55AA 通道握手应答 msgId=${full.msgId}")
            return
        }
        if (full.cmdType != F048RecordingProtocol.CMD_TYPE_AUDIO || full.payload.isEmpty()) return
        val sub = full.payload[0].toInt() and 0xFF
        when (sub) {
            F048RecordingProtocol.SUB_START_RECORD_RESP -> {
                val st = full.payload.getOrElse(1) { 0 }.toInt() and 0xFF
                if (st == 0) {
                    liveBuf.reset()
                    _state.update { it.copy(liveRecording = true, recordingStatus = "实时录音中：0.0 秒…") }
                    logLine("实时 BLE 录音已启动")
                } else {
                    val hint = if (st == 7) "（请先关闭「蓝牙畅连」，F048 畅连与录音互斥）" else ""
                    _state.update { it.copy(liveRecording = false, recordingStatus = "启动录音被拒绝 status=$st$hint") }
                    logLine("启动录音被拒绝 status=$st$hint")
                }
            }
            F048RecordingProtocol.SUB_AUDIO_STREAM -> {
                val opus = full.payload.copyOfRange(1, full.payload.size)
                if (opus.isNotEmpty() && opus.size % F048RecordingProtocol.OPUS_FRAME_BYTES == 0) {
                    liveBuf.write(opus)
                    val now = System.currentTimeMillis()
                    if (now - liveLastEmitMs >= 400L) {
                        liveLastEmitMs = now
                        val secs = liveBuf.size() / 2000.0
                        val kb = liveBuf.size() / 1024.0
                        _state.update {
                            it.copy(
                                liveRecording = true,
                                recordingStatus = "实时录音中：${"%.1f".format(secs)} 秒 (${"%.1f".format(kb)} KB)",
                            )
                        }
                    }
                }
            }
            F048RecordingProtocol.SUB_STOP_RECORD_RESP -> {
                val raw = liveBuf.toByteArray()
                liveBuf.reset()
                _state.update { it.copy(liveRecording = false) }
                if (raw.isNotEmpty()) {
                    val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val prefix = liveFilePrefix.ifBlank { "f048_live" }
                    val saved = saveOggRecording(raw, "${prefix}_$ts")
                    val secs = raw.size / 2000.0
                    _state.update {
                        it.copy(
                            recordingStatus = "已保存：${saved.name} (${"%.1f".format(secs)}秒)",
                            lastSavedLiveFile = saved,
                            localRecordings = listLocalRecordings(appCtx!!),
                        )
                    }
                    logLine("实时录音已保存：${saved.absolutePath}")
                } else {
                    _state.update { it.copy(recordingStatus = "已停止") }
                }
            }
            F048RecordingProtocol.SUB_FILE_LIST_RESP -> {
                fileListLatch?.countDown()
                val (status, _total, files) = F048RecordingProtocol.parseFileListResponse(full.payload)
                if (status != 0) {
                    logLine("获取文件列表错误码=$status")
                    return
                }
                _state.update { s ->
                    val existing = s.deviceFiles.map { it.earChannel to it.name }.toHashSet()
                    val merged = s.deviceFiles + files.filter { (it.earChannel to it.name) !in existing }
                    s.copy(deviceFiles = merged)
                }
                logLine("收到 ${files.size} 条板载录音")
            }
            F048RecordingProtocol.SUB_DOWNLOAD_START -> {
                dlBuf.reset()
                _state.update { it.copy(downloadProgress = "耳机开始传输录音…") }
            }
            F048RecordingProtocol.SUB_FILE_DATA -> {
                val ch = F048RecordingProtocol.parseDownloadChunk(full.payload) ?: return
                if (ch.opusData.size % F048RecordingProtocol.OPUS_FRAME_BYTES == 0) {
                    dlBuf.write(ch.opusData)
                    val target = downloadingFile
                    if (target != null && target.fileSize > 0) {
                        val pct = minOf(100, (dlBuf.size() * 100L / target.fileSize).toInt())
                        _state.update { it.copy(downloadProgress = "下载 ${target.name}：$pct% (${dlBuf.size()}/${target.fileSize}B)") }
                    }
                }
                sendRaw("F048_DL_ACK", F048RecordingProtocol.buildDownloadChunkAck(full.msgId, ch.pkgSeqBytes), 0)
            }
            F048RecordingProtocol.SUB_DOWNLOAD_END, F048RecordingProtocol.SUB_DOWNLOAD_END_ACK -> {
                val st = full.payload.getOrElse(1) { 0 }.toInt() and 0xFF
                if (sub == F048RecordingProtocol.SUB_DOWNLOAD_END) {
                    sendRaw("F048_DL_END_ACK", F048RecordingProtocol.buildDownloadEndAck(full.msgId), 0)
                }
                val target = downloadingFile
                val raw = dlBuf.toByteArray()
                downloadingFile = null
                dlBuf.reset()
                if (st == 0 && raw.isNotEmpty()) {
                    val base = if (target != null) "f048_${target.earChannel}_${target.name}" else "f048_rec"
                    val saved = saveOggRecording(raw, base)
                    _state.update {
                        it.copy(
                            downloadProgress = "导出成功：${saved.name} (${raw.size / 1024} KB)",
                            localRecordings = listLocalRecordings(appCtx!!),
                        )
                    }
                    logLine("板载录音已导出：${saved.absolutePath}")
                } else {
                    _state.update { it.copy(downloadProgress = "下载异常 status=$st bytes=${raw.size}") }
                }
            }
        }
    }

    private fun saveOggRecording(rawOpus: ByteArray, baseName: String): File {
        val dir = recordingsDir(appCtx)
        val oggFile = File(dir, "$baseName.ogg")
        oggFile.writeBytes(F048RecordingProtocol.rawOpusToOgg(rawOpus))
        return oggFile
    }

    private fun handleMateBytes(bytes: ByteArray) {
        val frames = ArrayList<Triple<Int, Int?, ByteArray>>()
        synchronized(rxLock) {
            rxMateBuf += bytes
            var pos = 0
            val n = rxMateBuf.size
            while (pos < n) {
                val avail = n - pos
                if (avail < 5) break
                val ftype = rxMateBuf[pos + 2].toInt() and 0xFF
                val rsv = rxMateBuf[pos + 3].toInt() and 0xFF
                if (ftype !in 1..3 || rsv != 0) {
                    pos += 1
                    continue
                }
                val lenField = rxMateBuf[pos + 4].toInt() and 0xFF
                val need = when (lenField) {
                    0 -> 5
                    1 -> 6
                    else -> 5 + lenField
                }
                if (avail < need) break
                val cid = rxMateBuf[pos + 1].toInt() and 0xFF
                val cmd: Int?
                val payload: ByteArray
                when (lenField) {
                    0 -> {
                        cmd = null; payload = ByteArray(0)
                    }
                    1 -> {
                        cmd = null; payload = byteArrayOf(rxMateBuf[pos + 5])
                    }
                    else -> {
                        cmd = rxMateBuf[pos + 5].toInt() and 0xFF
                        val plen = lenField - 2
                        payload = rxMateBuf.copyOfRange(pos + 7, pos + 7 + plen)
                    }
                }
                frames.add(Triple(cid, cmd, payload))
                pos += need
            }
            rxMateBuf = rxMateBuf.copyOfRange(pos, n)
        }

        for ((cid, cmd, payload) in frames) {
            when {
                cid == 3 && cmd == 2 -> {
                    F048RecordingProtocol.parseRecordSurplus(payload)?.let { s ->
                        _state.update { it.copy(surplusLeftMin = s.leftMinutes, surplusRightMin = s.rightMinutes) }
                    }
                }
                cid == 3 && cmd == 6 && payload.isNotEmpty() -> {
                    _state.update { it.copy(storageMode = payload[0].toInt() and 0xFF) }
                }
                cid == 3 && cmd == 16 && payload.isNotEmpty() -> {
                    _state.update { it.copy(pilotLamp = (payload[0].toInt() and 0xFF) == 1) }
                }
                cid == 3 && cmd == 17 && payload.isNotEmpty() -> {
                    _state.update { it.copy(callAutoRecord = (payload[0].toInt() and 0xFF) == 1) }
                }
                cid == 3 && cmd == 1 && payload.size >= 2 -> {
                    val rec = ((payload[0].toInt() and 0x80) != 0) || ((payload[1].toInt() and 0x80) != 0)
                    _state.update { it.copy(recordingStatus = if (rec) "录音中" else if (it.liveRecording) it.recordingStatus else "空闲") }
                }
                cid == 39 && cmd == 1 && payload.size >= 3 -> {
                    fun norm(b: Byte): Int? = (b.toInt() and 0xFF).let { if (it in 1..100) it else null }
                    _state.update {
                        it.copy(
                            batteryLeft = norm(payload[0]),
                            batteryRight = norm(payload[1]),
                            batteryCase = norm(payload[2]),
                        )
                    }
                }
                cid == 39 && cmd == 2 && payload.size >= 4 -> {
                    val ver = (0 until 4).joinToString(".") { (payload[it].toInt() and 0xFF).toString() }
                    _state.update { it.copy(firmware = ver) }
                }
                cid == 39 && cmd == 3 -> {
                    val nm = payload.toString(Charsets.US_ASCII).trimEnd('\u0000')
                    if (nm.isNotEmpty()) {
                        val detectedType = moe.chenxy.fiilpods.pods.FiilModels.earTypeOfName(nm).takeIf { it > 0 } ?: _state.value.earType.takeIf { it > 0 } ?: 48
                        _state.update { it.copy(deviceName = nm, earType = detectedType, statusText = "已连接 · $nm") }
                    }
                }
                cid == 39 && cmd == 4 -> {
                    F048RecordingProtocol.parseF048Eq(payload)?.let { eq ->
                        _state.update { it.copy(eqState = eq) }
                    }
                }
                cid == 39 && cmd == 5 -> {
                    F048RecordingProtocol.parseF048Keys(payload)?.let { keys ->
                        _state.update { it.copy(touchKeys = keys) }
                    }
                }
                cid == 39 && cmd == 8 && payload.isNotEmpty() -> {
                    _state.update { it.copy(lowLatency = payload[0].toInt() and 0xFF) }
                }
                cid == 39 && cmd == 128 && payload.isNotEmpty() -> {
                    _state.update { it.copy(multipoint = (payload[0].toInt() and 0xFF) == 1) }
                }
                cid == 39 && cmd == 130 && payload.isNotEmpty() -> {
                    val v = if (payload.size >= 2) payload[1].toInt() and 0xFF else payload[0].toInt() and 0xFF
                    _state.update { it.copy(toneVolume = v) }
                }
            }
        }
    }

    // ------------------------------------------------------------------------
    // 本地录音原生播放（Android MediaPlayer 直接支持 Ogg Opus）
    // ------------------------------------------------------------------------

    fun togglePlayFile(file: File) {
        if (_state.value.playingFileName == file.name) {
            stopPlayback()
            return
        }
        stopPlayback()
        runCatching {
            val mp = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener { stopPlayback() }
                prepare()
                start()
            }
            mediaPlayer = mp
            _state.update { it.copy(playingFileName = file.name) }
        }.onFailure { e ->
            logLine("播放失败：${e.message}")
            stopPlayback()
        }
    }

    fun stopPlayback() {
        runCatching {
            mediaPlayer?.stop()
            mediaPlayer?.release()
        }
        mediaPlayer = null
        _state.update { it.copy(playingFileName = null) }
    }
}
