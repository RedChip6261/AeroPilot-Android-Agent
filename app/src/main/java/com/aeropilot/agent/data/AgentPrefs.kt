package com.aeropilot.agent.data

import android.content.Context
import com.aeropilot.agent.model.AgentConfig
import com.aeropilot.agent.model.AgentMode
import com.aeropilot.agent.model.AiProvider

class AgentPrefs(context: Context) {
    private val prefs = context.getSharedPreferences("aeropilot_prefs", Context.MODE_PRIVATE)

    fun load(): AgentConfig {
        val provider = runCatching {
            AiProvider.valueOf(prefs.getString("provider", AiProvider.GEMINI.name) ?: AiProvider.GEMINI.name)
        }.getOrDefault(AiProvider.GEMINI)

        val mode = runCatching {
            AgentMode.valueOf(prefs.getString("mode", AgentMode.ACT.name) ?: AgentMode.ACT.name)
        }.getOrDefault(AgentMode.ACT)

        return AgentConfig(
            provider = provider,
            apiKey = prefs.getString("api_key", "") ?: "",
            baseUrl = prefs.getString("base_url", provider.defaultBaseUrl) ?: provider.defaultBaseUrl,
            model = prefs.getString("model", provider.defaultModel) ?: provider.defaultModel,
            mode = mode,
            speakResponses = prefs.getBoolean("speak_responses", true)
        )
    }

    fun save(config: AgentConfig) {
        prefs.edit()
            .putString("provider", config.provider.name)
            .putString("api_key", config.apiKey.trim())
            .putString("base_url", config.baseUrl.trim())
            .putString("model", config.model.trim())
            .putString("mode", config.mode.name)
            .putBoolean("speak_responses", config.speakResponses)
            .apply()
    }
}
