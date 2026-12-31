package com.firesahc.xposed.godmodepro.manager.overlay

import org.junit.Assert.*
import org.junit.Test

class NavigationGestureTest {
    private val sent = mutableListOf<String>()
    private var shown = -1
    private var pending: Runnable? = null
    private var delay = 0L
    private val gesture = NavigationGesture({ sent += it }, { shown = it }) { ms, task ->
        assertNull(pending)
        delay = ms
        pending = task
        return@NavigationGesture { if (pending === task) pending = null }
    }

    private fun tick(ms: Long) {
        assertEquals(ms, delay)
        val task = requireNotNull(pending)
        pending = null
        task.run()
    }

    @Test fun dragCoalescesAndSameVersionRepliesDoNotMoveTheThumb() {
        gesture.render(1, 10, 0, true)
        gesture.start(0)
        gesture.progress(2)
        gesture.progress(4)
        gesture.render(1, 10, 1, true)
        assertEquals(4, shown)
        assertTrue(sent.isEmpty())
        tick(48)
        gesture.progress(7)
        gesture.finish()
        gesture.finish()
        assertNull(pending)
        assertEquals(listOf("seek:1:4", "finish:1:7"), sent)
    }

    @Test fun longPressStepsImmediatelyThenRepeatsUntilTheEdge() {
        gesture.render(5, 10, 2, true)
        gesture.start(-1)
        assertEquals(1, shown)
        tick(125)
        assertEquals(0, shown)
        tick(125)
        assertFalse(gesture.tracking)
        gesture.finish()
        assertNull(pending)
        assertEquals(listOf("seek:5:1", "seek:5:0", "finish:5:0"), sent)
    }

    @Test fun replacementOrDisablingAbandonsDelayedCommands() {
        gesture.render(1, 10, 0, true)
        gesture.start(0)
        gesture.progress(4)
        gesture.render(2, 5, 1, true)
        assertFalse(gesture.accepts(1))
        assertTrue(gesture.accepts(2))
        assertNull(pending)
        assertEquals(1, shown)
        gesture.start(1)
        gesture.render(2, 5, 1, false)
        gesture.progress(3)
        gesture.start(1)
        gesture.finish()
        assertNull(pending)
        assertEquals(listOf("seek:2:2"), sent)
    }

    @Test fun keyboardAndAccessibilityCommitWithoutTouch() {
        gesture.render(12, 8, 2, true)
        gesture.progress(3)
        assertFalse(gesture.tracking)
        assertNull(pending)
        assertEquals(listOf("finish:12:3"), sent)
    }
}
