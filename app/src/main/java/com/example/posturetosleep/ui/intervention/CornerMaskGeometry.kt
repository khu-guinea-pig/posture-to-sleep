package com.example.posturetosleep.ui.intervention

import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.ln
import kotlin.math.min
import kotlin.math.sqrt

/**
 * 네 모서리 원 가림의 기하 계산. Android에 의존하지 않는다.
 *
 * - 네 모서리를 중심으로 같은 크기의 원 네 개가 진행률에 따라 동시에 커진다.
 * - 원 하나의 불투명도: 안쪽 반지름까지 1(가장 어두움), 바깥 반지름까지 smoothstep으로 0.
 * - 겹치는 지점은 합산하지 않는다. 기본은 가장 가까운 모서리의 원 값(= 네 원의 최댓값)이다.
 * - [시험안] 다만 두 모서리까지 거리가 비슷한 경계 근처에서는 "부드러운 최솟값" 거리를 써서
 *   최댓값보다 조금 일찍 어두워지게 한다. 최댓값 경계에서 그라데이션이 꺾여 보이는 선을 없애기 위해서다.
 *   불투명도는 1을 넘지 않으므로 최대 강도보다 진한 얼룩은 생기지 않는다.
 * - 진행률 1에서는 안쪽 반지름이 화면 중앙(가장 먼 점)보다 커서 화면 전체가 같은 강도로 가려진다.
 *
 * 여기서 1.0은 "최대 가림"이다. 실제 최대 불투명도 50%는 창 alpha(또는 미리보기 paint alpha)로 준다.
 */
object CornerMaskGeometry {
    /** [시험값] 바깥 반지름 중 그라데이션(투명해지는) 구간의 비율. */
    const val FEATHER_FRACTION = 0.5f

    /** [시험값] 진행률 1에서 안쪽 반지름을 화면 중앙까지 거리보다 이만큼 크게 잡는다. */
    const val FULL_COVER_MARGIN = 1.02f

    /**
     * [시험값] 경계를 부드럽게 하는 정도(바깥 반지름 대비). 0이면 엄격한 최댓값.
     * 경계 위에서는 거리가 최대 (이 값 × 바깥 반지름 × ln 2)만큼 짧게 계산된다.
     */
    const val BOUNDARY_SOFTNESS = 0.08f

    data class Circle(val innerRadius: Float, val outerRadius: Float)

    /**
     * 원 크기 매개변수(0~1) → 원 반지름. 1이면 화면 전체가 균일하게 가려진다.
     * 이 매개변수는 면적과 선형이 아니다. 진행률(면적 비율)에서 이 값을 구하려면 [CoverageTable]을 쓴다.
     */
    fun circle(progress: Float, width: Int, height: Int): Circle {
        val p = progress.coerceIn(0f, 1f)
        val farthest = hypot(width / 2f, height / 2f) // 가장 가까운 모서리로부터 가장 먼 점 = 중앙
        val finalOuter = farthest * FULL_COVER_MARGIN / (1f - FEATHER_FRACTION)
        val outer = finalOuter * sqrt(p)
        return Circle(innerRadius = outer * (1f - FEATHER_FRACTION), outerRadius = outer)
    }

    /** 원 하나의 불투명도(0~1). */
    fun circleAlpha(distance: Float, circle: Circle): Float {
        if (circle.outerRadius <= 0f || distance >= circle.outerRadius) return 0f
        if (distance <= circle.innerRadius) return 1f
        val t = (distance - circle.innerRadius) / (circle.outerRadius - circle.innerRadius)
        return 1f - smoothstep(t)
    }

    /**
     * 네 모서리까지 거리의 부드러운 최솟값(log-sum-exp). 항상 가장 가까운 모서리 거리 이하이고,
     * [softness]가 0이면 가장 가까운 모서리 거리와 같다.
     */
    fun blendedCornerDistance(x: Float, y: Float, width: Int, height: Int, softness: Float): Float {
        val d0 = hypot(x, y)
        val d1 = hypot(width - x, y)
        val d2 = hypot(x, height - y)
        val d3 = hypot(width - x, height - y)
        val nearest = min(min(d0, d1), min(d2, d3))
        if (softness <= 0f) return nearest
        val sum = exp((nearest - d0) / softness) + exp((nearest - d1) / softness) +
            exp((nearest - d2) / softness) + exp((nearest - d3) / softness)
        return nearest - softness * ln(sum)
    }

    /** 화면 좌표 (x, y)의 최종 불투명도(0~1). */
    fun maskAlpha(x: Float, y: Float, progress: Float, width: Int, height: Int): Float =
        maskAlpha(x, y, circle(progress, width, height), width, height)

    /** 같은 프레임에서 여러 점을 계산할 때 원 크기를 한 번만 구하기 위한 오버로드. */
    fun maskAlpha(x: Float, y: Float, circle: Circle, width: Int, height: Int): Float {
        if (circle.outerRadius <= 0f) return 0f
        val distance = blendedCornerDistance(x, y, width, height, circle.outerRadius * BOUNDARY_SOFTNESS)
        return circleAlpha(distance, circle)
    }

    /** 원 크기 [shape]에서 화면 전체의 평균 불투명도(= 가려진 면적 비율, 0~1). 대칭이라 왼쪽 위 사분면만 본다. */
    fun coverageAt(shape: Float, width: Int, height: Int, stepPx: Int = COVERAGE_STEP_PX): Float {
        if (shape <= 0f || width <= 0 || height <= 0) return 0f
        val circle = circle(shape, width, height)
        var sum = 0.0
        var count = 0
        var y = stepPx / 2f
        while (y < height / 2f) {
            var x = stepPx / 2f
            while (x < width / 2f) {
                sum += maskAlpha(x, y, circle, width, height)
                count++
                x += stepPx
            }
            y += stepPx
        }
        return if (count == 0) 0f else (sum / count).toFloat()
    }

    /**
     * 가려진 면적 비율 → 원 크기 변환표. 원 크기와 면적은 선형이 아니므로(가장자리에서 잘리고 겹침),
     * 진행률을 "가려진 면적 비율"로 쓰기 위해 화면 크기마다 한 번 만들어 역으로 찾는다.
     */
    class CoverageTable(val width: Int, val height: Int, samples: Int = TABLE_SAMPLES) {
        private val shapes = FloatArray(samples + 1) { it / samples.toFloat() }
        private val coverages = FloatArray(samples + 1).also { cov ->
            var running = 0f
            for (i in cov.indices) {
                // 수치 오차로 생길 수 있는 미세한 역전을 막아 단조 증가로 만든다.
                running = maxOf(running, coverageAt(shapes[i], width, height))
                cov[i] = running
            }
        }

        /** 원하는 면적 비율(0~1)을 만드는 원 크기. 1이면 화면 전체가 균일하게 가려지는 최종 크기(1)를 돌려준다. */
        fun shapeFor(coverage: Float): Float {
            if (coverage <= 0f) return 0f
            if (coverage >= 1f) return 1f
            val i = coverages.indexOfFirst { it >= coverage }
            if (i <= 0) return if (i == 0) 0f else 1f
            val c0 = coverages[i - 1]
            val c1 = coverages[i]
            val t = if (c1 > c0) (coverage - c0) / (c1 - c0) else 0f
            return shapes[i - 1] + (shapes[i] - shapes[i - 1]) * t
        }
    }

    private fun smoothstep(t: Float): Float {
        val c = t.coerceIn(0f, 1f)
        return c * c * (3f - 2f * c)
    }

    private const val COVERAGE_STEP_PX = 12
    private const val TABLE_SAMPLES = 100
}
