package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.SleepWindows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalTime
import java.time.ZonedDateTime

class InterventionFlowTest {
    private fun kst(month: Int, day: Int, h: Int, m: Int, s: Int = 0) =
        ZonedDateTime.of(2026, month, day, h, m, s, 0, SleepWindows.ZONE)
    private val min = 60_000L
    private val settings = BedtimeSettings(LocalTime.of(0, 10), LocalTime.of(7, 0))

    // ---- 시작 확인 ----

    @Test fun confirmationCopyAndCommands() {
        val w = SleepWindows.current(settings, kst(11, 30, 23, 40))!!
        val c = ConfirmationContent.build(w, kst(11, 30, 23, 40))
        assertEquals("자세 가이드를 시작할까요?", c.question)
        assertEquals("네, 시작할게요", c.acceptLabel)
        assertEquals("아직 준비 중이에요", c.declineLabel)
        assertEquals("목표 취침 시각 30분 전이에요.", c.notice) // 30분 전에 조건까지 충족
        assertEquals(AppCommand.AcceptIntervention, c.commandFor(true))
        assertEquals(AppCommand.DeclineIntervention, c.commandFor(false))
    }

    @Test fun lateConfirmationHasNoThirtyMinuteNotice() {
        val w = SleepWindows.current(settings, kst(11, 30, 23, 55))!!
        assertNull(ConfirmationContent.build(w, kst(11, 30, 23, 55)).notice) // 소급 표시 안 함
        assertNull(ConfirmationContent.build(w, kst(12, 1, 0, 20)).notice)
    }

    @Test fun declineSendsOneCommandAndNoRetryTimerInB() {
        val sent = mutableListOf<AppCommand>()
        val p = InterventionPresenter(dispatch = { sent += it })
        val content = ConfirmationContent.build(null, kst(11, 30, 23, 50))
        p.respond(content, accepted = false)
        assertEquals(listOf<AppCommand>(AppCommand.DeclineIntervention), sent)
        // 10분 뒤 재평가는 A 담당: B는 이후 아무 명령도 스스로 보내지 않는다.
        p.frame(10 * min); p.frame(20 * min)
        assertEquals(1, sent.size)
    }

    // ---- 1단계 → 2단계 ----

    @Test fun holdSignalStartsObscuringAndSendsCommandsOnce() {
        val sent = mutableListOf<AppCommand>()
        val p = activePresenter(sent, nowWall = kst(11, 30, 23, 45))
        p.onDeviation(30.0, 0L)
        assertEquals(1 - Math.sqrt(0.5), p.frame(0).effect.saturation, 1e-9) // SaturationCurve 재사용
        assertTrue(p.onHoldCompleted(1_000, kst(11, 30, 23, 50)))
        assertFalse(p.onHoldCompleted(2_000, kst(11, 30, 23, 50))) // 두 번째 신호는 무시
        assertEquals(listOf(AppCommand.TargetPostureHeld,
            AppCommand.StageChanged(InterventionStage.GUIDING, InterventionStage.OBSCURING)), sent)
        assertEquals(0.5, p.frame(1_000 + 10 * min).effect.obscureProgress, 1e-9) // 00:00 무렵 50%
        assertEquals(1.0, p.frame(1_000 + 20 * min).effect.obscureProgress, 1e-9) // 00:10 100%
    }

    @Test fun holdAfterTargetIsFullImmediately() {
        val p = activePresenter(mutableListOf(), nowWall = kst(12, 1, 0, 30))
        assertTrue(p.onHoldCompleted(0, kst(12, 1, 0, 31)))
        assertEquals(1.0, p.frame(0).effect.obscureProgress, 0.0)
    }

    // ---- 목표 시각 안내 ----

    @Test fun guidanceAtTargetAndEveryTenMinutesOnce() {
        val g = TargetTimeGuidance()
        g.startSession("s1", targetAtMs = 10 * min)
        assertNull(g.update(9 * min, true))
        assertEquals("목표 시간에 도달하였습니다", g.update(10 * min, true))
        assertNull(g.update(10 * min + 500, true))                       // 중복 없음
        assertNull(g.update(19 * min, true))
        assertEquals("목표 시간이 10분 지났습니다", g.update(20 * min, true))
        assertNull(g.update(21 * min, true))
        assertEquals("목표 시간이 20분 지났습니다", g.update(30 * min, true))
        assertEquals("목표 시간이 30분 지났습니다", g.update(40 * min, true))
    }

    @Test fun missedGuidanceWhileScreenOffIsNotBatched() {
        val g = TargetTimeGuidance()
        g.startSession("s1", targetAtMs = 0)
        assertEquals("목표 시간에 도달하였습니다", g.update(0, true))
        g.update(5 * min, false)                       // 화면 꺼짐
        g.update(45 * min, false)                      // +10~+40 놓침
        assertNull(g.update(46 * min, true))           // 켜져도 놓친 안내를 띄우지 않음
        assertEquals("목표 시간이 50분 지났습니다", g.update(50 * min, true))
    }

    @Test fun guidanceNotShownForMilestonesBeforeSessionOrWhilePaused() {
        val g = TargetTimeGuidance()
        g.startSession("s1", targetAtMs = 0)
        assertNull(g.update(25 * min, true))           // 세션이 +25분에 시작: 목표·+10·+20 소급 안 함
        g.update(30 * min, false)                       // 수동 일시정지(보이지 않음)
        g.update(41 * min, false)
        assertNull(g.update(42 * min, true))           // 재개: +30·+40 놓친 것은 띄우지 않음
        g.startSession("s1", targetAtMs = 0)            // 같은 세션 재호출은 기록 유지
        assertNull(g.update(43 * min, true))
        assertEquals("목표 시간이 50분 지났습니다", g.update(50 * min, true))
    }

