package com.example.posturetosleep.core

import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.data.local.SessionEndReason
import com.example.posturetosleep.data.local.SessionEntity
import com.example.posturetosleep.data.local.UtcTime
import java.time.ZoneId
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
    private val ids: IdGenerator = UuidIdGenerator,
    /** 취침 구간("당일")의 시작을 계산할 때 쓰는 시간대. */
    private val zone: ZoneId = ZoneId.systemDefault()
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

    /**
     * 저장된 마지막 세션을 복구하고, 입력이 바뀔 때마다 트리거를 평가하기 시작한다. 진행 중(`ACTIVE`/`PAUSED`)
     * 세션뿐 아니라 당일 취소·종료된 세션도 복구하되, 이미 새 취침 구간으로 넘어갔으면 비운다.
     */
    suspend fun start() {
        mutex.withLock {
            store.loadLatestSession()?.let { last ->
                machine.value = MachineState(
                    session = last.state,
                    sessionId = last.sessionId,
                    stage = last.interventionStage,
                    startedAt = last.startedAt,
                    endedAt = last.endedAt
                )
            }
            clearIfNewDay()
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
        // 틱마다 불리므로, 평가할 필요가 없는 흔한 경우는 락을 잡기 전에 걸러낸다.
        val m = machine.value
        if (!inputs.triggerSatisfied.value || m.session != SessionState.IDLE) return
        if (m.retryNotBeforeMs?.let { clock.elapsedMs() < it } == true) return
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

    /** 확인 알림을 놓친 채 조건이 풀렸을 때 호출한다. `CONFIRMATION`일 때만 `IDLE`로 돌리고 이벤트는 기록하지 않는다. */
    suspend fun expireConfirmation() {
        mutex.withLock {
            val participantId = participantId() ?: return@withLock
            transition(participantId) { s, _ -> SessionMachine.onConfirmationExpired(s) }
        }
    }

    /** 당일 취소·종료된 세션을 무조건 비운다. 보통은 시점을 스스로 판단하는 [refreshDay]를 쓴다. */
    suspend fun resetForNewDay() {
        mutex.withLock { machine.value = SessionMachine.resetForNewDay(machine.value) }
    }

    /**
     * 당일 취소·종료된 세션이 이전 취침 구간의 것이면 비운다. "당일"은 취침 구간 하나이고 새 구간은 목표
     * 취침 시각 30분 전에 시작한다([SleepDay]). 틱마다 불러도 되도록 해당 상태가 아니면 바로 돌아온다.
     */
    suspend fun refreshDay() {
        if (!machine.value.isEnded()) return
        mutex.withLock { clearIfNewDay() }
    }

    /** 호출하는 쪽이 [mutex]를 잡고 있어야 한다. */
    private suspend fun clearIfNewDay() {
        val m = machine.value
        if (!m.isEnded()) return
        val endedAt = m.endedAt?.let(UtcTime::parse) ?: return
        val bedtime = settings.settings.first().targetBedtime ?: return
        val nowLocal = UtcTime.parse(clock.nowUtc()).atZone(zone).toLocalDateTime()
        val windowStart = SleepDay.currentWindowStart(nowLocal, bedtime).atZone(zone).toInstant()
        if (endedAt.isBefore(windowStart)) machine.value = SessionMachine.resetForNewDay(m)
    }

    private fun MachineState.isEnded() =
        session == SessionState.CANCELLED_TODAY || session == SessionState.CLOSED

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
        machine.value = if (result.state.isEnded()) result.state.copy(endedAt = context.nowUtc) else result.state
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
