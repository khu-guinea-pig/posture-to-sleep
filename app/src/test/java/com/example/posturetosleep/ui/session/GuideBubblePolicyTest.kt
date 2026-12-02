package com.example.posturetosleep.ui.session

import com.example.posturetosleep.ui.session.GuideBubblePolicy.Mode
import org.junit.Assert.assertEquals
import org.junit.Test

class GuideBubblePolicyTest {
    private val p = GuideBubblePolicy(autoExpandMs = 3_000, tapExpandMs = 5_000)

    @Test
    fun expandsFirstThenCollapsesToBubble() {
        assertEquals(Mode.HIDDEN, p.update(false, 0))
        assertEquals(Mode.EXPANDED, p.update(true, 1_000))
        assertEquals(Mode.EXPANDED, p.update(true, 3_999))
        assertEquals(Mode.BUBBLE, p.update(true, 4_000))
    }

    @Test
    fun tapExpandsAgainForAWhile() {
        p.update(true, 0)
        assertEquals(Mode.BUBBLE, p.update(true, 3_000))
        p.onTap(10_000)
        assertEquals(Mode.EXPANDED, p.update(true, 10_000))
        assertEquals(Mode.EXPANDED, p.update(true, 14_999))
        assertEquals(Mode.BUBBLE, p.update(true, 15_000))
    }

    @Test
    fun leavingGrayscaleHidesAndNextEntryExpandsAgain() {
        p.update(true, 0)
        p.update(true, 5_000)
        assertEquals(Mode.HIDDEN, p.update(false, 6_000))
        assertEquals(Mode.EXPANDED, p.update(true, 7_000))
        assertEquals(Mode.BUBBLE, p.update(true, 10_000))
    }

    @Test
    fun tapWhileHiddenDoesNothing() {
        p.onTap(0)
        assertEquals(Mode.HIDDEN, p.update(false, 100))
        assertEquals(Mode.EXPANDED, p.update(true, 200)) // 자동 펼침(3초)만
        assertEquals(Mode.BUBBLE, p.update(true, 3_200))
    }
}
