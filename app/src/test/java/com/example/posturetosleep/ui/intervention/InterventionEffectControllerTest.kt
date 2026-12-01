package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.SessionState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 11-30 개입 방식: 목표 밖 = 흑백(+3D 안내), 목표 안 = 컬러 + 모서리 가림, 처음 10초는 판단 전(효과 없음). */
class InterventionEffectControllerTest {
    private val goal = GravityVector(0.0, 0.0, -9.81)

    private fun active(): InterventionEffectController = InterventionEffectController().apply {
        setTarget(goal)
        onSessionChanged(SessionState.ACTIVE)
    }

    /** 1초마다 새 샘플, 200ms마다 틱. 끝 시각을 돌려준다. */
    private fun InterventionEffectController.feed(g: GravityVector, from: Long, durationMs: Long): Long {
        var t = from
        while (t < from + durationMs) {
            onGravity(if ((t - from) % 1_000 == 0L) g else null, t)
            t += 200
        }
        return t
    }

    @Test fun offUnlessActiveWithTarget() {
        val c = InterventionEffectController()
        c.onSessionChanged(SessionState.ACTIVE)
        c.onGravity(goal, 0)
        assertFalse(c.state().effectsOn)
        val d = InterventionEffectController().apply { setTarget(goal) }
        d.onGravity(goal, 0)
        assertFalse(d.state().effectsOn)
        assertFalse(d.state().grayscale)
        assertFalse(d.state().cornerMask)
    }

    @Test fun noEffectDuringFirstWindowDefaultThreeSeconds() {
        assertEquals(3_000L, ZoneConfig().windowMs)
        assertEquals(2, ZoneConfig().minSamples)
        val c = active()
        c.feed(goal, 0, 2_800)
        assertNull(c.state().zone)
        assertFalse(c.state().grayscale)
        assertFalse(c.state().cornerMask)
        c.onGravity(goal, 3_000)
        assertTrue(c.state().cornerMask)
    }

    @Test fun devWindowSettingChangesWindow() {
        try {
            ZoneWindowSetting.overrideMs = 6_000L
            val c = active()
            c.feed(goal, 0, 5_800)
            assertNull(c.state().zone) // 6초 윈도우: 6초 전에는 판단 전
            c.onGravity(goal, 6_000)
            assertTrue(c.state().cornerMask)
        } finally {
            ZoneWindowSetting.overrideMs = null
        }
    }

    @Test fun outsideAfterWarmupIsGrayscale() {
        val c = active()
        c.feed(EffectTiltFixture.tilt(goal, 40.0), 0, 10_200)
        assertTrue(c.state().grayscale)
        assertEquals(40.0, c.state().angleDegrees!!, 1e-6)
    }

    @Test fun angleUsesRawGravityIndependentOfMagnitude() {
        val c = active()
        c.feed(GravityVector(0.0, 0.0, -1.0), 0, 10_200)
        assertEquals(0.0, c.state().angleDegrees!!, 1e-9)
    }

    @Test fun sliderAngleGoesThroughSameMovingAverage() {
        val c = active()
        var t = 0L
        while (t <= 10_000) { c.onAngle(30.0, t); t += 200 }
        assertEquals(PostureZone.OUTSIDE, c.state().zone)
        assertEquals(30.0, c.state().angleDegrees!!, 1e-6)
        while (t <= 11_000) { c.onAngle(0.0, t); t += 200 }
        assertEquals(PostureZone.OUTSIDE, c.state().zone) // 2초 이동평균이 아직 10° 위
        while (t <= 15_000) { c.onAngle(0.0, t); t += 200 }
        assertEquals(PostureZone.WITHIN, c.state().zone)
    }

    @Test fun tiltedHelperHasRequestedAngle() {
        for (deg in listOf(0.0, 10.0, 15.0, 45.0)) {
            val g = InterventionEffectController.tilted(GravityVector(0.3, -0.2, 9.7), deg)
            assertEquals(deg, PostureAngle.degreesBetween(g, GravityVector(0.3, -0.2, 9.7))!!, 1e-6)
        }
    }

    @Test fun sessionChangeResetsToJudgingAgain() {
        val c = active()
        c.feed(goal, 0, 10_200)
        c.onSessionChanged(SessionState.PAUSED)
        assertFalse(c.state().effectsOn)
        c.onSessionChanged(SessionState.ACTIVE)
        assertNull(c.state().zone) // 재개: 다시 10초 수집 후 판단
        assertEquals(0, c.state().samples)
    }

    @Test fun screenOffKeepsZoneAndRecollects() {
        val c = active()
        c.feed(goal, 0, 10_200)
        c.onScreenOff()
        c.onScreenOn()
        assertEquals(PostureZone.WITHIN, c.state().zone)
        assertEquals(ZoneStatus.WARMING_UP, c.state().status)
    }

    @Test fun targetLockedDuringSession() {
        val c = active()
        assertFalse(c.setTarget(GravityVector(1.0, 0.0, 0.0)))
        assertEquals(goal, c.target)
        assertTrue(InterventionEffectController.isTargetLocked(SessionState.CONFIRMATION))
        assertFalse(InterventionEffectController.isTargetLocked(SessionState.IDLE))
        val idle = InterventionEffectController()
        assertTrue(idle.setTarget(goal))
        assertNotNull(idle.target)
    }
}

object EffectTiltFixture {
    fun tilt(goal: GravityVector, deg: Double): GravityVector = InterventionEffectController.tilted(goal, deg)
}
