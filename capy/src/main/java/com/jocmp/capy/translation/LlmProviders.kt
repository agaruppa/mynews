package com.jocmp.capy.translation

/**
 * Known OpenAI-compatible providers. Picking one in the settings fills the endpoint and the first
 * model, so the owner never has to remember a base URL. [CUSTOM] keeps the fields free-form for
 * everything else (a self-hosted gateway, an Azure deployment, a local server).
 *
 * The base URLs are already normalized: [normalizeEndpoint] leaves each of them untouched.
 */
enum class LlmProvider(
    val id: String,
    val displayName: String,
    val baseUrl: String,
    val models: List<String>,
) {
    DEEPSEEK(
        id = "deepseek",
        displayName = "DeepSeek",
        baseUrl = "https://api.deepseek.com/v1",
        models = listOf("deepseek-chat", "deepseek-reasoner"),
    ),
    OPENAI(
        id = "openai",
        displayName = "OpenAI",
        baseUrl = "https://api.openai.com/v1",
        models = listOf("gpt-4o-mini", "gpt-4o"),
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        baseUrl = "https://openrouter.ai/api/v1",
        models = listOf("openai/gpt-4o-mini", "meta-llama/llama-3.3-70b-instruct"),
    ),
    GROQ(
        id = "groq",
        displayName = "Groq",
        baseUrl = "https://api.groq.com/openai/v1",
        models = listOf("llama-3.3-70b-versatile", "llama-3.1-8b-instant"),
    ),
    MISTRAL(
        id = "mistral",
        displayName = "Mistral",
        baseUrl = "https://api.mistral.ai/v1",
        models = listOf("mistral-large-latest", "mistral-small-latest"),
    ),
    TOGETHER(
        id = "together",
        displayName = "Together",
        baseUrl = "https://api.together.xyz/v1",
        models = listOf("meta-llama/Llama-3.3-70B-Instruct-Turbo"),
    ),
    OLLAMA(
        id = "ollama",
        displayName = "Ollama",
        baseUrl = "http://127.0.0.1:11434/v1",
        models = listOf("llama3.2", "qwen2.5"),
    ),

    /** Name comes from the `ai_settings_provider_custom` string resource. */
    CUSTOM(
        id = "custom",
        displayName = "",
        baseUrl = "",
        models = emptyList(),
    ),
    ;

    val isCustom: Boolean
        get() = this == CUSTOM

    companion object {
        fun fromId(id: String): LlmProvider = entries.firstOrNull { it.id == id } ?: CUSTOM

        /**
         * Guesses the provider of an endpoint saved before the picker existed. An unknown address
         * is [CUSTOM], so the fields keep whatever the owner typed.
         */
        fun fromEndpoint(endpoint: String): LlmProvider {
            val normalized = normalizeEndpoint(endpoint)

            if (normalized.isEmpty()) return CUSTOM

            return entries.firstOrNull { provider ->
                !provider.isCustom && normalizeEndpoint(provider.baseUrl) == normalized
            } ?: CUSTOM
        }
    }
}
