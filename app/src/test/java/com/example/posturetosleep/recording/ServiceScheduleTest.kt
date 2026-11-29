package com.example.posturetosleep.recording

import com.example.posturetosleep.core.ExperimentPhase
import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServiceScheduleTest {
    private fun t(h: Int, m: Int = 0) = LocalTime.of(h, m)
    private fun at(day: Int, h: Int, m: Int = 0, s: Int = 0) = LocalDateTime.of(2026, 11, day, h, m, s)

    // 자정을 넘는 구간: 취침 23:00 -> 시작 22:30, 기상 07:00
    private val bed = t(23)
    private val wake = t(7)

    @Test
    fun midnightWindow_outsideInTheDaytime_startsTonightAndEndsTomorrowMorning() {
        val now = at(10, 12)
        assertFalse(ServiceSchedule.contains(now, bed, wake))
        assertEquals(at(10, 22, 30), ServiceSchedule.nextStart(now, bed, wake))
        assertEquals(at(11, 7), ServiceSchedule.nextEnd(now, wake))
    }

    @Test
    fun midnightWindow_insideBeforeMidnight_startsNowAndEndsTomorrowMorning() {
        val now = at(10, 23, 30)
        assertTrue(ServiceSchedule.contains(now, bed, wake))
        assertEquals(now, ServiceSchedule.nextStart(now, bed, wake))
        assertEquals(at(11, 7), ServiceSchedule.nextEnd(now, wake))
        // 시작 알람은 즉시 시작과 별개로 다음 날 구간 시작
        assertEquals(at(11, 22, 30), ServiceSchedule.nextStartAlarm(now, bed))
    }

    @Test
    fun midnightWindow_insideAfterMidnight_endsThisMorning() {
        val now = at(11, 3)
        assertTrue(ServiceSchedule.contains(now, bed, wake))
        assertEquals(now, ServiceSchedule.nextStart(now, bed, wake))
        assertEquals(at(11, 7), ServiceSchedule.nextEnd(now, wake))
        assertEquals(at(11, 22, 30), ServiceSchedule.nextStartAlarm(now, bed))
    }

    @Test
    fun midnightWindow_startBoundaryIsIncluded() {
        assertFalse(ServiceSchedule.contains(at(10, 22, 29, 59), bed, wake))
        assertTrue(ServiceSchedule.contains(at(10, 22, 30), bed, wake))
        // 시작 직전에 예약하면 곧 올 시작 시각, 정각에 예약하면 즉시 시작
        assertEquals(at(10, 22, 30), ServiceSchedule.nextStart(at(10, 22, 29, 59), bed, wake))
        assertEquals(at(10, 22, 30), ServiceSchedule.nextStart(at(10, 22, 30), bed, wake))
    }

    @Test
    fun midnightWindow_endBoundaryIsExcluded() {
        assertTrue(ServiceSchedule.contains(at(11, 6, 59, 59), bed, wake))
        assertFalse(ServiceSchedule.contains(at(11, 7), bed, wake))
        // 기상 시각 정각에는 오늘 기상이 아니라 다음 날 기상이 다음 종료 시각
        assertEquals(at(11, 7), ServiceSchedule.nextEnd(at(11, 6, 59, 59), wake))
        assertEquals(at(12, 7), ServiceSchedule.nextEnd(at(11, 7), wake))
        // 종료 직후에는 오늘 밤 시작이 다음 시작 시각
        assertEquals(at(11, 22, 30), ServiceSchedule.nextStart(at(11, 7), bed, wake))
    }

    @Test
    fun bedtimeJustAfterMidnight_startPullsBackAcrossMidnight() {
        // 취침 00:10 -> 시작 23:40(전날), 기상 08:00
        val b = t(0, 10)
        val w = t(8)
        assertFalse(ServiceSchedule.contains(at(10, 23, 39), b, w))
        assertTrue(ServiceSchedule.contains(at(10, 23, 40), b, w))
        assertEquals(at(10, 23, 40), ServiceSchedule.nextStart(at(10, 12), b, w))
        assertEquals(at(11, 8), ServiceSchedule.nextEnd(at(10, 12), w))
    }

    // 자정을 넘지 않는 구간: 취침 01:00 -> 시작 00:30, 기상 09:00
    @Test
    fun sameDayWindow_outsideBeforeStart_startsLaterToday() {
        val b = t(1)
        val w = t(9)
        val now = at(10, 0, 10)
        assertFalse(ServiceSchedule.contains(now, b, w))
        assertEquals(at(10, 0, 30), ServiceSchedule.nextStart(now, b, w))
        assertEquals(at(10, 9), ServiceSchedule.nextEnd(now, w))
    }

    @Test
    fun sameDayWindow_outsideAfterWake_startsTomorrow() {
        val b = t(1)
        val w = t(9)
        val now = at(10, 15)
        assertFalse(ServiceSchedule.contains(now, b, w))
        assertEquals(at(11, 0, 30), ServiceSchedule.nextStart(now, b, w))
        assertEquals(at(11, 9), ServiceSchedule.nextEnd(now, w))
    }

    @Test
    fun sameDayWindow_insideStartsNowAndEndsThisMorning() {
        val b = t(1)
        val w = t(9)
        val now = at(10, 5)
        assertTrue(ServiceSchedule.contains(now, b, w))
        assertEquals(now, ServiceSchedule.nextStart(now, b, w))
        assertEquals(at(10, 9), ServiceSchedule.nextEnd(now, w))
        assertEquals(at(11, 0, 30), ServiceSchedule.nextStartAlarm(now, b))
    }

    @Test
    fun sameDayWindow_boundaries() {
        val b = t(1)
        val w = t(9)
        assertFalse(ServiceSchedule.contains(at(10, 0, 29, 59), b, w))
        assertTrue(ServiceSchedule.contains(at(10, 0, 30), b, w))
        assertTrue(ServiceSchedule.contains(at(10, 8, 59, 59), b, w))
        assertFalse(ServiceSchedule.contains(at(10, 9), b, w))
    }

    @Test
    fun endAlarmComesAfterStartAlarmWhenOutside_andBeforeItWhenInside() {
        val outside = at(10, 12)
        assertTrue(ServiceSchedule.nextStartAlarm(outside, bed).isBefore(ServiceSchedule.nextEnd(outside, wake)))
        val inside = at(10, 23, 30)
        assertTrue(ServiceSchedule.nextEnd(inside, wake).isBefore(ServiceSchedule.nextStartAlarm(inside, bed)))
    }

    @Test
    fun monthEndRollsOver() {
        val now = LocalDateTime.of(2026, 11, 30, 23, 30)
        assertEquals(LocalDateTime.of(2026, 12, 1, 7, 0), ServiceSchedule.nextEnd(now, wake))
        assertEquals(LocalDateTime.of(2026, 12, 1, 22, 30), ServiceSchedule.nextStartAlarm(now, bed))
    }

    @Test
    fun canStartNeedsIdTimesAndMeasuringOrIntervening() {
        assertTrue(ServiceSchedule.canStart("p", bed, wake, ExperimentPhase.MEASURING))
        assertTrue(ServiceSchedule.canStart("p", bed, wake, ExperimentPhase.INTERVENING))
        assertFalse(ServiceSchedule.canStart("p", bed, wake, ExperimentPhase.ANALYZING))
        assertFalse(ServiceSchedule.canStart("p", bed, wake, ExperimentPhase.FAILED))
        assertFalse(ServiceSchedule.canStart("p", bed, wake, null))
        assertFalse(ServiceSchedule.canStart(null, bed, wake, ExperimentPhase.MEASURING))
        assertFalse(ServiceSchedule.canStart("p", null, wake, ExperimentPhase.MEASURING))
        assertFalse(ServiceSchedule.canStart("p", bed, null, ExperimentPhase.MEASURING))
    }
}
