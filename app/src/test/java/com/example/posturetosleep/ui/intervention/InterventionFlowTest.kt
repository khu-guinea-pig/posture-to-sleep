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

    // ---- 목표 안/밖 전환(11-30) ----

    private fun tilt(deg: Double): GravityVector {
        val r = Math.toRadians(deg)
        return GravityVector(9.81 * Math.sin(r), 0.0, 9.81 * Math.cos(r))
    }

    /** 1초마다 새 센서값(새 객체), 200ms마다 틱으로 [seconds]초 동안 넣는다. 다음 시각을 돌려준다. */
    private fun InterventionPresenter.feed(g: GravityVector, from: Long, seconds: Int, rotation: Int = 0): Long {
        var t = from
        var input = PostureInput(g.copy(), null, rotation)
        while (t < from + seconds * 1_000L) {
            if ((t - from) % 1_000 == 0L) input = PostureInput(g.copy(), null, rotation) // A가 1초마다 바꾸는 값
            onPosture(input, t)
            t += 200
        }
        return t
    }

    @Test fun zoneSwitchesBackAndForthAndSendsStageChanges() {
        val sent = mutableListOf<AppCommand>()
        val p = activePresenter(sent, nowWall = kst(11, 30, 23, 45))
        assertNull(p.frame(0).effect.zone) // 처음 10초는 판단 전(효과 없음)
        var t = p.feed(tilt(5.0), 0, 11)
        assertTrue(p.frame(t).effect.cornerMask)
        t = p.feed(tilt(40.0), t, 12)
        assertTrue(p.frame(t).effect.grayscale)
        t = p.feed(tilt(0.0), t, 12)
        assertTrue(p.frame(t).effect.cornerMask)
        // 처음 판단(→ WITHIN)부터 전환마다 to만 맞춰 보낸다. 30초 유지 명령은 [보류]라 없다.
        assertEquals(listOf(InterventionStage.OBSCURING, InterventionStage.GUIDING, InterventionStage.OBSCURING),
            sent.map { (it as AppCommand.StageChanged).to })
    }

    @Test fun displayRotationDoesNotChangeZoneAngle() {
        val p = activePresenter(mutableListOf(), nowWall = kst(11, 30, 23, 45))
        val t = p.feed(tilt(5.0), 0, 11, rotation = 1) // z축 기준 회전이라 화면 축으로 돌려도 바로 누운 목표와의 각도는 같다
        assertEquals(5.0, p.frame(t).effect.angleDegrees!!, 1e-6)
    }

    @Test fun sameBodyPostureHeldSidewaysMatchesUprightTarget() {
        // 옆으로 누워 폰을 세로로 세운 목표(화면 내용 축: 중력이 내용 위쪽 +y). 같은 몸 자세에서 가로로 들면 기기 축 중력은 +x지만
        // 화면이 90° 돌아가 있으므로(ROTATION_90) 화면 내용 축으로는 목표와 같다.
        val sideways = GravityVector(9.81, 0.0, 0.0)
        fun angleWith(rotation: Int): Double {
            val p = InterventionPresenter(dispatch = {})
            p.controller.setTarget(GravityVector(0.0, 9.81, 0.0))
            p.onSession(SessionState.ACTIVE, "s1", null, 0, kst(11, 30, 23, 45))
            val t = p.feed(sideways, 0, 11, rotation = rotation)
            return p.frame(t).effect.angleDegrees!!
        }
        assertEquals(0.0, angleWith(rotation = 1), 1e-6)  // 가로 화면: 목표 안
        assertEquals(90.0, angleWith(rotation = 0), 1e-6) // 화면이 돌지 않았으면(세로 고정) 다른 자세
    }

    @Test fun sameSensorObjectIsCountedOnce() {
        val p = activePresenter(mutableListOf(), nowWall = kst(11, 30, 23, 45))
        val input = PostureInput(tilt(5.0), null, 0)
        var t = 0L
        while (t < 15_000) { p.onPosture(input, t); t += 200 } // 값이 바뀌지 않으면 틱이 많아도 샘플은 1개
        val e = p.frame(t).effect
        assertEquals(0, e.samples) // 10초가 지나 버려짐
        assertNull(e.zone)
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

    @Test fun screenOffKeepsZoneAndRejudgesFromEmptyWindow() {
        val p = activePresenter(mutableListOf(), nowWall = kst(11, 30, 23, 45))
        val t = p.feed(tilt(0.0), 0, 11)
        p.onScreen(false, t)
        p.onScreen(true, t + 10 * min)
        val f = p.frame(t + 10 * min).effect
        assertTrue(f.cornerMask) // 다시 10초를 모으는 동안 마지막 영역 유지
        assertEquals(ZoneStatus.WARMING_UP, f.status)
    }

    @Test fun closedAfterThirtyMinutesClearsEffectsAndGuidance() {
        val p = activePresenter(mutableListOf(), nowWall = kst(12, 1, 0, 5))
        p.onScreen(false, 1 * min)
        p.onSession(SessionState.CLOSED, null, null, 31 * min, kst(12, 1, 0, 36))
        p.onScreen(true, 32 * min)
        val f = p.frame(32 * min)
        assertFalse(f.effect.effectsOn)
        assertFalse(f.effect.grayscale)
        assertFalse(f.effect.cornerMask)
        assertNull(f.guidance)
        assertNull(p.sessionTarget)
    }

    @Test fun manualPauseResumeRejudgesInSameSession() {
        val sent = mutableListOf<AppCommand>()
        val p = activePresenter(sent, nowWall = kst(11, 30, 23, 45))
        val t = p.feed(tilt(0.0), 0, 11)
        assertTrue(p.frame(t).effect.cornerMask)
        p.pause()
        p.onSession(SessionState.PAUSED, "s1", kst(12, 1, 0, 10), 5 * min, kst(11, 30, 23, 55))
        assertFalse(p.frame(5 * min).effect.effectsOn)                   // 일시정지: 효과 중단
        p.resume()
        p.onSession(SessionState.ACTIVE, "s1", kst(12, 1, 0, 10), 8 * min, kst(11, 30, 23, 58))
        val f = p.frame(8 * min).effect
        assertNull(f.zone)                                               // 재개: 다시 10초 수집 후 판단
        assertEquals(0, f.samples)
        assertEquals(kst(12, 1, 0, 10), p.sessionTarget)
        assertEquals(listOf(AppCommand.Pause, AppCommand.Resume), sent.filterNot { it is AppCommand.StageChanged })
        // 재개 뒤 다시 판단하면 그 영역의 단계를 또 보낸다(A가 이미 그 단계면 무시).
        val r = p.feed(tilt(0.0), 8 * min, 11)
        assertTrue(p.frame(r).effect.cornerMask)
        assertEquals(listOf(InterventionStage.OBSCURING, InterventionStage.OBSCURING),
            sent.filterIsInstance<AppCommand.StageChanged>().map { it.to })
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
