package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.PostureCandidate
import java.time.ZonedDateTime

/** 한 프레임에 화면에 반영할 것. */
data class InterventionFrame(
    val effect: EffectState,
    /** 이번 프레임에 새로 띄울 목표 시각 안내. 없으면 null. */
    val guidance: String?,
    /** 화면을 다시 켠 직후 첫 프레임(꺼지기 직전 상태 복원)이면 true. */
    val restoredAfterScreenOn: Boolean
)

/**
 * B의 개입 화면 조립. A의 상태를 입력으로 받아 화면 효과·안내를 만들고, B가 보낼 명령을 [dispatch]로 넘긴다.
 * Android에 의존하지 않는 순수 로직이며 시각은 호출자가 넣는다(지속 시간은 단조 증가 시계 ms).
 *
 * 입력(일반 경로는 [com.example.posturetosleep.ui.session.AppCoreInterventionSource]가 채운다):
 * - 세션 상태·세션 ID: `AppState.session`, `AppState.sessionId` → [onSession]
 * - 이번 세션의 날짜가 붙은 목표 취침 시각: AppState에 없어 B가 수면 일정으로 정함 → [onSession]의 `sessionTarget`
 * - 현재 자세: `AppState.gravity`·화면 회전(회전 벡터는 계약에 없음) → [onPosture]([PostureJudge]로 판정).
 *   판정값을 직접 넣는 기존 경로 [onDeviation]도 그대로 쓸 수 있다(슬라이더 시험).
 * - 목표 자세: `AppState.selectedTarget` → [setSelectedTarget](개발자 시험은 [setCandidateTarget])
 * - 30초 유지 완료 신호: B의 [com.example.posturetosleep.ui.session.HoldTracker] → [onHoldCompleted]
 * - 화면 켜짐·꺼짐: `PowerManager.isInteractive` → [onScreen]
 */
