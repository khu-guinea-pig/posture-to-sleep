package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class PostureDeviationTest {
    private val target = GravityVector(0.0532, 6.1391, 7.6472) // 2026-11-27 시험 1의 목표

    // ---- 좌우·위아래 분리 판정 ----

    @Test fun pitchOnlyNeedsThirtyDegrees() {
        // CSV 행: 위아래로만 약 20.7° 세운 경우 → 위아래 기준 30°의 0.69배
        val r = PostureDeviation.compute(GravityVector(-0.1309, 8.4433, 4.9864), target)!!
        // 11-29: 화면이 위를 보는 값(책상에서 잰 CSV)은 "고개를 든 자세" 표현(위아래 = 180° − 각도)으로 바뀌어 부호만 반대.
        // 크기·비율은 그대로다.
        assertEquals(20.7, Math.abs(r.pitchDiffDegrees), 0.2)
        assertEquals(20.7 / 30, r.ratio, 0.02)
        assertTrue(r.equivalentDegrees < PostureDeviation.BOUNDARY_DEGREES)
    }

    @Test fun rollFifteenIsBoundary() {
        // 화면이 아래를 보는 자세에서 머리–발 축을 중심으로 정확히 15° 구름
        val t = GravityVector(0.0, 0.0, -9.81)
        val rad = Math.toRadians(15.0)
        val c = GravityVector(9.81 * sin(rad), 0.0, -9.81 * cos(rad))
        val r = PostureDeviation.compute(c, t)!!
        assertEquals(15.0, Math.abs(r.rollDiffDegrees), 1e-9)
        assertEquals(1.0, r.ratio, 1e-9)
        assertEquals(20.0, r.equivalentDegrees, 1e-9)
    }

    @Test fun customThresholdsAreRespected() {
        val t = GravityVector(0.0, 0.0, -9.81)
        val rad = Math.toRadians(15.0)
        val c = GravityVector(9.81 * sin(rad), 0.0, -9.81 * cos(rad))
        val r = PostureDeviation.compute(c, t, PostureThresholds(rollDegrees = 20.0))!!
        assertEquals(0.75, r.ratio, 1e-9)
    }

    @Test fun rollWrapsAround() {
        val a = GravityVector(0.5, 0.0, -9.8)
        val b = GravityVector(-0.5, 0.0, -9.8)
        val r = PostureDeviation.compute(a, b)!!
        assertEquals(5.84, Math.abs(r.rollDiffDegrees), 0.02)
    }

    @Test fun sameContentDirectionAfterScreenRotationIsZero() {
        val portrait = GravityVector(1.0, 6.0, 7.5)
        val heldLandscape90 = GravityVector(6.0, -1.0, 7.5) // 휴대폰을 반시계 90° 돌렸을 때
        val t = PostureDeviation.toContent(portrait, PostureDeviation.ROTATION_0)
        val c = PostureDeviation.toContent(heldLandscape90, PostureDeviation.ROTATION_90)
        assertEquals(0.0, PostureDeviation.compute(c, t)!!.ratio, 1e-9)
    }

    @Test fun unusableGivesNull() {
        assertNull(PostureDeviation.compute(GravityVector(0.0, 0.0, 0.0), target))
        assertNull(PostureDeviation.compute(GravityVector(Double.NaN, 1.0, 1.0), target))
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidThresholdsRejected() {
        PostureThresholds(rollDegrees = 0.0)
    }

    // ---- 회전 벡터(몸 기준) ----

    private fun mul(a: DoubleArray, b: DoubleArray) = DoubleArray(9) { i ->
        val r = i / 3; val c = i % 3
        (0..2).sumOf { a[r * 3 + it] * b[it * 3 + c] }
    }
    private fun rx(deg: Double): DoubleArray { val t = Math.toRadians(deg); return doubleArrayOf(1.0, 0.0, 0.0, 0.0, cos(t), -sin(t), 0.0, sin(t), cos(t)) }
    private fun ry(deg: Double): DoubleArray { val t = Math.toRadians(deg); return doubleArrayOf(cos(t), 0.0, sin(t), 0.0, 1.0, 0.0, -sin(t), 0.0, cos(t)) }
    private fun rz(deg: Double): DoubleArray { val t = Math.toRadians(deg); return doubleArrayOf(cos(t), -sin(t), 0.0, sin(t), cos(t), 0.0, 0.0, 0.0, 1.0) }
    private fun realGravity(r: DoubleArray) = GravityVector(r[6] * 9.81, r[7] * 9.81, r[8] * 9.81)

    @Test fun virtualMatchesRealWhenContentUpPointsToHead() {
        val head = BodyFrame.headAxis(rz(25.0), 0)!!
        val r = mul(rz(25.0), rx(30.0))
        val v = BodyFrame.virtualGravity(r, head)!!
        val g = realGravity(r)
        assertEquals(g.x, v.x, 1e-9); assertEquals(g.y, v.y, 1e-9); assertEquals(g.z, v.z, 1e-9)
    }

    @Test fun twistInHandIsIgnored() {
        val base = rx(160.0)
        val head = BodyFrame.headAxis(base, 0)!!
        val before = BodyFrame.virtualGravity(base, head)!!
        val after = BodyFrame.virtualGravity(mul(base, rz(90.0)), head)!! // 손에서 90° 돌림(자동 회전 꺼짐)
        assertEquals(0.0, PostureDeviation.compute(after, before)!!.ratio, 1e-6)
    }

    @Test fun rollingTheBodyIsRoll() {
        val base = rx(180.0)
        val head = BodyFrame.headAxis(base, 0)!!
        val target = BodyFrame.virtualGravity(base, head)!!
        val now = BodyFrame.virtualGravity(mul(ry(30.0), base), head)!!
        val r = PostureDeviation.compute(now, target)!!
        assertEquals(30.0, Math.abs(r.rollDiffDegrees), 1e-6)
        assertEquals(0.0, r.pitchDiffDegrees, 1e-6)
        assertEquals(2.0, r.ratio, 1e-6) // 좌우 30° = 경계(15°)의 2배 → 회색 막 최대
    }

    @Test fun contentAxesMatchToContent() {
        for (rot in 0..3) {
            val g = GravityVector(1.0, 2.0, 3.0)
            val c = PostureDeviation.toContent(g, rot)
            val up = BodyFrame.contentUp(rot)
            val right = BodyFrame.contentRight(rot)
            assertEquals(c.y, up[0] * g.x + up[1] * g.y + up[2] * g.z, 1e-12)
            assertEquals(c.x, right[0] * g.x + right[1] * g.y + right[2] * g.z, 1e-12)
        }
    }
}
