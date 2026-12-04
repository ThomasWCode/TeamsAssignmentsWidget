package com.teamsassignments.widget.automation

import android.accessibilityservice.AccessibilityService
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import android.graphics.PixelFormat
import android.os.Build
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import kotlinx.coroutines.delay

/**
 * Keeps the screen in portrait while a workflow drives Teams, however the phone is held, as the
 * screens it reads and taps were all learnt in portrait. A window that asks for an orientation
 * sets the screen's while it shows, over the app's own wish and the auto-rotate setting alike;
 * this one is a transparent pixel in a `TYPE_ACCESSIBILITY_OVERLAY` window, which touches pass
 * through. No setting is changed, so nothing is left to put back: when it goes, or the service
 * with it, the screen turns back as the phone is held.
 */
class PortraitLock(private val service: AccessibilityService, private val log: (String) -> Unit) {

    private val windowManager = service.getSystemService(WindowManager::class.java)
    private var view: View? = null

    /**
     * Turns the screen to portrait, waiting up to [TURN_TIMEOUT_MS] for it to get there: a tap
     * worked out on a screen still turning would land somewhere else. If the window can't be
     * added it says so in the log and gives up; the workflow runs as it did before.
     */
    suspend fun lock() {
        if (view == null) {
            val pixel = View(service)
            runCatching { windowManager.addView(pixel, layoutParams()) }.onFailure {
                log("Portrait lock skipped: $it")
                return
            }
            view = pixel
        }
        if (isPortrait()) return
        val deadline = SystemClock.elapsedRealtime() + TURN_TIMEOUT_MS
        while (!isPortrait() && SystemClock.elapsedRealtime() < deadline) delay(POLL_MS)
        // A moment more for the app in front to lay itself out again once it has turned.
        delay(RELAYOUT_MS)
    }

    fun release() {
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
    }

    private fun isPortrait(): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            windowManager.maximumWindowMetrics.bounds.let { it.height() > it.width() }
        } else {
            service.resources.configuration.orientation == Configuration.ORIENTATION_PORTRAIT
        }

    private fun layoutParams() = WindowManager.LayoutParams(
        1,
        1,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        screenOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
    }

    private companion object {
        /** A turn takes about half a second; longer means it isn't coming (a tablet's own lock, say). */
        const val TURN_TIMEOUT_MS = 2_000L
        const val POLL_MS = 50L
        const val RELAYOUT_MS = 400L
    }
}
