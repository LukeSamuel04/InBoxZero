package com.example.inboxzero.core.ai.adapter

import com.example.inboxzero.data.model.CloudAccountTier
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.util.Locale

/**
 * 账户计费等级与余额探测结果
 */
data class AccountTierProbeResult(
    val tier: CloudAccountTier,
    val insufficientBalance: Boolean = false,
    val detectedRpmLimit: Int? = null
)

/**
 * 工业级三合一云端账户计费等级探针 (Cloud Account Tier Prober)
 *
 * 按厂商协议能力分层执行确定性探测：
 * 1. **第一级：官方原生账单接口探针（DeepSeek & SiliconFlow）**
 *    - DeepSeek (`GET /user/balance`)：核验 `topped_up_balance` 与 `total_balance`；
 *    - SiliconFlow (`GET /v1/user/info`)：核验 `chargeBalance` 与 `totalBalance`；
 * 2. **第二级：标准网关配额响应头探针（OpenAI / 标准商业网关）**
 *    - 解析 `x-ratelimit-limit-requests`：`>= 60 RPM` 锁定 [CloudAccountTier.PAID_COMMERCIAL]，`1..59 RPM` 锁定 [CloudAccountTier.FREE_RESTRICTED]；
 * 3. **第三级：Google Gemini 零对话配额损耗计费门禁探针（Paid-Only Image Model Gate Probe）**
 *    - Google 已将独立生图模型收拢至 `gemini-3-pro-image`（其在 Free Tier 下硬编码配额为 `limit: 0`，且配额按模型维度独立统计，完全不占用对话模型 RPM！）；
 *    - 发送 1-Token 纯文本模态探针请求：
 *      - Free Tier 账号必定在第一道配额门禁被拦截返回 `429` 且携带明确指纹 `"FreeTier"` (`limit: 0`) -> 100% 锁定 [CloudAccountTier.FREE_RESTRICTED]；
 *      - Paid Tier 绑卡账号跨过 `limit: 0` 门禁（返回 `200` 或模态校验 `400` 且不含 `FreeTier`）-> 100% 锁定 [CloudAccountTier.PAID_COMMERCIAL]。
 */
class CloudAccountTierProber {

    fun probeAccountTier(
        baseUrl: String,
        apiKey: String,
        observedQuotaFeedback: ServerQuotaFeedback? = null,
        rawModelsJson: String = ""
    ): AccountTierProbeResult {
        val cleanUrl = baseUrl.trim().trimEnd('/')
        val lowerUrl = cleanUrl.lowercase(Locale.ROOT)
        val cleanKey = apiKey.trim()

        // 1. 第一级：官方原生账单与充值余额接口探针（DeepSeek / SiliconFlow）
        when {
            lowerUrl.contains("api.deepseek.com") -> {
                probeDeepSeekBalanceHttp(cleanUrl, cleanKey)?.let { return it }
            }

            lowerUrl.contains("siliconflow.cn") || lowerUrl.contains("siliconflow.com") -> {
                probeSiliconFlowUserInfoHttp(cleanUrl, cleanKey)?.let { return it }
            }
        }

        // 2. 第二级：标准网关 HTTP 响应头配额锁定（OpenAI 等）
        resolveTierFromRateLimitHeaders(observedQuotaFeedback)?.let { return it }

        // 3. 第三级：Google Gemini 付费专属模型门禁探针
        if (lowerUrl.contains("generativelanguage.googleapis.com")) {
            return probeGeminiBillingGateHttp(
                apiKey = cleanKey,
                rawModelsJson = rawModelsJson
            )
        }

        return AccountTierProbeResult(tier = CloudAccountTier.STANDARD_UNVERIFIED)
    }

    fun resolveTierFromRateLimitHeaders(feedback: ServerQuotaFeedback?): AccountTierProbeResult? {
        val rpm = feedback?.limitRequestsPerMin ?: return null
        if (rpm <= 0) return null
        return if (rpm >= COMMERCIAL_HEADER_RPM_THRESHOLD) {
            AccountTierProbeResult(
                tier = CloudAccountTier.PAID_COMMERCIAL,
                detectedRpmLimit = rpm
            )
        } else {
            AccountTierProbeResult(
                tier = CloudAccountTier.FREE_RESTRICTED,
                detectedRpmLimit = rpm
            )
        }
    }

    internal fun parseDeepSeekBalanceJson(rawJson: String): AccountTierProbeResult? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") || !trimmed.contains("balance_infos")) return null

        val isAvailableMatch = IS_AVAILABLE_REGEX.find(trimmed)
        val isAvailable = isAvailableMatch?.groupValues?.getOrNull(1)?.equals("true", ignoreCase = true) ?: true

