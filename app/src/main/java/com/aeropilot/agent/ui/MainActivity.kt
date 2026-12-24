package com.aeropilot.agent.ui

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.aeropilot.agent.capture.ScreenCaptureService
import com.aeropilot.agent.data.AgentPrefs
import com.aeropilot.agent.engine.AgentSessionController
import com.aeropilot.agent.model.AgentConfig
import com.aeropilot.agent.model.AgentMode
import com.aeropilot.agent.model.AiProvider
import com.aeropilot.agent.service.PilotAccessibilityService

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val autoStart = intent?.getBooleanExtra(EXTRA_AUTO_START, false) ?: false
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize()) {
                    AeroPilotScreen(autoStartRequested = autoStart)
                }
            }
        }
    }

    companion object {
        const val EXTRA_AUTO_START = "auto_start_session"
    }
}

@Composable
private fun AeroPilotScreen(autoStartRequested: Boolean) {
    val context = LocalContext.current
    val prefs = remember { AgentPrefs(context) }
    var config by remember { mutableStateOf(prefs.load()) }
    var commandText by remember { mutableStateOf("") }
    var pendingGoal by remember { mutableStateOf("") }

    val session by AgentSessionController.state.collectAsState()
    val accessibilityReady = PilotAccessibilityService.instance != null

    val projectionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK && result.data != null) {
            val serviceIntent = Intent(context, ScreenCaptureService::class.java).apply {
                putExtra(ScreenCaptureService.EXTRA_RESULT_CODE, result.resultCode)
                putExtra(ScreenCaptureService.EXTRA_RESULT_DATA, result.data)
            }
            ContextCompat.startForegroundService(context, serviceIntent)
            AgentSessionController.startSession(context, pendingGoal)
            pendingGoal = ""
        }
    }

    val permissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions()
    ) {
        val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projectionLauncher.launch(mpm.createScreenCaptureIntent())
    }

    fun beginCaptureAndSession(goal: String) {
        prefs.save(config)
        pendingGoal = goal
        val needed = mutableListOf(Manifest.permission.RECORD_AUDIO)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            needed.add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val missing = needed.filter {
            ContextCompat.checkSelfPermission(context, it) != PackageManager.PERMISSION_GRANTED
        }
        if (missing.isNotEmpty()) {
            permissionLauncher.launch(missing.toTypedArray())
        } else {
            val mpm = context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            projectionLauncher.launch(mpm.createScreenCaptureIntent())
        }
    }

    LaunchedEffect(autoStartRequested) {
        if (autoStartRequested && !session.active && accessibilityReady) {
            beginCaptureAndSession("")
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Text(
                text = "AeroPilot",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold
            )
            Text(
                text = "Voice + vision Android mobile agent (Gemini & OpenAI-compatible)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Status: ${session.statusText}", fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (accessibilityReady) "Accessibility service: Connected" else "Accessibility service: Disabled",
                        color = if (accessibilityReady) Color(0xFF4ADE80) else Color(0xFFF87171),
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (!accessibilityReady) {
                            OutlinedButton(onClick = {
                                context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                            }) {
                                Text("Enable Accessibility")
                            }
                        }
                        if (!session.active) {
                            Button(
                                enabled = accessibilityReady,
                                onClick = { beginCaptureAndSession(commandText.trim()) }
                            ) {
                                Text("Start Session")
                            }
                        } else {
                            Button(
                                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFDC2626)),
                                onClick = { AgentSessionController.stopSession("Stopped by user") }
                            ) {
                                Text("Stop Session")
                            }
                        }
                    }
                }
            }
        }

        if (session.pendingConfirmation != null) {
            item {
                Card(
                    colors = CardDefaults.cardColors(containerColor = Color(0xFF422006)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Confirmation Required", fontWeight = FontWeight.Bold, color = Color(0xFFFDE047))
                        Text(session.pendingConfirmation?.reason.orEmpty())
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { AgentSessionController.approvePendingAction() }) {
                                Text("Approve Step")
                            }
                            OutlinedButton(onClick = { AgentSessionController.stopSession("Cancelled at confirmation") }) {
                                Text("Cancel")
                            }
                        }
                    }
                }
            }
        }

        item {
            OutlinedTextField(
                value = commandText,
                onValueChange = { commandText = it },
                label = { Text("Command (or just speak once started)") },
                placeholder = { Text("e.g., Open Settings and turn on Dark Mode") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            if (session.active && commandText.isNotBlank()) {
                Spacer(modifier = Modifier.height(6.dp))
                Button(onClick = {
                    AgentSessionController.submitGoal(commandText)
                    commandText = ""
                }) {
                    Text("Send Command")
                }
            }
        }

        item {
            Text("Backend Provider", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AiProvider.entries.forEach { provider ->
                    FilterChip(
                        selected = config.provider == provider,
                        onClick = {
                            config = config.copy(
                                provider = provider,
                                baseUrl = provider.defaultBaseUrl,
                                model = provider.defaultModel
                            )
                            prefs.save(config)
                        },
                        label = { Text(provider.displayName) }
                    )
                }
            }
        }

        item {
            Text("Control Mode", fontWeight = FontWeight.SemiBold)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AgentMode.entries.forEach { mode ->
                    FilterChip(
                        selected = config.mode == mode,
                        onClick = {
                            config = config.copy(mode = mode)
                            prefs.save(config)
                        },
                        label = { Text(mode.label) }
                    )
                }
            }
        }

        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = config.apiKey,
                    onValueChange = {
                        config = config.copy(apiKey = it)
                        prefs.save(config)
                    },
                    label = { Text("API Key (optional for local FreeLLMAPI)") },
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = config.baseUrl,
                    onValueChange = {
                        config = config.copy(baseUrl = it)
                        prefs.save(config)
                    },
                    label = { Text("Base URL") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                OutlinedTextField(
                    value = config.model,
                    onValueChange = {
                        config = config.copy(model = it)
                        prefs.save(config)
                    },
                    label = { Text("Model ID") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Text("Speak responses aloud (TTS)")
                    Switch(
                        checked = config.speakResponses,
                        onCheckedChange = {
                            config = config.copy(speakResponses = it)
                            prefs.save(config)
                        }
                    )
                }
            }
        }

        item {
            Text("Live Action Log", fontWeight = FontWeight.SemiBold)
        }

        items(session.logs.reversed()) { entry ->
            Text(
                text = "• ${entry.summary}",
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.isError) Color(0xFFF87171) else MaterialTheme.colorScheme.onSurface
            )
        }
    }
}
