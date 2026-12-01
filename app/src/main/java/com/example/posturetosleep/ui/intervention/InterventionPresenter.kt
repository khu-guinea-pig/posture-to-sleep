package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.ContentAxes
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.PostureCandidate
import java.time.ZonedDateTime

/** 한 프레임에 화면에 반영할 것. */
data class InterventionFrame(
    val effect: EffectState,
    /** 이번 프레임에 새로 띄울 목표 시각 안내. 없으면 null. */
    val guidance: String?
)

/**
 * B의 개입 화면 조립. A의 상태를 입력으로 받아 화면 효과·안내를 만들고, B가 보낼 명령을 [dispatch]로 넘긴다.
 * Android에 의존하지 않는 순수 로직이며 시각은 호출자가 넣는다(지속 시간은 단조 증가 시계 ms).
 *
 * 입력(일반 경로는 [com.example.posturetosleep.ui.session.AppCoreInterventionSource]가 채운다):
 * - 세션 상태·세션 ID: `AppState.session`, `AppState.sessionId` → [onSession]
 * - 이번 세션의 날짜가 붙은 목표 취침 시각: AppState에 없어 B가 수면 일정으로 정함 → [onSession]의 `sessionTarget`
 * - 현재 자세: `AppState.gravity`·화면 회전(회전 벡터는 계약에 없음) → [onPosture].
 *   영역(목표 안/밖)은 화면 내용 축으로 돌린 중력([ContentAxes])과 목표의 각도로 정한다([PostureZoneTracker], 15°·2초 윈도우).
 *   12-01: 3D 안내의 현재 자세·좌우·위아래 숫자도 같은 값(그 윈도우 이동평균)으로 [PostureJudge.judgeContent]가 만든다.
 *   각도를 직접 넣는 [onAngle]은 슬라이더 시험용이다.
 * - 목표 자세: `AppState.selectedTarget` → [setSelectedTarget](개발자 시험은 [setCandidateTarget])
 * - 화면 켜짐·꺼짐: `PowerManager.isInteractive` → [onScreen]
 *
 * 영역이 바뀌면 [onZoneChanged]에서 `StageChanged`를 보낸다(OUTSIDE = `GUIDING`, WITHIN = `OBSCURING`).
 * [보류 11-30] `TargetPostureHeld`(30초 유지)는 팀 합의 전까지 보내지 않는다.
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
    /** 마지막으로 윈도우에 넣은 입력(같은 센서값을 두 번 넣지 않으려고 참조로 비교한다). */
    private var lastSampleKey: Any? = null
    /** 직전 프레임의 영역(효과가 켜져 있을 때만). 바뀌면 [onZoneChanged]. */
    private var lastZone: PostureZone? = null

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
                guidance.clear()
            }
        }
    }


    /** 자세 입력이 없는 틱(센서값 없음). 판단 주기는 그대로 돌아 "끊김"을 알 수 있게 한다. */
    fun onNoPosture(nowMs: Long) {
        if (controller.session == SessionState.ACTIVE) controller.onGravity(null, nowMs)
    }

    /** [개발자 시험] 목표와의 각도(°)를 직접 넣는다(슬라이더). 효과가 켜져 있을 때만 반영된다. */
    fun onAngle(angleDegrees: Double?, nowMs: Long) = controller.onAngle(angleDegrees, nowMs)

    /**
     * 실제 판정 흐름.
     * - 영역: 기기 축 중력(회전 행렬만 있으면 거기서 구함)을 화면 내용 축으로 돌려 [InterventionEffectController.onGravity]에
     *   넣는다. 후보의 대표 벡터도 같은 축으로 저장된 샘플에서 나오므로, 같은 몸 자세면 세로·가로와 관계없이 맞는다.
     * - 3D 안내: [PostureJudge]의 판정(기존 좌표)을 돌려준다.
     * - PAUSED에서는 판정하지 않고 null(문서: 일시정지 중 수집·효과·판정 중단).
     * - ACTIVE가 아니면(세션 전 등) 화면 표시용으로 판정만 돌려주고 효과에는 넣지 않는다.
     * @return 3D 안내용 판정. 목표가 없거나 입력을 쓸 수 없으면 null
     */
    fun onPosture(input: PostureInput, nowMs: Long): Judgement? {
        lastInput = input
        val session = controller.session
        if (session == SessionState.PAUSED) return null
        if (anchorPending && session == SessionState.ACTIVE) anchorPending = !judge.anchorHead(input)
        if (session == SessionState.ACTIVE) {
            // 새 센서값일 때만 윈도우에 넣는다(타이머 횟수로 평균을 내지 않는다). 일반 경로는 A가 1초마다 바꾸는
            // `AppState.gravity` 객체, 개발자 센서는 이벤트마다 새로 만드는 회전 행렬이 바뀌면 새 값이다.
            val key: Any? = input.rotationMatrix ?: input.gravity
            val fresh = key != null && key !== lastSampleKey
            if (fresh) lastSampleKey = key
            val raw = if (fresh) input.gravity ?: input.rotationMatrix?.let { PostureJudge.gravityFromRotation(it) } else null
            controller.onGravity(raw?.let { ContentAxes.fromDevice(it, input.displayRotation) }, nowMs)
            // 12-01: 3D 안내도 영역 판정과 같은 값(최근 윈도우 이동평균)으로 그린다. 아직 평균이 없으면 지금 값.
            controller.tracker.window.mean()?.let { mean -> return judge.judgeContent(mean) }
        }
        return judge.judge(input)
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

    /**
     * 화면 켜짐·꺼짐. 세션 종료(30분) 판정은 A가 한다. 꺼진 동안의 자세는 판정에 쓰지 않고, 켜지면 빈 윈도우부터 다시 판정한다.
     * 화면 켜짐·꺼짐만으로 Pause/Resume 명령을 보내지 않는다.
     */
    fun onScreen(on: Boolean, @Suppress("UNUSED_PARAMETER") nowMs: Long) {
        if (on == screenOn) return
        screenOn = on
        if (!on) controller.onScreenOff() else controller.onScreenOn()
    }

    /** 다음 프레임. */
    fun frame(nowMs: Long): InterventionFrame {
        val active = controller.session == SessionState.ACTIVE
        val message = guidance.update(nowMs, visible = active && screenOn)
        val effect = controller.state()
        val zone = if (effect.effectsOn) effect.zone else null
        if (zone != lastZone) {
            lastZone = zone
            if (zone != null) onZoneChanged(zone)
        }
        return InterventionFrame(effect, message)
    }

    /**
     * 개입 중 영역이 정해지거나 바뀌었다(판단 전 → 영역, OUTSIDE ↔ WITHIN). 바뀐 영역에 맞는 단계로 `StageChanged`를
     * 보낸다. A는 `from`을 보지 않고 자기 단계와 `to`가 같으면 무시하므로, 처음 판단·재개 뒤에도 그대로 보내면 된다.
     */
    private fun onZoneChanged(to: PostureZone) {
        val stage = if (to == PostureZone.WITHIN) InterventionStage.OBSCURING else InterventionStage.GUIDING
        val other = if (stage == InterventionStage.OBSCURING) InterventionStage.GUIDING else InterventionStage.OBSCURING
        dispatch(AppCommand.StageChanged(other, stage))
    }

    /** 시작 확인 응답(알림 또는 앱 안 확인 UI). 재시도 타이머는 만들지 않는다(10분 재평가는 A). */
    fun respond(content: ConfirmationContent, accepted: Boolean) = dispatch(content.commandFor(accepted))

    /** 사용자가 누르는 제어. [문서] 화면 켜짐·꺼짐으로 이 명령을 만들지 않는다. */
    fun pause() = dispatch(AppCommand.Pause)
    fun resume() = dispatch(AppCommand.Resume)
    fun cancelToday() = dispatch(AppCommand.CancelToday)
}
