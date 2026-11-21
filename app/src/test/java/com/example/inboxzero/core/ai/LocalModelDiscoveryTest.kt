package com.example.inboxzero.core.ai

import com.example.inboxzero.core.ai.client.OpenAiCompatibleClient
import com.example.inboxzero.core.ai.config.AiEndpointConfig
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
}
