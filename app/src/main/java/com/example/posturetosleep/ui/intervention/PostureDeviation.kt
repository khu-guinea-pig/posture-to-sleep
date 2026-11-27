package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sqrt

/**
 * [시험값] 목표 자세에서 벗어났다고 보는 기준. 2026-11-27 실기기 시험으로 정한 B의 값이며 팀 확정값이 아니다.
 * - 좌우(머리–발 축을 중심으로 몸이 구름) 15°
 * - 위아래(휴대폰을 세웠다 눕힘) 30°: 누운 채 휴대폰 각도만 바뀌는 것은 자세와 관계가 적다.
 * - 둘을 섞어 움직이면 (좌우/15)² + (위아래/30)² = 1 인 타원이 경계다.
 */
data class PostureThresholds(
    val rollDegrees: Double = 15.0,
    val pitchDegrees: Double = 30.0,
    /** 테두리를 끌 때의 기준 = 켜는 기준 × 이 값(켜기/끄기 기준 분리). */
    val releaseRatio: Double = 0.75
) {
    init {
        require(rollDegrees > 0 && pitchDegrees > 0) { "thresholds must be > 0" }
        require(releaseRatio in 0.0..1.0) { "releaseRatio must be in 0..1" }
    }
}

/**
 * 목표 자세와 현재 자세의 차이를 좌우·위아래로 나눠 계산한다. 순수 로직.
 *
 * 두 벡터는 "보이는 내용 기준" 좌표여야 한다(내용 위쪽 +y = 머리 방향).
 * 자동 회전이 꺼져 있어도 몸 기준으로 계산하려면 [BodyFrame.virtualGravity]로 만든 값을 넣는다.
 *
 * 결과의 [Result.equivalentDegrees]는 경계를 항상 [BOUNDARY_DEGREES](20)로 맞춘 값이다.
 * 그래서 흑백 곡선([SaturationConfig] 20°→40°)과 30초 유지 판정(20° 이하)을 그대로 쓸 수 있다.
 * 흑백(회색 막)은 경계에서 시작해 경계의 2배(좌우 30°, 위아래 60°)에서 최대가 된다.
 */
object PostureDeviation {
    /** 판정값에서 경계에 해당하는 값. */
    const val BOUNDARY_DEGREES = 20.0

    data class Result(
        /** 좌우 차이(°, 부호 있음, −180~180). */
        val rollDiffDegrees: Double,
        /** 위아래 차이(°, 부호 있음). */
        val pitchDiffDegrees: Double,
        /** 경계 대비 비율. 1.0이 경계. */
        val ratio: Double
    ) {
        /** 판정값 = ratio × 20. 20이 경계, 40이 경계의 2배. */
        val equivalentDegrees: Double get() = ratio * BOUNDARY_DEGREES
    }

    /** 휴대폰 좌표 → 내용 기준 좌표. [rotation]은 Surface.ROTATION_* 값(0~3). */
    fun toContent(g: GravityVector, rotation: Int): GravityVector = when (rotation) {
        ROTATION_90 -> GravityVector(-g.y, g.x, g.z)
        ROTATION_180 -> GravityVector(-g.x, -g.y, g.z)
        ROTATION_270 -> GravityVector(g.y, -g.x, g.z)
        else -> g
    }

    /**
     * - 위아래(pitch) = 내용 위쪽이 들린 정도 = atan2(y, √(x²+z²))
     * - 좌우(roll) = 머리–발 축(내용 y축)을 중심으로 구른 정도 = atan2(x, z)
     * - 비율 = √( (cos(평균 pitch)·Δroll / 좌우 기준)² + (Δpitch / 위아래 기준)² )
     *   cos 항은 휴대폰을 거의 세웠을 때 불안정한 좌우 각도의 영향을 줄인다.
     * 쓸 수 없는 값(0 벡터, NaN, 무한대)이면 null.
     */
    fun compute(
        current: GravityVector,
        target: GravityVector,
        thresholds: PostureThresholds = PostureThresholds()
    ): Result? {
        if (!usable(current) || !usable(target)) return null
        val p1 = atan2(current.y, hypot(current.x, current.z))
        val p0 = atan2(target.y, hypot(target.x, target.z))
        var dr = atan2(current.x, current.z) - atan2(target.x, target.z)
        while (dr > Math.PI) dr -= 2 * Math.PI
        while (dr < -Math.PI) dr += 2 * Math.PI
        val dp = p1 - p0
        val rollPart = Math.toDegrees(cos((p1 + p0) / 2) * dr) / thresholds.rollDegrees
        val pitchPart = Math.toDegrees(dp) / thresholds.pitchDegrees
        return Result(
            rollDiffDegrees = Math.toDegrees(dr),
            pitchDiffDegrees = Math.toDegrees(dp),
            ratio = sqrt(rollPart * rollPart + pitchPart * pitchPart)
        )
    }

    private fun usable(g: GravityVector) =
        g.x.isFinite() && g.y.isFinite() && g.z.isFinite() && (g.x != 0.0 || g.y != 0.0 || g.z != 0.0)

    // android.view.Surface.ROTATION_* 와 같은 값. 순수 로직으로 두려고 직접 적는다.
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3
}
