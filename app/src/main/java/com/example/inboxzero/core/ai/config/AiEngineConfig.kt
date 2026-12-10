package com.example.inboxzero.core.ai.config

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.inboxzero.BuildConfig
import com.example.inboxzero.core.ai.adapter.ApiModelRequestAdapter
import com.example.inboxzero.core.ai.adapter.ApiModelResponseSanitizer
import com.example.inboxzero.core.ai.adapter.CloudAccountTierProber
import com.example.inboxzero.data.local.UserPreferenceSettings
import com.example.inboxzero.data.model.AppCategory
import com.example.inboxzero.data.model.CloudAccountTier
import java.util.Locale

/**
 * 断网或模型不可达时的降级策略枚举
 * - [LOCAL_HEURISTIC]: 当前默认启用。网络不可达时使用确定性关键词与会话拓扑赋本地兜底分 (status = 3)，避免待处理块长期积压；
 * - [KEEP_PENDING]: 预留策略。严格不做模棱两可的本地猜测，保持 `status = 0` 留在待处理队列，等待网络恢复后重新由大模型评估。
 */
enum class OfflineFallbackMode {
    LOCAL_HEURISTIC,
    KEEP_PENDING
}

/**
 * 联网恢复后对未归档离线降级会话 (`aiProcessStatus = 3`) 自动补做 AI 摘要与评分的时间范围档位
 */
enum class DegradedRecoveryWindow(
    val hours: Int,
    val durationMillis: Long
) {
    HOURS_6(hours = 6, durationMillis = 6L * 60L * 60L * 1_000L),
    HOURS_12(hours = 12, durationMillis = 12L * 60L * 60L * 1_000L),
    HOURS_24(hours = 24, durationMillis = 24L * 60L * 60L * 1_000L);

    companion object {
        val DEFAULT: DegradedRecoveryWindow = HOURS_24

        fun fromIndex(index: Int): DegradedRecoveryWindow = entries.getOrElse(index) { DEFAULT }
    }
}

/**
 * 单次恢复连接时按最新消息优先最多补评的未归档降级会话数量上限
 */
enum class DegradedRecoveryBatchLimit(
    val limit: Int
) {
    SESSIONS_15(limit = 15),
    SESSIONS_25(limit = 25),
    SESSIONS_50(limit = 50);

    companion object {
        val DEFAULT: DegradedRecoveryBatchLimit = SESSIONS_25

        fun fromIndex(index: Int): DegradedRecoveryBatchLimit = entries.getOrElse(index) { DEFAULT }
    }
}

/**
 * AI 推理计算端点通道枚举：
 * - 开发者模式关闭（正式受试者态）：物理真机仅展示 [CLOUD_API]（默认）+ [LAN_WIFI]；模拟器仅展示 [EMULATOR_DIRECT]（默认）+ [CLOUD_API]；
 * - 开启底部「开发者模式」后完整解锁全部 4 个通道（含 [USB_TUNNEL] 与跨环境调试通道）。
 */
enum class AiEndpointChannel {
    EMULATOR_DIRECT,
    USB_TUNNEL,
    LAN_WIFI,
    CLOUD_API;

    val isLocalHostTunnel: Boolean
        get() = this == EMULATOR_DIRECT || this == USB_TUNNEL
}

/**
 * 强时效即时卡片（验证码 / 登录确认 / 取件码）默认置顶倒计时窗口与过期降级分常量
 * - 真机实测与实验阶段默认设为 3 分钟 (180_000L)，兼顾充裕操作窗口与过时自动清退；
 * - 倒计时归零后自动降级为 15 分，确保在所有过滤阈值档位 (20/40/60) 下均自动收折进底部杂音舱。
 */
object InstantCardConstants {
    const val DEFAULT_TTL_MILLIS: Long = 180_000L
    const val EXPIRED_DEMOTED_SCORE: Int = 15
}

/**
 * 大模型网络端点快照配置
 * - [connectTimeoutMs]: 2500ms，快速感知端口未开或断网；
 * - [readTimeoutMs]: 提升至 120000ms (120秒)，宽裕兼容 22GB 级 35B MoE 模型首次从磁盘冷启动装载进显存+内存的耗时 (实测约 55~60s)。
 */
