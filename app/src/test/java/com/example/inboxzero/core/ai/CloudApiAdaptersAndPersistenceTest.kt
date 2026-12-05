package com.example.inboxzero.core.ai

import com.example.inboxzero.core.ai.adapter.ApiModelRequestAdapter
import com.example.inboxzero.core.ai.adapter.ApiModelResponseSanitizer
import com.example.inboxzero.core.ai.adapter.CloudAccountTierProber
import com.example.inboxzero.core.ai.adapter.CloudErrorCategory
import com.example.inboxzero.core.ai.adapter.ModelThinkingDialect
import com.example.inboxzero.core.ai.adapter.ServerQuotaFeedback
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.scheduler.DynamicConcurrencyGate
import com.example.inboxzero.data.model.CloudAccountTier
import com.example.inboxzero.data.model.CloudApiProfile
import com.example.inboxzero.data.model.CloudProviderType
import com.example.inboxzero.data.model.EndpointHealthStatus
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.atomic.AtomicInteger

class CloudApiAdaptersAndPersistenceTest {

    private val sanitizer = ApiModelResponseSanitizer()
    private val prober = CloudAccountTierProber()

    @Test
    fun responseSanitizer_stripsGeminiPrefixFiltersSpecializedModelsAndPrioritizesLatestGeneration() {
        val rawCloudModelsJson = """
            {
              "object": "list",
              "data": [
                {"id": "models/text-embedding-004", "object": "model"},
                {"id": "models/imagen-3.0-generate-002", "object": "model"},
                {"id": "models/gemini-2.5-flash-image", "object": "model"},
                {"id": "models/gemini-3-pro-image-preview", "object": "model"},
                {"id": "models/gemini-2.5-computer-use-preview-10-2025", "object": "model"},
                {"id": "models/gemini-2.5-flash-native-audio-latest", "object": "model"},
                {"id": "models/gemini-decision-1", "object": "model"},
                {"id": "models/gemini-3.1-pro-preview-customtools", "object": "model"},
                {"id": "models/veo-2.0-generate-001", "object": "model"},
                {"id": "models/aqa", "object": "model"},
                {"id": "gpt-4o-mini-tts", "object": "model"},
                {"id": "omni-moderation-latest", "object": "model"},
                {"id": "models/gemini-2.5-flash", "object": "model"},
                {"id": "models/gemini-3-flash-preview", "object": "model"},
                {"id": "models/gemini-3.1-flash-lite", "object": "model"},
                {"id": "models/gemini-flash-lite-latest", "object": "model"},
                {"id": "models/gemini-flash-latest", "object": "model"},
                {"id": "deepseek-chat", "object": "model"},
                {"id": "qwen-plus", "object": "model"}
              ]
            }
        """.trimIndent()

        val cleaned = sanitizer.sanitizeModelListJson(
            rawJson = rawCloudModelsJson,
            prioritizeRecommended = true
        )

        assertEquals(
            setOf(
                "gemini-flash-latest",
                "gemini-flash-lite-latest",
                "gemini-3.1-flash-lite",
                "gemini-3-flash-preview",
                "gemini-2.5-flash",
                "deepseek-chat",
                "qwen-plus"
            ),
            cleaned.toSet()
        )
        assertTrue(cleaned.indexOf("gemini-flash-lite-latest") < cleaned.indexOf("gemini-2.5-flash"))
        assertTrue(cleaned.none { it.startsWith("models/") })
    }

