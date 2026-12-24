package com.aeropilot.agent.model

enum class AiProvider(val displayName: String, val defaultModel: String, val defaultBaseUrl: String) {
    GEMINI(
        displayName = "Google Gemini API",
        defaultModel = "gemini-2.5-flash",
        defaultBaseUrl = "https://generativelanguage.googleapis.com"
    ),
    OPENAI_COMPATIBLE(
        displayName = "OpenAI-Compatible / FreeLLMAPI",
        defaultModel = "gpt-4o",
        defaultBaseUrl = "http://127.0.0.1:3001/v1"
    )
}

enum class AgentMode(val label: String) {
    ACT("Act (Autonomous)"),
    GUIDE("Guide (Visual Hints Only)")
}

data class AgentConfig(
    val provider: AiProvider = AiProvider.GEMINI,
    val apiKey: String = "",
    val baseUrl: String = AiProvider.GEMINI.defaultBaseUrl,
    val model: String = AiProvider.GEMINI.defaultModel,
    val mode: AgentMode = AgentMode.ACT,
    val speakResponses: Boolean = true
)

data class AgentAction(
    val type: String,
    val x: Int? = null,
    val y: Int? = null,
    val x2: Int? = null,
    val y2: Int? = null,
    val text: String? = null,
    val packageName: String? = null,
    val durationMs: Long = 350L,
    val reason: String = "",
    val speak: String = "",
    val requiresConfirmation: Boolean = false
)

data class StepLogEntry(
    val timestampMs: Long = System.currentTimeMillis(),
    val summary: String,
    val isError: Boolean = false
)

data class SessionState(
    val active: Boolean = false,
    val statusText: String = "Idle",
    val currentGoal: String = "",
    val micMuted: Boolean = false,
    val pendingConfirmation: AgentAction? = null,
    val logs: List<StepLogEntry> = emptyList()
)
