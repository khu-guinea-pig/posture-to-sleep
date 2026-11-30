package com.example.posturetosleep.core

import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.SessionEndReason
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 개입 알림을 거절한 뒤 트리거를 다시 평가하기까지의 대기 시간. */
internal const val DECLINE_RETRY_DELAY_MS = 10 * 60 * 1000L

/** `TARGET_POSTURE_HELD`의 `held_duration_ms`. 목표 자세를 30초 유지했을 때 B가 명령을 보낸다. */
internal const val TARGET_POSTURE_HOLD_MS = 30_000L

internal data class MachineState(
    val session: SessionState = SessionState.IDLE,
    /** 종료된 세션(`CANCELLED_TODAY`, `CLOSED`)도 새 날로 넘어가기 전까지 ID를 유지한다. */
    val sessionId: String? = null,
    val stage: InterventionStage = InterventionStage.GUIDING,
    val startedAt: String? = null,
    /** 종료된 세션(`CANCELLED_TODAY`, `CLOSED`)이 끝난 시각. 새 날로 넘어갔는지 판단하는 데 쓴다. */
    val endedAt: String? = null,
    /** 알림을 거절한 뒤 이 단조 시계 값 이후에 트리거를 다시 평가한다. */
    val retryNotBeforeMs: Long? = null
)

internal data class NewEvent(
    val type: EventType,
    val sessionId: String?,
    val payload: JsonObject = JsonObject(emptyMap())
)

internal data class Transition(
    val state: MachineState,
    val events: List<NewEvent>,
    /** 세션이 이 전이로 끝났을 때의 종료 이유. */
    val endReason: SessionEndReason? = null
)

internal class MachineContext(
    val nowUtc: String,
    val nowMonotonicMs: Long,
    val phase: ExperimentPhase?,
    /** 확정된 목표 자세의 후보 ID. 없으면 개입을 시작하지 않는다. */
    val targetCandidateId: String?,
    val newId: () -> String
)

/**
 * 세션 상태 전이 규칙(`docs/architecture.md` 5.2). 상태와 입력만 받아 새 상태와 기록할 이벤트를
 * 돌려주는 순수 로직이다. 허용되지 않은 입력은 null을 돌려주며 상태·이벤트를 바꾸지 않는다.
 */
internal object SessionMachine {

    /** 트리거 조건이 모두 충족된 상태에서 호출한다. */
    fun onTrigger(s: MachineState, c: MachineContext): Transition? {
        if (s.session != SessionState.IDLE) return null
        if (c.phase != ExperimentPhase.INTERVENING) return null
        if (c.targetCandidateId == null) return null
        val notBefore = s.retryNotBeforeMs
        if (notBefore != null && c.nowMonotonicMs < notBefore) return null
        return Transition(
            state = s.copy(session = SessionState.CONFIRMATION, retryNotBeforeMs = null),
            events = listOf(NewEvent(EventType.CONFIRMATION_SHOWN, sessionId = null))
        )
    }

    fun onCommand(s: MachineState, command: AppCommand, c: MachineContext): Transition? =
        when (command) {
            AppCommand.AcceptIntervention -> accept(s, c)
            AppCommand.DeclineIntervention -> decline(s, c)
            AppCommand.Pause -> pause(s)
            AppCommand.Resume -> resume(s)
            AppCommand.CancelToday -> cancelToday(s)
            is AppCommand.StageChanged -> stageChanged(s, command)
            AppCommand.TargetPostureHeld -> targetPostureHeld(s)
            // 세션과 무관하므로 AppCoreImpl이 직접 처리한다.
            is AppCommand.CandidateSelected -> null
        }

    /** 화면이 꺼진 채 30분이 지났을 때 호출한다. `ACTIVE`에서만 세션을 종료한다. */
    fun onScreenOffTimeout(s: MachineState): Transition? {
        if (s.session != SessionState.ACTIVE) return null
        return Transition(
            state = s.copy(session = SessionState.CLOSED),
            events = listOf(
                NewEvent(
                    EventType.SESSION_ENDED, s.sessionId,
                    payload("end_reason" to SessionEndReason.SCREEN_OFF_30_MIN.name)
                )
            ),
            endReason = SessionEndReason.SCREEN_OFF_30_MIN
        )
    }

