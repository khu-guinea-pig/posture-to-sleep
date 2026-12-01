package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * [개발자 시험 전용, 12-01] "가상 자동 회전": 시스템 자동 회전 설정과 관계없이, 중력 값만으로 휴대폰의 어느 끝이 위인지
 * 0/90/180/270°(Surface.ROTATION_*)로 고른다. 안드로이드 자동 회전도 같은 가속도(중력) 값으로 정한다.
 *
 * - 휴대폰이 거의 수평이면(화면 안 성분이 [minInPlane] 미만) 위쪽을 정할 수 없어 직전 값을 유지한다(자동 회전도 돌지 않음).
 * - 45° 경계 근처에서 흔들리지 않게, 새 방향의 가운데에서 ±[switchWithinDegrees] 안으로 들어와야 바꾼다.
 * - 실제 개입·A의 저장은 지금처럼 시스템 화면 회전을 쓴다. 이 값은 개발자 시험·기록에서 비교하는 데만 쓴다.
 *   쓰기로 하면 A의 저장(공용 ContentAxes·SampleRecorder)도 같이 바꿔야 목표·현재 축이 맞는다(팀 논의).
 */
class VirtualRotationTracker(
    private val minInPlane: Double = 0.40,
    private val switchWithinDegrees: Double = 30.0
) {
    /** 지금 가상 화면 회전(Surface.ROTATION_* 0~3). */
    var rotation: Int = 0
        private set

    fun reset() { rotation = 0 }

    /** 기기 축 중력(위쪽 방향)을 넣고 가상 회전을 돌려준다. */
    fun update(g: GravityVector): Int {
        val n = sqrt(g.x * g.x + g.y * g.y + g.z * g.z)
        if (!n.isFinite() || n < 1e-6) return rotation
        if (hypot(g.x, g.y) / n < minInPlane) return rotation
        // 위쪽이 기기 +y면 0°, +x(오른쪽 끝이 위)면 ROTATION_90, −y면 180, −x면 270 (BodyFrame.contentUp과 같은 규칙)
        val a = Math.toDegrees(atan2(g.x, g.y))
        val nearest = Math.floorMod(Math.round(a / 90.0).toInt(), 4)
        if (nearest == rotation) return rotation
        val center = when (nearest) { 0 -> 0.0; 1 -> 90.0; 2 -> 180.0; else -> -90.0 }
        var d = a - center
        while (d > 180) d -= 360
        while (d < -180) d += 360
        if (abs(d) <= switchWithinDegrees) rotation = nearest
        return rotation
    }
}