        val totalSum = TOTAL_BALANCE_DEC_REGEX.findAll(trimmed)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .sum()
        val toppedUpSum = TOPPED_UP_BALANCE_REGEX.findAll(trimmed)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .sum()
        val grantedSum = GRANTED_BALANCE_REGEX.findAll(trimmed)
            .mapNotNull { it.groupValues[1].toDoubleOrNull() }
            .sum()

        if (!isAvailable || (totalSum <= 0.0 && toppedUpSum <= 0.0 && grantedSum <= 0.0)) {
            return AccountTierProbeResult(
                tier = CloudAccountTier.FREE_RESTRICTED,
                insufficientBalance = true
            )
        }

        return if (toppedUpSum > 0.0) {
            AccountTierProbeResult(
                tier = CloudAccountTier.PAID_COMMERCIAL,
                insufficientBalance = false
            )
        } else {
            AccountTierProbeResult(
                tier = CloudAccountTier.FREE_RESTRICTED,
                insufficientBalance = false
            )
        }
    }

    internal fun parseSiliconFlowUserInfoJson(rawJson: String): AccountTierProbeResult? {
        val trimmed = rawJson.trim()
        if (!trimmed.startsWith("{") || !trimmed.contains("chargeBalance")) return null

        val chargeBalance = CHARGE_BALANCE_REGEX.find(trimmed)
            ?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        val giftBalance = GIFT_BALANCE_REGEX.find(trimmed)
            ?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: 0.0
        val totalBalance = SF_TOTAL_BALANCE_REGEX.find(trimmed)
            ?.groupValues?.getOrNull(1)?.toDoubleOrNull() ?: (chargeBalance + giftBalance)

        if (totalBalance <= 0.0 && chargeBalance <= 0.0) {
            return AccountTierProbeResult(
                tier = CloudAccountTier.FREE_RESTRICTED,
                insufficientBalance = true
            )
        }

        return if (chargeBalance > 0.0) {
            AccountTierProbeResult(
                tier = CloudAccountTier.PAID_COMMERCIAL,
                insufficientBalance = false
            )
        } else {
            AccountTierProbeResult(
                tier = CloudAccountTier.FREE_RESTRICTED,
                insufficientBalance = false
            )
        }
    }

    /**
     * 解析 Google Gemini 付费专属生图模型 (`gemini-3-pro-image:generateContent`) 门禁响应：
     * - Free Tier 对付费专属生图模型设有硬性 `limit: 0`，必定返回 `429` 且携带 `FreeTier` / `free_tier` / `billed users` 字样；
     * - Paid Tier 跨过 `limit: 0` 门禁（返回 `200 OK` 或 `400 INVALID_ARGUMENT` 模态参数提示且不含任何免费受限指纹）。
     */
    internal fun classifyGeminiBillingGateResponse(
        statusCode: Int,
        responseBody: String
    ): AccountTierProbeResult {
        val lower = responseBody.lowercase(Locale.ROOT)
        if (lower.contains("freetier") ||
            lower.contains("free_tier") ||
            lower.contains("on free tier") ||
            lower.contains("billed users") ||
            lower.contains("billing account") ||
            lower.contains("enable billing")
        ) {
            return AccountTierProbeResult(tier = CloudAccountTier.FREE_RESTRICTED)
        }

        if (statusCode in 200..299 ||
            (statusCode == 400 && (
                lower.contains("invalid_argument") ||
                    lower.contains("modalities") ||
                    lower.contains("instances")
                ))
        ) {
            return AccountTierProbeResult(tier = CloudAccountTier.PAID_COMMERCIAL)
        }

        return AccountTierProbeResult(tier = CloudAccountTier.STANDARD_UNVERIFIED)
    }

    /**
     * 从 `/models` 原始 JSON 中优先提取付费专属 `pro-image` 模型路径（无 Free Tier 配额，`limit: 0`）
     */
    internal fun extractGeminiPaidGateModelPath(rawModelsJson: String): String {
        if (rawModelsJson.isNotBlank()) {
            PRO_IMAGE_MODEL_REGEX.find(rawModelsJson)?.groupValues?.getOrNull(1)?.trim()?.let { found ->
                return if (found.startsWith("models/")) found else "models/$found"
            }
            ANY_IMAGE_MODEL_REGEX.find(rawModelsJson)?.groupValues?.getOrNull(1)?.trim()?.let { found ->
                return if (found.startsWith("models/")) found else "models/$found"
            }
        }
        return DEFAULT_GEMINI_PAID_GATE_MODEL_PATH
    }

    private fun probeDeepSeekBalanceHttp(baseUrl: String, apiKey: String): AccountTierProbeResult? {
        return runCatching {
            val rootHost = baseUrl.removeSuffix("/v1").trimEnd('/')
            val balanceUrl = "$rootHost/user/balance"
            val connection = (URL(balanceUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 5_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) return@runCatching null
                val body = connection.inputStream?.let { stream ->
                    BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
                }.orEmpty()
                parseDeepSeekBalanceJson(body)
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private fun probeSiliconFlowUserInfoHttp(baseUrl: String, apiKey: String): AccountTierProbeResult? {
        return runCatching {
            val v1Root = if (baseUrl.endsWith("/v1")) baseUrl else "${baseUrl.trimEnd('/')}/v1"
            val infoUrl = "$v1Root/user/info"
            val connection = (URL(infoUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = 5_000
                setRequestProperty("Accept", "application/json")
                setRequestProperty("Authorization", "Bearer $apiKey")
            }
            try {
                val code = connection.responseCode
                if (code !in 200..299) return@runCatching null
                val body = connection.inputStream?.let { stream ->
                    BufferedReader(InputStreamReader(stream, StandardCharsets.UTF_8)).use { it.readText() }
                }.orEmpty()
                parseSiliconFlowUserInfoJson(body)
            } finally {
                connection.disconnect()
            }
        }.getOrNull()
    }

    private fun probeGeminiBillingGateHttp(
        apiKey: String,
        rawModelsJson: String
    ): AccountTierProbeResult {
        return runCatching {
            val gateModelPath = extractGeminiPaidGateModelPath(rawModelsJson)
            val gateUrl = "https://generativelanguage.googleapis.com/v1beta/$gateModelPath:generateContent"
            val connection = (URL(gateUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "POST"
                connectTimeout = 4_500
                readTimeout = 5_500
                doInput = true
                doOutput = true
                setRequestProperty("Content-Type", "application/json; charset=UTF-8")
                setRequestProperty("Accept", "application/json")
                setRequestProperty("x-goog-api-key", apiKey)
            }
            try {
                // 请求仅对付费层开放 (FreeTier limit=0) 的 pro-image 模型，且限制为 1-token 纯文本模态（不生成图片、不占用对话模型配额）
                val probePayload = """{"contents":[{"parts":[{"text":"a"}]}],"generationConfig":{"maxOutputTokens":1,"responseModalities":["TEXT"]}}"""
                OutputStreamWriter(connection.outputStream, StandardCharsets.UTF_8).use { writer ->
                    writer.write(probePayload)
                    writer.flush()
                }
                val code = connection.responseCode
                val stream = if (code in 200..299) connection.inputStream else connection.errorStream
                val body = stream?.let {
                    BufferedReader(InputStreamReader(it, StandardCharsets.UTF_8)).use { r -> r.readText() }
                }.orEmpty()
                classifyGeminiBillingGateResponse(statusCode = code, responseBody = body)
            } finally {
                connection.disconnect()
            }
        }.getOrDefault(AccountTierProbeResult(tier = CloudAccountTier.STANDARD_UNVERIFIED))
    }

    companion object {
        const val COMMERCIAL_HEADER_RPM_THRESHOLD = 60
        private const val DEFAULT_GEMINI_PAID_GATE_MODEL_PATH = "models/gemini-3-pro-image"

        private val IS_AVAILABLE_REGEX = Regex(""""is_available"\s*:\s*(true|false)""", RegexOption.IGNORE_CASE)
        private val TOTAL_BALANCE_DEC_REGEX = Regex(""""total_balance"\s*:\s*"?(-?[0-9]+(?:\.[0-9]+)?)"?""")
        private val TOPPED_UP_BALANCE_REGEX = Regex(""""topped_up_balance"\s*:\s*"?(-?[0-9]+(?:\.[0-9]+)?)"?""")
        private val GRANTED_BALANCE_REGEX = Regex(""""granted_balance"\s*:\s*"?(-?[0-9]+(?:\.[0-9]+)?)"?""")

        private val CHARGE_BALANCE_REGEX = Regex(""""chargeBalance"\s*:\s*"?(-?[0-9]+(?:\.[0-9]+)?)"?""")
        private val GIFT_BALANCE_REGEX = Regex(""""balance"\s*:\s*"?(-?[0-9]+(?:\.[0-9]+)?)"?""")
        private val SF_TOTAL_BALANCE_REGEX = Regex(""""totalBalance"\s*:\s*"?(-?[0-9]+(?:\.[0-9]+)?)"?""")

        private val PRO_IMAGE_MODEL_REGEX = Regex(""""(?:id|name)"\s*:\s*"((?:models/)?gemini-[^"]*pro-image)"""")
        private val ANY_IMAGE_MODEL_REGEX = Regex(""""(?:id|name)"\s*:\s*"((?:models/)?gemini-[^"]*-image)"""")
    }
}
