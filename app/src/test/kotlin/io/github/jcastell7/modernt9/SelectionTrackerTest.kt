package io.github.jcastell7.modernt9

import io.github.jcastell7.modernt9.SelectionTracker.Update
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SelectionTrackerTest {

    private fun tracker(at: Int = 0) = SelectionTracker().apply { reset(at, at) }

    @Test fun `composing moves the caret to the cursor inside the word`() {
        val t = tracker(10)
        t.setComposing(length = 1, cursor = 1)
        t.setComposing(length = 2, cursor = 2)
        assertEquals(12, t.selStart)
        assertEquals(10, t.composeStart)
        t.setComposing(length = 3, cursor = 1)          // caret placed inside
        assertEquals(11, t.selStart)
    }

    @Test fun `the latest report of our own edit is expected`() {
        val t = tracker(0)
        t.setComposing(1, 1); t.setComposing(2, 2)
        assertEquals(Update.EXPECTED, t.classify(1, 1, 2, 2))
    }

    @Test fun `a late report of an earlier edit is belated, not a move`() {
        val t = tracker(0)
        t.setComposing(1, 1)          // report 0 -> 1 is in flight...
        t.setComposing(2, 2)          // ...when the next key is pressed
        assertEquals(Update.BELATED, t.classify(0, 0, 1, 1))
        assertEquals(Update.EXPECTED, t.classify(1, 1, 2, 2))
    }

    @Test fun `a tap after the editor caught up is a move`() {
        val t = tracker(0)
        t.setComposing(5, 5)
        assertEquals(Update.MOVED, t.classify(5, 5, 2, 2))
    }

    @Test fun `commit replaces the composing region`() {
        val t = tracker(4)
        t.setComposing(5, 5)
        t.commit(6)                   // "hello "
        assertEquals(10, t.selStart)
        assertEquals(-1, t.composeStart)
    }

    @Test fun `commit replaces a selection from its start`() {
        val t = SelectionTracker().apply { reset(3, 8) }
        t.commit(0)
        assertEquals(3, t.selStart); assertEquals(3, t.selEnd)
    }

    @Test fun `deleting moves the caret back`() {
        val t = tracker(5)
        t.deleteBefore(1)
        assertEquals(4, t.selStart)
    }

    @Test fun `after an unpredictable edit the next report is adopted`() {
        val t = tracker(5)
        t.unknown()
        assertFalse(t.isKnown)
        assertEquals(Update.MOVED, t.classify(5, 5, 9, 9))
        t.adopt(9, 9, -1)
        assertEquals(Update.EXPECTED, t.classify(5, 5, 9, 9))
    }

    @Test fun `a resync after the editor caught up changes nothing`() {
        val t = tracker(5)
        t.commit(1)                                   // expect 6
        t.reported(5, 5)                              // belated: from before the commit
        t.reported(6, 6)                              // then the editor catches up
        assertFalse(t.resyncToLatestReport())
        assertEquals(6, t.selStart)
    }

    @Test fun `a resync adopts the latest report when the editor disagrees`() {
        val t = tracker(5)
        t.deleteBefore(1)                             // expect 4, but an emoji took two
        t.reported(3, 3)
        assertTrue(t.resyncToLatestReport())
        assertEquals(3, t.selStart)
    }

    @Test fun `re-opening a word keeps the caret and records the region`() {
        val t = tracker(7)
        t.setComposingRegion(4)
        assertEquals(7, t.selStart)
        t.setComposing(length = 5, cursor = 4)
        assertEquals(8, t.selStart)
    }
}
