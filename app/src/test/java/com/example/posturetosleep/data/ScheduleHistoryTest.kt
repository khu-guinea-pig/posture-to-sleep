package com.example.posturetosleep.data

import com.example.posturetosleep.data.local.EventType
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ScheduleHistoryTest {
    private val now = "2026-12-02T14:00:00.000Z"

    private fun event(bedtime: LocalTime?, wake: LocalTime?, last: String? = null) =
        ScheduleHistory.eventFor("p1", bedtime, wake, last, now) { "e1" }

    @Test
    fun recordsScheduleAsHhMm() {
        val e = event(LocalTime.of(23, 30), LocalTime.of(7, 0))!!
        assertEquals(EventType.SCHEDULE_CHANGED, e.eventType)
        assertEquals("p1", e.participantId)
        assertNull(e.sessionId)
        assertEquals(now, e.occurredAt)
        assertEquals("""{"target_bedtime":"23:30","wake_time":"07:00"}""", e.payloadJson)
    }

    @Test
    fun skipsWhenSameAsLastRecord() {
        val first = event(LocalTime.of(23, 30), LocalTime.of(7, 0))!!
        assertNull(event(LocalTime.of(23, 30), LocalTime.of(7, 0), last = first.payloadJson))
    }

    @Test
    fun recordsWhenChanged() {
        val first = event(LocalTime.of(23, 30), LocalTime.of(7, 0))!!
        val second = event(LocalTime.of(1, 0), LocalTime.of(9, 0), last = first.payloadJson)!!
        assertEquals("""{"target_bedtime":"01:00","wake_time":"09:00"}""", second.payloadJson)
    }

    @Test
    fun skipsIncompleteSchedule() {
        assertNull(event(null, LocalTime.of(7, 0)))
        assertNull(event(LocalTime.of(23, 30), null))
    }
}
