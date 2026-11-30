package com.example.posturetosleep.recording

import java.time.LocalTime
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SleepWindowTest {
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)

    @Test
    fun windowStartsThirtyMinutesBeforeBedtime() {
        // 취침 23:30, 기상 07:00 -> 구간은 23:00 ~ 07:00
        assertFalse(SleepWindow.contains(t(22, 59), t(23, 30), t(7)))
        assertTrue(SleepWindow.contains(t(23, 0), t(23, 30), t(7)))
    }

    @Test
    fun windowEndsAtWakeTime() {
        assertTrue(SleepWindow.contains(t(6, 59), t(23, 30), t(7)))
        assertFalse(SleepWindow.contains(t(7, 0), t(23, 30), t(7)))
    }

    @Test
    fun windowCrossingMidnightIsOneWindow() {
        assertTrue(SleepWindow.contains(t(23, 59), t(23, 30), t(7)))
        assertTrue(SleepWindow.contains(t(0, 0), t(23, 30), t(7)))
        assertTrue(SleepWindow.contains(t(3, 15), t(23, 30), t(7)))
        assertFalse(SleepWindow.contains(t(12), t(23, 30), t(7)))
    }

    @Test
    fun bedtimeAfterMidnightPullsTheStartBackAcrossMidnight() {
        // 취침 00:10 -> 시작 23:40
        assertFalse(SleepWindow.contains(t(23, 39), t(0, 10), t(8)))
        assertTrue(SleepWindow.contains(t(23, 40), t(0, 10), t(8)))
        assertTrue(SleepWindow.contains(t(7, 59), t(0, 10), t(8)))
    }

    @Test
    fun windowThatDoesNotCrossMidnight() {
        // 취침 01:00 -> 시작 00:30, 기상 09:00
        assertFalse(SleepWindow.contains(t(0, 29), t(1, 0), t(9)))
        assertTrue(SleepWindow.contains(t(0, 30), t(1, 0), t(9)))
        assertTrue(SleepWindow.contains(t(8, 59), t(1, 0), t(9)))
        assertFalse(SleepWindow.contains(t(9, 0), t(1, 0), t(9)))
        assertFalse(SleepWindow.contains(t(23, 0), t(1, 0), t(9)))
    }
}
