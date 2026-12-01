package com.example.posturetosleep.ui.intervention

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** 네 모서리 가림 방식(11-30). 한 번에 하나만 쓴다. */
enum class MaskStyle(val label: String) {
    /** A안: 검정 모서리. */
    BLACK("검정색 가림"),
    /** B안: 실제 화면 내용을 흐리게(Android 12+ cross-window blur). 지원하지 않는 기기에서는 걸지 않는다. */
    BLUR("블러 가림"),
    /** C안: 흰색·회색 반투명(블러 연산 없음). */
    FROSTED("불투명 유리 가림"),
    MOVING_STRIPE("이동 세로줄"),
    MOVING_CIRCLE("이동 원형"),
    MOVING_RECTANGLE("이동 직사각형"),
    /** 비교 시험용: 가리지 않음. */
    NONE("가림 없음")
}

/** 불투명 유리 가림 색. */
enum class FrostTone(val label: String, val rgb: Int) {
    WHITE("흰색", 0xFFFFFF),
    GRAY("회색", 0x9A9A9A)
}

/**
 * 네 모서리 가림 설정. 크기·강도는 시간에 따라 바뀌지 않는다.
 *
 * 모양: 모서리마다 크기 [sizeFraction] × 짧은 변의 정사각형 안에서, 모서리 반대쪽 꼭짓점을 중심으로 한
 * 곡선 바깥(모서리 쪽)만 가린다. 곡선은 ((S−x)/S)^p + ((S−y)/S)^p = 1 (p = [shapeExponent]).
 * p = 2면 원호(화면 모서리 곡률이 크게 늘어난 모양), 1이면 직선으로 자른 모양, 클수록 모서리 쪽으로 좁아진다.
 * 크기를 짧은 변 기준으로 잡아 화면 방향·해상도가 달라도 같은 비율로 보인다.
 */
