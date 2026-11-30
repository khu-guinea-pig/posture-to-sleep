package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import org.junit.Assert.assertEquals
import org.junit.Test

/** 11-29: 고개를 든 자세(화면이 살짝 위)와 바로 누운 자세의 차이는 "좌우 180°"가 아니라 위아래 차이다. */
class PostureDeviationReclinedTest {
    private val supine = GravityVector(0.0, 0.0, -9.81)
    private val reclined110 = GravityVector(0.0, 9.22, 3.36) // 휴대폰 110°, 화면이 살짝 위

    @Test
    fun supineVsReclinedIsPitchNotRoll() {
        val d = PostureDeviation.compute(supine, reclined110)!!
        assertEquals(0.0, d.rollDiffDegrees, 1e-6)
        assertEquals(-110.0, d.pitchDiffDegrees, 0.1)
    }

    @Test
    fun sameReclinedPostureIsZero() {
        val d = PostureDeviation.compute(reclined110, reclined110)!!
        assertEquals(0.0, d.ratio, 1e-9)
    }

    /** 고개 든 목표에서 좌우로 20° 굴렀다면 좌우 차이 20°로 나온다(cos 가중치가 음수가 되지 않음). */
    @Test
    fun rollingWhileReclinedIsRoll() {
        // 같은 휴대폰 각도(110°)에서 몸을 오른쪽으로 20° 구른 값: g = (−sinφ·cosθ, sinθ, −cosφ·cosθ)
        val th = Math.toRadians(110.0)
        val phi = Math.toRadians(20.0)
        val rolled = GravityVector(-Math.sin(phi) * Math.cos(th) * 9.81, Math.sin(th) * 9.81, -Math.cos(phi) * Math.cos(th) * 9.81)
        val d = PostureDeviation.compute(rolled, reclined110)!!
        assertEquals(20.0, kotlin.math.abs(d.rollDiffDegrees), 0.5)
        assertEquals(0.0, d.pitchDiffDegrees, 0.5)
        assert(d.ratio > 0.0)
    }

    /** 바로·옆으로 누운 값은 예전과 같다. */
    @Test
    fun lyingValuesUnchanged() {
        val right = GravityVector(-9.81, 0.0, 0.0)
        val d = PostureDeviation.compute(right, supine)!!
        assertEquals(90.0, d.rollDiffDegrees, 1e-6) // 예전 계산과 같은 값(atan2(x, z) 차이)
        assertEquals(0.0, d.pitchDiffDegrees, 1e-6)
    }
}