    @Test
    fun threeTierProber_identifiesDeepSeekSiliconFlowOpenAiAndGeminiBillingGateDeterministically() {
        // 1A. DeepSeek 官方账单探针：有充值余额 -> PAID_COMMERCIAL
        val deepSeekPaidJson = """
            {
              "is_available": true,
              "balance_infos": [
                {"currency": "CNY", "total_balance": "48.60", "granted_balance": "0.00", "topped_up_balance": "48.60"}
              ]
            }
        """.trimIndent()
        val dsPaid = prober.parseDeepSeekBalanceJson(deepSeekPaidJson)
        assertNotNull(dsPaid)
        assertEquals(CloudAccountTier.PAID_COMMERCIAL, dsPaid!!.tier)
        assertFalse(dsPaid.insufficientBalance)

        // 1B. DeepSeek 官方账单探针：余额耗尽 -> insufficientBalance = true
        val deepSeekEmptyJson = """
            {
              "is_available": false,
              "balance_infos": [
                {"currency": "CNY", "total_balance": "0.00", "granted_balance": "0.00", "topped_up_balance": "0.00"}
              ]
            }
        """.trimIndent()
        val dsEmpty = prober.parseDeepSeekBalanceJson(deepSeekEmptyJson)
        assertNotNull(dsEmpty)
        assertTrue(dsEmpty!!.insufficientBalance)

        // 1C. SiliconFlow 用户信息探针：纯赠金 vs 充值用户
        val sfGiftOnlyJson = """{"code":20000,"status":true,"data":{"balance":"14.00","chargeBalance":"0.00","totalBalance":"14.00"}}"""
        val sfPaidJson = """{"code":20000,"status":true,"data":{"balance":"0.88","chargeBalance":"50.00","totalBalance":"50.88"}}"""
        assertEquals(CloudAccountTier.FREE_RESTRICTED, prober.parseSiliconFlowUserInfoJson(sfGiftOnlyJson)!!.tier)
        assertEquals(CloudAccountTier.PAID_COMMERCIAL, prober.parseSiliconFlowUserInfoJson(sfPaidJson)!!.tier)

        // 2. OpenAI / 标准网关响应头探针
        val openAiPaid = prober.resolveTierFromRateLimitHeaders(
            ServerQuotaFeedback(statusCode = 200, limitRequestsPerMin = 500)
        )
        val lowRpmFree = prober.resolveTierFromRateLimitHeaders(
            ServerQuotaFeedback(statusCode = 200, limitRequestsPerMin = 15)
        )
        assertEquals(CloudAccountTier.PAID_COMMERCIAL, openAiPaid!!.tier)
        assertEquals(CloudAccountTier.FREE_RESTRICTED, lowRpmFree!!.tier)

        // 3. Google Gemini 零对话配额损耗门禁探针 (gemini-3-pro-image FreeTier limit=0)
        val sampleModels = """{"data":[{"id":"models/gemini-flash-latest"},{"id":"models/gemini-3-pro-image"}]}"""
        assertEquals("models/gemini-3-pro-image", prober.extractGeminiPaidGateModelPath(sampleModels))

        val geminiFreeGate = prober.classifyGeminiBillingGateResponse(
            statusCode = 429,
            responseBody = """{"error":{"code":429,"message":"Generate content requests per minute limit exceeded on Free Tier.","details":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]}}"""
        )
        val geminiPaidGate = prober.classifyGeminiBillingGateResponse(
            statusCode = 400,
            responseBody = """{"error":{"code":400,"status":"INVALID_ARGUMENT","message":"responseModalities must include IMAGE"}}"""
        )
        assertEquals(CloudAccountTier.FREE_RESTRICTED, geminiFreeGate.tier)
        assertEquals(CloudAccountTier.PAID_COMMERCIAL, geminiPaidGate.tier)
    }

    @Test
    fun requestAdapter_enforcesCollisionFreeTokenBucketForFreeTierAndZeroDelayForCommercial() {
        var fakeNow = 100_000L
        val adapter = ApiModelRequestAdapter(clockMillis = { fakeNow })

        // 场景 A：已验证商业付费账号 -> 固定 6 路并发，连续 15 条突发请求全部 0ms 零延迟直发
        val paidEndpoint = AiEndpointConfig(
            baseUrl = "https://api.deepseek.com/v1",
            apiKey = "sk-paid-commercial",
            modelName = "deepseek-chat",
            accountTier = CloudAccountTier.PAID_COMMERCIAL
        )
        assertEquals(6, adapter.currentMaxConcurrency(paidEndpoint))
        repeat(15) {
            assertEquals(0L, adapter.reserveDispatchDelayMillis(paidEndpoint))
        }

        // 场景 B：已识别免费受限账号 -> 2 路并发 + 前 3 条突发 0ms 瞬发，第 4/5/6 条严格按 5.5s 无碰撞错峰分配槽位
        val freeEndpoint = AiEndpointConfig(
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            apiKey = "AIzaSyFreeKey",
            modelName = "gemini-flash-lite-latest",
            accountTier = CloudAccountTier.FREE_RESTRICTED
        )
        assertEquals(2, adapter.currentMaxConcurrency(freeEndpoint))
        assertEquals(0L, adapter.reserveDispatchDelayMillis(freeEndpoint))
        assertEquals(0L, adapter.reserveDispatchDelayMillis(freeEndpoint))
        assertEquals(0L, adapter.reserveDispatchDelayMillis(freeEndpoint))

        // 突发令牌耗尽后，后续请求依次分配互不重叠的未来发射时间槽
        assertEquals(5_500L, adapter.reserveDispatchDelayMillis(freeEndpoint))
        assertEquals(11_000L, adapter.reserveDispatchDelayMillis(freeEndpoint))
        assertEquals(16_500L, adapter.reserveDispatchDelayMillis(freeEndpoint))

        // 空闲 40 秒后，突发令牌自动满血恢复，新消息再次 0ms 瞬发
        fakeNow += 40_000L
        assertEquals(0L, adapter.reserveDispatchDelayMillis(freeEndpoint))
        assertEquals(0L, adapter.reserveDispatchDelayMillis(freeEndpoint))
    }

