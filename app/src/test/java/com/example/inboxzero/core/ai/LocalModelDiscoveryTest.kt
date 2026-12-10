package com.example.inboxzero.core.ai

import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiEndpointChannel
import com.example.inboxzero.core.ai.config.AiEndpointConfig
import com.example.inboxzero.core.ai.discovery.LanOllamaScanner
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalModelDiscoveryTest {

    private val client = OpenAiCompatibleClient()

    @Test
    fun parseModelListJson_filtersOutEmbeddingAndRerankModelsCleanly() {
        val sampleResponse = """
            {
              "object": "list",
              "data": [
                {"id": "qwen3.6:35b-a3b", "object": "model"},
                {"id": "nomic-embed-text:latest", "object": "model"},
                {"id": "llama3.1:latest", "object": "model"},
                {"id": "bge-reranker-v2-m3", "object": "model"}
              ]
            }
        """.trimIndent()

        val models = client.parseModelListJson(sampleResponse)
        assertEquals(listOf("qwen3.6:35b-a3b", "llama3.1:latest"), models)
    }

    @Test
    fun parseModelListJson_supportsOllamaNativeTagsFormat() {
        val sampleTags = """
            {
              "models": [
                {"name": "qwen3.6:35b-a3b", "model": "qwen3.6:35b-a3b"},
                {"name": "nomic-embed-text:latest", "model": "nomic-embed-text:latest"},
                {"name": "llama3.1:latest", "model": "llama3.1:latest"}
              ]
            }
        """.trimIndent()

        val models = client.parseModelListJson(sampleTags)
        assertEquals(listOf("qwen3.6:35b-a3b", "llama3.1:latest"), models)
    }

    @Test(expected = IllegalArgumentException::class)
    fun parseModelListJson_rejectsMalformedHtmlPayload() {
        client.parseModelListJson("<html>502 Bad Gateway</html>")
    }

    @Test
    fun nonChatUtilityModelFilter_identifiesUtilityModelsAccurately() {
        assertTrue(client.isNonChatUtilityModel("nomic-embed-text:latest"))
        assertTrue(client.isNonChatUtilityModel("bge-small-zh-v1.5"))
        assertFalse(client.isNonChatUtilityModel("qwen3.6:35b-a3b"))
        assertFalse(client.isNonChatUtilityModel("llama3.1:latest"))
    }

    @Test
    fun strictLocalBaseUrl_enforcesDeterministicSingleChannelPerDeviceType() {
        assertEquals(
            "http://10.0.2.2:11434/v1",
            AiEndpointConfig.strictLocalBaseUrl(isEmulator = true)
        )
        assertEquals(
            "http://127.0.0.1:11434/v1",
            AiEndpointConfig.strictLocalBaseUrl(isEmulator = false)
        )
    }

    @Test
    fun prepareCleanLocalVramForTask_skipsUnloadWhenTargetModelAlreadyWarmInVram() {
        val unloadedModels = mutableListOf<String>()
        val endpoint = AiEndpointConfig(
            baseUrl = "http://10.0.2.2:11434/v1",
            apiKey = "ollama",
            modelName = "llama3.1"
        )

        val evicted = client.prepareCleanLocalVramForTask(
            endpoint = endpoint,
            fetchRunning = { Result.success(listOf("llama3.1:latest")) },
            unloader = { _, m ->
                unloadedModels.add(m)
                true
            }
        )

        assertTrue(evicted.isEmpty())
        assertTrue(unloadedModels.isEmpty())
    }

    @Test
    fun prepareCleanLocalVramForTask_evictsForeignLoadedModelsBeforeLoadingNewTarget() {
        val unloadedModels = mutableListOf<String>()
        val endpoint = AiEndpointConfig(
            baseUrl = "http://10.0.2.2:11434/v1",
            apiKey = "ollama",
            modelName = "llama3.1:latest"
        )

        val evicted = client.prepareCleanLocalVramForTask(
            endpoint = endpoint,
            fetchRunning = {
                Result.success(listOf("qwen3.6:35b-a3b", "nomic-embed-text:latest"))
            },
            unloader = { _, m ->
                unloadedModels.add(m)
                true
            }
        )

        assertEquals(listOf("qwen3.6:35b-a3b", "nomic-embed-text:latest"), evicted)
        assertEquals(listOf("qwen3.6:35b-a3b", "nomic-embed-text:latest"), unloadedModels)
    }

    @Test
    fun visibleEndpointChannels_cropsIrrelevantChannelsByEnvironmentUnlessDebugEnabled() {
        // 1. 模拟器默认（开发者模式关闭）：仅展示「模拟器直连」与「线上 API」，默认首选 EMULATOR_DIRECT
        assertEquals(
            AiEndpointChannel.EMULATOR_DIRECT,
            AiEndpointConfig.defaultEndpointChannel(isEmulator = true)
        )
        assertEquals(
            listOf(AiEndpointChannel.EMULATOR_DIRECT, AiEndpointChannel.CLOUD_API),
            AiEndpointConfig.visibleEndpointChannels(isEmulator = true, showAllDebug = false)
        )

        // 2. 物理真机默认（开发者模式关闭）：隐藏纯开发调试用的 USB 隧道，仅展示「线上 API」与「局域网」，默认首选 CLOUD_API
        assertEquals(
            AiEndpointChannel.CLOUD_API,
            AiEndpointConfig.defaultEndpointChannel(isEmulator = false)
        )
        assertEquals(
            listOf(
                AiEndpointChannel.CLOUD_API,
                AiEndpointChannel.LAN_WIFI
            ),
            AiEndpointConfig.visibleEndpointChannels(isEmulator = false, showAllDebug = false)
        )

        // 3. 开启开发者模式：无论模拟器还是真机均完整展示全部 4 个通道
        val allFour = listOf(
            AiEndpointChannel.EMULATOR_DIRECT,
            AiEndpointChannel.USB_TUNNEL,
            AiEndpointChannel.LAN_WIFI,
            AiEndpointChannel.CLOUD_API
        )
        assertEquals(
            allFour,
            AiEndpointConfig.visibleEndpointChannels(isEmulator = true, showAllDebug = true)
        )
        assertEquals(
            allFour,
            AiEndpointConfig.visibleEndpointChannels(isEmulator = false, showAllDebug = true)
        )

        // 4. 关闭开发者模式后若原选中调试通道被隐藏，自动收敛回当前环境默认推荐通道
        assertEquals(
            AiEndpointChannel.EMULATOR_DIRECT,
            AiEndpointConfig.resolveVisibleChannel(
                selected = AiEndpointChannel.LAN_WIFI,
                isEmulator = true,
                showAllDebug = false
            )
        )
        assertEquals(
            AiEndpointChannel.CLOUD_API,
            AiEndpointConfig.resolveVisibleChannel(
                selected = AiEndpointChannel.USB_TUNNEL,
                isEmulator = false,
                showAllDebug = false
            )
        )
        assertEquals(
            AiEndpointChannel.LAN_WIFI,
            AiEndpointConfig.resolveVisibleChannel(
                selected = AiEndpointChannel.LAN_WIFI,
                isEmulator = false,
                showAllDebug = false
            )
        )
    }

    @Test
    fun lanScanner_normalizesShorthandIpAndBuildsCleanSubnetNeighbors() {
        // 1. 纯数字 IP、自定义端口、带尾斜杠 URL 均自动补全为标准 /v1 端点
        assertEquals(
            "http://192.168.31.222:11434/v1",
            LanOllamaScanner.normalizeManualHostToBaseUrl("192.168.31.222")
        )
        assertEquals(
            "http://192.168.31.222:22434/v1",
            LanOllamaScanner.normalizeManualHostToBaseUrl("192.168.31.222:22434")
        )
        assertEquals(
            "http://100.87.224.114:11434/v1",
            LanOllamaScanner.normalizeManualHostToBaseUrl("http://100.87.224.114:11434/v1/")
        )

        // 2. 提取人类可读主机名时自动隐去默认 11434 端口，保留非标端口
        assertEquals(
            "192.168.31.222",
            LanOllamaScanner.extractDisplayHost("http://192.168.31.222:11434/v1")
        )
        assertEquals(
            "192.168.31.222:22434",
            LanOllamaScanner.extractDisplayHost("http://192.168.31.222:22434/v1")
        )

        // 3. 真实家用 Wi-Fi 网段生成 253 个邻居（排除自身）；模拟器内部 10.0.2.x 返回空列表防伪连接
        val neighbors = LanOllamaScanner.buildSubnetNeighborIps("192.168.31.88")
        assertEquals(253, neighbors.size)
        assertFalse("192.168.31.88" in neighbors)
        assertTrue("192.168.31.222" in neighbors)

        val emulatorVirtualSubnet = LanOllamaScanner.buildSubnetNeighborIps("10.0.2.16")
        assertTrue(emulatorVirtualSubnet.isEmpty())
    }
}
