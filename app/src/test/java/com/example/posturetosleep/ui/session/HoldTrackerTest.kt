package com.example.posturetosleep.ui.session

import com.example.posturetosleep.core.SessionState
import org.junit.Assert.assertEquals
import org.junit.Test

class HoldTrackerTest {
    private val active = SessionState.ACTIVE

    /** 200ms 틱으로 [ms]만큼 같은 판정값을 넣는다. */
    private fun HoldTracker.feed(fromMs: Long, ms: Long, degrees: Double?, session: SessionState = active,
                                 id: String = "s1", screenOn: Boolean = true): HoldStatus {
        var t = fromMs
        var last: HoldStatus = status
        while (t <= fromMs + ms) {
            last = update(session, id, screenOn, degrees, t)
            t += 200
        }
        return last
    }

    @Test
    fun completesAfterThirtySecondsWithinTarget() {
        val h = HoldTracker()
        assertEquals(HoldStatus.Progress(29_800), h.feed(0, 29_800, 10.0))
        assertEquals(HoldStatus.Completed, h.update(active, "s1", true, 10.0, 30_000))
        // 완료 뒤에는 벗어나도 그 세션 동안 완료를 유지한다(명령은 presenter가 한 번만 보낸다)
        assertEquals(HoldStatus.Completed, h.update(active, "s1", true, 40.0, 30_200))
    }

    @Test
    fun leavingTargetRestartsFromZero() {
        val h = HoldTracker()
        h.feed(0, 20_000, 10.0)
        assertEquals(HoldStatus.Progress(0), h.update(active, "s1", true, 16.0, 20_200))
        assertEquals(HoldStatus.Progress(0), h.update(active, "s1", true, 10.0, 20_400)) // 다시 들어온 첫 틱
        assertEquals(HoldStatus.Progress(200), h.update(active, "s1", true, 10.0, 20_600))
    }

    @Test
    fun boundaryValueCounts() {
        val h = HoldTracker()
        h.update(active, "s1", true, HoldTracker.MAX_DEGREES, 0)
        assertEquals(HoldStatus.Progress(200), h.update(active, "s1", true, HoldTracker.MAX_DEGREES, 200))
    }

    @Test
    fun screenOffOrNoJudgementDoesNotCount() {
        val h = HoldTracker()
        h.feed(0, 10_000, 10.0)
        assertEquals(HoldStatus.Progress(0), h.update(active, "s1", false, 10.0, 10_200))
        h.feed(10_400, 5_000, 10.0)
        assertEquals(HoldStatus.Progress(0), h.update(active, "s1", true, null, 15_600))
    }

    @Test
    fun pauseAndResumeStartFromZero() {
        val h = HoldTracker()
        h.feed(0, 20_000, 10.0)
        assertEquals(HoldStatus.Progress(0), h.update(SessionState.PAUSED, "s1", true, 10.0, 20_200))
        h.update(active, "s1", true, 10.0, 25_000)
        assertEquals(HoldStatus.Progress(200), h.update(active, "s1", true, 10.0, 25_200))
    }

    @Test
    fun completionDoesNotCarryIntoResumedOrNewSession() {
        val h = HoldTracker()
        h.feed(0, 30_000, 10.0)
        assertEquals(HoldStatus.Completed, h.status)
        h.update(SessionState.PAUSED, "s1", true, 10.0, 31_000)
        assertEquals(HoldStatus.Progress(0), h.update(active, "s1", true, 10.0, 32_000))

        h.feed(40_000, 30_000, 10.0)
        assertEquals(HoldStatus.Progress(0), h.update(active, "s2", true, 10.0, 70_200))
    }

    @Test
    fun longGapIsNotCountedAsHolding() {
        val h = HoldTracker()
        h.feed(0, 10_000, 10.0)
        assertEquals(HoldStatus.Progress(10_000), h.update(active, "s1", true, 10.0, 60_000))
    }
}
