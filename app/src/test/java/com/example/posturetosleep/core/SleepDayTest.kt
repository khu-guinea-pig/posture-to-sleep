package com.example.posturetosleep.core

import java.time.LocalDateTime
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Test

class SleepDayTest {

    private fun start(now: String, bedtime: LocalTime) =
        SleepDay.currentWindowStart(LocalDateTime.parse(now), bedtime)

    @Test
    fun beforeTodaysWindowStartTheLatestWindowIsYesterdays() {
        val bedtime = LocalTime.of(23, 0)
        assertEquals(LocalDateTime.parse("2026-11-26T22:30:00"), start("2026-11-27T22:29:59", bedtime))
        assertEquals(LocalDateTime.parse("2026-11-26T22:30:00"), start("2026-11-27T09:00:00", bedtime))
    }

    @Test
    fun fromTheWindowStartOnItIsToday() {
        val bedtime = LocalTime.of(23, 0)
        assertEquals(LocalDateTime.parse("2026-11-27T22:30:00"), start("2026-11-27T22:30:00", bedtime))
        assertEquals(LocalDateTime.parse("2026-11-27T22:30:00"), start("2026-11-27T23:59:59", bedtime))
    }

    @Test
    fun theWindowAfterMidnightBelongsToTheStartThatBeganTheNightBefore() {
        val bedtime = LocalTime.of(23, 0)
        assertEquals(LocalDateTime.parse("2026-11-27T22:30:00"), start("2026-11-28T02:00:00", bedtime))
    }

    @Test
    fun bedtimeShortlyAfterMidnightStartsBeforeMidnight() {
        val bedtime = LocalTime.of(0, 10)
        assertEquals(LocalDateTime.parse("2026-11-27T23:40:00"), start("2026-11-28T00:20:00", bedtime))
        assertEquals(LocalDateTime.parse("2026-11-28T23:40:00"), start("2026-11-28T23:50:00", bedtime))
    }
}
