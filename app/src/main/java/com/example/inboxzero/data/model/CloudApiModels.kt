package com.example.inboxzero.data.model

/**
 * 线上云端 API 服务商枚举（首位预置 Google Gemini AI Studio）
 */
enum class CloudProviderType(
    val shortBrandName: String,
    val defaultBaseUrl: String,
    val presetModels: List<String>,
    val keyPrefixHint: String
) {
    GEMINI(
        shortBrandName = "Google Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/openai",
        presetModels = listOf(
            "gemini-2.5-flash",
            "gemini-2.5-flash-lite",
            "gemini-2.5-pro"
        ),
        keyPrefixHint = "AIzaSy..."
    ),
    DEEPSEEK(
        shortBrandName = "DeepSeek",
        defaultBaseUrl = "https://api.deepseek.com/v1",
        presetModels = listOf(
            "deepseek-chat",
            "deepseek-reasoner"
        ),
        keyPrefixHint = "sk-..."
    ),
    QWEN(
        shortBrandName = "Qwen (百炼)",
        defaultBaseUrl = "https://dashscope.aliyuncs.com/compatible-mode/v1",
        presetModels = listOf(
            "qwen-plus",
            "qwen-max",
            "qwen-turbo"
        ),
        keyPrefixHint = "sk-..."
    ),
    SILICONFLOW(
        shortBrandName = "SiliconFlow",
        defaultBaseUrl = "https://api.siliconflow.cn/v1",
        presetModels = listOf(
            "Qwen/Qwen3-30B-A3B",
            "deepseek-ai/DeepSeek-V3"
        ),
        keyPrefixHint = "sk-..."
    ),
    OPENAI(
        shortBrandName = "OpenAI",
        defaultBaseUrl = "https://api.openai.com/v1",
        presetModels = listOf(
            "gpt-4o-mini",
            "gpt-4o"
        ),
        keyPrefixHint = "sk-..."
    ),
    CUSTOM(
        shortBrandName = "Custom API",
        defaultBaseUrl = "",
        presetModels = emptyList(),
        keyPrefixHint = "sk-..."
    );

    val requiresExplicitUrl: Boolean
        get() = this == CUSTOM
}

/**
 * 算力端点活性健康状态枚举
 */
enum class EndpointHealthStatus {
    IDLE,
    CHECKING,
    ONLINE,
    RATE_LIMITED,
    OFFLINE
}

/**
 * 已保存的线上云端 API 模型配置档案
 */
data class CloudApiProfile(
    val id: String,
    val provider: CloudProviderType,
    val baseUrl: String,
    val apiKey: String,
    val modelName: String,
    val healthStatus: EndpointHealthStatus = EndpointHealthStatus.ONLINE,
    val lastLatencyMs: Long? = null
) {
    val displayTitle: String
        get() = "${provider.shortBrandName} · $modelName"

    val maskedApiKey: String
        get() = maskSecretKey(apiKey)

    companion object {
        fun maskSecretKey(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return "••••••••"
            if (trimmed.length <= 8) return "${trimmed.take(2)}••••${trimmed.takeLast(2)}"
            return "${trimmed.take(4)}••••${trimmed.takeLast(4)}"
        }
    }
}
