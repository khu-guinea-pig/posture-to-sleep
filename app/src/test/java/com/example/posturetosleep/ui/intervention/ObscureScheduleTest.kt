package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.ZonedDateTime
import kotlin.math.abs

class ObscureScheduleTest {
    /** 2026-11-30(월) ~ 12-01(화), KST */
    private fun kst(day: Int, h: Int, m: Int, s: Int = 0): ZonedDateTime =
        if (day == 30) ZonedDateTime.of(2026, 11, 30, h, m, s, 0, ObscureSchedule.ZONE)
        else ZonedDateTime.of(2026, 12, day, h, m, s, 0, ObscureSchedule.ZONE)
    private fun min(n: Long) = Duration.ofMinutes(n).toMillis()

    @Test fun holdAt2350TargetTuesday0010() {
        // 요청 예: 목표 00:10, 23:50에 유지 완료 → 20분, 00:00 무렵 50%, 00:10에 100%
        val d = ObscureSchedule.durationMs(kst(30, 23, 50), kst(1, 0, 10))
        assertEquals(min(20), d)
        val c = active()
        assertTrue(c.onHoldCompleted(0, d))
        assertEquals(0.5, c.stateAt(min(10)).obscureProgress, 1e-9)
        assertEquals(1.0, c.stateAt(min(20)).obscureProgress, 1e-9)
        assertEquals(1.0, c.stateAt(min(90)).obscureProgress, 1e-9) // 이후 최대 유지
    }

    @Test fun lessThanFiveMinutesUsesRealRemaining() {
        assertEquals(min(2), ObscureSchedule.durationMs(kst(30, 23, 28), kst(30, 23, 30)))
        assertEquals(1_000L, ObscureSchedule.durationMs(kst(30, 23, 29, 59), kst(30, 23, 30)))
    }

    @Test fun afterTargetIsImmediatelyFull() {
        assertEquals(0L, ObscureSchedule.durationMs(kst(1, 0, 40), kst(1, 0, 10)))
        assertEquals(0L, ObscureSchedule.durationMs(kst(1, 0, 10), kst(1, 0, 10)))
        val c = active()
        assertTrue(c.onHoldCompleted(5_000, 0))
        assertEquals(InterventionStage.OBSCURING, c.stateAt(5_000).stage)
        assertEquals(1.0, c.stateAt(5_000).obscureProgress, 0.0)
    }

    @Test fun otherZoneInputIsSameInstant() {
        val utc = kst(30, 23, 50).withZoneSameInstant(java.time.ZoneOffset.UTC)
        assertEquals(min(20), ObscureSchedule.durationMs(utc, kst(1, 0, 10)))
    }

    @Test fun resumeRestartsProgressWithNewDuration() {
        val c = active()
        assertTrue(c.onHoldCompleted(1_000, min(20)))
        assertEquals(0.25, c.stateAt(1_000 + min(5)).obscureProgress, 1e-9)
        c.onSessionChanged(SessionState.PAUSED); c.onSessionChanged(SessionState.ACTIVE)
        assertEquals(0.0, c.stateAt(2_000_000).obscureProgress, 0.0)        // 재개: 진행률 0
        assertEquals(InterventionStage.OBSCURING, c.stateAt(2_000_000).stage) // [main 기준] 단계 유지
        assertTrue(c.restartObscuring(2_000_000, 10_000))                   // 재개 시각부터 새 기간으로
        assertEquals(0.5, c.stateAt(2_005_000).obscureProgress, 1e-9)
    }

    @Test fun coverageTableMakesAreaLinearInProgress() {
        val w = 1080; val h = 2340
        val table = CornerMaskGeometry.CoverageTable(w, h)
        assertEquals(0f, table.shapeFor(0f), 0f)
        assertEquals(1f, table.shapeFor(1f), 0f)
        var worst = 0f
        for (i in 1..19) {
            val target = i / 20f
            val actual = CornerMaskGeometry.coverageAt(table.shapeFor(target), w, h, stepPx = 6)
            worst = maxOf(worst, abs(actual - target))
        }
        assertTrue("worst area error $worst", worst < 0.01f)
        assertEquals(1f, CornerMaskGeometry.maskAlpha(w / 2f, h / 2f, table.shapeFor(1f), w, h), 0f)
    }

    private fun active() = InterventionEffectController().apply {
        setTarget(GravityVector(0.0, 0.0, 9.81))
        onSessionChanged(SessionState.ACTIVE)
    }
}