class InterventionPresenter(
    val controller: InterventionEffectController = InterventionEffectController(),
    private val guidance: TargetTimeGuidance = TargetTimeGuidance(),
    /** 실제 판정 흐름의 자세 판정기(높은 베개 대응). 머리 방향은 수락·재개 때 이 presenter가 고정한다. */
    val judge: PostureJudge = PostureJudge(),
    private val dispatch: (AppCommand) -> Unit
) {
    /** 직전 [onSession]의 세션 상태. 수락(→ ACTIVE)·재개(PAUSED → ACTIVE) 전이를 찾는 데 쓴다. */
    private var lastSession: SessionState? = null
    /** 가장 최근 [onPosture] 입력. 수락·재개 순간의 머리 방향 고정에 쓴다. */
    private var lastInput: PostureInput? = null
    /** 수락·재개 때 입력이 아직 없었으면 다음 [onPosture]에서 머리 방향을 고정한다. */
    private var anchorPending = false
    var sessionTarget: ZonedDateTime? = null
        private set
    var screenOn: Boolean = true
        private set
    private var sessionId: String? = null
    private var pendingRestore: EffectState? = null

    /**
     * A가 발행한 세션 상태를 반영한다.
     * @param sessionTarget 이번 세션의 날짜가 붙은 목표 취침 시각. [B 제안] 세션이 시작될 때 정하고
     *   진행 중에는 바꾸지 않는다(진행 중 설정 변경 정책은 A와 확인 필요).
     */
    fun onSession(state: SessionState, sessionId: String?, sessionTarget: ZonedDateTime?, nowMs: Long, nowWall: ZonedDateTime) {
        controller.onSessionChanged(state)
        val previous = lastSession
        lastSession = state
        if (state == SessionState.ACTIVE && previous != SessionState.ACTIVE) {
            // [B 제안·확정 11-29] 수락(→ ACTIVE)과 재개(PAUSED → ACTIVE) 때 지금 회전 상태로 머리 방향을 다시 고정한다.
            // 명령(AcceptIntervention·Resume)이 아니라 A가 발행한 상태 전이로 판단한다(허용되지 않은 명령은 상태를 바꾸지 않으므로).
            anchorPending = !judge.anchorHead(lastInput)
        } else if (state != SessionState.ACTIVE && state != SessionState.PAUSED) {
            // 세션 밖(IDLE·CONFIRMATION·CANCELLED_TODAY·CLOSED): 고정한 머리 방향을 버린다. PAUSED는 재개 때 다시 고정.
            // 단, 개발자 시험 목표는 저장 순간의 머리 방향을 함께 쓰므로 세션 시작 전에는 지우지 않는다.
            if (previous == SessionState.ACTIVE || previous == SessionState.PAUSED) judge.clearHead()
            anchorPending = false
        }
        when (state) {
            SessionState.ACTIVE, SessionState.PAUSED -> {
                if (sessionId != this.sessionId) {
                    this.sessionId = sessionId
                    this.sessionTarget = sessionTarget
                    sessionTarget?.let { guidance.startSession(sessionId, TargetTimeGuidance.toMonotonic(it, nowWall, nowMs)) }
                }
            }
            else -> {
                // [문서] CLOSED(화면 꺼짐 30분)·CANCELLED_TODAY·IDLE: 화면 효과와 보류된 안내를 해제한다.
                this.sessionId = null
                this.sessionTarget = null
                pendingRestore = null
                guidance.clear()
            }
        }
        // [main 기준·US-07] 2단계에서 재개하면 단계는 그대로, 가림은 재개 시각부터 목표 취침 시각까지 0%부터 다시.
        if (previous == SessionState.PAUSED && state == SessionState.ACTIVE) {
            this.sessionTarget?.let { controller.restartObscuring(nowMs, ObscureSchedule.durationMs(nowWall, it)) }
        }
    }


    /**
     * [PostureDeviation] 판정값(20 = 경계). 채도([SaturationCurve])와 단계식 알림([PostureAlertTracker])을 함께 계산한다.
     * @param nowMs 단계 판정 지연(0.5초)을 재는 단조 증가 시계 값
     */
    fun onDeviation(equivalentDegrees: Double?, nowMs: Long) = controller.onDeviation(equivalentDegrees, nowMs)

    /**
     * A의 30초 유지 완료 신호. 1단계였다면 2단계를 시작하고 명령을 보낸다.
     * [A와 확인] 기록 순서 제안: `TargetPostureHeld` → `StageChanged(GUIDING → OBSCURING)` 각 한 번.
     * @return 2단계가 시작됐으면 true
     */
    fun onHoldCompleted(nowMs: Long, nowWall: ZonedDateTime): Boolean {
        val target = sessionTarget
        val duration = target?.let { ObscureSchedule.durationMs(nowWall, it) }
            ?: return false // 목표 시각을 모르면 가림을 시작하지 않는다(실연동 시 A가 반드시 제공)
        if (!controller.onHoldCompleted(nowMs, duration)) return false
        dispatch(AppCommand.TargetPostureHeld)
        dispatch(AppCommand.StageChanged(InterventionStage.GUIDING, InterventionStage.OBSCURING))
        return true
    }

    /**
     * 화면 켜짐·꺼짐. 세션 종료(30분) 판정은 A가 한다. B는 꺼질 때 상태를 기억하고, 켜지면 첫 프레임을 복원한다.
     * 화면 켜짐·꺼짐만으로 Pause/Resume 명령을 보내지 않는다.
     */
    /**
     * 실제 판정 흐름: 센서 입력을 [PostureJudge]로 판정해 [onDeviation]에 넣는다.
     * - PAUSED에서는 판정하지 않고 null(문서: 일시정지 중 수집·효과·판정 중단).
     * - ACTIVE가 아니면(세션 전 등) 화면 표시용으로 판정만 돌려주고 효과에는 넣지 않는다.
     * @return 이번 판정. 목표가 없거나 입력을 쓸 수 없으면 null
     */
    fun onPosture(input: PostureInput, nowMs: Long): Judgement? {
        lastInput = input
        val session = controller.session
        if (session == SessionState.PAUSED) return null
        if (anchorPending && session == SessionState.ACTIVE) anchorPending = !judge.anchorHead(input)
        val result = judge.judge(input)
        if (session == SessionState.ACTIVE) onDeviation(result?.result?.equivalentDegrees, nowMs)
        return result
    }

    /**
     * 실제 흐름의 목표 설정: 선택한 후보의 대표 중력을 그대로 쓴다([TargetSource.CANDIDATE]).
     * 진행 중(목표 잠금)이면 바꾸지 않고 false.
     */
    fun setCandidateTarget(candidate: PostureCandidate): Boolean =
        setSelectedTarget(candidate.candidateId, candidate.representativeGravity)

    /** 실제 흐름의 목표(main `AppState.selectedTarget`). 진행 중(목표 잠금)이면 바꾸지 않고 false. */
    fun setSelectedTarget(candidateId: String, gravity: GravityVector): Boolean {
        if (!controller.setTarget(gravity)) return false
        judge.setTarget(candidateId, gravity)
        return true
    }

    /**
     * [개발자 모드 전용] 지금 센서 자세를 시험 목표로 저장한다([TargetSource.DEV_SENSOR_CAPTURE]).
     * 기존 시험 동작처럼 세션 상태와 관계없이 저장한다. 실제 후보 선택과는 별개다.
     */
    fun captureDevTarget(input: PostureInput): Boolean {
        lastInput = input
        return judge.captureCurrentAsTarget(input)
    }

    fun onScreen(on: Boolean, nowMs: Long) {
        if (on == screenOn) return
        screenOn = on
        if (!on) controller.onScreenOff(nowMs) else pendingRestore = controller.onScreenOn(nowMs)
    }

    /** 다음 프레임. */
    fun frame(nowMs: Long): InterventionFrame {
        val active = controller.session == SessionState.ACTIVE
        val message = guidance.update(nowMs, visible = active && screenOn)
        val restore = pendingRestore
        pendingRestore = null
        return if (restore != null) InterventionFrame(restore, message, restoredAfterScreenOn = true)
        else InterventionFrame(controller.stateAt(nowMs), message, restoredAfterScreenOn = false)
    }

    /** 시작 확인 응답(알림 또는 앱 안 확인 UI). 재시도 타이머는 만들지 않는다(10분 재평가는 A). */
    fun respond(content: ConfirmationContent, accepted: Boolean) = dispatch(content.commandFor(accepted))

    /** 사용자가 누르는 제어. [문서] 화면 켜짐·꺼짐으로 이 명령을 만들지 않는다. */
    fun pause() = dispatch(AppCommand.Pause)
    fun resume() = dispatch(AppCommand.Resume)
    fun cancelToday() = dispatch(AppCommand.CancelToday)
}
