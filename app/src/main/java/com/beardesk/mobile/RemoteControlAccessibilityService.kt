package com.beardesk.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent

/** User-enabled Android accessibility service for explicitly approved remote sessions. */
class RemoteControlAccessibilityService : AccessibilityService() {
    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() = Unit

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() { if (instance === this) instance = null; super.onDestroy() }

    private fun dispatchNormalized(sx: Float, sy: Float, ex: Float, ey: Float, duration: Int) {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val path = Path().apply {
            moveTo(sx * metrics.widthPixels, sy * metrics.heightPixels)
            lineTo(ex * metrics.widthPixels, ey * metrics.heightPixels)
        }
        val stroke = GestureDescription.StrokeDescription(path, 0, duration.toLong())
        dispatchGesture(GestureDescription.Builder().addStroke(stroke).build(), null, null)
    }

    companion object {
        @Volatile private var instance: RemoteControlAccessibilityService? = null
        fun performRemoteGesture(sx: Float, sy: Float, ex: Float, ey: Float, duration: Int) {
            instance?.dispatchNormalized(sx, sy, ex, ey, duration.coerceIn(50, 1500))
        }
    }
}