    @Test
    fun responseSanitizer_classifies402InsufficientBalance503OverloadAndFreeTierFingerprint() {
        // HTTP 402 余额不足（如 DeepSeek 欠费）-> INSUFFICIENT_BALANCE 且 0 重试
        val err402 = sanitizer.classifyHttpFailure(402, """{"error":{"message":"Insufficient Balance"}}""")
        assertEquals(CloudErrorCategory.INSUFFICIENT_BALANCE, err402)
        assertEquals(EndpointHealthStatus.INSUFFICIENT_BALANCE, err402.toHealthStatus())

        val adapter = ApiModelRequestAdapter()
        val unverifiedEndpoint = AiEndpointConfig(
            baseUrl = "https://custom-gateway.example.com/v1",
            apiKey = "sk-custom",
            modelName = "gemini-flash-latest",
            accountTier = CloudAccountTier.STANDARD_UNVERIFIED
        )
        assertNull(adapter.computeRetryDelayMillis(unverifiedEndpoint, CloudErrorCategory.INSUFFICIENT_BALANCE, 0))
        assertEquals(3, adapter.currentMaxConcurrency(unverifiedEndpoint))

        // 若未验证网关在 429 报文中暴露 FreeTier 指纹，自动收敛为 FREE_RESTRICTED (2 路并发)
        val geminiFree429 = """{"error":{"code":429,"details":[{"quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier"}]}}"""
        val feedback = sanitizer.extractQuotaFeedback(429, emptyMap(), geminiFree429)
        assertTrue(feedback.explicitFreeTierHint)
        adapter.recordServerFeedback(unverifiedEndpoint, feedback)
        assertEquals(CloudAccountTier.FREE_RESTRICTED, adapter.currentEffectiveTier(unverifiedEndpoint))
        assertEquals(2, adapter.currentMaxConcurrency(unverifiedEndpoint))
    }

    @Test
    fun requestAdapter_resolvesModelThinkingDialectsIncludingGeminiLatestAliases() {
        val adapter = ApiModelRequestAdapter()

        val latestFlashEndpoint = AiEndpointConfig(
            baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
            apiKey = "AIzaSyTest",
            modelName = "gemini-flash-lite-latest"
        )
        val latestSpec = adapter.resolveRequestSpec(latestFlashEndpoint)
        assertEquals(ModelThinkingDialect.HYBRID_DISABLE_THINKING, latestSpec.dialect)
        assertTrue(latestSpec.includeReasoningEffortNone)

        val proEndpoint = latestFlashEndpoint.copy(modelName = "gemini-pro-latest")
        val proSpec = adapter.resolveRequestSpec(proEndpoint)
        assertEquals(ModelThinkingDialect.MANDATORY_REASONING, proSpec.dialect)
        assertFalse(proSpec.includeReasoningEffortNone)
        assertEquals(2_048, proSpec.maxOutputTokens)

        val deepseekFlashEndpoint = AiEndpointConfig(
            baseUrl = "https://api.deepseek.com/v1",
            apiKey = "sk-test",
            modelName = "deepseek-flash"
        )
        val dsFlashSpec = adapter.resolveRequestSpec(deepseekFlashEndpoint)
        assertEquals(ModelThinkingDialect.HYBRID_DISABLE_THINKING, dsFlashSpec.dialect)
        assertTrue(dsFlashSpec.includeReasoningEffortNone)
    }

    @Test
    fun dynamicConcurrencyGate_respectsLiveConcurrencyLimitChanges() = runBlocking {
        val gate = DynamicConcurrencyGate()
        val limit = AtomicInteger(2)
        val activeCount = AtomicInteger(0)
        val peakObserved = AtomicInteger(0)

        val jobs = (1..6).map {
            async {
                gate.withDynamicPermit(limitProvider = { limit.get() }) {
                    val cur = activeCount.incrementAndGet()
                    peakObserved.updateAndGet { prev -> maxOf(prev, cur) }
                    delay(25L)
                    activeCount.decrementAndGet()
                }
            }
        }
        jobs.awaitAll()
        assertEquals(2, peakObserved.get())
    }

    @Test
    fun cloudApiProfile_roundTripsAccountTierAndJsonSerializationCleanly() {
        val profiles = listOf(
            CloudApiProfile(
                id = "cloud_1",
                provider = CloudProviderType.DEEPSEEK,
                baseUrl = "https://api.deepseek.com/v1",
                apiKey = "sk-deepseek-paid",
                modelName = "deepseek-chat",
                accountTier = CloudAccountTier.PAID_COMMERCIAL,
                healthStatus = EndpointHealthStatus.ONLINE,
                lastLatencyMs = 198L
            ),
            CloudApiProfile(
                id = "cloud_2",
                provider = CloudProviderType.GEMINI,
                baseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
                apiKey = "AIzaSyFreeKey",
                modelName = "gemini-flash-lite-latest",
                accountTier = CloudAccountTier.FREE_RESTRICTED,
                healthStatus = EndpointHealthStatus.CHECKING,
                lastLatencyMs = null
            )
        )

        val json = CloudApiProfile.serializeListToJson(profiles)
        val restored = CloudApiProfile.deserializeListFromJson(json)

        assertEquals(2, restored.size)
        assertEquals(CloudAccountTier.PAID_COMMERCIAL, restored[0].accountTier)
        assertEquals(CloudAccountTier.FREE_RESTRICTED, restored[1].accountTier)
        assertEquals(EndpointHealthStatus.IDLE, restored[1].healthStatus)
    }
}
