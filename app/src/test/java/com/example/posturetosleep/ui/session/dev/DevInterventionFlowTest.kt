package com.example.posturetosleep.ui.session.dev

import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.session.InterventionView
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.LocalTime
import java.time.ZonedDateTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 개발자 "개입 흐름 시험"을 화면 없이 그대로 돌린다(가짜 A + 실제 driver). */
class DevInterventionFlowTest {
    private val settings = BedtimeSettings(LocalTime.of(23, 0), LocalTime.of(7, 0))
    private val now = ZonedDateTime.of(2026, 11, 30, 14, 20, 0, 0, SleepWindows.ZONE)

    private fun DevInterventionState.tickFor(ms: Long, deviation: Double? = 50.0) {
        var t = 0L
        while (t < ms) {
            clock.advance(200)
            core.evaluate(settings, deviation)
            driver.step(clock.mono(), clock.wall(), clock.mono(), settings, deviation)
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
        val guiding = state.driver.view as InterventionView.Running
        assertEquals(InterventionStage.GUIDING, guiding.stage)
        assertTrue(guiding.showGuide)

        // 30초 유지 → 2단계(가림). 2단계에서도 자세 안내를 보여 준다.
        state.core.completeHoldNow()
        state.tickFor(1_000)
        val obscuring = state.driver.view as InterventionView.Running
        assertEquals(InterventionStage.OBSCURING, obscuring.stage)
        assertTrue(obscuring.showGuide)
    }
}
