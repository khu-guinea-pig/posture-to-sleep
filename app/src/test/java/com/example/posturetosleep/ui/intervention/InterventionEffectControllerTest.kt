package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.InterventionStage.GUIDING
import com.example.posturetosleep.core.InterventionStage.OBSCURING
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.PostureCandidate
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

class InterventionEffectControllerTest {
    private val eps = 1e-6
    private val duration = 60_000L
    private val goal = GravityVector(0.0, 0.0, 9.81)

    private fun tilted(deg: Double): GravityVector {
        val r = Math.toRadians(deg)
        return GravityVector(0.0, 9.81 * sin(r), 9.81 * cos(r))
    }

    private fun activeController() = InterventionEffectController(obscureFullDurationMs = duration).apply {
        assertTrue(setTarget(goal))
        onSessionChanged(SessionState.CONFIRMATION)
        onSessionChanged(SessionState.ACTIVE)
    }

    @Test fun noEffectsBeforeActive() {
        val c = InterventionEffectController()
        c.setTarget(goal)
        c.onGravity(tilted(45.0))
        val s = c.stateAt(0)
        assertFalse(s.effectsOn)
        assertEquals(1.0, s.saturation, eps)
        assertFalse(c.onHoldCompleted(0))
    }

    @Test fun noEffectsWithoutTarget() {
        val c = InterventionEffectController()
        c.onSessionChanged(SessionState.ACTIVE)
        c.onGravity(tilted(45.0))
        assertFalse(c.stateAt(0).effectsOn)
        assertFalse(c.onHoldCompleted(0))
    }

    @Test fun keepsFullColorUntilFirstValidSample() {
        val c = activeController()
        c.onGravity(null)
        c.onGravity(GravityVector(0.0, 0.0, 0.0))
        val s = c.stateAt(0)
        assertTrue(s.effectsOn)
        assertNull(s.angleDegrees)
        assertEquals(1.0, s.saturation, eps)
    }

    @Test fun nullKeepsLastSaturation() {
        val c = activeController()
        c.onGravity(tilted(30.0))
        val before = c.stateAt(0).saturation
        c.onGravity(null)
        assertEquals(before, c.stateAt(0).saturation, eps)
        assertEquals(30.0, c.stateAt(0).angleDegrees!!, eps)
    }

    @Test fun saturationTracksAngle() {
        val c = activeController()
        c.onGravity(tilted(5.0)); assertEquals(1.0, c.stateAt(0).saturation, eps)
        c.onGravity(tilted(45.0)); assertEquals(0.0, c.stateAt(0).saturation, eps)
        c.onGravity(tilted(15.0)); assertEquals(SaturationCurve.saturationFor(15.0), c.stateAt(0).saturation, eps)
    }

    @Test fun holdSignalStartsObscuringAndProgressGrows() {
        val c = activeController()
        assertEquals(GUIDING, c.stateAt(1_000).stage)
        assertEquals(0.0, c.stateAt(1_000).obscureProgress, eps)

        assertTrue(c.onHoldCompleted(1_000))
        assertEquals(OBSCURING, c.stateAt(1_000).stage)
        assertEquals(0.0, c.stateAt(1_000).obscureProgress, eps)
        assertEquals(0.5, c.stateAt(1_000 + duration / 2).obscureProgress, eps)
        assertEquals(1.0, c.stateAt(1_000 + duration * 3).obscureProgress, eps)
    }

    @Test fun duplicateHoldSignalIsIgnored() {
        val c = activeController()
        assertTrue(c.onHoldCompleted(0))
        assertFalse(c.onHoldCompleted(30_000))
        // 두 번째 신호가 시작 시각을 바꾸지 않는다.
        assertEquals(0.5, c.stateAt(duration / 2).obscureProgress, eps)
    }

    @Test fun leavingPostureDuringObscuringChangesOnlySaturation() {
        val c = activeController()
        c.onGravity(tilted(3.0))
        c.onHoldCompleted(0)

        c.onGravity(tilted(40.0)) // 이탈
        val away = c.stateAt(duration / 4)
        assertEquals(OBSCURING, away.stage)
        assertEquals(0.25, away.obscureProgress, eps)
        assertEquals(SaturationCurve.saturationFor(40.0), away.saturation, eps)

        c.onGravity(tilted(2.0)) // 복귀
        val back = c.stateAt(duration / 2)
        assertEquals(OBSCURING, back.stage)
        assertEquals(0.5, back.obscureProgress, eps)
        assertEquals(1.0, back.saturation, eps)
    }

