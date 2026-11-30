package com.example.posturetosleep.ui.session

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppCore
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.core.TargetPosture
import com.example.posturetosleep.ui.intervention.InterventionPresenter
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.LocalTime
import java.time.ZonedDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class StateCore(initial: AppState) : AppCore {
    val flow = MutableStateFlow(initial)
    override val state: StateFlow<AppState> = flow
    val commands = mutableListOf<AppCommand>()
    override suspend fun dispatch(command: AppCommand) {
        commands += command
    }
}

class AppCoreInterventionSourceTest {
    private val target = TargetPosture("00000000-0000-4000-8000-000000000001", GravityVector(0.0, 0.0, -1.0), false)
    private fun state(session: SessionState, id: String? = null, gravity: GravityVector? = null) = AppState(
        ExperimentPhase.INTERVENING, HomeState.HOME, BedState.IN_BED, gravity, true, session, id, target
    )

    private var now: ZonedDateTime = ZonedDateTime.of(2026, 11, 30, 23, 10, 0, 0, SleepWindows.ZONE)
    private val schedule = BedtimeSettings(LocalTime.of(23, 30), LocalTime.of(7, 0))

    private fun source(core: StateCore, screenOn: Boolean = true) = AppCoreInterventionSource(
        core = core,
        scope = CoroutineScope(Dispatchers.Unconfined),
        bedtime = { schedule },
        isScreenOn = { screenOn },
        displayRotation = { 1 },
        wallClock = { now }
    )

    @Test
    fun sessionTargetIsTonightsBedtimeFixedPerSession() {
        val core = StateCore(state(SessionState.IDLE))
        val s = source(core)
        assertNull(s.sessionTarget())

        core.flow.value = state(SessionState.ACTIVE, "s1")
        val expected = ZonedDateTime.of(2026, 11, 30, 23, 30, 0, 0, SleepWindows.ZONE)
        assertEquals(expected, s.sessionTarget())

        now = now.plusMinutes(30) // 같은 세션 동안은 바뀌지 않는다
        assertEquals(expected, s.sessionTarget())
    }

    @Test
    fun postureInputUsesAppStateGravityAndDisplayRotation() {
        val core = StateCore(state(SessionState.ACTIVE, "s1"))
        val s = source(core)
        assertNull(s.postureInput())

        core.flow.value = state(SessionState.ACTIVE, "s1", GravityVector(0.1, 0.2, -9.7))
        val input = s.postureInput()!!
        assertEquals(GravityVector(0.1, 0.2, -9.7), input.gravity)
        assertNull(input.rotationMatrix)
        assertEquals(1, input.displayRotation)
    }

    @Test
    fun holdIsCountedFromJudgementsWhileActive() {
        val core = StateCore(state(SessionState.ACTIVE, "s1"))
        val s = source(core)
        var t = 0L
        while (t <= 30_000) {
            s.onJudgement(5.0, t)
            t += 200
        }
        assertEquals(HoldStatus.Completed, s.hold())
    }

    @Test
    fun screenOffBlocksHold() {
        val core = StateCore(state(SessionState.ACTIVE, "s1"))
        val s = source(core, screenOn = false)
        s.onJudgement(5.0, 0)
        s.onJudgement(5.0, 200)
        assertEquals(HoldStatus.Progress(0), s.hold())
    }

    @Test
    fun dispatchForwardsToAppCore() {
        val core = StateCore(state(SessionState.CONFIRMATION))
        source(core).dispatch(AppCommand.AcceptIntervention)
        assertEquals(listOf<AppCommand>(AppCommand.AcceptIntervention), core.commands)
    }

    @Test
    fun driverUsesSelectedTargetScaledAndSendsHeldThenStageChangedOnce() {
        val core = StateCore(state(SessionState.IDLE))
        val s = source(core)
        val driver = InterventionDriver(s)
        var mono = 0L

        driver.step(mono, now, mono, schedule)
        val g = driver.presenter.controller.target
        assertNotNull(g)
        assertEquals(-9.81, g!!.z, 1e-9) // 단위 벡터를 판정용 크기로
        assertEquals(target.candidateId, driver.presenter.judge.candidateId)

        core.flow.value = state(SessionState.ACTIVE, "s1", GravityVector(0.0, 0.0, -9.81))
        while (mono <= 31_000) {
            driver.step(mono, now.plusNanos(mono * 1_000_000), mono, schedule)
            mono += 200
        }
        assertEquals(
            listOf<AppCommand>(
                AppCommand.TargetPostureHeld,
                AppCommand.StageChanged(InterventionStage.GUIDING, InterventionStage.OBSCURING)
            ),
            core.commands
        )
        assertEquals(InterventionStage.OBSCURING, driver.lastFrame?.effect?.stage)
    }

    @Test
    fun scaledToGravityKeepsDirection() {
        val g = InterventionTarget.scaledToGravity(GravityVector(0.907, 0.042, 0.419))!!
        assertEquals(9.81, kotlin.math.sqrt(g.x * g.x + g.y * g.y + g.z * g.z), 1e-9)
        assertTrue(g.x > 0 && g.y > 0 && g.z > 0)
        assertNull(InterventionTarget.scaledToGravity(GravityVector(0.0, 0.0, 0.0)))
    }

    @Test
    fun selectedTargetIsNotReplacedDuringSession() {
        val presenter = InterventionPresenter(dispatch = {})
        assertTrue(InterventionTarget.applySelected(presenter, SessionState.IDLE, target))
        val other = TargetPosture("00000000-0000-4000-8000-000000000002", GravityVector(1.0, 0.0, 0.0), true)
        assertFalse(InterventionTarget.applySelected(presenter, SessionState.ACTIVE, other))
        assertEquals(target.candidateId, presenter.judge.candidateId)
    }
}
