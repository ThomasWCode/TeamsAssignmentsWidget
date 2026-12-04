package com.teamsassignments.widget.automation

import android.accessibilityservice.AccessibilityService
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.MotionEvent
import android.view.accessibility.AccessibilityManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/**
 * Keeps the user's touches off the screen while a workflow drives Teams, as the ScreenLock app
 * does: the service takes in every event from the touchscreen (Android 14's motion event
 * sources), so Android hands them to [onMotionEvent] instead of to any window. A finger reaches
 * nothing, the Home and Back gestures and the notification shade included, except the pill's
 * Cancel, whose taps are worked out from where they land ([CancelTap]).
 *
 * The workflow's own taps ([letThrough]) would be taken in with a finger's: the lock pauses for
 * each, so a finger can only get through in that moment. It gives the touchscreen back after
 * [MAX_LOCK_MS] whatever happens, and Android gives it back itself if the service stops. Under
 * Android 14, or with touch exploration (TalkBack) on, when Android sends no touches here, there
 * is no lock. Only used on the main thread, but for [letThrough].
 */
class TouchLock(
    private val service: AccessibilityService,
    private val log: (String) -> Unit,
    /** Where the pill's Cancel is on the screen, or null if it shows none. */
    cancelBounds: () -> IntRect?,
    /** Shows Cancel pressed, or no longer pressed. */
    private val pressCancel: (Boolean) -> Unit,
    private val onCancel: () -> Unit,
) {

    private val handler = Handler(Looper.getMainLooper())
    private var locked = false
    private var paused = false
    private val cancelTap = CancelTap(cancelBounds)

    private val lift = Runnable {
        if (locked) log("Touch lock lifted after ${MAX_LOCK_MS / 60_000} min")
        release()
    }

    fun lock() {
        if (locked) return
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            log("Touch lock skipped: needs Android 14")
            return
        }
        if (service.getSystemService(AccessibilityManager::class.java)?.isTouchExplorationEnabled == true) {
            log("Touch lock skipped: touch exploration is on")
            return
        }
        locked = true
        paused = false
        apply()
        handler.postDelayed(lift, MAX_LOCK_MS)
    }

    fun release() {
        handler.removeCallbacks(lift)
        if (!locked) return
        locked = false
        paused = false
        endCancelPress()
        apply()
    }

    /** Runs [tap], one of the workflow's, with the touchscreen given back to the apps meanwhile. */
    suspend fun <T> letThrough(tap: suspend () -> T): T {
        val pausedHere = withContext(Dispatchers.Main.immediate) { pause() }
        try {
            return tap()
        } finally {
            if (pausedHere) withContext(NonCancellable + Dispatchers.Main.immediate) { resume() }
        }
    }

    private fun pause(): Boolean {
        if (!locked || paused) return false
        paused = true
        endCancelPress()
        apply()
        return true
    }

    private fun resume() {
        if (!paused) return
        paused = false
        if (locked) apply()
    }

    /** Taking in the touchscreen's events is the lock; 0 gives them back to the apps. */
    private fun apply() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return
        // Without a connection there is nothing to change, and Android has taken the touchscreen back.
        val info = service.serviceInfo ?: return
        info.motionEventSources = if (locked && !paused) InputDevice.SOURCE_TOUCHSCREEN else 0
        service.serviceInfo = info
    }

    /** A touch while locked: only a tap that goes down and comes up on Cancel does anything. */
    fun onMotionEvent(event: MotionEvent) {
        if (!locked) return
        val wasPressed = cancelTap.pressed
        val tapped = cancelTap.onEvent(event.actionMasked, event.rawX.toInt(), event.rawY.toInt())
        if (cancelTap.pressed != wasPressed) pressCancel(cancelTap.pressed)
        if (tapped) onCancel()
    }

    private fun endCancelPress() {
        if (cancelTap.pressed) pressCancel(false)
        cancelTap.reset()
    }

    private companion object {
        /** Far longer than any run takes: only for a run that somehow never ends. */
        const val MAX_LOCK_MS = 5 * 60_000L
    }
}
