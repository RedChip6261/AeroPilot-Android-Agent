package com.aeropilot.agent.llm

import com.aeropilot.agent.model.AgentAction
import com.aeropilot.agent.model.AgentConfig
import com.aeropilot.agent.model.AgentMode
import com.aeropilot.agent.model.AiProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

class VisionAgentClient {
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .build()

    suspend fun nextAction(
        config: AgentConfig,
        goal: String,
        uiTreeJson: String,
        screenshotBase64: String?,
        history: List<String>
    ): AgentAction = withContext(Dispatchers.IO) {
        val systemPrompt = buildSystemPrompt(config.mode)
        val userText = buildString {
            append("Goal: ").append(goal).append("\n")
            if (history.isNotEmpty()) {
                append("Recent steps:\n")
                history.takeLast(8).forEachIndexed { idx, step ->
                    append("${idx + 1}. $step\n")
                }
            }
            append("Interactive UI elements (0..1000 normalized coords):\n")
            append(uiTreeJson)
        }

        val rawText = when (config.provider) {
            AiProvider.GEMINI -> callGemini(config, systemPrompt, userText, screenshotBase64)
            AiProvider.OPENAI_COMPATIBLE -> callOpenAiCompatible(config, systemPrompt, userText, screenshotBase64)
        }
        parseAction(rawText)
    }

    private fun callGemini(
        config: AgentConfig,
        systemPrompt: String,
        userText: String,
        screenshotBase64: String?
    ): String {
        val base = config.baseUrl.trimEnd('/')
        val url = "$base/v1beta/models/${config.model}:generateContent?key=${config.apiKey}"

        val userParts = JSONArray().apply {
            put(JSONObject().put("text", userText))
            if (!screenshotBase64.isNullOrBlank()) {
                put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", screenshotBase64)
                    )
                )
            }
        }

        val payload = JSONObject().apply {
            put(
                "system_instruction",
                JSONObject().put("parts", JSONArray().put(JSONObject().put("text", systemPrompt)))
            )
            put(
                "contents",
                JSONArray().put(JSONObject().put("role", "user").put("parts", userParts))
            )
            put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.2)
                    .put("responseMimeType", "application/json")
            )
        }

        val request = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA))
            .build()

        http.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Gemini HTTP ${response.code}: ${body.take(240)}")
            }
            val root = JSONObject(body)
            return root.getJSONArray("candidates")
                .getJSONObject(0)
                .getJSONObject("content")
                .getJSONArray("parts")
                .getJSONObject(0)
                .getString("text")
        }
    }

    private fun callOpenAiCompatible(
        config: AgentConfig,
        systemPrompt: String,
        userText: String,
        screenshotBase64: String?
    ): String {
        val base = config.baseUrl.trimEnd('/')
        val url = if (base.endsWith("/chat/completions")) base else "$base/chat/completions"

        val userContent = JSONArray().apply {
            put(JSONObject().put("type", "text").put("text", userText))
            if (!screenshotBase64.isNullOrBlank()) {
                put(
                    JSONObject()
                        .put("type", "image_url")
                        .put(
                            "image_url",
                            JSONObject().put("url", "data:image/jpeg;base64,$screenshotBase64")
                        )
                )
            }
        }

        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            put(JSONObject().put("role", "user").put("content", userContent))
        }

        val payload = JSONObject().apply {
            put("model", config.model)
            put("temperature", 0.2)
            put("response_format", JSONObject().put("type", "json_object"))
            put("messages", messages)
        }

        val builder = Request.Builder()
            .url(url)
            .post(payload.toString().toRequestBody(JSON_MEDIA))

        if (config.apiKey.isNotBlank()) {
            builder.addHeader("Authorization", "Bearer ${config.apiKey}")
        }

        http.newCall(builder.build()).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("Endpoint HTTP ${response.code}: ${body.take(240)}")
            }
            val root = JSONObject(body)
            return root.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
        }
    }

    private fun parseAction(raw: String): AgentAction {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        val jsonStr = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
        val obj = JSONObject(jsonStr)
        return AgentAction(
            type = obj.optString("type", "done").lowercase(),
            x = if (obj.has("x") && !obj.isNull("x")) obj.optInt("x") else null,
            y = if (obj.has("y") && !obj.isNull("y")) obj.optInt("y") else null,
            x2 = if (obj.has("x2") && !obj.isNull("x2")) obj.optInt("x2") else null,
            y2 = if (obj.has("y2") && !obj.isNull("y2")) obj.optInt("y2") else null,
            text = obj.optString("text", "").ifBlank { null },
            packageName = obj.optString("packageName", "").ifBlank { null },
            durationMs = obj.optLong("durationMs", 350L),
            reason = obj.optString("reason", ""),
            speak = obj.optString("speak", ""),
            requiresConfirmation = obj.optBoolean("requiresConfirmation", false)
        )
    }

    private fun buildSystemPrompt(mode: AgentMode): String = """
You are AeroPilot, a fast Android voice-and-vision mobile agent.
Return ONLY a single JSON object describing the very next step.
Coordinates use a 0..1000 normalized screen grid (x=0 left, x=1000 right, y=0 top, y=1000 bottom).
Current mode: ${mode.name}.
- If mode is GUIDE, prefer "annotate" to circle where the user should tap, or "done" once explained.
- If mode is ACT, pick the single best action to make progress toward the goal.

Allowed action types:
- "tap": {"type":"tap","x":500,"y":600,"reason":"Tap Search","speak":"Opening search"}
- "long_press": {"type":"long_press","x":500,"y":600,"reason":"..."}
- "swipe": {"type":"swipe","x":500,"y":800,"x2":500,"y2":250,"durationMs":320,"reason":"Scroll down"}
- "type": {"type":"type","text":"hello","reason":"Type message"}
- "open_app": {"type":"open_app","packageName":"Instagram","reason":"Open Instagram"}
- "back" | "home" | "recents" | "wait"
- "annotate": {"type":"annotate","x":500,"y":600,"reason":"Tap here to continue","speak":"Tap the highlighted button"}
- "ask_user": {"type":"ask_user","reason":"Need confirmation","speak":"Should I send this message?"}
- "done": {"type":"done","reason":"Task complete","speak":"Done!"}

Safety rule: Set "requiresConfirmation": true BEFORE any payment, purchase, transfer, account deletion, or sending an irreversible message/post.
    """.trimIndent()

    companion object {
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
