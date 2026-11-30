package com.example.posturetosleep.core

import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.SessionEndReason
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class SessionMachineTest {

    private fun ctx(
        phase: ExperimentPhase? = ExperimentPhase.INTERVENING,
        target: String? = "c-1",
        monotonicMs: Long = 0L
    ) = MachineContext(
        nowUtc = "2026-11-27T16:00:00.000Z",
        nowMonotonicMs = monotonicMs,
        phase = phase,
        targetCandidateId = target,
        newId = { "s-1" }
    )

    private val idle = MachineState()
    private val confirmation = MachineState(session = SessionState.CONFIRMATION)
    private fun active(stage: InterventionStage = InterventionStage.GUIDING) = MachineState(
        session = SessionState.ACTIVE, sessionId = "s-1", stage = stage, startedAt = "t0"
    )
    private val paused = active().copy(session = SessionState.PAUSED)

    private fun types(t: Transition) = t.events.map { it.type }
    private fun payloadOf(e: NewEvent, key: String) = (e.payload[key] as JsonPrimitive).content

    // ---- 트리거 ----

    @Test
    fun triggerMovesIdleToConfirmationWithoutSession() {
        val t = SessionMachine.onTrigger(idle, ctx())!!

        assertEquals(SessionState.CONFIRMATION, t.state.session)
        assertEquals(listOf(EventType.CONFIRMATION_SHOWN), types(t))
        assertNull(t.events.single().sessionId)
    }

    @Test
    fun triggerIsIgnoredOutsideInterventionPhaseOrWithoutTarget() {
        assertNull(SessionMachine.onTrigger(idle, ctx(phase = ExperimentPhase.MEASURING)))
        assertNull(SessionMachine.onTrigger(idle, ctx(phase = ExperimentPhase.ANALYZING)))
        assertNull(SessionMachine.onTrigger(idle, ctx(phase = ExperimentPhase.FAILED)))
        assertNull(SessionMachine.onTrigger(idle, ctx(phase = null)))
        assertNull(SessionMachine.onTrigger(idle, ctx(target = null)))
    }

    @Test
    fun triggerIsIgnoredWhenNotIdle() {
        assertNull(SessionMachine.onTrigger(confirmation, ctx()))
        assertNull(SessionMachine.onTrigger(active(), ctx()))
        assertNull(SessionMachine.onTrigger(paused, ctx()))
        assertNull(SessionMachine.onTrigger(idle.copy(session = SessionState.CANCELLED_TODAY), ctx()))
        assertNull(SessionMachine.onTrigger(idle.copy(session = SessionState.CLOSED), ctx()))
    }

    // ---- 수락·거절 ----

    @Test
    fun acceptStartsSessionAndRecordsThreeEventsInOrder() {
        val t = SessionMachine.onCommand(confirmation, AppCommand.AcceptIntervention, ctx())!!

        assertEquals(SessionState.ACTIVE, t.state.session)
        assertEquals("s-1", t.state.sessionId)
        assertEquals(InterventionStage.GUIDING, t.state.stage)
        assertEquals(
            listOf(
                EventType.SESSION_STARTED,
                EventType.CONFIRMATION_RESPONDED,
                EventType.INTERVENTION_STARTED
            ),
            types(t)
        )
        assertEquals(listOf("s-1", "s-1", "s-1"), t.events.map { it.sessionId })
        assertEquals("ACCEPT", payloadOf(t.events[1], "response"))
        assertEquals("c-1", payloadOf(t.events[2], "target_candidate_id"))
    }

    @Test
    fun acceptIsIgnoredWithoutConfirmationOrTarget() {
        assertNull(SessionMachine.onCommand(idle, AppCommand.AcceptIntervention, ctx()))
        assertNull(SessionMachine.onCommand(active(), AppCommand.AcceptIntervention, ctx()))
        assertNull(SessionMachine.onCommand(confirmation, AppCommand.AcceptIntervention, ctx(target = null)))
    }

    @Test
    fun declineRecordsResponseWithoutSessionAndWaitsTenMinutes() {
        val t = SessionMachine.onCommand(confirmation, AppCommand.DeclineIntervention, ctx(monotonicMs = 1_000))!!

        assertEquals(SessionState.IDLE, t.state.session)
        assertNull(t.state.sessionId)
        assertEquals(listOf(EventType.CONFIRMATION_RESPONDED), types(t))
        assertNull(t.events.single().sessionId)
        assertEquals("DECLINE", payloadOf(t.events.single(), "response"))

        // 10분(600,000ms)이 지나기 전에는 다시 알리지 않고, 지나면 알린다.
        assertNull(SessionMachine.onTrigger(t.state, ctx(monotonicMs = 1_000 + 599_999)))
        assertNotNull(SessionMachine.onTrigger(t.state, ctx(monotonicMs = 1_000 + 600_000)))
    }

    @Test
    fun declineIsIgnoredOutsideConfirmation() {
        assertNull(SessionMachine.onCommand(idle, AppCommand.DeclineIntervention, ctx()))
        assertNull(SessionMachine.onCommand(active(), AppCommand.DeclineIntervention, ctx()))
    }

    // ---- 일시정지·재개 ----

    @Test
    fun pauseAndResumeKeepTheSession() {
        val p = SessionMachine.onCommand(active(), AppCommand.Pause, ctx())!!
        assertEquals(SessionState.PAUSED, p.state.session)
        assertEquals("s-1", p.state.sessionId)
        assertEquals(listOf(EventType.INTERVENTION_PAUSED), types(p))
        assertEquals("s-1", p.events.single().sessionId)

        val r = SessionMachine.onCommand(p.state, AppCommand.Resume, ctx())!!
        assertEquals(SessionState.ACTIVE, r.state.session)
        assertEquals("s-1", r.state.sessionId)
        assertEquals(listOf(EventType.INTERVENTION_RESUMED), types(r))
    }

    @Test
    fun resumeKeepsTheInterventionStage() {
        // 개입 단계는 B가 정하는 값이다. 재개해도 A는 단계를 되돌리지 않으며, 가림 진행률과 지속 시간의
        // 초기화는 B와 타이머의 몫이다. 단계를 바꾸고 싶으면 B가 StageChanged를 보낸다.
        val p = SessionMachine.onCommand(active(InterventionStage.OBSCURING), AppCommand.Pause, ctx())!!
        assertEquals(InterventionStage.OBSCURING, p.state.stage)

        val r = SessionMachine.onCommand(p.state, AppCommand.Resume, ctx())!!

        assertEquals(InterventionStage.OBSCURING, r.state.stage)
        assertEquals(listOf(EventType.INTERVENTION_RESUMED), types(r))
    }

    @Test
    fun pauseAndResumeAreIgnoredInWrongStates() {
        assertNull(SessionMachine.onCommand(idle, AppCommand.Pause, ctx()))
        assertNull(SessionMachine.onCommand(paused, AppCommand.Pause, ctx()))
        assertNull(SessionMachine.onCommand(active(), AppCommand.Resume, ctx()))
        assertNull(SessionMachine.onCommand(idle, AppCommand.Resume, ctx()))
    }

    // ---- 당일 취소 ----

    @Test
    fun cancelTodayEndsActiveOrPausedSession() {
        for (from in listOf(active(), paused)) {
            val t = SessionMachine.onCommand(from, AppCommand.CancelToday, ctx())!!

            assertEquals(SessionState.CANCELLED_TODAY, t.state.session)
            assertEquals(SessionEndReason.CANCELLED_TODAY, t.endReason)
            assertEquals(
                listOf(EventType.INTERVENTION_CANCELLED_TODAY, EventType.SESSION_ENDED),
                types(t)
            )
            assertEquals(listOf("s-1", "s-1"), t.events.map { it.sessionId })
            assertEquals("CANCELLED_TODAY", payloadOf(t.events[1], "end_reason"))
        }
    }

    @Test
    fun cancelTodayIsIgnoredWithoutAnOpenSession() {
        assertNull(SessionMachine.onCommand(idle, AppCommand.CancelToday, ctx()))
        assertNull(SessionMachine.onCommand(confirmation, AppCommand.CancelToday, ctx()))
    }

    // ---- 개입 단계·자세 유지 ----

    @Test
    fun stageChangeIsRecordedAndUpdatesStage() {
        val t = SessionMachine.onCommand(
            active(),
            AppCommand.StageChanged(InterventionStage.GUIDING, InterventionStage.OBSCURING),
            ctx()
        )!!

        assertEquals(InterventionStage.OBSCURING, t.state.stage)
        assertEquals(listOf(EventType.INTERVENTION_STAGE_CHANGED), types(t))
        assertEquals("GUIDING", payloadOf(t.events.single(), "from_stage"))
        assertEquals("OBSCURING", payloadOf(t.events.single(), "to_stage"))
    }

    @Test
    fun stageChangeRecordsTheStageAHeldEvenIfFromDiffers() {
        // B는 A의 단계를 모르므로 from이 틀려도 받고, 기록에는 A가 들고 있던 단계를 쓴다.
        val t = SessionMachine.onCommand(
            active(),
            AppCommand.StageChanged(InterventionStage.OBSCURING, InterventionStage.OBSCURING),
            ctx()
        )!!

        assertEquals(InterventionStage.OBSCURING, t.state.stage)
        assertEquals("GUIDING", payloadOf(t.events.single(), "from_stage"))
        assertEquals("OBSCURING", payloadOf(t.events.single(), "to_stage"))
    }

    @Test
    fun stageChangeIsIgnoredWhenInconsistent() {
        val toObscuring = AppCommand.StageChanged(InterventionStage.GUIDING, InterventionStage.OBSCURING)
        // 이미 그 단계다(from과 상관없이 중복)
        assertNull(SessionMachine.onCommand(active(InterventionStage.OBSCURING), toObscuring, ctx()))
        assertNull(
            SessionMachine.onCommand(
                active(),
                AppCommand.StageChanged(InterventionStage.OBSCURING, InterventionStage.GUIDING),
                ctx()
            )
        )
        // ACTIVE가 아니다
        assertNull(SessionMachine.onCommand(paused, toObscuring, ctx()))
        assertNull(SessionMachine.onCommand(idle, toObscuring, ctx()))
    }

    @Test
    fun targetPostureHeldIsRecordedOnlyWhileActive() {
        val t = SessionMachine.onCommand(active(), AppCommand.TargetPostureHeld, ctx())!!

        assertEquals(active(), t.state)
        assertEquals(listOf(EventType.TARGET_POSTURE_HELD), types(t))
        val held = (t.events.single().payload["held_duration_ms"] as JsonPrimitive).content
        assertEquals("30000", held)

        assertNull(SessionMachine.onCommand(paused, AppCommand.TargetPostureHeld, ctx()))
        assertNull(SessionMachine.onCommand(idle, AppCommand.TargetPostureHeld, ctx()))
    }

    // ---- 화면 꺼짐 종료·새 날 ----

    @Test
    fun screenOffTimeoutClosesOnlyAnActiveSession() {
        val t = SessionMachine.onScreenOffTimeout(active())!!

        assertEquals(SessionState.CLOSED, t.state.session)
        assertEquals(SessionEndReason.SCREEN_OFF_30_MIN, t.endReason)
        assertEquals(listOf(EventType.SESSION_ENDED), types(t))
        assertEquals("SCREEN_OFF_30_MIN", payloadOf(t.events.single(), "end_reason"))

        // 일시정지 중에는 화면이 꺼져도 종료하지 않는다.
        assertNull(SessionMachine.onScreenOffTimeout(paused))
        assertNull(SessionMachine.onScreenOffTimeout(idle))
    }

    @Test
    fun resetForNewDayClearsOnlyEndedSessions() {
        val cancelled = active().copy(session = SessionState.CANCELLED_TODAY)
        val closed = active().copy(session = SessionState.CLOSED)

        assertEquals(MachineState(), SessionMachine.resetForNewDay(cancelled))
        assertEquals(MachineState(), SessionMachine.resetForNewDay(closed))
        assertEquals(active(), SessionMachine.resetForNewDay(active()))
        assertEquals(paused, SessionMachine.resetForNewDay(paused))
    }

    // ---- 확인 대기 해제 ----

    @Test
    fun expiredConfirmationReturnsToIdleWithoutEventsOrRetryDelay() {
        val t = SessionMachine.onConfirmationExpired(confirmation.copy(retryNotBeforeMs = 5L))!!

        assertEquals(SessionState.IDLE, t.state.session)
        assertEquals(emptyList<NewEvent>(), t.events)
        assertNull(t.endReason)
        assertEquals(5L, t.state.retryNotBeforeMs) // 거절 후 대기를 새로 걸지 않는다
    }

    @Test
    fun expiredConfirmationIsIgnoredOutsideConfirmation() {
        assertNull(SessionMachine.onConfirmationExpired(idle))
        assertNull(SessionMachine.onConfirmationExpired(active()))
        assertNull(SessionMachine.onConfirmationExpired(paused))
        assertNull(SessionMachine.onConfirmationExpired(MachineState(session = SessionState.CLOSED)))
    }

    @Test
    fun candidateSelectedIsNotHandledByTheMachine() {
        val command = AppCommand.CandidateSelected("c-1", GravityVector(0.0, 0.0, 9.8))

        assertNull(SessionMachine.onCommand(idle, command, ctx()))
        assertEquals(JsonObject(emptyMap()), NewEvent(EventType.SESSION_STARTED, null).payload)
    }
}
