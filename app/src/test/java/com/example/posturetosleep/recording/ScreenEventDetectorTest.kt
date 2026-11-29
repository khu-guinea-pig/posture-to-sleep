package com.example.posturetosleep.recording

import com.example.posturetosleep.data.local.EventType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScreenEventDetectorTest {
    @Test
    fun theFirstStateIsNotAChange() {
        assertNull(ScreenEventDetector().onTick(true))
        assertNull(ScreenEventDetector().onTick(false))
    }

    @Test
    fun reportsTurnedOffAndTurnedOn() {
        val d = ScreenEventDetector()
        d.onTick(true)

        assertEquals(EventType.SCREEN_TURNED_OFF, d.onTick(false))
        assertEquals(EventType.SCREEN_TURNED_ON, d.onTick(true))
    }

    @Test
    fun noEventWhileTheStateStaysTheSame() {
        val d = ScreenEventDetector()
        d.onTick(true)

        assertNull(d.onTick(true))
        d.onTick(false)
        assertNull(d.onTick(false))
    }
}
