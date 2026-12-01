package com.example.posturetosleep.ui.intervention

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CornerMaskTest {
    private val size = 200f

    @Test fun cornerIsMaskedCenterAndEdgeMiddlesAreNot() {
        assertEquals(1f, CornerMaskShape.alphaAt(1f, 1f, size, 2f, 0.12f), 1e-6f) // 모서리 끝
        assertEquals(0f, CornerMaskShape.alphaAt(size - 1f, size - 1f, size, 2f, 0.12f), 1e-6f) // 곡선 안쪽
        assertEquals(0f, CornerMaskShape.alphaAt(500f, 1f, size, 2f, 0f), 0f) // 위쪽 가장자리 가운데
        assertEquals(0f, CornerMaskShape.alphaAt(1f, 500f, size, 2f, 0f), 0f) // 왼쪽 가장자리 가운데
    }

    @Test fun circleShapeFollowsQuarterArcAroundInnerCorner() {
        // p = 2: (S, S)를 중심으로 반지름 S인 원의 바깥이 가려진다.
        val d = size * (1 - Math.sqrt(0.5).toFloat()) // 대각선 위 원 경계
        assertEquals(0f, CornerMaskShape.alphaAt(d + 3f, d + 3f, size, 2f, 0f), 0f)
        assertEquals(1f, CornerMaskShape.alphaAt(d - 3f, d - 3f, size, 2f, 0f), 0f)
    }

    @Test fun edgeXMatchesCurve() {
        assertEquals(size, CornerMaskShape.edgeX(0f, size, 2f), 1e-3f)
        assertEquals(0f, CornerMaskShape.edgeX(size, size, 2f), 1e-3f)
        assertEquals(size / 2, CornerMaskShape.edgeX(size / 2, size, 1f), 1e-3f) // p = 1: 직선
        for (y in listOf(20f, 80f, 150f)) {
            val x = CornerMaskShape.edgeX(y, size, 2f)
            assertEquals(1f, CornerMaskShape.curveValue(x, y, size, 2f), 1e-3f)
        }
    }

    @Test fun blurStripsAreNonOverlappingAndInsideCorner() {
        val strips = CornerMaskShape.blurStrips(size, 2f, 4)
        assertEquals(4, strips.size)
        strips.zipWithNext().forEach { (a, b) ->
            assertEquals(a.bottom, b.top, 1e-3f)
            assertTrue(a.right >= b.right) // 모서리에서 멀어질수록 좁아진다
        }
        strips.forEach { assertTrue(it.right <= size && it.left == 0f) }
    }

    @Test fun seventyPercentCornersOverlapWithoutStacking() {
        val w = 1080f; val h = 2340f
        val size = CornerMaskShape.cornerSizePx(1080, 2340, 0.7f) // 756px: 위쪽 두 모서리가 가운데에서 겹친다
        for (x in listOf(10f, 300f, 540f, 800f, 1070f)) for (y in listOf(5f, 100f, 400f)) {
            val a = CornerMaskShape.alphaAtScreen(x, y, w, h, size, 2f, 0.12f)
            assertTrue(a in 0f..1f)
            val left = CornerMaskShape.alphaAt(x, y, size, 2f, 0.12f)
            val right = CornerMaskShape.alphaAt(w - x, y, size, 2f, 0.12f)
            assertEquals(maxOf(left, right), a, 1e-6f) // 합산이 아니라 큰 값
        }
        assertEquals(0f, CornerMaskShape.alphaAtScreen(540f, 1170f, w, h, size, 2f, 0.12f), 0f) // 화면 중앙은 보인다
    }

    @Test fun cornerSizeUsesShortSide() {
        assertEquals(220f, CornerMaskShape.cornerSizePx(1000, 2000, 0.22f), 1e-3f)
        assertEquals(220f, CornerMaskShape.cornerSizePx(2000, 1000, 0.22f), 1e-3f) // 가로 화면도 같은 크기
    }

    @Test fun settingsSanitizeAndAlpha() {
        val s = MaskSettings(style = MaskStyle.BLACK, sizeFraction = 2f, shapeExponent = 0f, blurRadiusPx = 999, blurSteps = 0, blackAlpha = 3f).sanitized()
        assertEquals(0.7f, MaskSettings.MAX_SIZE, 0f)
        assertEquals(MaskSettings.MAX_SIZE, s.sizeFraction, 0f)
        assertEquals(MaskSettings.MIN_SHAPE, s.shapeExponent, 0f)
        assertEquals(MaskSettings.MAX_BLUR_RADIUS, s.blurRadiusPx)
        assertEquals(1, s.blurSteps)
        assertEquals(1f, s.fillAlpha(), 0f)
        assertEquals(0f, s.copy(style = MaskStyle.BLUR).fillAlpha(), 0f)
        assertEquals(0f, s.copy(style = MaskStyle.NONE).fillAlpha(), 0f)
        assertEquals(FrostTone.GRAY.rgb, s.copy(style = MaskStyle.FROSTED, frostTone = FrostTone.GRAY).fillRgb())
        // 12-01 사용자 값: 이동 세로줄, 너비 10%, 검정(유리 아님), 그라데이션 30%, 불투명도 65%, 주기 20초, 곡률 2.7
        val real = MaskSettings.REAL_INTERVENTION
        assertEquals(MaskStyle.MOVING_STRIPE, real.style)
        assertEquals(0.10f, real.stripeWidthFraction, 0f)
        assertFalse(real.stripeFrosted)
        assertEquals(0.30f, real.stripeGradientFraction, 0f)
        assertEquals(0.65f, real.stripeAlpha, 0f)
        assertEquals(0.65f, real.fillAlpha(), 0f)
        assertEquals(20, real.stripePeriodSeconds)
        assertEquals(2.7f, real.shapeExponent, 0f)
    }

    @Test fun movingMaskDefaultsAndGradientRangesAreClamped() {
        val defaults = MaskSettings()
        assertEquals(0.10f, defaults.stripeWidthFraction, 0f)
        assertEquals(0.30f, defaults.circleDiameterFraction, 0f)
        assertEquals(0.30f, defaults.rectangleWidthFraction, 0f)
        assertEquals(0.60f, defaults.copy(rectangleWidthFraction = .8f).sanitized().rectangleWidthFraction, 0f)
        assertEquals(0.10f, defaults.copy(rectangleWidthFraction = .02f).sanitized().rectangleWidthFraction, 0f)
        assertEquals(0.08f, defaults.circleGradientFraction, 0f)
        val clamped = defaults.copy(stripeGradientFraction = 2f, rectangleGradientFraction = -1f, rectanglePeriodSeconds = 100).sanitized()
        assertEquals(1f, clamped.stripeGradientFraction, 0f)
        assertEquals(0f, clamped.rectangleGradientFraction, 0f)
        assertEquals(60, clamped.rectanglePeriodSeconds)
        assertEquals("이동 세로줄", MaskStyle.MOVING_STRIPE.label)
        assertEquals("이동 원형", MaskStyle.MOVING_CIRCLE.label)
        assertEquals("이동 직사각형", MaskStyle.MOVING_RECTANGLE.label)
    }
}
