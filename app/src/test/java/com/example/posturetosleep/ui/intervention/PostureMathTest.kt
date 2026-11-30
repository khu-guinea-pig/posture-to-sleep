package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

class PostureMathTest {
    private val eps = 1e-9
    private val up = GravityVector(0.0, 0.0, 9.81)

    private fun tilted(deg: Double, magnitude: Double = 9.81): GravityVector {
        val r = Math.toRadians(deg)
        return GravityVector(0.0, magnitude * sin(r), magnitude * cos(r))
    }

    @Test fun sameVectorIsZero() = assertEquals(0.0, PostureAngle.degreesBetween(up, up)!!, 1e-6)

    @Test fun orthogonalAndOpposite() {
        assertEquals(90.0, PostureAngle.degreesBetween(up, GravityVector(9.81, 0.0, 0.0))!!, 1e-9)
        assertEquals(180.0, PostureAngle.degreesBetween(up, GravityVector(0.0, 0.0, -9.81))!!, 1e-9)
    }

    @Test fun magnitudeDoesNotMatter() {
        // 원시 값은 움직임에 따라 크기가 달라질 수 있다.
        assertEquals(30.0, PostureAngle.degreesBetween(tilted(30.0, magnitude = 12.3), up)!!, 1e-9)
        assertEquals(30.0, PostureAngle.degreesBetween(tilted(30.0, magnitude = 4.0), up)!!, 1e-9)
    }

    @Test fun unusableVectorsGiveNull() {
        assertNull(PostureAngle.degreesBetween(GravityVector(0.0, 0.0, 0.0), up))
        assertNull(PostureAngle.degreesBetween(up, GravityVector(Double.NaN, 0.0, 1.0)))
        assertNull(PostureAngle.degreesBetween(GravityVector(Double.POSITIVE_INFINITY, 0.0, 1.0), up))
    }

    @Test fun saturationBoundaries() {
        assertEquals(1.0, SaturationCurve.saturationFor(0.0), eps)
        assertEquals(1.0, SaturationCurve.saturationFor(20.0), eps)  // 시작 각도 20°까지 원래 채도
        assertEquals(0.0, SaturationCurve.saturationFor(40.0), eps)  // 40° 이상 완전 흑백
        assertEquals(0.0, SaturationCurve.saturationFor(120.0), eps)
    }

    @Test fun saturationFollowsOneMinusSqrtT() {
        assertEquals(1 - sqrt(5.0 / 20), SaturationCurve.saturationFor(25.0), eps)   // = 0.5
        assertEquals(1 - sqrt(10.0 / 20), SaturationCurve.saturationFor(30.0), eps)  // ≈ 0.293
        assertEquals(1 - sqrt(15.0 / 20), SaturationCurve.saturationFor(35.0), eps)  // ≈ 0.134
        assertEquals(1 - sqrt(0.5), SaturationCurve.saturationFor(30.0), eps)
    }

    @Test fun saturationIsMonotonicAndDropsFastAfterStart() {
        var previous = 1.0
        var deg = 20.0
        while (deg <= 40.0) {
            val s = SaturationCurve.saturationFor(deg)
            assertTrue("not monotonic at $deg", s <= previous + eps)
            previous = s
            deg += 0.5
        }
        // 1 − √t는 같은 지점의 선형(1 − t)보다 항상 낮다.
        assertTrue(SaturationCurve.saturationFor(25.0) < 1 - 5.0 / 20)
    }

    @Test fun customConfigIsRespected() {
        val config = SaturationConfig(fullColorMaxDegrees = 15.0, grayscaleMinDegrees = 45.0)
        assertEquals(1.0, SaturationCurve.saturationFor(15.0, config), eps)
        assertEquals(1 - sqrt(15.0 / 30), SaturationCurve.saturationFor(30.0, config), eps)
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidConfigRejected() {
        SaturationConfig(fullColorMaxDegrees = 45.0, grayscaleMinDegrees = 10.0)
    }

    @Test fun endToEndAngleToSaturation() {
        // 목표 (0,0,9.81)에서 45° 기울이면 완전 흑백
        val angle = PostureAngle.degreesBetween(tilted(45.0), up)!!
        assertEquals(0.0, SaturationCurve.saturationFor(angle), 1e-6)
    }
}
