package com.example.posturetosleep.core

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOffTimerTest {

    private val timeout = SCREEN_OFF_TIMEOUT_MS
    private val timer = ScreenOffTimer()

    private fun ScreenOffTimer.screenOff(at: Long) = onTick(at, screenOn = false, active = true)
    private fun ScreenOffTimer.screenOn(at: Long) = onTick(at, screenOn = true, active = true)

    @Test
    fun timeoutIsThirtyMinutes() {
        assertTrue(timeout == 30 * 60 * 1000L)
    }

    @Test
    fun doesNotFireBeforeThirtyMinutesAndFiresAtTheBoundary() {
        assertFalse(timer.screenOff(1_000))
        assertFalse(timer.screenOff(1_000 + timeout - 1))
        assertTrue(timer.screenOff(1_000 + timeout))
    }

    @Test
    fun keepsFiringAfterTheBoundaryUntilTheSessionStopsBeingActive() {
        timer.screenOff(0)
        assertTrue(timer.screenOff(timeout))
        assertTrue(timer.screenOff(timeout + 1_000))
        // 종료되어 ACTIVE가 아니게 되면 멈추고 시간도 버린다.
        assertFalse(timer.onTick(timeout + 2_000, screenOn = false, active = false))
        assertFalse(timer.screenOff(timeout + 3_000))
    }

    @Test
    fun screenOnResetsTheCount() {
        timer.screenOff(0)
        assertFalse(timer.screenOff(timeout - 1_000))
        assertFalse(timer.screenOn(timeout - 500))

        // 다시 꺼진 시점부터 새로 30분을 잰다.
        assertFalse(timer.screenOff(timeout))
        assertFalse(timer.screenOff(timeout + timeout - 1))
        assertTrue(timer.screenOff(timeout + timeout))
    }

    @Test
    fun screenOnAtTheBoundaryDoesNotFire() {
        timer.screenOff(0)
        assertFalse(timer.screenOn(timeout))
    }

    @Test
    fun pausedSessionNeverFiresAndResumeCountsFromZero() {
        timer.screenOff(0)
        assertFalse(timer.screenOff(timeout - 1_000))

        // 일시정지: 화면이 계속 꺼져 있어도 종료하지 않는다.
        assertFalse(timer.onTick(timeout, screenOn = false, active = false))
        assertFalse(timer.onTick(timeout * 3, screenOn = false, active = false))

        // 재개: 일시정지 전 경과 시간은 합산하지 않고 재개 시점부터 다시 센다.
        val resumedAt = timeout * 3 + 1_000
        assertFalse(timer.screenOff(resumedAt))
        assertFalse(timer.screenOff(resumedAt + timeout - 1))
        assertTrue(timer.screenOff(resumedAt + timeout))
    }

    @Test
    fun screenAlreadyOffWhenTheSessionBecomesActiveCountsFromThen() {
        assertFalse(timer.onTick(0, screenOn = false, active = false))
        assertFalse(timer.screenOff(10_000))
        assertFalse(timer.screenOff(10_000 + timeout - 1))
        assertTrue(timer.screenOff(10_000 + timeout))
    }

    @Test
    fun screenOnWhileInactiveAlsoKeepsTheCountAtZero() {
        timer.screenOff(0)
        timer.onTick(5_000, screenOn = true, active = false)

        assertFalse(timer.screenOff(6_000))
        assertTrue(timer.screenOff(6_000 + timeout))
    }
}
