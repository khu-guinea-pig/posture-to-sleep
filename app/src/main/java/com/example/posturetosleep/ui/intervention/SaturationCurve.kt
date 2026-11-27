package com.example.posturetosleep.ui.intervention

import kotlin.math.sqrt

/**
 * B의 채도 설정. 30초 유지 판정 임계값(A 관리)과는 별개의 값이다.
 *
 * [시험값] 20°·40°는 팀 확정값이 아니라 B의 시험값이다. 실기기 시험에서 10°는 너무 예민해
 * 20°로 올렸고(30초 유지 판정 임계값과 같은 값), 기준을 넘은 뒤에는 더 가파르게 흑백이 되도록
 * 완전 흑백 각도를 45°에서 40°로 낮췄다.
 */
data class SaturationConfig(
    /** 이 각도 이하에서는 원래 채도(1.0)를 유지한다. */
    val fullColorMaxDegrees: Double = 20.0,
    /** 이 각도 이상에서는 완전 흑백(0.0)이다. */
    val grayscaleMinDegrees: Double = 40.0
) {
    init {
        require(fullColorMaxDegrees >= 0.0) { "fullColorMaxDegrees must be >= 0" }
        require(grayscaleMinDegrees > fullColorMaxDegrees) {
            "grayscaleMinDegrees must be greater than fullColorMaxDegrees"
        }
    }
}

/**
 * 각도 차이 → 표시 채도(1.0 = 원래 채도, 0.0 = 완전 흑백).
 *
 * t = (각도 − 시작 각도) / (흑백 각도 − 시작 각도)를 0~1로 제한하고 채도 = 1 − √t.
 * 목표에서 벗어난 직후 채도가 빠르게 떨어지는 곡선이다. [시험안] 곡선 자체도 B의 시험안이다.
 */
object SaturationCurve {
    fun saturationFor(angleDegrees: Double, config: SaturationConfig = SaturationConfig()): Double {
        require(angleDegrees.isFinite()) { "angleDegrees must be finite" }
        val span = config.grayscaleMinDegrees - config.fullColorMaxDegrees
        val t = ((angleDegrees - config.fullColorMaxDegrees) / span).coerceIn(0.0, 1.0)
        return 1.0 - sqrt(t)
    }
}
