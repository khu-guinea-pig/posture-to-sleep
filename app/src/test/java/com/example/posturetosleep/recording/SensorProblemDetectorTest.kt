package com.example.posturetosleep.recording

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SensorProblemDetectorTest {
    private fun detector() = SensorProblemDetector(staleTicksForReadError = 3)

    @Test
    fun aMissingSensorIsUnsupportedFromTheFirstTick() {
        val d = detector()

        assertEquals(
            SensorProblem.UNSUPPORTED,
            d.onTick(gravitySensorAvailable = false, listenerRegistrationFailed = false, gravityFresh = false)
        )
    }

    @Test
    fun aFailedListenerRegistrationIsAReadError() {
        val d = detector()

        assertEquals(
            SensorProblem.READ_ERROR,
            d.onTick(gravitySensorAvailable = true, listenerRegistrationFailed = true, gravityFresh = false)
        )
    }

    @Test
    fun noProblemWhileValuesKeepArriving() {
        val d = detector()

        repeat(10) {
            assertNull(d.onTick(gravitySensorAvailable = true, listenerRegistrationFailed = false, gravityFresh = true))
        }
    }

    @Test
    fun aShortGapIsNotAProblem() {
        val d = detector()

        assertNull(d.onTick(true, false, gravityFresh = false))
        assertNull(d.onTick(true, false, gravityFresh = false))
        assertNull(d.onTick(true, false, gravityFresh = true)) // 값이 돌아오면 세기를 처음부터 다시
        assertNull(d.onTick(true, false, gravityFresh = false))
        assertNull(d.onTick(true, false, gravityFresh = false))
    }

    @Test
    fun aLongGapBecomesAReadErrorAndRecoversWhenValuesReturn() {
        val d = detector()
        assertNull(d.onTick(true, false, gravityFresh = false))
        assertNull(d.onTick(true, false, gravityFresh = false))

        assertEquals(SensorProblem.READ_ERROR, d.onTick(true, false, gravityFresh = false))
        assertEquals(SensorProblem.READ_ERROR, d.onTick(true, false, gravityFresh = false))
        assertNull(d.onTick(true, false, gravityFresh = true))
    }

    @Test
    fun theReasonNamesMatchTheEventCatalog() {
        assertEquals(listOf("UNSUPPORTED", "READ_ERROR"), SensorProblem.values().map { it.name })
    }
}
