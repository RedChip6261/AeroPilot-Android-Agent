package com.aeropilot.agent.engine

import android.content.Context
import android.content.Intent
import com.aeropilot.agent.capture.ScreenCaptureService
import com.aeropilot.agent.data.AgentPrefs
import com.aeropilot.agent.llm.VisionAgentClient
import com.aeropilot.agent.model.AgentAction
import com.aeropilot.agent.model.AgentMode
import com.aeropilot.agent.model.SessionState
import com.aeropilot.agent.model.StepLogEntry
import com.aeropilot.agent.service.PilotAccessibilityService
import com.aeropilot.agent.voice.VoiceSessionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

object AgentSessionController {
    private const val SESSION_TIMEOUT_MS = 10 * 60 * 1000L
    private const val MAX_STEPS_PER_GOAL = 25

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val client = VisionAgentClient()

    private val _state = MutableStateFlow(SessionState())
    val state: StateFlow<SessionState> = _state.asStateFlow()

    private var appContext: Context? = null
    private var voiceManager: VoiceSessionManager? = null
    private var goalJob: Job? = null
    private var timeoutJob: Job? = null

    fun startSession(context: Context, initialGoal: String = "") {
        appContext = context.applicationContext
        val a11y = PilotAccessibilityService.instance
        if (a11y == null) {
            appendLog("Enable AeroPilot Controls in Accessibility Settings first.", isError = true)
            return
        }

        _state.update {
            it.copy(
                active = true,
                statusText = if (initialGoal.isBlank()) "Listening..." else "Starting...",
                currentGoal = initialGoal,
                micMuted = false,
                pendingConfirmation = null
            )
        }
        a11y.showHud(_state.value.statusText, muted = false)
        appendLog("Session started (auto-stops after 10 min).")

        voiceManager?.release()
        voiceManager = VoiceSessionManager(context.applicationContext) { heard ->
            handleVoiceTranscript(heard)
        }
        voiceManager?.startListening()

        timeoutJob?.cancel()
        timeoutJob = scope.launch {
            delay(SESSION_TIMEOUT_MS)
            stopSession("10-minute safety timeout reached")
        }

        if (initialGoal.isNotBlank()) {
            runGoal(initialGoal)
        }
    }

    fun submitGoal(goal: String) {
        if (!_state.value.active) return
        if (goal.isBlank()) return
        runGoal(goal.trim())
    }

    fun toggleMute() {
        val nextMuted = !_state.value.micMuted
        _state.update { it.copy(micMuted = nextMuted) }
        if (nextMuted) {
            voiceManager?.stopListening()
        } else {
            voiceManager?.startListening()
        }
        PilotAccessibilityService.instance?.updateHud(_state.value.statusText, nextMuted)
    }

    fun approvePendingAction() {
        val pending = _state.value.pendingConfirmation ?: return
        _state.update { it.copy(pendingConfirmation = null) }
        scope.launch {
            executeAction(pending, forceAct = true)
            val goal = _state.value.currentGoal
            if (goal.isNotBlank() && _state.value.active) {
                runGoal(goal)
            }
        }
    }

    fun stopSession(reason: String = "Stopped") {
        goalJob?.cancel()
        timeoutJob?.cancel()
        goalJob = null
        timeoutJob = null

        voiceManager?.release()
        voiceManager = null

        PilotAccessibilityService.instance?.hideHud()
        appContext?.let { ctx ->
            ctx.stopService(Intent(ctx, ScreenCaptureService::class.java))
        }

        _state.update {
            it.copy(
                active = false,
                statusText = reason,
                pendingConfirmation = null
            )
        }
        appendLog("Session ended: $reason")
    }

    private fun handleVoiceTranscript(heard: String) {
        val lower = heard.lowercase()
        if (lower == "stop" || lower == "cancel" || lower.contains("stop aeropilot")) {
            stopSession("Stopped by voice command")
            return
        }
        if (_state.value.pendingConfirmation != null && (lower.contains("yes") || lower.contains("confirm") || lower.contains("proceed"))) {
            approvePendingAction()
            return
        }
        appendLog("Voice: \"$heard\"")
        runGoal(heard)
    }

