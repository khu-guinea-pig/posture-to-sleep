package com.example.posturetosleep.ui.session.dev

import com.example.posturetosleep.ui.intervention.PostureZone
import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.session.InterventionView
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 개발자 "개입 흐름 시험"을 화면 없이 그대로 돌린다(가짜 A + 실제 driver). */
class DevInterventionFlowTest {
    private val settings = BedtimeSettings(LocalTime.of(23, 0), LocalTime.of(7, 0))
    private val now = ZonedDateTime.of(2026, 11, 30, 14, 20, 0, 0, SleepWindows.ZONE)

    private fun DevInterventionState.tickFor(ms: Long, angle: Double? = 50.0) {
        var t = 0L
        while (t < ms) {
            clock.advance(200)
            core.evaluate(settings)
            driver.step(clock.mono(), clock.wall(), clock.mono(), settings, angle)
            t += 200
        }
    }

    @Test
    fun confirmationAppearsWhenFakeClockEntersWindowThenAcceptStartsIntervention() {
        val state = DevInterventionState(DevInterventionState.startTime(settings, now))
        assertEquals(22, state.clock.wall().hour) // 22:25에서 시작
        assertEquals(25, state.clock.wall().minute)

        state.tickFor(60_000)
        assertEquals(SessionState.IDLE, state.core.session) // 아직 판단 구간 밖

        state.tickFor(5 * 60_000)
        assertEquals(SessionState.CONFIRMATION, state.core.session)
        assertTrue(state.driver.view is InterventionView.Confirm)

        state.driver.accept()
        state.tickFor(1_000)
        assertEquals(SessionState.ACTIVE, state.core.session)
        val warming = state.driver.view as InterventionView.Running
        assertEquals(null, warming.zone) // 처음 윈도우: 판단 전(효과 없음)
        assertFalse(warming.showGuide)   // 12-01: 3D 안내는 목표 밖이라고 판단했을 때만

        state.tickFor(10_000)
        val outside = state.driver.view as InterventionView.Running
        assertEquals(PostureZone.OUTSIDE, outside.zone) // 50°: 흑백 + 3D 안내
        assertTrue(outside.showGuide)
        assertEquals(0, outside.saturationPercent)

        // 목표 안(5°): 이동평균이 10° 이하가 되면 컬러 + 모서리 가림, 3D 안내는 내린다.
        state.tickFor(10_000, angle = 5.0)
        val within = state.driver.view as InterventionView.Running
        assertEquals(PostureZone.WITHIN, within.zone)
        assertFalse(within.showGuide)
        assertEquals(100, within.saturationPercent)
        assertTrue(state.driver.lastFrame!!.effect.cornerMask)

        // 다시 벗어나면 흑백으로 돌아간다(반복 전환).
        state.tickFor(10_000, angle = 40.0)
        assertEquals(PostureZone.OUTSIDE, (state.driver.view as InterventionView.Running).zone)
        // 영역 전환은 단계 변경으로 보내고, 30초 유지 명령은 보류(11-30)라 보내지 않는다.
        assertTrue(state.logLines.any { it.contains("StageChanged") })
        assertFalse(state.logLines.any { it.contains("TargetPostureHeld") })
    }

    @Test
    fun fakeAHandlesStageChangedLikeRealSessionMachine() {
        val lines = mutableListOf<String>()
        val core = DevInterventionCore(DevClock(now)) { lines += it }
        core.dispatch(AppCommand.StageChanged(InterventionStage.GUIDING, InterventionStage.OBSCURING))
        assertTrue(lines.none { it.startsWith("A(시험): INTERVENTION_STAGE_CHANGED") }) // ACTIVE가 아니면 무시
        core.evaluate(settings) // 14:20 → 판단 구간 밖이라 IDLE 유지
        assertEquals(SessionState.IDLE, core.session)
    }

    @Test
    fun fakeAIgnoresSameStageAndRecordsOwnFrom() {
        val state = DevInterventionState(DevInterventionState.startTime(settings, now))
        state.tickFor(6 * 60_000)
        assertEquals(SessionState.CONFIRMATION, state.core.session)
        state.driver.accept()
        state.tickFor(1_000)
        val core = state.core
        core.dispatch(AppCommand.StageChanged(InterventionStage.OBSCURING, InterventionStage.GUIDING)) // 이미 GUIDING
        assertTrue(state.logLines.none { it.contains("INTERVENTION_STAGE_CHANGED") })
        core.dispatch(AppCommand.StageChanged(InterventionStage.OBSCURING, InterventionStage.OBSCURING)) // from이 틀려도
        assertTrue(state.logLines.first().contains("INTERVENTION_STAGE_CHANGED(GUIDING → OBSCURING)"))
        assertEquals(InterventionStage.OBSCURING, core.stage)
    }
}
