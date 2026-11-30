package com.example.posturetosleep.core

import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.LocalSettings
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.data.local.SessionEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalTime
import java.time.ZoneOffset

private class FakeInputs : AppInputs {
    override val home = MutableStateFlow(HomeState.HOME)
    override val bed = MutableStateFlow(BedState.IN_BED)
    override val gravity = MutableStateFlow<GravityVector?>(GravityVector(0.0, 0.0, 9.8))
    override val phase = MutableStateFlow<ExperimentPhase?>(ExperimentPhase.INTERVENING)
    override val triggerSatisfied = MutableStateFlow(false)
}

private class FakeClock : AppClock {
    var utc = "2026-11-27T16:00:00.000Z"
    var elapsed = 0L
    override fun nowUtc() = utc
    override fun elapsedMs() = elapsed
}

private class SequentialIds : IdGenerator {
    private var next = 0
    override fun newId() = "id-${++next}"
}

private class FakeSettings(participantId: String? = "p-001") : LocalSettingsStore {
    val state = MutableStateFlow(LocalSettings(participantId = participantId))
    override val settings: Flow<LocalSettings> = state
    override suspend fun update(transform: (LocalSettings) -> LocalSettings) {
        state.update(transform)
    }
    override suspend fun clear() {
        state.value = LocalSettings()
    }
}

/** 앱을 껐다 켜도 남는 로컬 저장소를 흉내 낸다. 같은 인스턴스를 새 AppCoreImpl에 넘기면 재시작이 된다. */
private class FakeCoreStore : CoreStore {
    val events = mutableListOf<EventEntity>()
    val sessions = mutableMapOf<String, SessionEntity>()
    private val target = MutableStateFlow<TargetPosture?>(null)

    override val selectedTarget: Flow<TargetPosture?> = target
    override suspend fun currentSelectedTarget() = target.value
    override suspend fun loadLatestSession() = sessions.values.maxByOrNull { it.startedAt }

    override suspend fun saveTransition(session: SessionEntity?, events: List<EventEntity>) {
        if (session != null) sessions[session.sessionId] = session
        this.events += events
    }

