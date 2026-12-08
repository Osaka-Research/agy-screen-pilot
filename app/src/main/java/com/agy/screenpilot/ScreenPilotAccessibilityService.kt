package com.agy.screenpilot

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Bitmap
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.util.Base64
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.ByteArrayOutputStream
import kotlin.coroutines.resume
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

class ScreenPilotAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile
        var instance: ScreenPilotAccessibilityService? = null
            private set
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bridge = BridgeClient()
    private var overlay: OverlayController? = null
    private var voiceListener: InlineVoiceListener? = null
    private var activeJob: Job? = null

    @Volatile
    private var lastPackageName: String = ""

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        voiceListener = InlineVoiceListener(
            context = this,
            onStateChange = { listening, status ->
                overlay?.setListeningState(listening)
                overlay?.updateStatus(status)
            },
            onPartialText = { partial ->
                overlay?.setTaskText(partial)
                overlay?.updateStatus("Hearing: $partial")
            },
            onFinalText = { spoken ->
                overlay?.setTaskText(spoken)
                startTask(spoken)
            }
        )
        overlay = OverlayController(
            context = this,
            onRunTask = { task -> startTask(task) },
            onStopTask = { stopTask("Stopped by user.") },
            onVoiceInput = { voiceListener?.toggle() }
        )
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        val pkg = event?.packageName?.toString()
        if (!pkg.isNullOrBlank() && pkg != packageName) {
            lastPackageName = pkg
        }
    }

    override fun onInterrupt() {
        stopTask("Accessibility service interrupted.")
    }

    override fun onDestroy() {
        stopTask("Service destroyed.")
        voiceListener?.cancel()
        voiceListener = null
        overlay?.hide()
        overlay = null
        scope.cancel()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun showOverlay(): Boolean = overlay?.show() ?: false
    fun hideOverlay() = overlay?.hide()
    fun isOverlayShowing(): Boolean = overlay?.isShowing == true

    fun startTask(task: String) {
        activeJob?.cancel()
        overlay?.setRunningState(true)
        overlay?.updateStatus("Starting: $task")

        val bridgeUrl = Prefs.bridgeUrl(this)
        val model = Prefs.model(this)

        activeJob = scope.launch {
            val history = mutableListOf<StepHistoryItem>()
            val maxSteps = 35
            try {
                for (step in 1..maxSteps) {
                    val (sw, sh) = screenSize()

                    // Briefly hide overlay so Gemini sees the clean underlying app screen
                    overlay?.setTemporarilyHidden(true)
                    delay(140)
                    val screenshotB64 = captureScreenshotBase64()
                    val nodes = extractUiNodes(sw, sh)
                    val fgPkg = rootInActiveWindow?.packageName?.toString().orEmpty().ifEmpty { lastPackageName }
                    overlay?.setTemporarilyHidden(false)

                    if (screenshotB64.isEmpty()) {
                        overlay?.updateStatus("Step $step: Screen capture blocked (secure screen?).")
                        break
                    }

                    overlay?.updateStatus("Step $step: Asking Gemini ($model)…")
                    val decision = bridge.requestNextStep(
                        bridgeUrl = bridgeUrl,
                        model = model,
                        task = task,
                        step = step,
                        screenWidth = sw,
                        screenHeight = sh,
                        currentPackage = fgPkg,
                        screenshotBase64 = screenshotB64,
                        uiNodes = nodes,
                        history = history
                    )

                    overlay?.updateStatus("Step $step [${decision.action}]: ${decision.reason}")

                    when (decision.action) {
                        "done" -> {
                            overlay?.updateStatus("Done: ${decision.reason}")
                            break
                        }
                        "ask_user" -> {
                            overlay?.updateStatus("Paused (needs you): ${decision.reason}")
                            break
                        }
                        "wait" -> {
                            history.add(StepHistoryItem(step, "wait", 0, 0, decision.reason, true))
                            delay(decision.durationMs.coerceIn(300, 3000).toLong())
                        }
                        "home" -> {
                            val ok = performGlobalAction(GLOBAL_ACTION_HOME)
                            history.add(StepHistoryItem(step, "home", 0, 0, decision.reason, ok))
                            delay(900)
                        }
                        "back" -> {
                            val ok = performGlobalAction(GLOBAL_ACTION_BACK)
                            history.add(StepHistoryItem(step, "back", 0, 0, decision.reason, ok))
                            delay(800)
                        }
                        "recents" -> {
                            val ok = performGlobalAction(GLOBAL_ACTION_RECENTS)
                            history.add(StepHistoryItem(step, "recents", 0, 0, decision.reason, ok))
                            delay(800)
                        }
                        "open_app" -> {
                            val ok = launchAppPackage(decision.packageName)
                            history.add(StepHistoryItem(step, "open_app:${decision.packageName}", 0, 0, decision.reason, ok))
                            delay(1400)
                        }
                        "type" -> {
                            val ok = setFocusedText(decision.text)
                            history.add(StepHistoryItem(step, "type", 0, 0, decision.reason, ok))
                            delay(700)
                        }
                        "tap" -> {
                            val px = normToPx(decision.x, sw)
                            val py = normToPx(decision.y, sh)
                            overlay?.showGestureIndicator(px, py)
                            val ok = performTap(px, py, 60L)
                            history.add(StepHistoryItem(step, "tap", decision.x, decision.y, decision.reason, ok))
                            delay(1100)
                        }
                        "long_press" -> {
                            val px = normToPx(decision.x, sw)
                            val py = normToPx(decision.y, sh)
                            val dur = decision.durationMs.coerceIn(450, 2000).toLong()
                            overlay?.showGestureIndicator(px, py)
                            val ok = performTap(px, py, dur)
                            history.add(StepHistoryItem(step, "long_press", decision.x, decision.y, decision.reason, ok))
                            delay(1000)
                        }
                        "swipe" -> {
                            val x1 = normToPx(decision.x, sw)
                            val y1 = normToPx(decision.y, sh)
                            val x2 = normToPx(decision.x2, sw)
                            val y2 = normToPx(decision.y2, sh)
                            val dur = decision.durationMs.coerceIn(150, 1500).toLong()
                            overlay?.showGestureIndicator(x1, y1, x2, y2)
                            val ok = performSwipe(x1, y1, x2, y2, dur)
                            history.add(StepHistoryItem(step, "swipe", decision.x, decision.y, decision.reason, ok))
                            delay(1000)
                        }
                        else -> {
                            overlay?.updateStatus("Stopped: unknown action ${decision.action}")
                            break
                        }
                    }
                }
            } catch (_: CancellationException) {
                // Stopped cleanly
            } catch (e: Exception) {
                overlay?.setTemporarilyHidden(false)
                overlay?.updateStatus("Error: ${e.message ?: "Request failed"}")
            } finally {
                overlay?.setTemporarilyHidden(false)
                overlay?.setRunningState(false)
            }
        }
    }

    fun stopTask(reason: String = "Stopped.") {
        voiceListener?.cancel()
        overlay?.setListeningState(false)
        activeJob?.cancel()
        activeJob = null
        overlay?.setTemporarilyHidden(false)
        overlay?.setRunningState(false)
        overlay?.updateStatus(reason)
    }

    private fun screenSize(): Pair<Int, Int> {
        val wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val bounds = wm.currentWindowMetrics.bounds
        return Pair(max(1, bounds.width()), max(1, bounds.height()))
    }

    private fun normToPx(norm: Int, total: Int): Float {
        val clamped = norm.coerceIn(0, 1000)
        return ((clamped / 1000f) * total).coerceIn(2f, (total - 2).toFloat())
    }

    private suspend fun captureScreenshotBase64(): String = suspendCancellableCoroutine { cont ->
        try {
            takeScreenshot(Display.DEFAULT_DISPLAY, mainExecutor, object : TakeScreenshotCallback {
                override fun onSuccess(screenshot: ScreenshotResult) {
                    val hb = screenshot.hardwareBuffer
                    try {
                        val hwBmp = Bitmap.wrapHardwareBuffer(hb, screenshot.colorSpace)
                        if (hwBmp == null) {
                            if (cont.isActive) cont.resume("")
                            return
                        }
                        val swBmp = hwBmp.copy(Bitmap.Config.ARGB_8888, false)
                        hwBmp.recycle()

                        val maxWidth = 720
                        val scaled = if (swBmp.width > maxWidth) {
                            val targetH = ((swBmp.height.toFloat() / swBmp.width.toFloat()) * maxWidth).roundToInt()
                            Bitmap.createScaledBitmap(swBmp, maxWidth, max(1, targetH), true).also {
                                swBmp.recycle()
                            }
                        } else swBmp

                        val baos = ByteArrayOutputStream()
                        scaled.compress(Bitmap.CompressFormat.JPEG, 72, baos)
                        scaled.recycle()
                        val encoded = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)
                        if (cont.isActive) cont.resume(encoded)
                    } catch (_: Exception) {
                        if (cont.isActive) cont.resume("")
                    } finally {
                        hb.close()
                    }
                }

                override fun onFailure(errorCode: Int) {
                    if (cont.isActive) cont.resume("")
                }
            })
        } catch (_: Exception) {
            if (cont.isActive) cont.resume("")
        }
    }

    private fun extractUiNodes(screenW: Int, screenH: Int): List<UiNodeInfo> {
        val root = rootInActiveWindow ?: return emptyList()
        val results = mutableListOf<UiNodeInfo>()
        val rect = Rect()

        fun walk(node: AccessibilityNodeInfo?) {
            if (node == null || results.size >= 60) return
            if (node.isVisibleToUser) {
                val text = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val interesting = node.isClickable || node.isEditable || text.isNotEmpty() || desc.isNotEmpty()
                if (interesting) {
                    node.getBoundsInScreen(rect)
                    if (rect.width() > 6 && rect.height() > 6 && rect.right > 0 && rect.bottom > 0) {
                        val cx = (((rect.left + rect.right) / 2f) / screenW * 1000f).roundToInt().coerceIn(0, 1000)
                        val cy = (((rect.top + rect.bottom) / 2f) / screenH * 1000f).roundToInt().coerceIn(0, 1000)
                        if (text.isNotEmpty() || desc.isNotEmpty() || node.isEditable) {
                            results.add(
                                UiNodeInfo(
                                    id = results.size + 1,
                                    text = text.take(60),
                                    desc = desc.take(60),
                                    clickable = node.isClickable,
                                    editable = node.isEditable,
                                    cx = cx,
                                    cy = cy
                                )
                            )
                        }
                    }
                }
            }
            val count = min(node.childCount, 40)
            for (i in 0 until count) {
                if (results.size >= 60) break
                val child = node.getChild(i)
                walk(child)
                child?.recycle()
            }
        }

        walk(root)
        root.recycle()
        return results
    }

    private suspend fun performTap(x: Float, y: Float, durationMs: Long): Boolean {
        val path = Path().apply { moveTo(x, y) }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    private suspend fun performSwipe(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long): Boolean {
        val path = Path().apply {
            moveTo(x1, y1)
            lineTo(x2, y2)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, durationMs)
        return dispatchGestureAwait(GestureDescription.Builder().addStroke(stroke).build())
    }

    private suspend fun dispatchGestureAwait(gesture: GestureDescription): Boolean =
        suspendCancellableCoroutine { cont ->
            val dispatched = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(true)
                }

                override fun onCancelled(gestureDescription: GestureDescription?) {
                    if (cont.isActive) cont.resume(false)
                }
            }, null)
            if (!dispatched && cont.isActive) cont.resume(false)
        }

    private fun setFocusedText(text: String): Boolean {
        val root = rootInActiveWindow ?: return false
        try {
            var target = root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            if (target == null || !target.isEditable) {
                target?.recycle()
                target = findFirstEditable(root)
            }
            if (target == null) return false
            val args = Bundle().apply {
                putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
            }
            val ok = target.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
            target.recycle()
            return ok
        } finally {
            root.recycle()
        }
    }

    private fun findFirstEditable(node: AccessibilityNodeInfo?): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.isVisibleToUser && node.isEditable) return AccessibilityNodeInfo.obtain(node)
        for (i in 0 until node.childCount) {
            val child = node.getChild(i)
            val found = findFirstEditable(child)
            child?.recycle()
            if (found != null) return found
        }
        return null
    }

    private fun launchAppPackage(pkg: String): Boolean {
        if (pkg.isBlank()) return false
        val intent = packageManager.getLaunchIntentForPackage(pkg) ?: return false
        intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
        startActivity(intent)
        return true
    }
}
