package com.agy.screenpilot

import android.animation.ArgbEvaluator
import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.InputType
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import kotlin.math.abs

class OverlayController(
    private val context: Context,
    private val onRunTask: (String) -> Unit,
    private val onStopTask: () -> Unit,
    private val onVoiceInput: () -> Unit
) {
    private val wm = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private var rootView: GlowBoxLayout? = null
    private var rootParams: WindowManager.LayoutParams? = null
    private var collapsedPill: TextView? = null
    private var expandedPanel: LinearLayout? = null
    private var headerTitle: TextView? = null
    private var taskInput: EditText? = null
    private var statusText: TextView? = null
    private var runBtn: Button? = null
    private var voiceBtn: Button? = null
    private var stopBtn: Button? = null

    private var indicatorView: GestureIndicatorView? = null
    private var expanded = false
    private var running = false
    private var listening = false

    val isShowing: Boolean
        get() = rootView != null

    private fun dp(v: Int): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), context.resources.displayMetrics).toInt()

    private fun dpF(v: Float): Float =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, context.resources.displayMetrics)

    private fun roundedBg(color: Int, radiusDp: Int, strokeColor: Int = Color.TRANSPARENT, strokeDp: Int = 0): GradientDrawable {
        return GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
        }
    }

    fun show(): Boolean {
        if (!Settings.canDrawOverlays(context)) return false
        if (rootView != null) return true

        val glowPad = dp(10)
        val container = GlowBoxLayout(context, glowPad, dpF(20f), dpF(16f)).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(glowPad, glowPad, glowPad, glowPad)
            clipToPadding = false
            clipChildren = false
        }

        val pill = TextView(context).apply {
            text = "AGY"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(dp(14), dp(9), dp(14), dp(9))
            background = roundedBg(Color.parseColor("#E60F172A"), 20, Color.parseColor("#38BDF8"), 2)
            elevation = dp(6).toFloat()
        }

        val panel = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = roundedBg(Color.parseColor("#F20B1220"), 16, Color.parseColor("#38BDF8"), 2)
            visibility = View.GONE
            elevation = dp(8).toFloat()
        }

        val headerRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val title = TextView(context).apply {
            text = "⋮⋮ Agy Screen Pilot"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val minBtn = TextView(context).apply {
            text = "  −  "
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            setPadding(dp(6), dp(2), dp(6), dp(2))
            setOnClickListener { setExpanded(false) }
        }
        headerRow.addView(title)
        headerRow.addView(minBtn)

        val input = EditText(context).apply {
            hint = "Type or tap Voice (e.g. Open YouTube)"
            setHintTextColor(Color.parseColor("#94A3B8"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_GO
            setPadding(dp(10), dp(8), dp(10), dp(8))
            background = roundedBg(Color.parseColor("#1E293B"), 10, Color.parseColor("#334155"), 1)
            layoutParams = LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_GO) {
                    triggerRun()
                    true
                } else false
            }
        }

        val btnRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }
        val goButton = Button(context).apply {
            text = "Run"
            isAllCaps = false
            setTextColor(Color.parseColor("#0F172A"))
            background = roundedBg(Color.parseColor("#22C55E"), 10)
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener { triggerRun() }
        }
        val micButton = Button(context).apply {
            text = "Voice"
            isAllCaps = false
            setTextColor(Color.parseColor("#0F172A"))
            background = roundedBg(Color.parseColor("#38BDF8"), 10)
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                marginEnd = dp(6)
            }
            setOnClickListener {
                setFocusable(false)
                onVoiceInput()
            }
        }
        val stopButton = Button(context).apply {
            text = "Stop"
            isAllCaps = false
            setTextColor(Color.WHITE)
            background = roundedBg(Color.parseColor("#EF4444"), 10)
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f)
            setOnClickListener { onStopTask() }
        }
        btnRow.addView(goButton)
        btnRow.addView(micButton)
        btnRow.addView(stopButton)

        val status = TextView(context).apply {
            text = "Ready"
            setTextColor(Color.parseColor("#CBD5E1"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 3
            layoutParams = LinearLayout.LayoutParams(dp(260), LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
        }

        panel.addView(headerRow)
        panel.addView(input)
        panel.addView(btnRow)
        panel.addView(status)

        container.addView(pill)
        container.addView(panel)

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = dp(12)
            y = dp(110)
        }

        attachDragAndClick(pill, params, container, onTap = {
            if (running || listening) {
                setExpanded(true, focusInput = false)
            } else {
                setExpanded(true, focusInput = true)
            }
        })
        attachDragAndClick(panel, params, container, onTap = null)
        attachDragAndClick(headerRow, params, container, onTap = null)
        attachDragAndClick(title, params, container, onTap = null)
        attachDragAndClick(status, params, container, onTap = null)

        wm.addView(container, params)
        rootView = container
        rootParams = params
        collapsedPill = pill
        expandedPanel = panel
        headerTitle = title
        taskInput = input
        statusText = status
        runBtn = goButton
        voiceBtn = micButton
        stopBtn = stopButton
        expanded = false
        syncVisualState()
        return true
    }

    private fun triggerRun() {
        val text = taskInput?.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) {
            updateStatus("Enter a task or tap Voice first.")
            return
        }
        setFocusable(false)
        onRunTask(text)
    }

    private fun attachDragAndClick(
        view: View,
        params: WindowManager.LayoutParams,
        container: View,
        onTap: (() -> Unit)?
    ) {
        var initX = 0
        var initY = 0
        var touchX = 0f
        var touchY = 0f
        var moved = false

        view.setOnTouchListener { _, event ->
            when (event.action) {
                MotionEvent.ACTION_DOWN -> {
                    initX = params.x
                    initY = params.y
                    touchX = event.rawX
                    touchY = event.rawY
                    moved = false
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = (event.rawX - touchX).toInt()
                    val dy = (event.rawY - touchY).toInt()
                    if (abs(dx) > 8 || abs(dy) > 8) moved = true
                    val bounds = wm.currentWindowMetrics.bounds
                    val maxX = (bounds.width() - dp(56)).coerceAtLeast(0)
                    val maxY = (bounds.height() - dp(56)).coerceAtLeast(0)
                    params.x = (initX + dx).coerceIn(0, maxX)
                    params.y = (initY + dy).coerceIn(0, maxY)
                    try { wm.updateViewLayout(container, params) } catch (_: Exception) {}
                    true
                }
                MotionEvent.ACTION_UP -> {
                    if (!moved) onTap?.invoke()
                    true
                }
                else -> false
            }
        }
    }

    fun setExpanded(open: Boolean, focusInput: Boolean = open) {
        mainHandler.post {
            expanded = open
            collapsedPill?.visibility = if (open) View.GONE else View.VISIBLE
            expandedPanel?.visibility = if (open) View.VISIBLE else View.GONE
            rootView?.setExpandedMode(open)
            setFocusable(open && focusInput && !running && !listening)
        }
    }

    private fun setFocusable(focusable: Boolean) {
        val view = rootView ?: return
        val params = rootParams ?: return
        params.flags = if (focusable) {
            WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        } else {
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN
        }
        try { wm.updateViewLayout(view, params) } catch (_: Exception) {}
    }

    fun setRunningState(isRunning: Boolean) {
        mainHandler.post {
            running = isRunning
            if (isRunning) setFocusable(false)
            syncVisualState()
        }
    }

    fun setListeningState(isListening: Boolean) {
        mainHandler.post {
            listening = isListening
            if (isListening) setFocusable(false)
            syncVisualState()
        }
    }

    private fun syncVisualState() {
        runBtn?.isEnabled = !running && !listening
        voiceBtn?.isEnabled = !running

        when {
            listening -> {
                voiceBtn?.text = "Listening…"
                voiceBtn?.setTextColor(Color.WHITE)
                voiceBtn?.background = roundedBg(Color.parseColor("#F43F5E"), 10)
                collapsedPill?.text = "AGY 🎙"
                collapsedPill?.background = roundedBg(Color.parseColor("#E60F172A"), 20, Color.parseColor("#F43F5E"), 2)
                expandedPanel?.background = roundedBg(Color.parseColor("#F20B1220"), 16, Color.parseColor("#F43F5E"), 2)
                headerTitle?.text = "⋮⋮ Agy Screen Pilot • Listening"
                headerTitle?.setTextColor(Color.parseColor("#FB7185"))
                rootView?.setGlowMode(GlowMode.LISTENING)
            }
            running -> {
                voiceBtn?.text = "Voice"
                voiceBtn?.setTextColor(Color.parseColor("#0F172A"))
                voiceBtn?.background = roundedBg(Color.parseColor("#38BDF8"), 10)
                collapsedPill?.text = "AGY ●"
                collapsedPill?.background = roundedBg(Color.parseColor("#E60F172A"), 20, Color.parseColor("#22C55E"), 2)
                expandedPanel?.background = roundedBg(Color.parseColor("#F20B1220"), 16, Color.parseColor("#22C55E"), 2)
                headerTitle?.text = "⋮⋮ Agy Screen Pilot • Working"
                headerTitle?.setTextColor(Color.parseColor("#4ADE80"))
                rootView?.setGlowMode(GlowMode.WORKING)
            }
            else -> {
                voiceBtn?.text = "Voice"
                voiceBtn?.setTextColor(Color.parseColor("#0F172A"))
                voiceBtn?.background = roundedBg(Color.parseColor("#38BDF8"), 10)
                collapsedPill?.text = "AGY"
                collapsedPill?.background = roundedBg(Color.parseColor("#E60F172A"), 20, Color.parseColor("#38BDF8"), 2)
                expandedPanel?.background = roundedBg(Color.parseColor("#F20B1220"), 16, Color.parseColor("#38BDF8"), 2)
                headerTitle?.text = "⋮⋮ Agy Screen Pilot"
                headerTitle?.setTextColor(Color.parseColor("#38BDF8"))
                rootView?.setGlowMode(GlowMode.IDLE)
            }
        }
    }

    fun setTaskText(text: String) {
        mainHandler.post {
            taskInput?.setText(text)
            taskInput?.setSelection(text.length)
        }
    }

    fun updateStatus(message: String) {
        mainHandler.post {
            statusText?.text = message
        }
    }

    fun setTemporarilyHidden(hidden: Boolean) {
        mainHandler.post {
            rootView?.visibility = if (hidden) View.INVISIBLE else View.VISIBLE
        }
    }

    fun showGestureIndicator(x1: Float, y1: Float, x2: Float? = null, y2: Float? = null) {
        mainHandler.post {
            removeIndicator()
            if (!Settings.canDrawOverlays(context)) return@post
            val view = GestureIndicatorView(context, x1, y1, x2, y2)
            val params = WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.MATCH_PARENT,
                WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                    WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                    WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                    WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                PixelFormat.TRANSLUCENT
            )
            try {
                wm.addView(view, params)
                indicatorView = view
                mainHandler.postDelayed({ removeIndicator() }, 650)
            } catch (_: Exception) {}
        }
    }

    private fun removeIndicator() {
        val v = indicatorView ?: return
        indicatorView = null
        try { wm.removeView(v) } catch (_: Exception) {}
    }

    fun hide() {
        mainHandler.post {
            removeIndicator()
            val v = rootView ?: return@post
            v.stopGlow()
            rootView = null
            rootParams = null
            try { wm.removeView(v) } catch (_: Exception) {}
        }
    }

    private enum class GlowMode { IDLE, WORKING, LISTENING }

    private class GlowBoxLayout(
        context: Context,
        private val padPx: Int,
        private val pillRadiusPx: Float,
        private val panelRadiusPx: Float
    ) : LinearLayout(context) {

        private val evaluator = ArgbEvaluator()
        private val rect = RectF()
        private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE
        }

        private var mode = GlowMode.IDLE
        private var expandedMode = false
        private var phase = 0f
        private var animator: ValueAnimator? = null

        init {
            setWillNotDraw(false)
        }

        fun setExpandedMode(isExpanded: Boolean) {
            expandedMode = isExpanded
            invalidate()
        }

        fun setGlowMode(newMode: GlowMode) {
            if (mode == newMode && (newMode == GlowMode.IDLE || animator?.isRunning == true)) return
            mode = newMode
            if (newMode == GlowMode.IDLE) {
                stopGlow()
            } else {
                startGlow()
            }
            invalidate()
        }

        private fun startGlow() {
            animator?.cancel()
            animator = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 750L
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { anim ->
                    phase = anim.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }

        fun stopGlow() {
            animator?.cancel()
            animator = null
            phase = 0f
            invalidate()
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (mode == GlowMode.IDLE) return

            val (colorA, colorB) = when (mode) {
                GlowMode.WORKING -> Pair(Color.parseColor("#22C55E"), Color.parseColor("#38BDF8"))
                GlowMode.LISTENING -> Pair(Color.parseColor("#F43F5E"), Color.parseColor("#FB923C"))
                GlowMode.IDLE -> return
            }
            val baseColor = evaluator.evaluate(phase, colorA, colorB) as Int
            val r = Color.red(baseColor)
            val g = Color.green(baseColor)
            val b = Color.blue(baseColor)

            val corner = if (expandedMode) panelRadiusPx else pillRadiusPx
            val left = padPx.toFloat()
            val top = padPx.toFloat()
            val right = (width - padPx).toFloat()
            val bottom = (height - padPx).toFloat()
            if (right <= left || bottom <= top) return

            val intensity = 0.45f + 0.55f * phase
            // Draw 3 concentric luminous halo rings around the overlay box
            for (layer in 3 downTo 1) {
                val expand = (layer * (padPx * 0.28f)) * (0.75f + 0.25f * phase)
                val alpha = ((when (layer) {
                    3 -> 48
                    2 -> 95
                    else -> 185
                }) * intensity).toInt().coerceIn(0, 255)
                glowPaint.color = Color.argb(alpha, r, g, b)
                glowPaint.strokeWidth = padPx * (0.22f + layer * 0.14f)
                rect.set(left - expand, top - expand, right + expand, bottom + expand)
                canvas.drawRoundRect(rect, corner + expand * 0.5f, corner + expand * 0.5f, glowPaint)
            }
        }
    }

    private class GestureIndicatorView(
        context: Context,
        private val x1: Float,
        private val y1: Float,
        private val x2: Float?,
        private val y2: Float?
    ) : View(context) {
        private val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#38BDF8")
            style = Paint.Style.STROKE
            strokeWidth = 7f
        }
        private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#5538BDF8")
            style = Paint.Style.FILL
        }
        private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.parseColor("#22C55E")
            style = Paint.Style.STROKE
            strokeWidth = 8f
            strokeCap = Paint.Cap.ROUND
        }

        override fun onDraw(canvas: Canvas) {
            super.onDraw(canvas)
            if (x2 != null && y2 != null) {
                canvas.drawLine(x1, y1, x2, y2, linePaint)
                canvas.drawCircle(x2, y2, 22f, fillPaint)
                canvas.drawCircle(x2, y2, 22f, ringPaint)
            }
            canvas.drawCircle(x1, y1, 34f, fillPaint)
            canvas.drawCircle(x1, y1, 34f, ringPaint)
        }
    }
}