data class AiEndpointConfig(
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val connectTimeoutMs: Int = 2_500,
    val readTimeoutMs: Int = 120_000,
    val cloudProfileId: String? = null,
    val accountTier: CloudAccountTier = CloudAccountTier.STANDARD_UNVERIFIED
) {
    val isUnconfiguredSentinel: Boolean
        get() = baseUrl.isBlank() ||
            baseUrl == UNCONFIGURED_LAN_SENTINEL_URL ||
            baseUrl == UNCONFIGURED_CLOUD_SENTINEL_URL

    val isLocalOrLanEndpoint: Boolean
        get() {
            if (baseUrl == UNCONFIGURED_CLOUD_SENTINEL_URL) return false
            val lower = baseUrl.lowercase(Locale.ROOT)
            return lower.contains("127.0.0.1") ||
                lower.contains("10.0.2.2") ||
                lower.contains("localhost") ||
                lower.contains("192.168.") ||
                lower.contains("://10.") ||
                lower.contains("://172.") ||
                lower.contains("://100.") ||
                lower.contains(":11434")
        }
    companion object {
        const val USB_ADB_BASE_URL: String = "http://127.0.0.1:11434/v1"
        const val EMULATOR_DIRECT_BASE_URL: String = "http://10.0.2.2:11434/v1"
        const val UNCONFIGURED_LAN_SENTINEL_URL: String = "http://127.0.0.1:0/v1"
        const val UNCONFIGURED_CLOUD_SENTINEL_URL: String = "https://unconfigured.invalid/v1"
        const val LOCAL_OLLAMA_API_KEY: String = "ollama"
        const val PERMISSION_ACCESS_LOCAL_NETWORK: String = "android.permission.ACCESS_LOCAL_NETWORK"

        /**
         * 检测当前运行环境是否为 Android 虚拟机/模拟器
         */
        fun isRunningOnEmulator(): Boolean {
            val fingerprint = Build.FINGERPRINT.orEmpty().lowercase(Locale.ROOT)
            val model = Build.MODEL.orEmpty().lowercase(Locale.ROOT)
            val hardware = Build.HARDWARE.orEmpty().lowercase(Locale.ROOT)
            val product = Build.PRODUCT.orEmpty().lowercase(Locale.ROOT)
            val manufacturer = Build.MANUFACTURER.orEmpty().lowercase(Locale.ROOT)
            val brand = Build.BRAND.orEmpty().lowercase(Locale.ROOT)
            val device = Build.DEVICE.orEmpty().lowercase(Locale.ROOT)

            return fingerprint.startsWith("generic") ||
                fingerprint.contains("emu") ||
                fingerprint.contains("sdk_gphone") ||
                model.contains("sdk_gphone") ||
                model.contains("emulator") ||
                model.contains("android sdk built for") ||
                hardware.contains("goldfish") ||
                hardware.contains("ranchu") ||
                product.contains("sdk") ||
                product.contains("emulator") ||
                product.contains("vbox86") ||
                manufacturer.contains("genymotion") ||
                (brand.startsWith("generic") && device.startsWith("generic"))
        }

        /**
         * 严格一机一通道确定性地址：
         * - 虚拟机环境：默认走内建宿主机直连通道 (`10.0.2.2`)；
         * - 物理真机环境：默认走 USB/ADB 映射通道 (`127.0.0.1`)。
         */
        fun strictLocalBaseUrl(isEmulator: Boolean = isRunningOnEmulator()): String {
            return if (isEmulator) EMULATOR_DIRECT_BASE_URL else USB_ADB_BASE_URL
        }

        fun defaultEndpointChannel(isEmulator: Boolean = isRunningOnEmulator()): AiEndpointChannel {
            return if (isEmulator) AiEndpointChannel.EMULATOR_DIRECT else AiEndpointChannel.CLOUD_API
        }

        /**
         * 计算当前界面应展示的连接通道列表：
         * - 开发者模式开启 (`showAllDebug = true`)：完整展示全部 4 个通道；
         * - 模拟器默认（开发者模式关闭）：仅展示 `模拟器直连` 与 `线上 API`；
         * - 物理真机默认（开发者模式关闭）：仅展示普通用户可用的 `线上 API` 与 `局域网`（隐藏需电脑 ADB 映射的 `USB 隧道` 与 `模拟器直连`）。
         */
        fun visibleEndpointChannels(
            isEmulator: Boolean = isRunningOnEmulator(),
            showAllDebug: Boolean = false
        ): List<AiEndpointChannel> {
            if (showAllDebug) {
                return listOf(
                    AiEndpointChannel.EMULATOR_DIRECT,
                    AiEndpointChannel.USB_TUNNEL,
                    AiEndpointChannel.LAN_WIFI,
                    AiEndpointChannel.CLOUD_API
                )
            }
            return if (isEmulator) {
                listOf(
                    AiEndpointChannel.EMULATOR_DIRECT,
                    AiEndpointChannel.CLOUD_API
                )
            } else {
                listOf(
                    AiEndpointChannel.CLOUD_API,
                    AiEndpointChannel.LAN_WIFI
                )
            }
        }

        /**
         * 若关闭开发者模式后原先选中的调试通道被隐藏，自动平滑收敛回当前环境的默认推荐通道
         */
        fun resolveVisibleChannel(
            selected: AiEndpointChannel,
            isEmulator: Boolean = isRunningOnEmulator(),
            showAllDebug: Boolean = false
        ): AiEndpointChannel {
            val visible = visibleEndpointChannels(isEmulator = isEmulator, showAllDebug = showAllDebug)
            if (selected in visible) return selected
            val preferred = defaultEndpointChannel(isEmulator = isEmulator)
            return if (preferred in visible) preferred else visible.first()
        }

        fun localBaseUrlForChannel(
            channel: AiEndpointChannel,
            isEmulator: Boolean = isRunningOnEmulator()
        ): String {
            return when (channel) {
                AiEndpointChannel.EMULATOR_DIRECT -> EMULATOR_DIRECT_BASE_URL
                AiEndpointChannel.USB_TUNNEL -> USB_ADB_BASE_URL
                else -> strictLocalBaseUrl(isEmulator)
            }
        }

        /**
         * 检测当前系统（Android 17 / API 37+）是否定义了 `ACCESS_LOCAL_NETWORK` 运行时危险权限且尚未授权
         */
        fun needsLocalNetworkRuntimePermission(context: Context): Boolean {
            if (Build.VERSION.SDK_INT < 36) return false
            val permissionExistsOnOs = runCatching {
                context.packageManager.getPermissionInfo(PERMISSION_ACCESS_LOCAL_NETWORK, 0)
            }.isSuccess
            if (!permissionExistsOnOs) return false

            return ContextCompat.checkSelfPermission(
                context,
                PERMISSION_ACCESS_LOCAL_NETWORK
            ) != PackageManager.PERMISSION_GRANTED
        }

        fun isLoopbackLocalHostUrl(url: String): Boolean {
            val clean = url.trim().lowercase(Locale.ROOT)
            return clean.isEmpty() ||
                clean.contains("127.0.0.1:11434") ||
                clean.contains("10.0.2.2:11434") ||
                clean.contains("localhost:11434")
        }
    }
}

