package com.example.posturetosleep.ui.intervention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.hypot

/** 실기기 해상도(Galaxy S24, 1080x2340) 기준으로 네 모서리 원 가림을 검증한다. */
class CornerMaskGeometryTest {
    private val w = 1080
    private val h = 2340
    private val g = CornerMaskGeometry

    /** 네 모서리 원을 각각 계산해 최댓값을 취한 값(엄격한 최댓값 합성). */
    private fun strictMax(x: Float, y: Float, p: Float): Float {
        val c = g.circle(p, w, h)
        val corners = listOf(0f to 0f, w.toFloat() to 0f, 0f to h.toFloat(), w.toFloat() to h.toFloat())
        return corners.maxOf { (cx, cy) -> g.circleAlpha(hypot(x - cx, y - cy), c) }
    }

    private fun grid(step: Int = 20) = sequence {
        var y = 0
        while (y <= h) { var x = 0; while (x <= w) { yield(x.toFloat() to y.toFloat()); x += step }; y += step }
    }

    private val progresses = listOf(0.03f, 0.05f, 0.1f, 0.2f, 0.25f, 0.4f, 0.5f, 0.7f, 0.9f, 1f)

    @Test fun progressZeroCoversNothing() {
        grid().forEach { (x, y) -> assertEquals(0f, g.maskAlpha(x, y, 0f, w, h), 0f) }
    }

    @Test fun progressOneCoversEverythingUniformlyIncludingCenter() {
        grid(7).forEach { (x, y) -> assertEquals("at ($x,$y)", 1f, g.maskAlpha(x, y, 1f, w, h), 0f) }
        assertEquals(1f, g.maskAlpha(w / 2f, h / 2f, 1f, w, h), 0f)
        assertTrue(g.circle(1f, w, h).innerRadius > hypot(w / 2f, h / 2f))
    }

    @Test fun neverAboveMaximumAndNeverLighterThanStrictMax() {
        for (p in progresses) grid(30).forEach { (x, y) ->
            val a = g.maskAlpha(x, y, p, w, h)
            assertTrue("p=$p ($x,$y) a=$a", a in 0f..1f)
            assertTrue("lighter than max p=$p ($x,$y)", a >= strictMax(x, y, p) - 1e-5f)
        }
    }

    @Test fun awayFromBoundariesItIsTheStrictMax() {
        for (p in progresses) {
            val soft = g.circle(p, w, h).outerRadius * CornerMaskGeometry.BOUNDARY_SOFTNESS
            grid(30).forEach { (x, y) ->
                // 두 번째로 가까운 모서리와의 거리 차가 충분히 크면 사실상 최댓값과 같다.
                val ds = listOf(hypot(x, y), hypot(w - x, y), hypot(x, h - y), hypot(w - x, h - y)).sorted()
                if (ds[1] - ds[0] > 6 * soft) {
                    assertEquals("p=$p ($x,$y)", strictMax(x, y, p), g.maskAlpha(x, y, p, w, h), 0.01f)
                }
            }
        }
    }

    @Test fun boundaryGetsDarkerSlightlyEarlier() {
        // 위쪽 가장자리 중앙(두 위쪽 모서리에서 같은 거리)이 엄격한 최댓값보다 먼저 어두워진다.
        val p = 0.08f
        val mid = g.maskAlpha(w / 2f, 0f, p, w, h)
        val strict = strictMax(w / 2f, 0f, p)
        assertTrue("mid=$mid strict=$strict", mid > strict)
    }

    @Test fun overlapIsNotDarkerThanTheCornersSide() {
        // 가장자리를 모서리 → 중앙으로 따라가면 계속 옅어지거나 같다(겹친 곳이 봉우리처럼 진해지지 않음).
        for (p in progresses) {
            var prev = g.maskAlpha(0f, 0f, p, w, h)
            var x = 0
            while (x <= w / 2) {
                val a = g.maskAlpha(x.toFloat(), 0f, p, w, h)
                assertTrue("top edge p=$p x=$x", a <= prev + 1e-5f); prev = a; x += 2
            }
            prev = g.maskAlpha(0f, 0f, p, w, h)
            var y = 0
            while (y <= h / 2) {
                val a = g.maskAlpha(0f, y.toFloat(), p, w, h)
                assertTrue("left edge p=$p y=$y", a <= prev + 1e-5f); prev = a; y += 2
            }
        }
    }

    @Test fun creaseAtBoundariesIsSofterThanStrictMax() {
        // 경계를 가로지르는 2차 차분(꺾임 크기)이 엄격한 최댓값보다 확실히 작아야 한다.
        val step = 6f
        for (p in listOf(0.1f, 0.25f, 0.5f)) {
            var worstSoft = 0f
            var worstStrict = 0f
            var y = 0f
            while (y <= h) {
                val cx = w / 2f
                worstSoft = maxOf(worstSoft, abs(g.maskAlpha(cx - step, y, p, w, h) - 2 * g.maskAlpha(cx, y, p, w, h) + g.maskAlpha(cx + step, y, p, w, h)))
                worstStrict = maxOf(worstStrict, abs(strictMax(cx - step, y, p) - 2 * strictMax(cx, y, p) + strictMax(cx + step, y, p)))
                y += 5f
            }
            assertTrue("p=$p soft=$worstSoft strict=$worstStrict", worstStrict > 0.005f && worstSoft < worstStrict * 0.5f)
        }
    }

    @Test fun coverageNeverShrinksAsProgressGrows() {
        val ps = (0..20).map { it / 20f }
        grid(40).forEach { (x, y) ->
            var prev = 0f
            for (p in ps) {
                val a = g.maskAlpha(x, y, p, w, h)
                assertTrue("shrank at ($x,$y) p=$p", a >= prev - 1e-6f)
                prev = a
            }
        }
    }

    @Test fun keyProgressSnapshots() {
        assertEquals(1f, g.maskAlpha(0f, 0f, 0.5f, w, h), 0f)
        val center = g.maskAlpha(w / 2f, h / 2f, 0.5f, w, h)
        assertTrue("center at 0.5 = $center", center > 0f && center < 1f)
    }

    @Test fun zeroSoftnessIsNearestCorner() {
        assertEquals(100f, g.blendedCornerDistance(100f, 0f, w, h, 0f), 1e-4f)
        assertTrue(g.blendedCornerDistance(w / 2f, 0f, w, h, 20f) < w / 2f)
    }
}
