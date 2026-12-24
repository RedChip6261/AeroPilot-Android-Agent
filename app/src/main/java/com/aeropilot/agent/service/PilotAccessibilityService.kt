package com.aeropilot.agent.service

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Intent
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.aeropilot.agent.engine.AgentSessionController
import com.aeropilot.agent.overlay.OverlayController
import kotlinx.coroutines.suspendCancellableCoroutine
import org.json.JSONArray
import org.json.JSONObject
import kotlin.coroutines.resume

class PilotAccessibilityService : AccessibilityService() {

    private var overlay: OverlayController? = null

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        overlay = OverlayController(
            context = this,
            onStopClicked = { AgentSessionController.stopSession("Stopped by user") },
            onMuteClicked = { AgentSessionController.toggleMute() }
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Screen observation is pulled on demand per agent step to keep battery and CPU usage low.
    }

    override fun onInterrupt() {
        AgentSessionController.stopSession("Accessibility interrupted")
    }

    override fun onDestroy() {
        overlay?.hide()
        overlay = null
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun showHud(status: String, muted: Boolean) {
        overlay?.show(status, muted)
    }

    fun updateHud(status: String, muted: Boolean) {
        overlay?.updateStatus(status, muted)
    }

    fun hideHud() {
        overlay?.hide()
    }

    fun screenWidth(): Int = resources.displayMetrics.widthPixels
    fun screenHeight(): Int = resources.displayMetrics.heightPixels

    fun toPixelX(normX: Int): Float = (normX.coerceIn(0, 1000) / 1000f) * screenWidth()
    fun toPixelY(normY: Int): Float = (normY.coerceIn(0, 1000) / 1000f) * screenHeight()

    fun highlightTap(normX: Int, normY: Int, label: String) {
        overlay?.showTapMarker(toPixelX(normX), toPixelY(normY), label)
    }

    fun highlightSwipe(x1: Int, y1: Int, x2: Int, y2: Int, label: String) {
        overlay?.showSwipeMarker(toPixelX(x1), toPixelY(y1), toPixelX(x2), toPixelY(y2), label)
    }

    suspend fun performTap(normX: Int, normY: Int, label: String = ""): Boolean {
        val px = toPixelX(normX)
        val py = toPixelY(normY)
        overlay?.showTapMarker(px, py, label)
        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 60L)
        return dispatchGestureAsync(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performLongPress(normX: Int, normY: Int, label: String = ""): Boolean {
        val px = toPixelX(normX)
        val py = toPixelY(normY)
        overlay?.showTapMarker(px, py, label)
        val path = Path().apply { moveTo(px, py) }
        val stroke = GestureDescription.StrokeDescription(path, 0L, 700L)
        return dispatchGestureAsync(GestureDescription.Builder().addStroke(stroke).build())
    }

    suspend fun performSwipe(x1: Int, y1: Int, x2: Int, y2: Int, durationMs: Long, label: String = ""): Boolean {
        val sx = toPixelX(x1)
        val sy = toPixelY(y1)
        val ex = toPixelX(x2)
        val ey = toPixelY(y2)
        overlay?.showSwipeMarker(sx, sy, ex, ey, label)
        val path = Path().apply {
            moveTo(sx, sy)
            lineTo(ex, ey)
        }
        val safeDuration = durationMs.coerceIn(120L, 1200L)
        val stroke = GestureDescription.StrokeDescription(path, 0L, safeDuration)
        return dispatchGestureAsync(GestureDescription.Builder().addStroke(stroke).build())
    }

    fun typeText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        val target = findEditableNode(root) ?: return false
        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        return target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
    }

    fun pressBack(): Boolean = performGlobalAction(GLOBAL_ACTION_BACK)
    fun pressHome(): Boolean = performGlobalAction(GLOBAL_ACTION_HOME)
    fun pressRecents(): Boolean = performGlobalAction(GLOBAL_ACTION_RECENTS)

    fun launchApp(query: String): Boolean {
        val pm = packageManager
        val directIntent = pm.getLaunchIntentForPackage(query)
        if (directIntent != null) {
            directIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(directIntent)
            return true
        }
        val mainIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val apps = pm.queryIntentActivities(mainIntent, 0)
        val match = apps.firstOrNull { info ->
            val label = info.loadLabel(pm).toString()
            label.equals(query, ignoreCase = true) || label.contains(query, ignoreCase = true)
        } ?: return false
        val launchIntent = pm.getLaunchIntentForPackage(match.activityInfo.packageName) ?: return false
        launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(launchIntent)
        return true
    }

    fun dumpCompactUiTree(maxNodes: Int = 65): String {
        val root = rootInActiveWindow ?: return "[]"
        val width = screenWidth().coerceAtLeast(1)
        val height = screenHeight().coerceAtLeast(1)
        val nodes = JSONArray()
        val rect = Rect()

        fun visit(node: AccessibilityNodeInfo?) {
            if (node == null || nodes.length() >= maxNodes) return
            val text = node.text?.toString()?.trim().orEmpty()
            val desc = node.contentDescription?.toString()?.trim().orEmpty()
            val interesting = node.isClickable || node.isEditable || node.isScrollable ||
                text.isNotEmpty() || desc.isNotEmpty()

            if (interesting && node.isVisibleToUser) {
                node.getBoundsInScreen(rect)
                if (rect.width() > 4 && rect.height() > 4) {
                    val cx = ((rect.centerX().toFloat() / width) * 1000).toInt().coerceIn(0, 1000)
                    val cy = ((rect.centerY().toFloat() / height) * 1000).toInt().coerceIn(0, 1000)
                    val obj = JSONObject().apply {
                        put("cx", cx)
                        put("cy", cy)
                        if (text.isNotEmpty()) put("text", text.take(80))
                        if (desc.isNotEmpty()) put("desc", desc.take(80))
                        if (node.isClickable) put("click", true)
                        if (node.isEditable) put("edit", true)
                        if (node.isPassword) put("pwd", true)
                    }
                    nodes.put(obj)
                }
            }
            for (i in 0 until node.childCount) {
                if (nodes.length() >= maxNodes) break
                visit(node.getChild(i))
            }
        }

        visit(root)
        return nodes.toString()
    }

    private fun findEditableNode(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        if (node.isFocused && node.isEditable) return node
        for (i in 0 until node.childCount) {
            val child = node.getChild(i) ?: continue
            val found = findEditableNode(child)
            if (found != null) return found
        }
        if (node.isEditable) return node
        return null
    }

    private suspend fun dispatchGestureAsync(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val ok = dispatchGesture(
                gesture,
                object : GestureResultCallback() {
                    override fun onCompleted(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(true)
                    }

                    override fun onCancelled(gestureDescription: GestureDescription?) {
                        if (cont.isActive) cont.resume(false)
                    }
                },
                null
            )
            if (!ok && cont.isActive) cont.resume(false)
        }

    companion object {
        @Volatile
        var instance: PilotAccessibilityService? = null
            private set
    }
}
