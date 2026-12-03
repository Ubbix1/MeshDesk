package com.example.host

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.Context
import android.graphics.Path
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import com.example.network.RemoteInputAction
import com.example.network.RemoteInputEvent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

class RemoteInputAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        _isRunning.value = true
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // MeshDesk does not inspect screen text or track UI events; service is strictly
        // used to dispatch authorized remote gestures.
    }

    override fun onInterrupt() {
        // No continuous feedback state to interrupt.
    }

    override fun onDestroy() {
        if (instance === this) {
            instance = null
        }
        _isRunning.value = false
        super.onDestroy()
    }

    fun executeRemoteEvent(event: RemoteInputEvent) {
        val (screenW, screenH) = getScreenBounds()
        val x = (event.normX.coerceIn(0f, 1f) * screenW).coerceIn(1f, (screenW - 1).toFloat())
        val y = (event.normY.coerceIn(0f, 1f) * screenH).coerceIn(1f, (screenH - 1).toFloat())

        when (event.action) {
            RemoteInputAction.TAP -> dispatchSingleStroke(x, y, x, y, 45L)
            RemoteInputAction.LONG_PRESS -> dispatchSingleStroke(x, y, x, y, 560L)
            RemoteInputAction.DOUBLE_TAP -> dispatchDoubleTap(x, y)
            RemoteInputAction.SWIPE, RemoteInputAction.SCROLL -> {
                val endX = (event.endNormX.coerceIn(0f, 1f) * screenW).coerceIn(1f, (screenW - 1).toFloat())
                val endY = (event.endNormY.coerceIn(0f, 1f) * screenH).coerceIn(1f, (screenH - 1).toFloat())
                dispatchSingleStroke(x, y, endX, endY, event.durationMs.coerceIn(40L, 1200L))
            }
            RemoteInputAction.PINCH -> {
                val zoomIn = event.endNormX >= event.normX
                dispatchPinchGesture(
                    centerX = x,
                    centerY = y,
                    screenW = screenW.toFloat(),
                    screenH = screenH.toFloat(),
                    zoomIn = zoomIn,
                    durationMs = event.durationMs.coerceIn(120L, 800L),
                )
            }
            RemoteInputAction.GLOBAL_BACK -> performGlobalAction(GLOBAL_ACTION_BACK)
            RemoteInputAction.GLOBAL_HOME -> performGlobalAction(GLOBAL_ACTION_HOME)
            RemoteInputAction.GLOBAL_RECENTS -> performGlobalAction(GLOBAL_ACTION_RECENTS)
            RemoteInputAction.GLOBAL_NOTIFICATIONS -> performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS)
            RemoteInputAction.GLOBAL_QUICK_SETTINGS -> performGlobalAction(GLOBAL_ACTION_QUICK_SETTINGS)
            RemoteInputAction.GLOBAL_LOCK_SCREEN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
                }
            }
            RemoteInputAction.KEY_TEXT -> injectTextIntoFocusedInput(event.text)
            RemoteInputAction.KEY_BACKSPACE -> deleteLastCharFromFocusedInput()
            RemoteInputAction.KEY_ENTER -> injectTextIntoFocusedInput("\n")
            RemoteInputAction.LASER_POINTER -> Unit
        }
    }

    private fun dispatchSingleStroke(
        startX: Float,
        startY: Float,
        endX: Float,
        endY: Float,
        durationMs: Long,
    ) {
        val path = Path().apply {
            moveTo(startX, startY)
            if (startX != endX || startY != endY) {
                lineTo(endX, endY)
            }
        }
        val stroke = GestureDescription.StrokeDescription(path, 0L, durationMs)
        val gesture = GestureDescription.Builder().addStroke(stroke).build()
        dispatchGesture(gesture, null, null)
    }

    private fun dispatchDoubleTap(x: Float, y: Float) {
        val p1 = Path().apply { moveTo(x, y) }
        val p2 = Path().apply { moveTo(x, y) }
        val stroke1 = GestureDescription.StrokeDescription(p1, 0L, 40L)
        val stroke2 = GestureDescription.StrokeDescription(p2, 90L, 40L)
        val gesture = GestureDescription.Builder()
            .addStroke(stroke1)
            .addStroke(stroke2)
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun dispatchPinchGesture(
        centerX: Float,
        centerY: Float,
        screenW: Float,
        screenH: Float,
        zoomIn: Boolean,
        durationMs: Long,
    ) {
        val innerOffset = (minOf(screenW, screenH) * 0.08f).coerceAtLeast(24f)
        val outerOffset = (minOf(screenW, screenH) * 0.24f).coerceAtLeast(80f)
        val startOffset = if (zoomIn) innerOffset else outerOffset
        val endOffset = if (zoomIn) outerOffset else innerOffset

        val p1 = Path().apply {
            moveTo((centerX - startOffset).coerceIn(1f, screenW - 1f), (centerY - startOffset).coerceIn(1f, screenH - 1f))
            lineTo((centerX - endOffset).coerceIn(1f, screenW - 1f), (centerY - endOffset).coerceIn(1f, screenH - 1f))
        }
        val p2 = Path().apply {
            moveTo((centerX + startOffset).coerceIn(1f, screenW - 1f), (centerY + startOffset).coerceIn(1f, screenH - 1f))
            lineTo((centerX + endOffset).coerceIn(1f, screenW - 1f), (centerY + endOffset).coerceIn(1f, screenH - 1f))
        }
        val gesture = GestureDescription.Builder()
            .addStroke(GestureDescription.StrokeDescription(p1, 0L, durationMs))
            .addStroke(GestureDescription.StrokeDescription(p2, 0L, durationMs))
            .build()
        dispatchGesture(gesture, null, null)
    }

    private fun injectTextIntoFocusedInput(textToInject: String) {
        if (textToInject.isEmpty()) return
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        val existing = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focused.isShowingHintText) {
            ""
        } else {
            focused.text?.toString().orEmpty()
        }
        val bundle = Bundle().apply {
            putCharSequence(
                AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE,
                existing + textToInject
            )
        }
        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
    }

    private fun deleteLastCharFromFocusedInput() {
        val focused = findFocus(AccessibilityNodeInfo.FOCUS_INPUT) ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && focused.isShowingHintText) return
        val existing = focused.text?.toString().orEmpty()
        if (existing.isEmpty()) return
        val updated = existing.dropLast(1)
        val bundle = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, updated)
        }
        focused.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, bundle)
    }

    private fun getScreenBounds(): Pair<Int, Int> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val wm = getSystemService(Context.WINDOW_SERVICE) as WindowManager
            val bounds = wm.currentWindowMetrics.bounds
            bounds.width().coerceAtLeast(1) to bounds.height().coerceAtLeast(1)
        } else {
            val dm = resources.displayMetrics
            dm.widthPixels.coerceAtLeast(1) to dm.heightPixels.coerceAtLeast(1)
        }
    }

    companion object {
        @Volatile
        var instance: RemoteInputAccessibilityService? = null
            private set

        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()
    }
}
