package com.teamsassignments.widget.automation

import android.view.MotionEvent.ACTION_CANCEL
import android.view.MotionEvent.ACTION_DOWN
import android.view.MotionEvent.ACTION_MOVE
import android.view.MotionEvent.ACTION_POINTER_DOWN
import android.view.MotionEvent.ACTION_UP
import org.junit.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class CancelTapTest {

    // The pill's Cancel on the Galaxy S24, roughly where it sits over Teams' toolbar.
    private var cancel: IntRect? = IntRect(700, 150, 900, 250)
    private val tap = CancelTap { cancel }

    @Test
    fun `down and up on Cancel is a tap, pressed in between`() {
        assertFalse(tap.onEvent(ACTION_DOWN, 800, 200))
        assertTrue(tap.pressed)
        assertFalse(tap.onEvent(ACTION_MOVE, 805, 202))
        assertTrue(tap.pressed)
        assertTrue(tap.onEvent(ACTION_UP, 805, 202))
        assertFalse(tap.pressed)
    }

    @Test
    fun `a touch anywhere else does nothing`() {
        assertFalse(tap.onEvent(ACTION_DOWN, 540, 1200))
        assertFalse(tap.pressed)
        assertFalse(tap.onEvent(ACTION_UP, 540, 1200))
    }

    @Test
    fun `a finger that comes down elsewhere and lifts on Cancel is no tap`() {
        tap.onEvent(ACTION_DOWN, 540, 1200)
        tap.onEvent(ACTION_MOVE, 800, 200)
        assertFalse(tap.pressed)
        assertFalse(tap.onEvent(ACTION_UP, 800, 200))
    }

    @Test
    fun `sliding off Cancel lets it go, even back on`() {
        tap.onEvent(ACTION_DOWN, 800, 200)
        tap.onEvent(ACTION_MOVE, 800, 600)
        assertFalse(tap.pressed)
        tap.onEvent(ACTION_MOVE, 800, 200)
        assertFalse(tap.onEvent(ACTION_UP, 800, 200))
    }

    @Test
    fun `a second finger or a cancelled gesture is no tap`() {
        tap.onEvent(ACTION_DOWN, 800, 200)
        tap.onEvent(ACTION_POINTER_DOWN, 300, 300)
        assertFalse(tap.onEvent(ACTION_UP, 800, 200))

        tap.onEvent(ACTION_DOWN, 800, 200)
        tap.onEvent(ACTION_CANCEL, 800, 200)
        assertFalse(tap.onEvent(ACTION_UP, 800, 200))
    }

    @Test
    fun `no Cancel showing, as once Hand in is pressed, means nothing is a tap`() {
        cancel = null
        assertFalse(tap.onEvent(ACTION_DOWN, 800, 200))
        assertFalse(tap.onEvent(ACTION_UP, 800, 200))
    }

    @Test
    fun `Cancel gone between down and up is no tap`() {
        tap.onEvent(ACTION_DOWN, 800, 200)
        cancel = null
        assertFalse(tap.onEvent(ACTION_UP, 800, 200))
    }

    @Test
    fun `a press forgotten on reset is no tap`() {
        tap.onEvent(ACTION_DOWN, 800, 200)
        tap.reset()
        assertFalse(tap.pressed)
        assertFalse(tap.onEvent(ACTION_UP, 800, 200))
    }
}
