package moe.chenxy.fiilpods.f048

import androidx.annotation.DrawableRes
import moe.chenxy.fiilpods.pods.FiilModels
import moe.chenxy.fiilpods.pods.PodImages

/**
 * 当前连接耳机的配置档案类型 —— 模仿原版 FIIL+ / FiilPods 的分机型页面与能力裁剪机制：
 * - [FIIL_F048]：FIIL GS Links（完整 Mate 控制 + 0x55AA 实时/板载录音）
 * - [FIIL_MATE]：其他 FIIL Mate 协议机型（如 Key Max / Key Pro2 / CC3 / CC Pro3 / GS Lite / Atom，按 FiilModels 裁剪功能）
 * - [GENERIC_BT]：所有非 FIIL 蓝牙耳机（山水 Sansui / Sony / AirPods / 小米 / 漫步者等），彻底隐藏无效的 FIIL 私有设置，展示真实系统电量、A2DP/HFP 状态、系统媒体播控与全套 AI 功能
 * - [NONE]：未连接任何耳机时的离线/引导配置
 */
enum class HeadsetProfileKind {
    FIIL_F048,
    FIIL_MATE,
    GENERIC_BT,
    NONE,
}

data class HeadsetProfileConfig(
    val kind: HeadsetProfileKind,
    val earType: Int,
    val brandTitle: String,
    val modelSubtitle: String,
    val profileBadge: String,
    @DrawableRes val productDrawableRes: Int?,
    val showStyleTab: Boolean,
    val hasSplitBattery: Boolean,
    val hasOnboardRecording: Boolean,
    val hasHardwareEq: Boolean,
    val hasTouchKeys: Boolean,
    val hasMultipoint: Boolean,
    val hasLowLatency: Boolean,
    val hasToneVolume: Boolean,
    val hasLdacCard: Boolean,
    val hasFactoryReset: Boolean,
)

/**
 * 根据当前连接状态自动解析对应耳机的配置档案，驱动首页、底部 Tab、录音页与设置页动态渲染。
 */
fun resolveHeadsetProfile(state: F048DirectState): HeadsetProfileConfig {
    if (!state.connected) {
        return HeadsetProfileConfig(
            kind = HeadsetProfileKind.NONE,
            earType = -1,
            brandTitle = "AiPod",
            modelSubtitle = "蓝牙 AI 助手",
            profileBadge = "未连接设备",
            productDrawableRes = null,
            showStyleTab = false,
            hasSplitBattery = false,
            hasOnboardRecording = false,
            hasHardwareEq = false,
            hasTouchKeys = false,
            hasMultipoint = false,
            hasLowLatency = false,
            hasToneVolume = false,
            hasLdacCard = false,
            hasFactoryReset = false,
        )
    }

    if (state.isGenericHeadset) {
        val cleanName = state.deviceName.ifBlank { "蓝牙耳机" }
        return HeadsetProfileConfig(
            kind = HeadsetProfileKind.GENERIC_BT,
            earType = -1,
            brandTitle = cleanName,
            modelSubtitle = "通用蓝牙耳机配置",
            profileBadge = "通用蓝牙配置",
            productDrawableRes = null,
            showStyleTab = false,
            hasSplitBattery = false,
            hasOnboardRecording = false,
            hasHardwareEq = false,
            hasTouchKeys = false,
            hasMultipoint = false,
            hasLowLatency = false,
            hasToneVolume = false,
            hasLdacCard = false,
            hasFactoryReset = false,
        )
    }

    val resolvedEarType = state.earType.takeIf { it > 0 }
        ?: FiilModels.earTypeOfName(state.deviceName).takeIf { it > 0 }
        ?: 48
    val isF048 = resolvedEarType == 48
    val modelDisplay = FiilModels.nameOf(resolvedEarType).removePrefix("FIIL ").ifBlank { "GS Links" }

    return HeadsetProfileConfig(
        kind = if (isF048) HeadsetProfileKind.FIIL_F048 else HeadsetProfileKind.FIIL_MATE,
        earType = resolvedEarType,
        brandTitle = "FIIL",
        modelSubtitle = modelDisplay,
        profileBadge = if (isF048) "FIIL GS Links 原厂配置" else "FIIL $modelDisplay 配置",
        productDrawableRes = PodImages.drawableOf(resolvedEarType),
        showStyleTab = true,
        hasSplitBattery = true,
        hasOnboardRecording = isF048,
        hasHardwareEq = true,
        hasTouchKeys = true,
        hasMultipoint = isF048 || FiilModels.supportsMultipoint(resolvedEarType),
        hasLowLatency = true,
        hasToneVolume = true,
        hasLdacCard = isF048 || FiilModels.supportsLdac(resolvedEarType),
        hasFactoryReset = true,
    )
}