    /**
     * 확인 알림을 놓친 채 트리거 조건이 풀렸을 때 `CONFIRMATION`을 `IDLE`로 해제한다. 사용자가 거절한 것이
     * 아니므로 이벤트를 기록하지 않고, 거절 후 대기(`retryNotBeforeMs`)도 걸지 않는다.
     */
    fun onConfirmationExpired(s: MachineState): Transition? {
        if (s.session != SessionState.CONFIRMATION) return null
        return Transition(state = s.copy(session = SessionState.IDLE), events = emptyList())
    }

    /** 종료된 세션을 비우고 새 날의 트리거를 받을 수 있게 한다. */
    fun resetForNewDay(s: MachineState): MachineState =
        if (s.session == SessionState.CANCELLED_TODAY || s.session == SessionState.CLOSED) {
            MachineState()
        } else {
            s
        }

    private fun accept(s: MachineState, c: MachineContext): Transition? {
        if (s.session != SessionState.CONFIRMATION) return null
        val target = c.targetCandidateId ?: return null
        val id = c.newId()
        return Transition(
            state = s.copy(
                session = SessionState.ACTIVE,
                sessionId = id,
                stage = InterventionStage.GUIDING,
                startedAt = c.nowUtc
            ),
            events = listOf(
                NewEvent(EventType.SESSION_STARTED, id),
                NewEvent(EventType.CONFIRMATION_RESPONDED, id, payload("response" to "ACCEPT")),
                NewEvent(EventType.INTERVENTION_STARTED, id, payload("target_candidate_id" to target))
            )
        )
    }

    private fun decline(s: MachineState, c: MachineContext): Transition? {
        if (s.session != SessionState.CONFIRMATION) return null
        return Transition(
            state = s.copy(
                session = SessionState.IDLE,
                sessionId = null,
                retryNotBeforeMs = c.nowMonotonicMs + DECLINE_RETRY_DELAY_MS
            ),
            events = listOf(
                NewEvent(EventType.CONFIRMATION_RESPONDED, sessionId = null, payload("response" to "DECLINE"))
            )
        )
    }

    private fun pause(s: MachineState): Transition? {
        if (s.session != SessionState.ACTIVE) return null
        return Transition(
            state = s.copy(session = SessionState.PAUSED),
            events = listOf(NewEvent(EventType.INTERVENTION_PAUSED, s.sessionId))
        )
    }

    private fun resume(s: MachineState): Transition? {
        if (s.session != SessionState.PAUSED) return null
        return Transition(
            state = s.copy(session = SessionState.ACTIVE),
            events = listOf(NewEvent(EventType.INTERVENTION_RESUMED, s.sessionId))
        )
    }

    private fun cancelToday(s: MachineState): Transition? {
        if (s.session != SessionState.ACTIVE && s.session != SessionState.PAUSED) return null
        return Transition(
            state = s.copy(session = SessionState.CANCELLED_TODAY),
            events = listOf(
                NewEvent(EventType.INTERVENTION_CANCELLED_TODAY, s.sessionId),
                NewEvent(
                    EventType.SESSION_ENDED, s.sessionId,
                    payload("end_reason" to SessionEndReason.CANCELLED_TODAY.name)
                )
            ),
            endReason = SessionEndReason.CANCELLED_TODAY
        )
    }

    private fun stageChanged(s: MachineState, command: AppCommand.StageChanged): Transition? {
        if (s.session != SessionState.ACTIVE) return null
        // B는 목표 안/밖이 바뀔 때마다 to만 정해 보낸다. from은 B가 A의 단계를 몰라 틀릴 수 있으므로
        // 검사하지 않고, 기록에는 A가 들고 있던 단계를 쓴다. 이미 그 단계면 중복이라 무시한다.
        if (command.to == s.stage) return null
        return Transition(
            state = s.copy(stage = command.to),
            events = listOf(
                NewEvent(
                    EventType.INTERVENTION_STAGE_CHANGED, s.sessionId,
                    payload("from_stage" to s.stage.name, "to_stage" to command.to.name)
                )
            )
        )
    }

    private fun targetPostureHeld(s: MachineState): Transition? {
        if (s.session != SessionState.ACTIVE) return null
        return Transition(
            state = s,
            events = listOf(
                NewEvent(
                    EventType.TARGET_POSTURE_HELD, s.sessionId,
                    buildJsonObject { put("held_duration_ms", TARGET_POSTURE_HOLD_MS) }
                )
            )
        )
    }

    private fun payload(vararg pairs: Pair<String, String>): JsonObject = buildJsonObject {
        pairs.forEach { (key, value) -> put(key, value) }
    }
}