data class MaskSettings(
    val style: MaskStyle = MaskStyle.MOVING_STRIPE,
    /** 모서리 가림 크기(짧은 변 대비 비율). */
    val sizeFraction: Float = 0.7f,
    /** 곡선 모양 지수 p(곡률). */
    val shapeExponent: Float = 2.7f,
    /** 경계를 부드럽게 하는 폭(곡선 값 기준, 0 = 딱 떨어짐). 검정·유리만 쓴다. */
    val softness: Float = 0.25f,
    /** 검정 가림 불투명도(최종). 다른 앱 위 창에서는 기기 터치 통과 한도(보통 0.8)로 제한된다. */
    val blackAlpha: Float = 0.6f,
    /** 블러 반경(px). Android 문서 권장: 150px 이하. */
    val blurRadiusPx: Int = 60,
    /** 블러 모양 근사 단계 수(모서리마다 창 개수). 블러 영역은 사각형만 되므로 계단으로 곡선을 근사한다. */
    val blurSteps: Int = 4,
    /** 유리 가림 불투명도(최종). */
    val frostedAlpha: Float = 0.45f,
    val frostTone: FrostTone = FrostTone.WHITE,
    val stripeWidthFraction: Float = 0.10f,
    val circleDiameterFraction: Float = 0.30f,
    val movingAlpha: Float = 0.65f,
    val movementPeriodSeconds: Int = 10,
    val movingFrosted: Boolean = false,
    val rectangleWidthFraction: Float = 0.30f,
    val stripeGradientFraction: Float = 0.30f,
    val circleGradientFraction: Float = 0.08f,
    val rectangleGradientFraction: Float = 0f,
    val rectangleAlpha: Float = 0.65f,
    val rectanglePeriodSeconds: Int = 10,
    val rectangleFrosted: Boolean = false,
    val stripeAlpha: Float = 0.65f,
    val circleAlpha: Float = 0.65f,
    val stripePeriodSeconds: Int = 20,
    val circlePeriodSeconds: Int = 10,
    val stripeFrosted: Boolean = false,
    val circleFrosted: Boolean = false
) {
    /** 범위를 벗어난 값을 바로잡은 사본. */
    fun sanitized(): MaskSettings = copy(
        sizeFraction = sizeFraction.coerceIn(MIN_SIZE, MAX_SIZE),
        shapeExponent = shapeExponent.coerceIn(MIN_SHAPE, MAX_SHAPE),
        softness = softness.coerceIn(0f, MAX_SOFTNESS),
        blackAlpha = blackAlpha.coerceIn(0f, 1f),
        blurRadiusPx = blurRadiusPx.coerceIn(1, MAX_BLUR_RADIUS),
        blurSteps = blurSteps.coerceIn(1, MAX_BLUR_STEPS),
        frostedAlpha = frostedAlpha.coerceIn(0f, 1f),
        stripeWidthFraction = stripeWidthFraction.coerceIn(0.01f, 0.5f),
        circleDiameterFraction = circleDiameterFraction.coerceIn(0.05f, 0.8f),
        movingAlpha = movingAlpha.coerceIn(0f, 1f),
        movementPeriodSeconds = movementPeriodSeconds.coerceIn(2, 60),
        rectangleWidthFraction = rectangleWidthFraction.coerceIn(0.10f, 0.60f),
        stripeGradientFraction = stripeGradientFraction.coerceIn(0f, 1f),
        circleGradientFraction = circleGradientFraction.coerceIn(0f, 1f),
        rectangleGradientFraction = rectangleGradientFraction.coerceIn(0f, 1f),
        rectangleAlpha = rectangleAlpha.coerceIn(0f, 1f),
        rectanglePeriodSeconds = rectanglePeriodSeconds.coerceIn(2, 60),
        stripeAlpha = stripeAlpha.coerceIn(0f, 1f), circleAlpha = circleAlpha.coerceIn(0f, 1f),
        stripePeriodSeconds = stripePeriodSeconds.coerceIn(2, 60), circlePeriodSeconds = circlePeriodSeconds.coerceIn(2, 60)
    )

    /** 검정·유리의 최종 불투명도. 블러·없음은 0. */
    fun fillAlpha(): Float = when (style) {
        MaskStyle.BLACK -> blackAlpha
        MaskStyle.FROSTED -> frostedAlpha
        MaskStyle.MOVING_STRIPE -> stripeAlpha
        MaskStyle.MOVING_CIRCLE -> circleAlpha
        MaskStyle.MOVING_RECTANGLE -> rectangleAlpha
        else -> 0f
    }

    /** 검정·유리의 칠 색(RGB). */
    fun fillRgb(): Int = if (style == MaskStyle.FROSTED) frostTone.rgb else 0x000000

    companion object {
        /**
         * 실제 개입 기본값(12-01 사용자 결정: 이동 세로줄, 줄 너비 10%, 재질 검정, 그라데이션 30%, 불투명도 65%,
         * 이동 주기 20초, 곡률 2.7. 11-30 기본값이던 검정 모서리 값은 그 방식을 고를 때 그대로 쓴다).
         * 개발자 모드 "화면 가림 비교 시험"에서 바꾼 값([MaskSettingsStore])이 있으면 실제 개입도 그 값을 쓴다.
         */
        val REAL_INTERVENTION = MaskSettings()

        const val MIN_SIZE = 0.05f
        /** 11-30: 70%까지(두 모서리가 겹치면 겹친 곳은 더 진해지지 않는다). */
        const val MAX_SIZE = 0.7f
        const val MIN_SHAPE = 1f
        const val MAX_SHAPE = 4f
        const val MAX_SOFTNESS = 0.5f
        const val MAX_BLUR_RADIUS = 150
        const val MAX_BLUR_STEPS = 8
    }
}

/**
 * 모서리 가림 기하 계산. Android에 의존하지 않는다. 좌표는 왼쪽 위 모서리 기준(다른 모서리는 대칭으로 뒤집어 쓴다).
 */
