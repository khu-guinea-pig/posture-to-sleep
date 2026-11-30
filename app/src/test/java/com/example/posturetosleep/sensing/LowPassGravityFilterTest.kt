package com.example.posturetosleep.sensing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LowPassGravityFilterTest {
    private val step = 200_000_000L // 200ms, SENSOR_DELAY_NORMAL 수준

    @Test
    fun firstValueIsUsedAsIs() {
        val g = LowPassGravityFilter().update(0.1, 0.2, 9.8, 0L)

        assertEquals(0.1, g.x, 1e-9)
        assertEquals(0.2, g.y, 1e-9)
        assertEquals(9.8, g.z, 1e-9)
    }

    @Test
    fun convergesToTheNewOrientationWithinAFewSeconds() {
        val f = LowPassGravityFilter()
        f.update(0.0, 0.0, 9.8, 0L) // 바닥에 눕힘
        var g = f.update(9.8, 0.0, 0.0, step) // 옆으로 세움

        assertTrue("바로 따라가지 않는다", g.x < 9.8 * 0.5)
        for (i in 2..25) g = f.update(9.8, 0.0, 0.0, i * step) // 5초
        assertEquals(9.8, g.x, 0.1)
        assertEquals(0.0, g.z, 0.1)
    }

    @Test
    fun smoothsShortShakes() {
        val f = LowPassGravityFilter()
        f.update(0.0, 0.0, 9.8, 0L)

        val g = f.update(0.0, 0.0, 19.6, step) // 순간 흔들림

        assertTrue(g.z < 12.0)
    }

    @Test
    fun resetStartsFromTheNextValue() {
        val f = LowPassGravityFilter()
        f.update(0.0, 0.0, 9.8, 0L)
        f.reset()

        val g = f.update(9.8, 0.0, 0.0, step)

        assertEquals(9.8, g.x, 1e-9)
    }
}
