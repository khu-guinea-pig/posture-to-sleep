package com.example.posturetosleep.ui.intervention

import org.junit.Assert.assertEquals
import org.junit.Test

class PostureAlertTest {
    // 좌우만 움직인다고 보면 비율 = 좌우 각도 / 15
    private fun r(rollDeg: Double) = rollDeg / 15.0

    @Test fun levelsNeedHalfSecond() {
        val t = PostureAlertTracker()
        assertEquals(AlertLevel.NONE, t.update(r(16.0), 0))
        assertEquals(AlertLevel.NONE, t.update(r(16.0), 400))
        assertEquals(AlertLevel.WARNING, t.update(r(16.0), 500))   // 15° 넘고 0.5초 → 경고
        assertEquals(AlertLevel.WARNING, t.update(r(21.0), 600))
        assertEquals(AlertLevel.GRAYSCALE, t.update(r(21.0), 1100)) // 20° 넘고 0.5초 → 흑백
    }

    @Test fun jumpStraightToGrayscale() {
        val t = PostureAlertTracker()
        t.update(r(30.0), 0)
        assertEquals(AlertLevel.GRAYSCALE, t.update(r(30.0), 500))
    }

    @Test fun shortBlipIsIgnored() {
        val t = PostureAlertTracker()
        t.update(r(25.0), 0)
        t.update(r(25.0), 300)
        assertEquals(AlertLevel.NONE, t.update(r(5.0), 350))
        assertEquals(AlertLevel.NONE, t.update(r(25.0), 400))
        assertEquals(AlertLevel.NONE, t.update(r(25.0), 800))       // 다시 0.5초를 세기 시작
        assertEquals(AlertLevel.GRAYSCALE, t.update(r(25.0), 900))
    }

    @Test fun releaseNeedsToComeBackFurther() {
        // 해제 기준(18°, 약 11°)만 본다. 최소 유지 시간(11-29)은 PostureAlertMinHoldTest에서.
        val t = PostureAlertTracker(AlertConfig(minHoldMs = 0))
        t.update(r(25.0), 0); t.update(r(25.0), 500)
        assertEquals(AlertLevel.GRAYSCALE, t.update(r(19.0), 600))  // 흑백 해제는 18° 밑
        assertEquals(AlertLevel.WARNING, t.update(r(17.9), 700))    // 바로 경고로
        assertEquals(AlertLevel.WARNING, t.update(r(12.0), 800))    // 경고 해제는 약 11.25° 밑
        assertEquals(AlertLevel.NONE, t.update(r(11.0), 900))
    }

    @Test fun nullKeepsLevel() {
        val t = PostureAlertTracker()
        t.update(r(16.0), 0); t.update(r(16.0), 500)
        assertEquals(AlertLevel.WARNING, t.update(null, 600))
    }

    @Test fun midWashRampsInWarningOnly() {
        val t = PostureAlertTracker()
        assertEquals(0.0, t.midWashAlpha(r(17.5)), 1e-12)          // 아직 경고 단계가 아님
        t.update(r(16.0), 0); t.update(r(16.0), 500)
        assertEquals(0.0, t.midWashAlpha(r(15.0)), 1e-12)
        assertEquals(0.25, t.midWashAlpha(r(17.5)), 1e-9)           // 15~20° 가운데 → 최대(0.5)의 절반
        assertEquals(0.5, t.midWashAlpha(r(20.0)), 1e-9)
        t.update(r(25.0), 600); t.update(r(25.0), 1100)
        assertEquals(0.0, t.midWashAlpha(r(25.0)), 1e-12)          // 흑백 단계에서는 막 없음
    }

    @Test(expected = IllegalArgumentException::class)
    fun invalidConfigRejected() {
        AlertConfig(warningRatio = 1.5, grayscaleRatio = 1.2)
    }
}
