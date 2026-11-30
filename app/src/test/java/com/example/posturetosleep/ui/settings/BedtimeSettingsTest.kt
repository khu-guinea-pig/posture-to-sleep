package com.example.posturetosleep.ui.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime

class BedtimeSettingsTest {
    private fun t(h: Int, m: Int) = LocalTime.of(h, m)
    /** 2026-11-30 = 월요일, 12-04 = 금요일, 12-05 = 토요일 */
    private fun kst(month: Int, day: Int, h: Int, m: Int) = ZonedDateTime.of(2026, month, day, h, m, 0, 0, SleepWindows.ZONE)

    // ---- 필수 입력 ----

    @Test fun newUserHasNoDefaultsAndIsIncomplete() {
        val s = BedtimeSettings()
        assertNull(s.commonBedtime); assertNull(s.wakeTime)
        assertFalse(s.isComplete)
        assertEquals(2, s.validate().size)
    }

    @Test fun bothTimesRequired() {
        assertFalse(BedtimeSettings(commonBedtime = t(23, 30)).isComplete)
        assertFalse(BedtimeSettings(wakeTime = t(7, 0)).isComplete)
        assertTrue(BedtimeSettings(t(23, 30), t(7, 0)).isComplete)
    }

    @Test fun sameBedtimeAndWakeRejected() {
        assertFalse(BedtimeSettings(t(7, 0), t(7, 0)).isComplete)
        assertFalse(BedtimeSettings(t(23, 0), t(7, 0)).withWeekday(DayOfWeek.MONDAY, t(7, 0)).isComplete)
    }

    @Test fun nextDayBedtimeAfterWakeRejected() {
        assertTrue(BedtimeSettings(t(1, 0), t(7, 0)).isComplete)          // 다음 날 01:00 취침, 07:00 기상
        assertFalse(BedtimeSettings(t(9, 0), t(7, 0)).isComplete)         // 다음 날 09:00 취침인데 07:00 기상
        assertTrue(BedtimeSettings(t(23, 0), t(7, 0)).withWeekday(DayOfWeek.FRIDAY, t(2, 0)).isComplete)
    }

    @Test fun parseAndFormat() {
        assertEquals(t(0, 10), BedtimeSettings.parse("00:10"))
        assertEquals(t(7, 5), BedtimeSettings.parse("7:05"))
        assertNull(BedtimeSettings.parse("25:00"))
        assertNull(BedtimeSettings.parse(""))
        assertEquals("00:10", BedtimeSettings.format(t(0, 10)))
        assertEquals("02:00 (다음 날)", BedtimeSettings.formatBedtime(t(2, 0)))
        assertEquals("23:00", BedtimeSettings.formatBedtime(t(23, 0)))
        assertTrue(BedtimeSettings.isNextDay(t(11, 59)))
        assertFalse(BedtimeSettings.isNextDay(t(12, 0)))
    }

    // ---- 요일별 재정의 ----

    @Test fun weekdayOverrideFallsBackToCommon() {
        val s = BedtimeSettings(t(23, 30), t(7, 0)).withWeekday(DayOfWeek.FRIDAY, t(1, 0))
        assertEquals(t(1, 0), s.bedtimeFor(DayOfWeek.FRIDAY))
        assertEquals(t(23, 30), s.bedtimeFor(DayOfWeek.MONDAY))
        assertEquals(t(23, 30), s.withWeekday(DayOfWeek.FRIDAY, null).bedtimeFor(DayOfWeek.FRIDAY))
    }

    @Test fun existingCommonSettingStillReadable() {
        val s = BedtimeSettings(t(23, 0), t(6, 30))
        DayOfWeek.entries.forEach { assertEquals(t(23, 0), s.bedtimeFor(it)) }
        assertTrue(s.isComplete)
    }

    // ---- 밤 기준 날짜(자정 이후는 다음 날 새벽) ----

    @Test fun fridayTwoAmAndSaturdayElevenPmDoNotConflict() {
        // 금요일 밤 02:00(→ 토 새벽 2시), 토요일 밤 23:00(→ 토 밤 11시)
        val s = BedtimeSettings(t(23, 30), t(9, 0))
            .withWeekday(DayOfWeek.FRIDAY, t(2, 0))
            .withWeekday(DayOfWeek.SATURDAY, t(23, 0))
        val fri = SleepWindows.current(s, kst(12, 5, 1, 30))!!
        assertEquals(kst(12, 5, 2, 0), fri.target)
        assertEquals(LocalDate.of(2026, 12, 4), fri.night)
        assertEquals(kst(12, 5, 9, 0), fri.wake)
        assertNull(SleepWindows.current(s, kst(12, 4, 23, 30)))                 // 금 밤 23:30은 아직 판단 전
        val sat = SleepWindows.current(s, kst(12, 5, 22, 30))!!
        assertEquals(kst(12, 5, 23, 0), sat.target)
        assertEquals(LocalDate.of(2026, 12, 5), sat.night)
    }

    @Test fun mondayNight0010OpensMonday2340() {
        // 월요일 밤 00:10 → 화 00:10, 월 23:40부터 평가
        val s = BedtimeSettings(t(23, 0), t(7, 0)).withWeekday(DayOfWeek.MONDAY, t(0, 10))
        assertNull(SleepWindows.current(s, kst(11, 30, 23, 39)))
        val w = SleepWindows.current(s, kst(11, 30, 23, 40))!!
        assertEquals(kst(12, 1, 0, 10), w.target)
        assertEquals(kst(11, 30, 23, 40), w.triggerStart)
        assertEquals(kst(12, 1, 7, 0), w.wake)
        assertEquals(kst(12, 1, 0, 10), SleepWindows.current(s, kst(12, 1, 3, 0))!!.target) // 목표 이후에도 같은 구간
        assertNull(SleepWindows.current(s, kst(12, 1, 7, 0)))                    // 기상 시각에 닫힘
        // 화요일 밤은 공통 23:00
        assertEquals(kst(12, 1, 23, 0), SleepWindows.current(s, kst(12, 1, 22, 40))!!.target)
    }

    @Test fun commonBedtimeAfterMidnight() {
        val s = BedtimeSettings(t(0, 30), t(8, 0))
        assertNull(SleepWindows.current(s, kst(11, 30, 23, 59)))              // 월 밤 00:30 구간은 00:00에 열림
        val w = SleepWindows.current(s, kst(12, 1, 0, 0))!!
        assertEquals(kst(12, 1, 0, 30), w.target)
        assertEquals(LocalDate.of(2026, 11, 30), w.night)
        assertEquals(kst(12, 1, 8, 0), w.wake)
    }

    @Test fun bedtimeBeforeMidnightWakeNextDay() {
        val s = BedtimeSettings(t(23, 30), t(7, 0))
        assertNull(SleepWindows.current(s, kst(11, 30, 22, 59)))
        val w = SleepWindows.current(s, kst(11, 30, 23, 0))!!
        assertEquals(kst(11, 30, 23, 30), w.target)
        assertEquals(kst(12, 1, 7, 0), w.wake)
        assertTrue(w.contains(kst(12, 1, 6, 59)))
    }

    @Test fun settingChangeAppliesToNextEvaluation() {
        val before = BedtimeSettings(t(23, 30), t(7, 0))
        val after = before.copy(commonBedtime = t(0, 30))
        val now = kst(11, 30, 23, 5)
        assertEquals(kst(11, 30, 23, 30), SleepWindows.current(before, now)!!.target)
        assertNull(SleepWindows.current(after, now))
        assertEquals(kst(12, 1, 0, 30), SleepWindows.next(after, now)!!.target)
    }
}
