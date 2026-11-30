package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.ui.guide.Quat
import com.example.posturetosleep.ui.guide.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test
import kotlin.random.Random

/** 11-29: 머리 방향을 3D 그대로 쓰면, 목표를 저장하는 순간 가상 중력 = 실제 중력(어떤 자세에서든). */
class BodyFrameHeadAxisTest {
    /** 휴대폰 → 세계 회전 행렬(행 우선, world = r · device). */
    private fun rowMajor(q: Quat): DoubleArray {
        val c = q.toMat3() // 열 우선
        return DoubleArray(9) { i -> c[(i % 3) * 3 + i / 3] }
    }

    /** 중력 센서 값(위쪽 방향을 휴대폰 좌표로) = world z를 휴대폰 좌표로. */
    private fun sensor(r: DoubleArray) = doubleArrayOf(r[6], r[7], r[8])

    @Test
    fun virtualEqualsActualAtSaveForAnyPosture() {
        val rnd = Random(5)
        repeat(500) {
            val q = Quat.euler(rnd.nextDouble(-180.0, 180.0), rnd.nextDouble(-90.0, 90.0), rnd.nextDouble(-180.0, 180.0))
            val r = rowMajor(q)
            val head = BodyFrame.headAxis3D(r, PostureDeviation.ROTATION_0) ?: return@repeat
            val v = BodyFrame.virtualGravity(r, head)
            assertNotNull(v)
            val s = sensor(r)
            assertEquals(s[0] * 9.81, v!!.x, 1e-6)
            assertEquals(s[1] * 9.81, v.y, 1e-6)
            assertEquals(s[2] * 9.81, v.z, 1e-6)
        }
    }

    /** 고개를 들고 휴대폰을 거의 세워 봄(위쪽이 하늘 쪽 80°): 예전 방식은 머리 방향이 옆으로 틀어졌다. */
    @Test
    fun steepPhoneKeepsHeadAlongPhoneTop() {
        // 휴대폰 위쪽(+y)이 수평에서 80° 들린 자세: x축 기준 −80° … 대신 위쪽 벡터를 직접 확인한다
        val q = Quat.axisAngle(Vec3.X, 80.0)
        val r = rowMajor(q)
        val head = BodyFrame.headAxis3D(r, PostureDeviation.ROTATION_0)!!
        val top = q.rotate(Vec3.Y)
        assertEquals(top.x, head[0], 1e-9)
        assertEquals(top.y, head[1], 1e-9)
        assertEquals(top.z, head[2], 1e-9)
        // 예전 수평 방식은 수평 성분이 0.17밖에 없어 내용 오른쪽(옆)으로 대신했다
        val old = BodyFrame.headAxis(r, PostureDeviation.ROTATION_0)!!
        val right = q.rotate(Vec3.X)
        assertEquals(1.0, kotlin.math.abs(old[0] * right.x + old[1] * right.y), 1e-6)
    }
}