    @Test fun pauseReleasesEffectsAndResumeStartsOver() {
        val c = activeController()
        c.onGravity(tilted(40.0))
        c.onHoldCompleted(0)

        c.onSessionChanged(SessionState.PAUSED)
        val paused = c.stateAt(duration / 2)
        assertFalse(paused.effectsOn)
        assertEquals(1.0, paused.saturation, eps)
        assertEquals(0.0, paused.obscureProgress, eps)
        c.onGravity(tilted(40.0)) // 일시정지 중 입력은 무시
        assertFalse(c.onHoldCompleted(duration / 2))

        c.onSessionChanged(SessionState.ACTIVE)
        val resumed = c.stateAt(duration)
        assertTrue(resumed.effectsOn)
        assertEquals(OBSCURING, resumed.stage) // [main 기준] 재개해도 단계는 유지
        assertEquals(0.0, resumed.obscureProgress, eps) // 가림은 0부터(다시 시작 전)
        assertEquals(1.0, resumed.saturation, eps) // 새 자세 판정 전까지 원래 채도
        assertNull(resumed.angleDegrees)
        assertFalse(c.onHoldCompleted(duration)) // 이미 2단계: 유지 완료로 다시 시작하지 않는다
        assertTrue(c.restartObscuring(duration, duration))
        assertEquals(0.5, c.stateAt(duration + duration / 2).obscureProgress, eps)
        assertFalse(c.restartObscuring(duration, duration)) // 한 번만
    }

    @Test fun pauseInStageOneResumesInStageOne() {
        val c = activeController()
        c.onSessionChanged(SessionState.PAUSED)
        c.onSessionChanged(SessionState.ACTIVE)
        assertEquals(GUIDING, c.stateAt(0).stage)
        assertFalse(c.restartObscuring(0, duration))
    }

    @Test fun newSessionAfterEndStartsInStageOne() {
        val c = activeController()
        c.onHoldCompleted(0)
        c.onSessionChanged(SessionState.CLOSED)
        c.onSessionChanged(SessionState.IDLE)
        c.onSessionChanged(SessionState.CONFIRMATION)
        c.onSessionChanged(SessionState.ACTIVE)
        assertEquals(GUIDING, c.stateAt(0).stage)
    }

    @Test fun cancelAndCloseReleaseEffects() {
        for (end in listOf(SessionState.CANCELLED_TODAY, SessionState.CLOSED)) {
            val c = activeController()
            c.onGravity(tilted(40.0))
            c.onHoldCompleted(0)
            c.onSessionChanged(end)
            val s = c.stateAt(duration / 2)
            assertFalse(s.effectsOn)
            assertEquals(1.0, s.saturation, eps)
            assertEquals(0.0, s.obscureProgress, eps)
        }
    }

    @Test fun targetLockedDuringIntervention() {
        val c = InterventionEffectController()
        assertTrue(c.setTarget(goal))
        for (locked in listOf(SessionState.CONFIRMATION, SessionState.ACTIVE, SessionState.PAUSED)) {
            c.onSessionChanged(locked)
            assertFalse("should be locked in $locked", c.setTarget(tilted(30.0)))
            assertEquals(goal, c.target)
        }
        for (open in listOf(SessionState.IDLE, SessionState.CANCELLED_TODAY, SessionState.CLOSED)) {
            c.onSessionChanged(open)
            assertTrue("should be open in $open", c.setTarget(tilted(30.0)))
        }
    }

    @Test fun defaultCandidateOrderFollowsUs08() {
        fun cand(id: String, freq: Int, day: String) =
            PostureCandidate(id, "p", goal, freq, day, "v")
        val list = listOf(
            cand("c", 10, "2026-11-20"),
            cand("b", 50, "2026-11-21"),
            cand("a", 50, "2026-11-21"),
            cand("d", 50, "2026-11-22")
        )
        assertEquals(listOf("d", "a", "b", "c"), DefaultCandidateOrder.sorted(list).map { it.candidateId })
        assertEquals("d", DefaultCandidateOrder.defaultCandidate(list)!!.candidateId)
        assertNull(DefaultCandidateOrder.defaultCandidate(emptyList()))
    }

    @Test fun fakeCandidatesFlowIntoAngleAndSaturation() = runBlocking {
        val candidates = FakeCandidateSource().candidates()
        val chosen = DefaultCandidateOrder.defaultCandidate(candidates)!!
        val c = InterventionEffectController()
        assertTrue(c.setTarget(chosen.representativeGravity))
        c.onSessionChanged(SessionState.ACTIVE)
        c.onGravity(GravityVector(0.0, 0.0, 9.81))
        val s = c.stateAt(0)
        assertEquals(45.0, s.angleDegrees!!, 0.01) // 기본 후보 (0, 6.94, 6.94)
        assertEquals(0.0, s.saturation, 1e-3)
    }
}
