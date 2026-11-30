package com.example.posturetosleep.core

import com.example.posturetosleep.ui.intervention.BodyFrame
import org.junit.Assert.assertEquals
import org.junit.Test

class ContentAxesTest {

    private val g = GravityVector(1.0, 2.0, 9.0)

    private fun dot(v: GravityVector, a: DoubleArray) = v.x * a[0] + v.y * a[1] + v.z * a[2]

    @Test
    fun matchesTheContentDirectionsUsedByTheGuide() {
        // 내용 축 x = 중력·내용 오른쪽, y = 중력·내용 위쪽. 3D 안내(BodyFrame)와 정의가 같아야 한다.
        for (rotation in 0..3) {
            val c = ContentAxes.fromDevice(g, rotation)
            assertEquals(dot(g, BodyFrame.contentRight(rotation)), c.x, 0.0)
            assertEquals(dot(g, BodyFrame.contentUp(rotation)), c.y, 0.0)
            assertEquals(g.z, c.z, 0.0)
        }
    }

    @Test
    fun sidewaysPhoneInTheSameBodyPostureGivesTheSameValue() {
        // 옆으로 누워 세로로 든 폰: 중력이 기기 +y. 같은 자세에서 가로로 들면(ROTATION_90) 기기 +x.
        val portrait = ContentAxes.fromDevice(GravityVector(0.0, 9.81, 0.0), ContentAxes.ROTATION_0)
        val landscape = ContentAxes.fromDevice(GravityVector(9.81, 0.0, 0.0), ContentAxes.ROTATION_90)
        assertEquals(portrait.x, landscape.x, 1e-12) // -0.0과 0.0은 같은 값으로 본다
        assertEquals(portrait.y, landscape.y, 1e-12)
        assertEquals(portrait.z, landscape.z, 1e-12)
    }

    @Test
    fun unknownRotationLeavesTheValueAsIs() {
        assertEquals(g, ContentAxes.fromDevice(g, 7))
    }
}
