package com.teamsassignments.widget.automation

import android.view.MotionEvent

/**
 * Works out a tap on the pill's Cancel from the touchscreen's events, for [TouchLock], which
 * keeps them from the button itself: one finger down on it and up on it. Sliding off, a second
 * finger, or the gesture being cancelled makes it no tap, as on a real button.
 */
class CancelTap(
    /** Where Cancel is on the screen, or null if the pill shows none. */
    private val bounds: () -> IntRect?,
) {

    /** Whether a finger is down on Cancel now, so it shows pressed. */
    var pressed = false
        private set

    /** Takes one event ([MotionEvent]'s masked action, at a point on the screen); true when it completes a tap on Cancel. */
    fun onEvent(action: Int, x: Int, y: Int): Boolean {
        when (action) {
            MotionEvent.ACTION_DOWN -> pressed = on(x, y)
            MotionEvent.ACTION_MOVE -> if (pressed && !on(x, y)) pressed = false
            MotionEvent.ACTION_UP -> {
                val tapped = pressed && on(x, y)
                pressed = false
                return tapped
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_CANCEL -> pressed = false
        }
        return false
    }

    /** Forgets a press, when the touchscreen goes back to the apps mid-touch. */
    fun reset() {
        pressed = false
    }

    private fun on(x: Int, y: Int): Boolean = bounds()?.contains(x, y) == true
}
