package com.example.posturetosleep.ui.intervention

import org.junit.Assert.assertEquals
import org.junit.Test

class GrayscaleRequestTest {
    @Test fun effectsOffMeansFullColor() {
        val r = GrayscaleRequest(effectsOn = false, saturation = 0.0, level = AlertLevel.GRAYSCALE)
        assertEquals(1.0, r.targetSaturation(supportsGradual = true), 0.0)
        assertEquals(1.0, r.targetSaturation(supportsGradual = false), 0.0)
    }

    @Test fun gradualOutputUsesSaturationCurve() {
        // Shizuku처럼 서서히 조절할 수 있으면 단계와 상관없이 곡선 값을 그대로 쓴다.
        val r = GrayscaleRequest(effectsOn = true, saturation = 0.29, level = AlertLevel.WARNING)
        assertEquals(0.29, r.targetSaturation(supportsGradual = true), 1e-12)
    }

    @Test fun binaryOutputFollowsLevel() {
        // 휴대폰 기본 흑백은 흑백 단계(20°~)에서만 켠다. 경고(15~20°)는 테두리만.
        fun t(level: AlertLevel) =
            GrayscaleRequest(effectsOn = true, saturation = 0.3, level = level).targetSaturation(false)
        assertEquals(1.0, t(AlertLevel.NONE), 0.0)
        assertEquals(1.0, t(AlertLevel.WARNING), 0.0)
        assertEquals(0.0, t(AlertLevel.GRAYSCALE), 0.0)
    }

    @Test fun saturationIsClamped() {
        val r = GrayscaleRequest(effectsOn = true, saturation = 1.7, level = AlertLevel.NONE)
        assertEquals(1.0, r.targetSaturation(true), 0.0)
    }

    @Test fun fromEffectState() {
        val s = EffectState(true, com.example.posturetosleep.core.InterventionStage.GUIDING, 30.0, 0.4, 0.0)
        val r = GrayscaleRequest.from(s, AlertLevel.GRAYSCALE)
        assertEquals(GrayscaleRequest(true, 0.4, AlertLevel.GRAYSCALE), r)
    }
}