/**
 * 分层动态防抖策略 (Adaptive Debounce Policy)
 */
data class DebouncePolicy(
    val systemNotificationDelayMs: Long = 0L,
    val mentionedFastTrackDelayMs: Long = 1_500L,
    val privateChatDelayMs: Long = 2_500L,
    val workGroupDelayMs: Long = 4_500L,
    val casualGroupDelayMs: Long = 9_000L,
    val maxWaitCapMs: Long = 18_000L
) {
    fun computeDebounceMillis(
        messageType: Int,
        appCategory: AppCategory,
        isMentioned: Boolean,
        hasInstantSignal: Boolean = false
    ): Long {
        return when {
            // 1. 系统/服务推送 (messageType == 3) 或携带疑似强时效信号 (如短信/邮箱验证码)：0ms 零延迟立即送交 AI 终审
            messageType == 3 || hasInstantSignal -> systemNotificationDelayMs
            // 2. 群聊 @我 点名：1.5s 紧急破窗快车道
            isMentioned -> mentionedFastTrackDelayMs
            // 3. 普通私聊：2.5s
            messageType == 1 -> privateChatDelayMs
            // 4. 工作/学业群聊：4.5s
            messageType == 2 && appCategory == AppCategory.WORK -> workGroupDelayMs
            // 5. 其他普通社交/生活闲聊群：9.0s
            else -> casualGroupDelayMs
        }
    }
}

