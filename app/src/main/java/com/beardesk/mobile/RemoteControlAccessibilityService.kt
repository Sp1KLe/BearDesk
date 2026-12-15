package com.beardesk.mobile

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.PointF
import android.util.DisplayMetrics
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import java.util.ArrayDeque

/** User-enabled Android accessibility service for explicitly approved remote sessions. */
class RemoteControlAccessibilityService : AccessibilityService() {
    private val strokeLock = Any()
    private val pendingPoints = ArrayDeque<PointF>()
    private var activeStroke: GestureDescription.StrokeDescription? = null
    private var dispatchInFlight = false
    private var fingerIsDown = false
    private var fingerUpReceived = false
    private var currentX = 0f
    private var currentY = 0f

    override fun onAccessibilityEvent(event: AccessibilityEvent?) = Unit
    override fun onInterrupt() {
        synchronized(strokeLock) { resetStroke() }
    }

    override fun onServiceConnected() { instance = this }
    override fun onDestroy() {
        synchronized(strokeLock) { resetStroke() }
        if (instance === this) instance = null
        super.onDestroy()
    }

    private fun screenPoint(x: Float, y: Float): PointF {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        return PointF(x.coerceIn(0f, 1f) * metrics.widthPixels, y.coerceIn(0f, 1f) * metrics.heightPixels)
    }

    fun handleTouch(type: Int, x: Float, y: Float) {
        val point = screenPoint(x, y)
        synchronized(strokeLock) {
            when (type) {
                0 -> {
                    resetStroke()
                    fingerIsDown = true
                    currentX = point.x
                    currentY = point.y
                    val path = Path().apply {
                        moveTo(currentX, currentY)
                        lineTo(currentX + 0.1f, currentY + 0.1f)
                    }
                    val first = GestureDescription.StrokeDescription(path, 0, 80, true)
                    dispatchInFlight = true
                    val accepted = dispatchGesture(
                        GestureDescription.Builder().addStroke(first).build(),
                        object : GestureResultCallback() {
                            override fun onCompleted(gestureDescription: GestureDescription?) {
                                synchronized(strokeLock) {
                                    activeStroke = first
                                    dispatchInFlight = false
                                    pumpStroke()
                                }
                            }
                            override fun onCancelled(gestureDescription: GestureDescription?) {
                                synchronized(strokeLock) { resetStroke() }
                            }
                        }, null
                    )
                    if (!accepted) resetStroke()
                }
                1 -> {
                    if (!fingerIsDown || fingerUpReceived) return
                    // Keep only the newest position; stale MOVE events make the
                    // remote finger trail behind the controller on a busy connection.
                    pendingPoints.clear()
                    pendingPoints.addLast(point)
                    pumpStroke()
                }
                2 -> {
                    if (!fingerIsDown) return
                    fingerUpReceived = true
                    // UP has priority over queued movement so the remote finger
                    // is released immediately instead of replaying old positions.
                    pendingPoints.clear()
                    pendingPoints.addLast(point)
                    pumpStroke()
                }
            }
        }
    }

    /** Dispatches each continuation only after Android confirms the previous segment. */
    private fun pumpStroke() {
        if (dispatchInFlight || activeStroke == null || !fingerIsDown) return
        val next = when {
            pendingPoints.isNotEmpty() -> pendingPoints.removeFirst()
            fingerUpReceived -> PointF(currentX, currentY)
            else -> return
        }
        val finalSegment = fingerUpReceived && pendingPoints.isEmpty()
        val path = Path().apply {
            moveTo(currentX, currentY)
            lineTo(next.x, next.y)
        }
        val continuation = try {
            activeStroke!!.continueStroke(path, 0, 16, !finalSegment)
        } catch (_: Exception) {
            resetStroke()
            return
        }
        dispatchInFlight = true
        val accepted = dispatchGesture(
            GestureDescription.Builder().addStroke(continuation).build(),
            object : GestureResultCallback() {
                override fun onCompleted(gestureDescription: GestureDescription?) {
                    synchronized(strokeLock) {
                        currentX = next.x
                        currentY = next.y
                        dispatchInFlight = false
                        if (finalSegment) resetStroke() else {
                            activeStroke = continuation
                            pumpStroke()
                        }
                    }
                }
                override fun onCancelled(gestureDescription: GestureDescription?) {
                    synchronized(strokeLock) { resetStroke() }
                }
            }, null
        )
        if (!accepted) resetStroke()
    }

    private fun resetStroke() {
        pendingPoints.clear()
        activeStroke = null
        dispatchInFlight = false
        fingerIsDown = false
        fingerUpReceived = false
    }

    companion object {
        @Volatile private var instance: RemoteControlAccessibilityService? = null
        fun performRemoteTouch(type: Int, x: Float, y: Float) {
            instance?.handleTouch(type, x, y)
        }
    }
}