    override suspend fun saveSelectedTarget(
        participantId: String,
        target: TargetPosture,
        savedAt: String,
        event: EventEntity?
    ) {
        this.target.value = target
        if (event != null) events += event
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class AppCoreImplTest {

    private val posture = GravityVector(0.1, 0.2, 9.7)

    private class Harness(
        scope: CoroutineScope,
        val store: FakeCoreStore = FakeCoreStore(),
        val inputs: FakeInputs = FakeInputs(),
        val settings: FakeSettings = FakeSettings(),
        val clock: FakeClock = FakeClock()
    ) {
        val core = AppCoreImpl(inputs, store, settings, scope, clock, SequentialIds(), ZoneOffset.UTC)
        val types get() = store.events.map { it.eventType }
    }

    private fun harnessTest(block: suspend TestScope.(Harness) -> Unit) =
        runTest(UnconfinedTestDispatcher()) {
            val harness = Harness(backgroundScope)
            harness.core.start()
            block(harness)
        }

    private suspend fun Harness.selectTarget(isExplicit: Boolean = true) =
        core.dispatch(AppCommand.CandidateSelected("c-1", posture, isExplicit))

    private suspend fun Harness.reachConfirmation() {
        selectTarget()
        inputs.triggerSatisfied.value = true
        core.evaluateTrigger()
    }

    // ---- 상태 합성 ----

    @Test
    fun stateReflectsInputs() = harnessTest { h ->
        h.inputs.home.value = HomeState.AWAY
        h.inputs.bed.value = BedState.OUT_OF_BED
        h.inputs.phase.value = ExperimentPhase.MEASURING

        val s = h.core.state.value
        assertEquals(HomeState.AWAY, s.home)
        assertEquals(BedState.OUT_OF_BED, s.bed)
        assertEquals(ExperimentPhase.MEASURING, s.phase)
        assertEquals(posture.copy(x = 0.0, y = 0.0, z = 9.8), s.gravity)
        assertEquals(SessionState.IDLE, s.session)
        assertNull(s.sessionId)
        assertNull(s.selectedTarget)
    }

    // ---- 트리거와 세션 흐름 ----

    @Test
    fun triggerShowsConfirmationAndRecordsEvent() = harnessTest { h ->
        h.reachConfirmation()

        assertEquals(SessionState.CONFIRMATION, h.core.state.value.session)
        assertNull(h.core.state.value.sessionId)
        assertEquals(listOf(EventType.POSTURE_SELECTED, EventType.CONFIRMATION_SHOWN), h.types)
    }

    @Test
    fun triggerIsDrivenAutomaticallyByInputChanges() = harnessTest { h ->
        h.selectTarget()

        h.inputs.triggerSatisfied.value = true

        assertEquals(SessionState.CONFIRMATION, h.core.state.value.session)
    }

    @Test
    fun noInterventionWithoutATargetPosture() = harnessTest { h ->
        h.inputs.triggerSatisfied.value = true
        h.core.evaluateTrigger()

        assertEquals(SessionState.IDLE, h.core.state.value.session)
        assertEquals(emptyList<EventType>(), h.types)
    }

    @Test
    fun acceptStartsASessionAndSavesIt() = harnessTest { h ->
        h.reachConfirmation()
        h.store.events.clear()

        h.core.dispatch(AppCommand.AcceptIntervention)

        val state = h.core.state.value
        assertEquals(SessionState.ACTIVE, state.session)
        assertEquals(
            listOf(EventType.SESSION_STARTED, EventType.CONFIRMATION_RESPONDED, EventType.INTERVENTION_STARTED),
            h.types
        )
        val sessionId = state.sessionId!!
        assertEquals(setOf(sessionId), h.store.events.map { it.sessionId }.toSet())
        assertEquals(SessionState.ACTIVE, h.store.sessions.getValue(sessionId).state)
        val started = Json.parseToJsonElement(h.store.events.last().payloadJson).jsonObject
        assertEquals("c-1", started.getValue("target_candidate_id").jsonPrimitive.content)
    }

    @Test
    fun pauseResumeCancelFlowIsSavedWithEndReason() = harnessTest { h ->
        h.reachConfirmation()
        h.core.dispatch(AppCommand.AcceptIntervention)
        val sessionId = h.core.state.value.sessionId!!

        h.core.dispatch(AppCommand.Pause)
        assertEquals(SessionState.PAUSED, h.core.state.value.session)
        h.core.dispatch(AppCommand.Resume)
        assertEquals(SessionState.ACTIVE, h.core.state.value.session)
        h.clock.utc = "2026-11-27T16:30:00.000Z"
        h.core.dispatch(AppCommand.CancelToday)

        assertEquals(SessionState.CANCELLED_TODAY, h.core.state.value.session)
        val saved = h.store.sessions.getValue(sessionId)
        assertEquals(SessionState.CANCELLED_TODAY, saved.state)
        assertEquals("2026-11-27T16:30:00.000Z", saved.endedAt)
        assertEquals("CANCELLED_TODAY", saved.endReason?.name)
    }

    @Test
    fun invalidCommandsChangeNothing() = harnessTest { h ->
        h.core.dispatch(AppCommand.Pause)
        h.core.dispatch(AppCommand.Resume)
        h.core.dispatch(AppCommand.AcceptIntervention)

        assertEquals(SessionState.IDLE, h.core.state.value.session)
        assertEquals(emptyList<EventType>(), h.types)
    }

    @Test
    fun declineWaitsTenMinutesBeforeTheNextNotice() = harnessTest { h ->
        h.reachConfirmation()

        h.core.dispatch(AppCommand.DeclineIntervention)
        assertEquals(SessionState.IDLE, h.core.state.value.session)
        assertNull(h.core.state.value.sessionId)

        h.clock.elapsed = 599_999
        h.core.evaluateTrigger()
        assertEquals(SessionState.IDLE, h.core.state.value.session)

        h.clock.elapsed = 600_000
        h.core.evaluateTrigger()
        assertEquals(SessionState.CONFIRMATION, h.core.state.value.session)
    }

    @Test
    fun expireConfirmationReturnsToIdleWithoutRecordingAnEvent() = harnessTest { h ->
        h.reachConfirmation()
        val before = h.types

        h.inputs.triggerSatisfied.value = false
        h.core.expireConfirmation()

        assertEquals(SessionState.IDLE, h.core.state.value.session)
        assertEquals(before, h.types)
        assertEquals(listOf(EventType.POSTURE_SELECTED, EventType.CONFIRMATION_SHOWN), h.types)

        // 거절이 아니므로 10분 대기 없이 조건이 다시 충족되면 바로 새 확인이 시작된다
        h.inputs.triggerSatisfied.value = true
        h.core.evaluateTrigger()
        assertEquals(SessionState.CONFIRMATION, h.core.state.value.session)
    }

    @Test
    fun expireConfirmationDoesNothingOutsideConfirmation() = harnessTest { h ->
        h.core.expireConfirmation()
        assertEquals(SessionState.IDLE, h.core.state.value.session)
        assertEquals(emptyList<EventType>(), h.types)

        h.reachConfirmation()
        h.core.dispatch(AppCommand.AcceptIntervention)
        val before = h.types
        h.core.expireConfirmation()

        assertEquals(SessionState.ACTIVE, h.core.state.value.session)
        assertEquals(before, h.types)
    }

    @Test
    fun screenOffTimeoutClosesTheSessionAndNewDayClearsIt() = harnessTest { h ->
        h.reachConfirmation()
        h.core.dispatch(AppCommand.AcceptIntervention)

        h.core.closeByScreenOffTimeout()
        assertEquals(SessionState.CLOSED, h.core.state.value.session)

        h.core.resetForNewDay()
        assertEquals(SessionState.IDLE, h.core.state.value.session)
        assertNull(h.core.state.value.sessionId)
    }

    @Test
    fun commandsAreIgnoredUntilAParticipantExists() = runTest(UnconfinedTestDispatcher()) {
        val h = Harness(backgroundScope, settings = FakeSettings(participantId = null))
        h.core.start()

        h.selectTarget()
        h.inputs.triggerSatisfied.value = true
        h.core.evaluateTrigger()

        assertNull(h.core.state.value.selectedTarget)
        assertEquals(SessionState.IDLE, h.core.state.value.session)
        assertEquals(emptyList<EventType>(), h.types)
    }

    // ---- 목표 자세 저장·복구 (이슈 #3) ----

    @Test
    fun explicitSelectionIsSavedWithAnEvent() = harnessTest { h ->
        h.selectTarget(isExplicit = true)

        assertEquals(TargetPosture("c-1", posture, true), h.core.state.value.selectedTarget)
        assertEquals(listOf(EventType.POSTURE_SELECTED), h.types)
        val payload = Json.parseToJsonElement(h.store.events.single().payloadJson).jsonObject
        assertEquals("c-1", payload.getValue("candidate_id").jsonPrimitive.content)
        assertNull(h.store.events.single().sessionId)
    }

    @Test
    fun defaultCandidateIsSavedWithoutAnEvent() = harnessTest { h ->
        h.selectTarget(isExplicit = false)

        assertEquals(TargetPosture("c-1", posture, false), h.core.state.value.selectedTarget)
        assertEquals(emptyList<EventType>(), h.types)
    }

    @Test
    fun defaultCandidateNeverOverwritesAnExplicitChoice() = harnessTest { h ->
        h.selectTarget(isExplicit = true)

        h.core.dispatch(AppCommand.CandidateSelected("c-2", GravityVector(1.0, 1.0, 1.0), isExplicit = false))

        assertEquals("c-1", h.core.state.value.selectedTarget?.candidateId)
        assertEquals(true, h.core.state.value.selectedTarget?.isExplicit)
    }

    @Test
    fun explicitChoiceOverwritesTheDefault() = harnessTest { h ->
        h.selectTarget(isExplicit = false)

        h.core.dispatch(AppCommand.CandidateSelected("c-2", GravityVector(1.0, 1.0, 1.0)))

        assertEquals(TargetPosture("c-2", GravityVector(1.0, 1.0, 1.0), true), h.core.state.value.selectedTarget)
        assertEquals(listOf(EventType.POSTURE_SELECTED), h.types)
    }

    @Test
    fun selectedTargetSurvivesARestart() = runTest(UnconfinedTestDispatcher()) {
        val store = FakeCoreStore()
        val first = Harness(backgroundScope, store = store)
        first.core.start()
        first.selectTarget()

        // 같은 로컬 저장소로 앱을 다시 연다(오프라인이어도 목표 자세가 남아 있어야 한다).
        val second = Harness(backgroundScope, store = store)
        second.core.start()

        assertEquals(TargetPosture("c-1", posture, true), second.core.state.first { it.selectedTarget != null }.selectedTarget)
    }

    @Test
    fun anOpenSessionIsRestoredAfterARestart() = runTest(UnconfinedTestDispatcher()) {
        val store = FakeCoreStore()
        val first = Harness(backgroundScope, store = store)
        first.core.start()
        first.reachConfirmation()
        first.core.dispatch(AppCommand.AcceptIntervention)
        first.core.dispatch(AppCommand.Pause)
        val sessionId = first.core.state.value.sessionId!!

        val second = Harness(backgroundScope, store = store)
        second.core.start()

        assertEquals(SessionState.PAUSED, second.core.state.value.session)
        assertEquals(sessionId, second.core.state.value.sessionId)
        second.core.dispatch(AppCommand.Resume)
        assertEquals(SessionState.ACTIVE, second.core.state.value.session)
    }

    // ---- 날짜 경계: 취침 구간 하나가 하루 ----
    // 테스트 시계는 UTC 기준이고 기본 시각은 11-27 16:00이다. 목표 취침 23:00이면 구간은 22:30에 시작한다.

    private fun Harness.setBedtime(time: LocalTime) {
        settings.state.update { it.copy(targetBedtime = time) }
    }

    private suspend fun Harness.cancelToday() {
        reachConfirmation()
        core.dispatch(AppCommand.AcceptIntervention)
        core.dispatch(AppCommand.CancelToday)
    }

    @Test
    fun cancelledSessionSurvivesARestartWithinTheSameWindow() = runTest(UnconfinedTestDispatcher()) {
        val store = FakeCoreStore()
        val first = Harness(backgroundScope, store = store)
        first.setBedtime(LocalTime.of(23, 0))
        first.core.start()
        first.cancelToday()
        val sessionId = first.core.state.value.sessionId

        val second = Harness(backgroundScope, store = store)
        second.setBedtime(LocalTime.of(23, 0))
        second.core.start()
        second.inputs.triggerSatisfied.value = true
        second.core.evaluateTrigger()

        assertEquals(SessionState.CANCELLED_TODAY, second.core.state.value.session)
        assertEquals(sessionId, second.core.state.value.sessionId)
    }

    @Test
    fun closedSessionSurvivesARestartWithinTheSameWindow() = runTest(UnconfinedTestDispatcher()) {
        val store = FakeCoreStore()
        val first = Harness(backgroundScope, store = store)
        first.setBedtime(LocalTime.of(23, 0))
        first.core.start()
        first.reachConfirmation()
        first.core.dispatch(AppCommand.AcceptIntervention)
        first.core.closeByScreenOffTimeout()

        val second = Harness(backgroundScope, store = store)
        second.setBedtime(LocalTime.of(23, 0))
        second.core.start()

        assertEquals(SessionState.CLOSED, second.core.state.value.session)
    }

    @Test
    fun refreshDayClearsAnEndedSessionWhenTheNextWindowStarts() = harnessTest { h ->
        h.setBedtime(LocalTime.of(23, 0))
        h.cancelToday()

        h.clock.utc = "2026-11-27T22:29:59.999Z"
        h.core.refreshDay()
        assertEquals(SessionState.CANCELLED_TODAY, h.core.state.value.session)

        h.clock.utc = "2026-11-27T22:30:00.000Z"
        h.core.refreshDay()
        assertEquals(SessionState.IDLE, h.core.state.value.session)
        assertNull(h.core.state.value.sessionId)
    }

    @Test
    fun anEndedSessionLastsUntilTheNextWindowEvenAfterWakeTime() = harnessTest { h ->
        h.setBedtime(LocalTime.of(23, 0))
        h.clock.utc = "2026-11-27T23:30:00.000Z"
        h.cancelToday()

        // 다음 날 낮(기상 이후, 다음 구간 시작 전)에도 그대로다.
        h.clock.utc = "2026-11-28T14:00:00.000Z"
        h.core.refreshDay()

        assertEquals(SessionState.CANCELLED_TODAY, h.core.state.value.session)
    }

    @Test
    fun aSessionEndedOutsideAnyWindowIsClearedAtTheNextWindowStart() = harnessTest { h ->
        h.setBedtime(LocalTime.of(23, 0))
        h.clock.utc = "2026-11-27T14:00:00.000Z"
        h.cancelToday()

        h.clock.utc = "2026-11-27T22:30:00.000Z"
        h.core.refreshDay()

        assertEquals(SessionState.IDLE, h.core.state.value.session)
    }

    @Test
    fun aWindowThatCrossesMidnightStartsThirtyMinutesBeforeBedtime() = harnessTest { h ->
        h.setBedtime(LocalTime.of(0, 10)) // 구간은 전날 23:40에 시작한다
        h.clock.utc = "2026-11-27T23:45:00.000Z"
        h.cancelToday()

        h.clock.utc = "2026-11-28T00:30:00.000Z"
        h.core.refreshDay()
        assertEquals(SessionState.CANCELLED_TODAY, h.core.state.value.session)

        h.clock.utc = "2026-11-28T23:40:00.000Z"
        h.core.refreshDay()
        assertEquals(SessionState.IDLE, h.core.state.value.session)
    }

    @Test
    fun restartAfterTheNextWindowStartedStartsClean() = runTest(UnconfinedTestDispatcher()) {
        val store = FakeCoreStore()
        val first = Harness(backgroundScope, store = store)
        first.setBedtime(LocalTime.of(23, 0))
        first.core.start()
        first.cancelToday()

        val second = Harness(backgroundScope, store = store)
        second.setBedtime(LocalTime.of(23, 0))
        second.clock.utc = "2026-11-28T22:30:00.000Z"
        second.core.start()

        assertEquals(SessionState.IDLE, second.core.state.value.session)
        assertNull(second.core.state.value.sessionId)
    }

    @Test
    fun refreshDayKeepsAnActiveSessionAndDoesNothingWithoutBedtime() = harnessTest { h ->
        h.reachConfirmation()
        h.core.dispatch(AppCommand.AcceptIntervention)
        h.setBedtime(LocalTime.of(23, 0))
        h.clock.utc = "2026-11-29T22:30:00.000Z"

        h.core.refreshDay()

        assertEquals(SessionState.ACTIVE, h.core.state.value.session)
    }

    @Test
    fun endedSessionIsKeptWhenBedtimeIsUnknown() = harnessTest { h ->
        h.cancelToday()
        h.clock.utc = "2026-11-29T22:30:00.000Z"

        h.core.refreshDay()

        assertEquals(SessionState.CANCELLED_TODAY, h.core.state.value.session)
    }
}
