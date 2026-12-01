package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.ContentAxes
import com.example.posturetosleep.core.GravityVector
import org.junit.Assert.assertEquals
import org.junit.Test

class VirtualRotationTest {
    private fun up(deg: Double, tiltFromFlat: Double = 60.0): GravityVector {
        // 화면 안에서 위쪽이 deg 방향(0 = 기기 +y, 90 = +x)이고, 수평에서 tiltFromFlat만큼 세운 휴대폰
        val r = Math.toRadians(deg); val t = Math.toRadians(tiltFromFlat)
        return GravityVector(9.81 * Math.sin(t) * Math.sin(r), 9.81 * Math.sin(t) * Math.cos(r), 9.81 * Math.cos(t))
    }

    @Test fun picksQuarterTurnLikeAutoRotate() {
        val v = VirtualRotationTracker()
        assertEquals(0, v.update(up(0.0)))
        assertEquals(1, v.update(up(90.0)))   // 오른쪽 끝이 위 → ROTATION_90
        assertEquals(2, v.update(up(180.0)))
        assertEquals(3, v.update(up(-90.0)))
    }

    @Test fun holdsWhenFlatAndNearBoundary() {
        val v = VirtualRotationTracker()
        v.update(up(0.0))
        assertEquals(0, v.update(up(90.0, tiltFromFlat = 10.0))) // 거의 수평: 위쪽을 정할 수 없어 유지
        assertEquals(0, v.update(up(50.0)))                      // 경계 근처(45°±): 바꾸지 않음
        assertEquals(1, v.update(up(65.0)))                      // 새 방향 가운데 ±30° 안: 바꿈
    }

    @Test fun virtualContentMatchesPortraitWhenTurnedInHand() {
        // 자동 회전이 꺼진 채 손으로 가로로 돌려도, 가상 회전으로 돌린 내용 축 중력은 세로일 때와 같다.
        val portrait = up(0.0)
        val turned = up(90.0)
        val v = VirtualRotationTracker()
        val a = ContentAxes.fromDevice(portrait, v.update(portrait))
        val b = ContentAxes.fromDevice(turned, v.update(turned))
        assertEquals(0.0, PostureAngle.degreesBetween(a, b)!!, 1e-6)
    }
}
