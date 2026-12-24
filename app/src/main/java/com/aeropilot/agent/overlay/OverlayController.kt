package com.aeropilot.agent.overlay

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView

class OverlayController(
    private val context: Context,
    private val onStopClicked: () -> Unit,
    private val onMuteClicked: () -> Unit
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var hudView: LinearLayout? = null
    private var statusTextView: TextView? = null
    private var muteButton: Button? = null
    private var annotationView: AnnotationCanvasView? = null

    fun show(status: String, muted: Boolean) {
        mainHandler.post {
            if (annotationView == null) {
                annotationView = AnnotationCanvasView(context)
                val canvasParams = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                )
                runCatching { wm.addView(annotationView, canvasParams) }
            }

            if (hudView == null) {
                val container = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(28, 16, 20, 16)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#E6141A24"))
                        cornerRadius = 56f
                        setStroke(2, Color.parseColor("#FF38BDF8"))
                    }
                }

                val label = TextView(context).apply {
                    text = status
                    setTextColor(Color.WHITE)
                    textSize = 13f
                    maxLines = 1
                    setPadding(0, 0, 20, 0)
                }

                val muteBtn = Button(context).apply {
                    text = if (muted) "Unmute" else "Mute"
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#FF253244"))
                        cornerRadius = 32f
                    }
                    setPadding(20, 8, 20, 8)
                    setOnClickListener { onMuteClicked() }
                }

                val stopBtn = Button(context).apply {
                    text = "Stop"
                    textSize = 11f
                    setTextColor(Color.WHITE)
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#FFDC2626"))
                        cornerRadius = 32f
                    }
                    setPadding(22, 8, 22, 8)
                    setOnClickListener { onStopClicked() }
                }

                val spacer = View(context).apply {
                    layoutParams = LinearLayout.LayoutParams(12, 1)
                }

                container.addView(label)
                container.addView(muteBtn)
                container.addView(spacer)
                container.addView(stopBtn)

                val hudParams = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                    y = 96
                }

                hudView = container
                statusTextView = label
                muteButton = muteBtn
                runCatching { wm.addView(container, hudParams) }
            } else {
                updateStatus(status, muted)
            }
        }
    }

    fun updateStatus(status: String, muted: Boolean) {
        mainHandler.post {
            statusTextView?.text = status
            muteButton?.text = if (muted) "Unmute" else "Mute"
        }
    }

    fun showTapMarker(px: Float, py: Float, label: String = "") {
        mainHandler.post {
            annotationView?.setTap(px, py, label)
            mainHandler.postDelayed({ annotationView?.clear() }, 1400L)
        }
    }

    fun showSwipeMarker(x1: Float, y1: Float, x2: Float, y2: Float, label: String = "") {
        mainHandler.post {
            annotationView?.setSwipe(x1, y1, x2, y2, label)
            mainHandler.postDelayed({ annotationView?.clear() }, 1400L)
        }
    }

    fun hide() {
        mainHandler.post {
            hudView?.let { runCatching { wm.removeView(it) } }
            annotationView?.let { runCatching { wm.removeView(it) } }
            hudView = null
            statusTextView = null
            muteButton = null
            annotationView = null
        }
    }

    private class AnnotationCanvasView(context: Context) : View(context) {
        private var tapX: Float? = null
        private var tapY: Float? = null
        private var swipeEndX: Float? = null
        private var swipeEndY: Float? = null
        private var caption: String = ""

        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#FF38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 8f
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#4438BDF8")
            style = Paint.Style.FILL
        }
        private val pillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#DD0F172A")
            style = Paint.Style.FILL
        }
        private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = 36f
        }

        fun setTap(x: Float, y: Float, label: String) {
            tapX = x
            tapY = y
            swipeEndX = null
            swipeEndY = null
            caption = label
            invalidate()
        }

        fun setSwipe(x1: Float, y1: Float, x2: Float, y2: Float, label: String) {
            tapX = x1
            tapY = y1
            swipeEndX = x2
            swipeEndY = y2
            caption = label
            invalidate()
        }

        fun clear() {
            tapX = null
            tapY = null
            swipeEndX = null
            swipeEndY = null
            caption = ""
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            val x1 = tapX ?: return
            val y1 = tapY ?: return

            val x2 = swipeEndX
            val y2 = swipeEndY
            if (x2 != null && y2 != null) {
                canvas.drawLine(x1, y1, x2, y2, ringPaint)
                canvas.drawCircle(x1, y1, 20f, fillPaint)
                canvas.drawCircle(x2, y2, 30f, ringPaint)
            } else {
                canvas.drawCircle(x1, y1, 44f, fillPaint)
                canvas.drawCircle(x1, y1, 44f, ringPaint)
                canvas.drawCircle(x1, y1, 10f, ringPaint)
            }

            if (caption.isNotBlank()) {
                val textWidth = textPaint.measureText(caption)
                val left = (x1 - textWidth / 2f).coerceIn(24f, (width - textWidth - 48f).coerceAtLeast(24f))
                val top = (y1 - 110f).coerceAtLeast(180f)
                val rect = RectF(left - 20f, top - 44f, left + textWidth + 20f, top + 16f)
                canvas.drawRoundRect(rect, 20f, 20f, pillPaint)
                canvas.drawText(caption, left, top, textPaint)
            }
        }
    }
}
