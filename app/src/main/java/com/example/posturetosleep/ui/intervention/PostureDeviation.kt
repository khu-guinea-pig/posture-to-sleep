package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.ContentAxes
import com.example.posturetosleep.core.GravityVector
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.max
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
 * 11-30부터 개입 효과(흑백·모서리 가림)는 이 값이 아니라 원시 중력 각도([PostureZoneTracker], 15°)로 정한다.
 * 이 계산은 3D 자세 안내의 좌우·위아래 표시([Judgement])에 계속 쓴다. 12-01부터 표시는 판정과 같은 전체 각도
 * ([Result.totalDegrees])와 그와 맞는 옆 기울기([Result.sideDegrees])를 쓴다.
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
        val ratio: Double,
        /**
         * [12-01 표시용] 두 중력 벡터 사이 전체 각도(°). 개입의 목표 안/밖 판정([PostureZoneTracker])과 같은 계산이다
         * (판정은 이 값을 최근 윈도우 이동평균으로 구한다).
         */
        val totalDegrees: Double = 0.0,
        /**
         * [12-01 표시용] 전체 각도 중 위아래로 설명되지 않는 옆 기울기(°, 0 이상). 보통 √(좌우² + 위아래²) = 전체 각도가 되도록
         * 화면의 "좌우"로 보여 준다. [rollDiffDegrees](Δroll)는 휴대폰을 세울수록 실제 옆 기울기와 달라진다.
         */
        val sideDegrees: Double = 0.0
    ) {
        /** 판정값 = ratio × 20. 20이 경계, 40이 경계의 2배. */
        val equivalentDegrees: Double get() = ratio * BOUNDARY_DEGREES
    }

    /** 휴대폰 좌표 → 내용 기준 좌표. [rotation]은 Surface.ROTATION_* 값(0~3). 샘플 저장과 같은 [ContentAxes]를 쓴다. */
    fun toContent(g: GravityVector, rotation: Int): GravityVector = ContentAxes.fromDevice(g, rotation)

    /**
     * - 위아래(pitch) = 내용 위쪽이 들린 정도 = atan2(y, √(x²+z²))
     * - 좌우(roll) = 머리–발 축(내용 y축)을 중심으로 구른 정도 = atan2(x, z)
     * - 비율 = √( (옆 기울기 / 좌우 기준)² + (Δpitch / 위아래 기준)² )
     *   옆 기울기 = √(전체 회전² − Δpitch²), 전체 회전 = 두 중력 벡터 사이 각도.
     *   [11-29] 예전에는 cos(평균 pitch)·Δroll을 썼다. 작은 각도에서는 같은 값이지만, 높은 베개를 베고 휴대폰을
     *   75° 가까이 세운 자세에서는 좌우를 약 1/4로 줄여 몸을 90° 돌려도 흑백이 거의 안 켜졌다(실험 로그 01:21).
     *   전체 회전은 휴대폰이 수직이어도 안정적이라 잡음이 커지지 않는다. 휴대폰이 눕혀진 자세에서는 예전과 거의 같다.
     * - [Result.rollDiffDegrees]는 표시용으로 예전과 같은 Δroll(고개 든 표현 적용 후)을 그대로 준다.
     * 쓸 수 없는 값(0 벡터, NaN, 무한대)이면 null.
     */
    fun compute(
        current: GravityVector,
        target: GravityVector,
        thresholds: PostureThresholds = PostureThresholds()
    ): Result? {
        if (!usable(current) || !usable(target)) return null
        val (r1, p1) = rollPitch(current)
        val (r0, p0) = rollPitch(target)
        var dr = r1 - r0
        while (dr > Math.PI) dr -= 2 * Math.PI
        while (dr < -Math.PI) dr += 2 * Math.PI
        val dp = p1 - p0
        // 전체 회전 중 위아래로 설명되지 않는 부분 = 옆 기울기(좌우)
        val total = angleBetween(current, target)
        val side = sqrt(max(0.0, total * total - dp * dp))
        val rollPart = Math.toDegrees(side) / thresholds.rollDegrees
        val pitchPart = Math.toDegrees(dp) / thresholds.pitchDegrees
        return Result(
            rollDiffDegrees = Math.toDegrees(dr),
            pitchDiffDegrees = Math.toDegrees(dp),
            ratio = sqrt(rollPart * rollPart + pitchPart * pitchPart),
            totalDegrees = Math.toDegrees(total),
            sideDegrees = Math.toDegrees(side)
        )
    }

    /**
     * (좌우 = atan2(x, z), 위아래 = atan2(y, √(x²+z²))) 라디안.
     * [11-29] 화면이 위를 보는 값(바로 누운 기준에서 좌우가 120° 넘게 돈 값)은 엎드림이 아니라 "고개를 든 자세"로 본다:
     * 같은 중력의 다른 표현(좌우 + 180°, 위아래 = 180° − 위아래)으로 바꾼다. 그래서 바로 누움과 고개 든 자세의 차이가
     * "좌우 180°"가 아니라 위아래 차이로 나온다(기기 시험 앱의 3D 안내와 같은 규칙).
     * 바로·옆으로 누운 값(화면이 아래·옆)은 예전과 똑같다.
     */
    private fun rollPitch(g: GravityVector): Pair<Double, Double> {
        val pitch = atan2(g.y, hypot(g.x, g.z))
        val roll = atan2(g.x, g.z) // 바로 누움 = ±180°
        val fromSupine = wrap(roll - Math.PI) // 바로 누움 = 0
        return if (abs(fromSupine) > Math.toRadians(FACE_DOWN_LIMIT_DEGREES)) {
            wrap(roll + Math.PI) to (Math.PI - pitch)
        } else roll to pitch
    }

    /** 두 벡터 사이 각도(라디안). 1 근처에서도 정확하도록 atan2(|a×b|, a·b). */
    private fun angleBetween(a: GravityVector, b: GravityVector): Double {
        val cx = a.y * b.z - a.z * b.y
        val cy = a.z * b.x - a.x * b.z
        val cz = a.x * b.y - a.y * b.x
        return atan2(sqrt(cx * cx + cy * cy + cz * cz), a.x * b.x + a.y * b.y + a.z * b.z)
    }

    private fun wrap(a: Double): Double {
        var x = a
        while (x > Math.PI) x -= 2 * Math.PI
        while (x < -Math.PI) x += 2 * Math.PI
        return x
    }

    /** 바로 누운 기준 좌우가 이보다 크면(화면이 위) 고개를 든 자세로 본다. */
    private const val FACE_DOWN_LIMIT_DEGREES = 120.0

    private fun usable(g: GravityVector) =
        g.x.isFinite() && g.y.isFinite() && g.z.isFinite() && (g.x != 0.0 || g.y != 0.0 || g.z != 0.0)

    // android.view.Surface.ROTATION_* 와 같은 값. 순수 로직으로 두려고 직접 적는다.
    const val ROTATION_0 = 0
    const val ROTATION_90 = 1
    const val ROTATION_180 = 2
    const val ROTATION_270 = 3
}
