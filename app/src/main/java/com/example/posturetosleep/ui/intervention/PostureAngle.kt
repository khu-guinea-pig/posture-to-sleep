package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * 현재 자세와 목표 자세의 원시 중력 벡터 사이 각도를 구한다.
 *
 * 두 벡터는 기기 축의 원시 값(m/s²)이라 크기가 9.8로 고정되지 않으므로 정규화한 뒤 비교한다.
 */
object PostureAngle {
    /** 이보다 작은 크기의 벡터는 방향을 정할 수 없다고 본다. */
    private const val MIN_MAGNITUDE = 1e-6

    /** 0°~180° 각도. 어느 한쪽 벡터의 방향을 정할 수 없으면 null. */
    fun degreesBetween(current: GravityVector, target: GravityVector): Double? {
        val currentNorm = magnitude(current)
        val targetNorm = magnitude(target)
        if (!isUsable(currentNorm) || !isUsable(targetNorm)) return null

        val dot = current.x * target.x + current.y * target.y + current.z * target.z
        val cosine = (dot / (currentNorm * targetNorm)).coerceIn(-1.0, 1.0)
        return Math.toDegrees(acos(cosine))
    }

    private fun magnitude(v: GravityVector): Double = sqrt(v.x * v.x + v.y * v.y + v.z * v.z)

    // NaN·무한대 입력도 여기서 걸러진다.
    private fun isUsable(norm: Double): Boolean = norm.isFinite() && norm >= MIN_MAGNITUDE
}
