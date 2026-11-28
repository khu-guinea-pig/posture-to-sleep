package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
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
 * 입력 연결 지점(실연동 시 A가 제공해야 하는 것):
 * - 세션 상태·세션 ID: `AppState.session`, `AppState.sessionId` → [onSession]
 * - 이번 세션의 날짜가 붙은 목표 취침 시각: AppState에 없음 → [onSession]의 `sessionTarget`
 * - 현재 자세(판정값): `AppState.gravity` + 회전 벡터(규약 변경 필요) → [onDeviation]
 * - 30초 유지 완료 신호: AppState에 없음 → [onHoldCompleted]
 * - 화면 켜짐·꺼짐: AppState에 없음 → [onScreen]
 */
class InterventionPresenter(
    val controller: InterventionEffectController = InterventionEffectController(),
    private val guidance: TargetTimeGuidance = TargetTimeGuidance(),
    private val dispatch: (AppCommand) -> Unit
) {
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
