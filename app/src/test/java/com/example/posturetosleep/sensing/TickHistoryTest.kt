package com.example.posturetosleep.sensing

import com.example.posturetosleep.core.BedState
import org.junit.Assert.assertEquals
import org.junit.Test

class TickHistoryTest {
    private fun record(at: Long) = TickRecord(
        atMs = at, gravity = null, zMean = null, bed = BedState.UNKNOWN,
        illuminanceLux = null, screenOn = true, gapMs = null
    )

    @Test
    fun keepsOnlyTheMostRecentRecordsInOrder() {
        val history = TickHistory(capacity = 3)

        for (i in 1..5) history.add(record(i * 1000L))

        assertEquals(listOf(3_000L, 4_000L, 5_000L), history.snapshot().map { it.atMs })
    }

    @Test
    fun snapshotIsACopy() {
        val history = TickHistory(capacity = 3)
        history.add(record(1_000L))
        val snapshot = history.snapshot()

        history.add(record(2_000L))

        assertEquals(1, snapshot.size)
    }

    @Test
    fun clearEmptiesTheHistory() {
        val history = TickHistory()
        history.add(record(1_000L))

        history.clear()

        assertEquals(emptyList<TickRecord>(), history.snapshot())
    }
}