object CornerMaskShape {
    /** 모서리 정사각형 한 변(px). */
    fun cornerSizePx(width: Int, height: Int, sizeFraction: Float): Float =
        min(width, height) * sizeFraction.coerceIn(0f, 1f)

    /**
     * 곡선 값 f = ((S−x)/S)^p + ((S−y)/S)^p (정사각형 밖이면 해당 항은 0). f > 1이면 가리는 쪽.
     */
    fun curveValue(x: Float, y: Float, size: Float, p: Float): Float {
        if (size <= 0f) return 0f
        val u = (max(0f, size - x) / size).toDouble()
        val v = (max(0f, size - y) / size).toDouble()
        return (u.pow(p.toDouble()) + v.pow(p.toDouble())).toFloat()
    }

    /**
     * (x, y)의 가림 강도(0~1). 곡선 안쪽(화면 중앙 쪽)은 0, 곡선 바깥은 1, 경계는 [softness] 폭에서 부드럽게.
     * 정사각형 밖(가로·세로 중앙 쪽)은 항상 0이다.
     */
    fun alphaAt(x: Float, y: Float, size: Float, p: Float, softness: Float): Float {
        if (size <= 0f || x >= size || y >= size) return 0f
        val f = curveValue(x, y, size, p)
        if (softness <= 0f) return if (f > 1f) 1f else 0f
        val t = ((f - 1f) / softness).coerceIn(0f, 1f)
        return t * t * (3f - 2f * t)
    }

    /**
     * 화면 좌표 (x, y)의 강도. 네 모서리 각각의 강도 중 가장 큰 값(겹쳐도 합산하지 않는다).
     * 모서리 크기가 짧은 변의 절반을 넘으면 이웃한 두 모서리가 겹친다.
     */
    fun alphaAtScreen(x: Float, y: Float, width: Float, height: Float, size: Float, p: Float, softness: Float): Float {
        val lx = if (x < width / 2f) x else width - x
        val ly = if (y < height / 2f) y else height - y
        // 가까운 모서리가 가장 크지만, 겹치는 크기에서는 반대쪽 모서리도 확인한다.
        var a = alphaAt(lx, ly, size, p, softness)
        if (size > width / 2f) a = maxOf(a, alphaAt(width - lx, ly, size, p, softness))
        if (size > height / 2f) a = maxOf(a, alphaAt(lx, height - ly, size, p, softness))
        if (size > width / 2f && size > height / 2f) a = maxOf(a, alphaAt(width - lx, height - ly, size, p, softness))
        return a
    }

    /**
     * 곡선의 가로 경계: 높이 y(0~S)에서 가려지는 x 범위의 끝. y = 0이면 S, y = S면 0.
     * x = S − S·(1 − ((S−y)/S)^p)^(1/p)
     */
    fun edgeX(y: Float, size: Float, p: Float): Float {
        if (size <= 0f) return 0f
        val v = ((size - y.coerceIn(0f, size)) / size).toDouble()
        val inner = (1.0 - v.pow(p.toDouble())).coerceAtLeast(0.0)
        return (size - size * inner.pow(1.0 / p)).toFloat()
    }

    /** 왼쪽 위 모서리 기준 직사각형(px). */
    data class Strip(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * 블러 창 근사: 높이를 [steps]개로 나눈 띠. 각 띠는 왼쪽 끝(0)부터 그 띠 가운데 높이의 곡선 경계까지 가린다.
     * 블러 영역은 창의 사각형으로만 잘리므로 곡선을 계단으로 근사한다(정확한 곡선 모양은 만들 수 없다).
     */
    fun blurStrips(size: Float, p: Float, steps: Int): List<Strip> {
        if (size <= 0f || steps <= 0) return emptyList()
        val h = size / steps
        return (0 until steps).mapNotNull { i ->
            val top = i * h
            val bottom = top + h
            val right = edgeX((top + bottom) / 2f, size, p)
            if (right <= 0.5f) null else Strip(0f, top, right, bottom)
        }
    }
}