    private fun runGoal(goal: String) {
        val ctx = appContext ?: return
        val config = AgentPrefs(ctx).load()
        if (config.apiKey.isBlank() && config.provider.name == "GEMINI") {
            appendLog("Missing API key. Add your Gemini API key in settings.", isError = true)
            updateStatus("Missing API key")
            return
        }

        goalJob?.cancel()
        goalJob = scope.launch {
            _state.update { it.copy(currentGoal = goal, pendingConfirmation = null) }
            val history = mutableListOf<String>()

            for (step in 1..MAX_STEPS_PER_GOAL) {
                if (!isActive || !_state.value.active) break
                val a11y = PilotAccessibilityService.instance ?: break

                updateStatus("Step $step: Observing...")
                val uiTree = a11y.dumpCompactUiTree()
                val screenshot = ScreenCaptureService.instance?.captureJpegBase64()

                updateStatus("Step $step: Thinking...")
                val action = try {
                    client.nextAction(config, goal, uiTree, screenshot, history)
                } catch (t: Throwable) {
                    appendLog("Model error: ${t.message}", isError = true)
                    updateStatus("Model error")
                    break
                }

                if (action.speak.isNotBlank() && config.speakResponses) {
                    voiceManager?.speak(action.speak)
                }

                if (action.type == "done") {
                    appendLog("Done: ${action.reason.ifBlank { "Task completed" }}")
                    updateStatus("Listening...")
                    break
                }

                if (action.type == "ask_user") {
                    appendLog("Agent asks: ${action.speak.ifBlank { action.reason }}")
                    updateStatus("Waiting for your reply...")
                    break
                }

                if (action.requiresConfirmation || isSensitiveAction(action)) {
                    _state.update { it.copy(pendingConfirmation = action) }
                    updateStatus("Confirm: ${action.reason.take(28)}")
                    appendLog("Paused for confirmation: ${action.type} (${action.reason})")
                    if (config.speakResponses) {
                        voiceManager?.speak("Say confirm to continue: ${action.reason}")
                    }
                    break
                }

                val summary = executeAction(action, forceAct = config.mode == AgentMode.ACT)
                history.add(summary)
                appendLog("Step $step: $summary")

                if (config.mode == AgentMode.GUIDE) {
                    updateStatus("Guide shown — tap to continue")
                    break
                }
                delay(900L)
            }
        }
    }

    private suspend fun executeAction(action: AgentAction, forceAct: Boolean): String {
        val a11y = PilotAccessibilityService.instance ?: return "Accessibility unavailable"
        updateStatus(action.reason.ifBlank { action.type }.take(30))

        if (!forceAct) {
            val x = action.x ?: 500
            val y = action.y ?: 500
            a11y.highlightTap(x, y, action.reason.ifBlank { "Tap here" })
            return "Guide highlight at ($x, $y): ${action.reason}"
        }

        return when (action.type) {
            "tap" -> {
                val x = action.x ?: 500
                val y = action.y ?: 500
                a11y.performTap(x, y, action.reason)
                "Tapped ($x, $y) ${action.reason}"
            }
            "long_press" -> {
                val x = action.x ?: 500
                val y = action.y ?: 500
                a11y.performLongPress(x, y, action.reason)
                "Long-pressed ($x, $y) ${action.reason}"
            }
            "swipe" -> {
                val x1 = action.x ?: 500
                val y1 = action.y ?: 750
                val x2 = action.x2 ?: 500
                val y2 = action.y2 ?: 250
                a11y.performSwipe(x1, y1, x2, y2, action.durationMs, action.reason)
                "Swiped ($x1,$y1)->($x2,$y2)"
            }
            "type" -> {
                val txt = action.text.orEmpty()
                a11y.typeText(txt)
                "Typed \"${txt.take(30)}\""
            }
            "open_app" -> {
                val pkg = action.packageName.orEmpty()
                val ok = a11y.launchApp(pkg)
                if (ok) "Opened $pkg" else "Could not find app $pkg"
            }
            "back" -> {
                a11y.pressBack()
                "Pressed Back"
            }
            "home" -> {
                a11y.pressHome()
                "Pressed Home"
            }
            "recents" -> {
                a11y.pressRecents()
                "Opened Recents"
            }
            "annotate" -> {
                val x = action.x ?: 500
                val y = action.y ?: 500
                a11y.highlightTap(x, y, action.reason)
                "Annotated ($x, $y)"
            }
            "wait" -> {
                delay(1200L)
                "Waited for UI"
            }
            else -> "No-op (${action.type})"
        }
    }

    private fun isSensitiveAction(action: AgentAction): Boolean {
        val text = "${action.reason} ${action.text.orEmpty()}".lowercase()
        val guardWords = listOf("pay", "purchase", "buy now", "checkout", "transfer", "delete account", "otp", "password")
        return guardWords.any { text.contains(it) }
    }

    private fun updateStatus(status: String) {
        _state.update { it.copy(statusText = status) }
        PilotAccessibilityService.instance?.updateHud(status, _state.value.micMuted)
    }

    private fun appendLog(message: String, isError: Boolean = false) {
        _state.update { current ->
            val updated = (current.logs + StepLogEntry(summary = message, isError = isError)).takeLast(40)
            current.copy(logs = updated)
        }
    }
}
