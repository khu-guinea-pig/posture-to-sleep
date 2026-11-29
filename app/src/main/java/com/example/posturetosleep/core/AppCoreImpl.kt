package com.example.posturetosleep.core

import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.data.local.SessionEndReason
import com.example.posturetosleep.data.local.SessionEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * [AppCore]의 구현. 입력([AppInputs])과 확정된 목표 자세, 세션 상태를 하나의 [AppState]로 합치고,
 * 명령을 세션 상태 머신에 연결해 이벤트를 로컬에 기록한다.
 *
 * 사용 전에 [start]를 한 번 호출해야 한다. 참여자 ID가 아직 없으면 명령과 트리거는 무시한다.
 */
class AppCoreImpl(
    private val inputs: AppInputs,
    private val store: CoreStore,
    private val settings: LocalSettingsStore,
    private val scope: CoroutineScope,
    private val clock: AppClock = SystemAppClock,
    private val ids: IdGenerator = UuidIdGenerator
) : AppCore {

    private val mutex = Mutex()
    private val machine = MutableStateFlow(MachineState())

    private data class Sensed(
        val phase: ExperimentPhase?,
        val home: HomeState,
        val bed: BedState,
        val gravity: GravityVector?,
        val triggerSatisfied: Boolean
    )

    private val sensed = combine(
        inputs.phase, inputs.home, inputs.bed, inputs.gravity, inputs.triggerSatisfied
    ) { phase, home, bed, gravity, trigger -> Sensed(phase, home, bed, gravity, trigger) }

    override val state: StateFlow<AppState> =
        combine(sensed, machine, store.selectedTarget) { s, m, target ->
            AppState(
                phase = s.phase,
                home = s.home,
                bed = s.bed,
                gravity = s.gravity,
                triggerSatisfied = s.triggerSatisfied,
                session = m.session,
                sessionId = m.sessionId,
                selectedTarget = target
            )
        }.stateIn(scope, SharingStarted.Eagerly, INITIAL_STATE)

    /** 저장된 진행 중 세션을 복구하고, 입력이 바뀔 때마다 트리거를 평가하기 시작한다. */
    suspend fun start() {
        store.loadOpenSession()?.let { open ->
            machine.value = MachineState(
                session = open.state,
                sessionId = open.sessionId,
                stage = open.interventionStage,
                startedAt = open.startedAt
            )
        }
        scope.launch {
            combine(inputs.triggerSatisfied, inputs.phase, store.selectedTarget) { _, _, _ -> }
                .collect { evaluateTrigger() }
        }
    }

    override suspend fun dispatch(command: AppCommand) {
        mutex.withLock {
            val participantId = participantId() ?: return@withLock
            if (command is AppCommand.CandidateSelected) {
                selectTarget(participantId, command)
            } else {
                transition(participantId) { s, c -> SessionMachine.onCommand(s, command, c) }
            }
        }
    }

    /**
     * 트리거를 다시 평가한다. 입력이 바뀔 때는 자동으로 호출되고, 거절 후 대기 시간이 지나는 것처럼
     * 입력이 바뀌지 않는 경우에는 센서 틱 같은 주기 작업이 호출한다.
     */
    suspend fun evaluateTrigger() {
        mutex.withLock {
            if (!inputs.triggerSatisfied.value) return@withLock
            val participantId = participantId() ?: return@withLock
            transition(participantId) { s, c -> SessionMachine.onTrigger(s, c) }
        }
    }

    /** 화면 꺼짐이 30분 지속됐을 때 호출한다(화면 켜짐·꺼짐 감지는 다음 작업). */
    suspend fun closeByScreenOffTimeout() {
        mutex.withLock {
            val participantId = participantId() ?: return@withLock
            transition(participantId) { s, _ -> SessionMachine.onScreenOffTimeout(s) }
        }
    }

    /** 새 날이 시작될 때 호출해 당일 취소·종료된 세션을 비운다(날짜 경계 정의는 다음 작업). */
    suspend fun resetForNewDay() {
        mutex.withLock { machine.value = SessionMachine.resetForNewDay(machine.value) }
    }

    private suspend fun participantId(): String? = settings.settings.first().participantId

    private suspend fun transition(
        participantId: String,
        decide: (MachineState, MachineContext) -> Transition?
    ) {
        val context = MachineContext(
            nowUtc = clock.nowUtc(),
            nowMonotonicMs = clock.elapsedMs(),
            phase = inputs.phase.value,
            targetCandidateId = store.currentSelectedTarget()?.candidateId,
            newId = ids::newId
        )
        val result = decide(machine.value, context) ?: return
        val events = result.events.map { it.toEntity(participantId, context.nowUtc) }
        // 저장이 성공한 뒤에만 상태를 발행해, 저장에 실패하면 상태와 기록이 어긋나지 않게 한다.
        store.saveTransition(result.toSessionEntity(participantId, context.nowUtc), events)
        machine.value = result.state
    }

    private suspend fun selectTarget(participantId: String, command: AppCommand.CandidateSelected) {
        val existing = store.currentSelectedTarget()
        // 기본 후보로 참여자가 직접 고른 선택을 덮어쓰지 않는다.
        if (!command.isExplicit && existing?.isExplicit == true) return

        val now = clock.nowUtc()
        val event = if (command.isExplicit) {
            EventEntity(
                eventId = ids.newId(),
                participantId = participantId,
                sessionId = null,
                eventType = EventType.POSTURE_SELECTED,
                occurredAt = now,
                payloadJson = buildJsonObject { put("candidate_id", command.candidateId) }.toString()
            )
        } else {
            null
        }
        store.saveSelectedTarget(
            participantId = participantId,
            target = TargetPosture(command.candidateId, command.gravity, command.isExplicit),
            savedAt = now,
            event = event
        )
    }

    private fun NewEvent.toEntity(participantId: String, occurredAt: String) = EventEntity(
        eventId = ids.newId(),
        participantId = participantId,
        sessionId = sessionId,
        eventType = type,
        occurredAt = occurredAt,
        payloadJson = payload.toString()
    )

    private fun Transition.toSessionEntity(participantId: String, now: String): SessionEntity? {
        val id = state.sessionId ?: return null
        val ended = state.session == SessionState.CANCELLED_TODAY || state.session == SessionState.CLOSED
        return SessionEntity(
            sessionId = id,
            participantId = participantId,
            state = state.session,
            interventionStage = state.stage,
            startedAt = state.startedAt ?: now,
            endedAt = if (ended) now else null,
            endReason = if (ended) endReason else null
        )
    }

    private companion object {
        val INITIAL_STATE = AppState(
            phase = null,
            home = HomeState.UNKNOWN,
            bed = BedState.UNKNOWN,
            gravity = null,
            triggerSatisfied = false,
            session = SessionState.IDLE,
            sessionId = null,
            selectedTarget = null
        )
    }
}