/**
 * AI 引擎运行时配置提供器
 */
class AiConfigProvider(
    private val userPreferenceSettings: UserPreferenceSettings,
    val debouncePolicy: DebouncePolicy = DebouncePolicy(),
    val requestAdapter: ApiModelRequestAdapter = ApiModelRequestAdapter(),
    val responseSanitizer: ApiModelResponseSanitizer = ApiModelResponseSanitizer(),
    val tierProber: CloudAccountTierProber = CloudAccountTierProber()
) {
    val offlineFallbackMode: OfflineFallbackMode
        get() = userPreferenceSettings.offlineFallbackMode.value

    fun currentEndpointConfig(): AiEndpointConfig {
        val activeChannel = userPreferenceSettings.selectedEndpointChannel.value
        val defaultModelFallback = BuildConfig.AI_DEFAULT_MODEL.ifBlank { "qwen3.6:35b-a3b" }

        return when (activeChannel) {
            AiEndpointChannel.CLOUD_API -> {
                val activeProfile = userPreferenceSettings.getActiveCloudProfile()
                if (activeProfile != null) {
                    AiEndpointConfig(
                        baseUrl = activeProfile.baseUrl.trim().trimEnd('/'),
                        apiKey = activeProfile.apiKey.trim(),
                        modelName = activeProfile.modelName.trim(),
                        connectTimeoutMs = 6_000,
                        readTimeoutMs = 40_000,
                        cloudProfileId = activeProfile.id,
                        accountTier = activeProfile.accountTier
                    )
                } else {
                    AiEndpointConfig(
                        baseUrl = AiEndpointConfig.UNCONFIGURED_CLOUD_SENTINEL_URL,
                        apiKey = "",
                        modelName = "unconfigured-cloud",
                        connectTimeoutMs = 1_000,
                        readTimeoutMs = 1_000
                    )
                }
            }

            AiEndpointChannel.LAN_WIFI -> {
                val lanUrl = userPreferenceSettings.savedLanBaseUrl.value.trim().trimEnd('/')
                val lanModel = userPreferenceSettings.selectedLanModel.value.trim()
                    .ifEmpty { userPreferenceSettings.selectedAiModel.value.trim() }
                    .ifEmpty { defaultModelFallback }

                AiEndpointConfig(
                    baseUrl = lanUrl.ifEmpty { AiEndpointConfig.UNCONFIGURED_LAN_SENTINEL_URL },
                    apiKey = AiEndpointConfig.LOCAL_OLLAMA_API_KEY,
                    modelName = lanModel
                )
            }

            else -> {
                val rawBaseUrl = BuildConfig.AI_BASE_URL.trim().trimEnd('/')
                val effectiveBaseUrl = if (AiEndpointConfig.isLoopbackLocalHostUrl(rawBaseUrl)) {
                    AiEndpointConfig.localBaseUrlForChannel(activeChannel)
                } else {
                    rawBaseUrl
                }
                val effectiveApiKey = BuildConfig.AI_API_KEY.trim()
                    .ifEmpty { AiEndpointConfig.LOCAL_OLLAMA_API_KEY }
                val activeModel = userPreferenceSettings.selectedAiModel.value
                    .trim()
                    .ifEmpty { defaultModelFallback }

                AiEndpointConfig(
                    baseUrl = effectiveBaseUrl,
                    apiKey = effectiveApiKey,
                    modelName = activeModel
                )
            }
        }
    }
}
