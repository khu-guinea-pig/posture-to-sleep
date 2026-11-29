package com.example.posturetosleep.data.local

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UtcTimeTest {
    @Test
    fun formatsWithFixedWidthMilliseconds() {
        assertEquals("1970-01-01T00:00:00.000Z", UtcTime.format(Instant.ofEpochSecond(0)))
        assertEquals("1970-01-01T00:00:00.500Z", UtcTime.format(Instant.ofEpochMilli(500)))
    }

    @Test
    fun stringOrderMatchesChronologicalOrder() {
        val instants = listOf(
            Instant.parse("2026-11-27T16:00:00Z"),
            Instant.parse("2026-11-27T16:00:00.500Z"),
            Instant.parse("2026-11-27T16:00:01Z"),
            Instant.parse("2026-11-28T01:00:00Z")
        )
        val strings = instants.map(UtcTime::format)
        assertEquals(strings, strings.sorted())
    }

    @Test
    fun parsesServerOffsetFormat() {
        assertEquals(
            Instant.parse("2026-11-27T16:00:00Z"),
            UtcTime.parse("2026-11-27T16:00:00+00:00")
        )
        assertEquals(
            Instant.parse("2026-11-27T16:00:00Z"),
            UtcTime.parse("2026-11-28T01:00:00+09:00")
        )
        assertTrue(UtcTime.format(UtcTime.parse("2026-11-27T16:00:00.123Z")).endsWith(".123Z"))
    }
}