    @Test fun newSessionResetsGuidance() {
        val g = TargetTimeGuidance()
        g.startSession("s1", 0); assertEquals("목표 시간에 도달하였습니다", g.update(0, true))
        g.clear()
        g.startSession("s2", 100 * min)
        assertEquals("목표 시간에 도달하였습니다", g.update(100 * min, true))
    }

    // ---- 화면 끄기·종료·수동 일시정지 ----

    @Test fun screenOffTenMinutesRestoresFirstFrameThenContinues() {
        val p = activePresenter(mutableListOf(), nowWall = kst(11, 30, 23, 45))
        p.onDeviation(30.0, 0L)
        p.onHoldCompleted(0, kst(11, 30, 23, 50))                      // 20분 가림
        val before = p.frame(5 * min).effect                            // 25%
        p.onScreen(false, 5 * min)
        p.onScreen(true, 15 * min)                                       // 10분 뒤 켬
        val first = p.frame(15 * min)
        assertTrue(first.restoredAfterScreenOn)
        assertEquals(before.obscureProgress, first.effect.obscureProgress, 1e-9)
        assertEquals(before.stage, first.effect.stage)
        assertEquals(before.saturation, first.effect.saturation, 1e-9)
        val next = p.frame(15 * min)
        assertFalse(next.restoredAfterScreenOn)
        assertEquals(0.75, next.effect.obscureProgress, 1e-9)            // 기존 목표 기준으로 다시 반영
    }

    @Test fun screenOnAfterTargetGoesFullAfterRestoredFrame() {
        val p = activePresenter(mutableListOf(), nowWall = kst(11, 30, 23, 45))
        p.onHoldCompleted(0, kst(11, 30, 23, 50))
        p.onScreen(false, 2 * min)
        p.onScreen(true, 25 * min)                                       // 목표(00:10) 지난 뒤 켬
        assertEquals(0.1, p.frame(25 * min).effect.obscureProgress, 1e-9) // 첫 화면: 꺼지기 직전
        assertEquals(1.0, p.frame(25 * min).effect.obscureProgress, 0.0) // 이후 최대 가림
    }

    @Test fun closedAfterThirtyMinutesClearsEffectsAndGuidance() {
        val p = activePresenter(mutableListOf(), nowWall = kst(12, 1, 0, 5))
        p.onHoldCompleted(0, kst(12, 1, 0, 5))
        p.onScreen(false, 1 * min)
        p.onSession(SessionState.CLOSED, null, null, 31 * min, kst(12, 1, 0, 36))
        p.onScreen(true, 32 * min)
        val f = p.frame(32 * min)
        assertFalse(f.effect.effectsOn)
        assertEquals(0.0, f.effect.obscureProgress, 0.0)
        assertNull(f.guidance)
        assertNull(p.sessionTarget)
    }

    @Test fun manualPauseResumeResetsProgressInSameSession() {
        val sent = mutableListOf<AppCommand>()
        val p = activePresenter(sent, nowWall = kst(11, 30, 23, 45))
        p.onHoldCompleted(0, kst(11, 30, 23, 50))
        p.pause()
        p.onSession(SessionState.PAUSED, "s1", kst(12, 1, 0, 10), 5 * min, kst(11, 30, 23, 55))
        assertFalse(p.frame(5 * min).effect.effectsOn)                   // 일시정지: 효과 중단
        p.resume()
        p.onSession(SessionState.ACTIVE, "s1", kst(12, 1, 0, 10), 8 * min, kst(11, 30, 23, 58))
        val f = p.frame(8 * min).effect
        assertEquals(InterventionStage.OBSCURING, f.stage)              // [main 기준] 재개해도 2단계 유지
        assertEquals(0.0, f.obscureProgress, 0.0)                       // 가림 0부터
        // 재개 23:58 → 목표 00:10: 12분 동안 다시 진행 → 6분 뒤 절반
        assertEquals(0.5, p.frame(14 * min).effect.obscureProgress, 1e-9)
        assertEquals(kst(12, 1, 0, 10), p.sessionTarget)
        assertEquals(listOf(AppCommand.TargetPostureHeld,
            AppCommand.StageChanged(InterventionStage.GUIDING, InterventionStage.OBSCURING),
            AppCommand.Pause, AppCommand.Resume), sent)
    }

    @Test fun screenOffDoesNotSendPause() {
        val sent = mutableListOf<AppCommand>()
        val p = activePresenter(sent, nowWall = kst(11, 30, 23, 45))
        p.onScreen(false, 0); p.onScreen(true, 10 * min)
        assertTrue(sent.isEmpty())
    }

    private fun activePresenter(sent: MutableList<AppCommand>, nowWall: ZonedDateTime): InterventionPresenter {
        val p = InterventionPresenter(dispatch = { sent += it })
        p.controller.setTarget(GravityVector(0.0, 0.0, 9.81))
        val target = SleepWindows.current(settings, nowWall)!!.target
        p.onSession(SessionState.ACTIVE, "s1", target, 0, nowWall)
        return p
    }
}
