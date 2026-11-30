package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.ui.settings.SleepWindow
import java.time.Duration
import java.time.ZonedDateTime

/** 개입 안내 문구. */
object InterventionMessages {
    /** 확인 알림(main strings.xml `confirmation_notification_title`)과 같은 문구(11-30 결정: main에 맞춤). */
    const val CONFIRM_QUESTION = "자세 가이드를 시작할까요?"
    const val ACCEPT_LABEL = "네, 시작할게요"
    const val DECLINE_LABEL = "아직 준비 중이에요"
    const val THIRTY_MIN_BEFORE = "목표 취침 시각 30분 전이에요."
    const val AT_TARGET = "목표 시간에 도달하였습니다"
    fun minutesAfterTarget(minutes: Long) = "목표 시간이 ${minutes}분 지났습니다"
}

/**
 * 시작 확인(1단계 시작 전) 내용. [문서] 시작 확인은 알림이다. 알림 표시·채널은 A가 관리하고,
 * B는 문구와 버튼이 보낼 명령을 준다. 앱 안의 확인 UI도 같은 내용과 명령을 쓴다.
 */
data class ConfirmationContent(
    val question: String,
    /** 30분 전 안내. 트리거가 정확히 그때 충족됐을 때만 있다. */
    val notice: String?,
    val acceptLabel: String,
    val declineLabel: String
) {
    /** 수락 → [AppCommand.AcceptIntervention], 거절 → [AppCommand.DeclineIntervention]. */
    fun commandFor(accepted: Boolean): AppCommand =
        if (accepted) AppCommand.AcceptIntervention else AppCommand.DeclineIntervention

    companion object {
        /**
         * [B 제안] "30분 전" 판단 허용 폭. A의 트리거 평가 주기를 모르므로 1분으로 둔다(A와 확인).
         */
        val THIRTY_MIN_NOTICE_TOLERANCE: Duration = Duration.ofMinutes(1)

        /**
         * @param window A가 이번 트리거 평가에 쓴 취침 구간
         * @param confirmationAt A가 `CONFIRMATION`을 발행한 시각
         * 30분 전 시점(트리거 평가 시작)에 조건까지 충족됐을 때만 본문에 30분 전 안내를 붙인다.
         * 늦게 충족되면 소급해서 붙이지 않는다. 안내만으로 세션을 시작하지 않는다.
         */
        fun build(window: SleepWindow?, confirmationAt: ZonedDateTime): ConfirmationContent {
            val atLeadTime = window != null &&
                !confirmationAt.isBefore(window.triggerStart) &&
                confirmationAt.isBefore(window.triggerStart.plus(THIRTY_MIN_NOTICE_TOLERANCE))
            return ConfirmationContent(
                question = InterventionMessages.CONFIRM_QUESTION,
                notice = if (atLeadTime) InterventionMessages.THIRTY_MIN_BEFORE else null,
                acceptLabel = InterventionMessages.ACCEPT_LABEL,
                declineLabel = InterventionMessages.DECLINE_LABEL
            )
        }
    }
}

/**
 * 목표 시각 안내(활성 세션 중): 목표 시각, +10분, +20분, +30분 … 순서로 한 번씩. 화면에는 토스트로 띄운다.
 * 순수 로직. 시각은 단조 증가 시계(ms)로 받는다.
 *
 * - 세션·시점별로 한 번만 표시한다.
 * - 화면이 꺼져 있거나 수동 일시정지 중(= [update]의 visible=false)에 지난 시점은 건너뛴다.
 *   다시 보일 때 놓친 안내를 한꺼번에 띄우지 않는다.
 * - 세션이 시작되기 전에 이미 지난 시점도 띄우지 않는다.
 * [연결 지점] 실제 백그라운드 표시(알림)는 A의 알림 경로에 의존한다. B는 문구와 표시 판단을 준다.
 */
class TargetTimeGuidance(private val intervalMs: Long = DEFAULT_INTERVAL_MS) {
    private var sessionId: String? = null
    private var targetAtMs: Long? = null
    private var handledThrough = -1L
    private var visibleSinceMs: Long? = null

    /** 새 세션이 시작되면(또는 목표가 정해지면) 부른다. 같은 세션 ID면 기록을 유지한다. */
    fun startSession(sessionId: String?, targetAtMs: Long) {
        if (sessionId != null && sessionId == this.sessionId && this.targetAtMs == targetAtMs) return
        this.sessionId = sessionId
        this.targetAtMs = targetAtMs
        handledThrough = -1L
        visibleSinceMs = null
    }

    /** 세션이 끝나면(CLOSED·CANCELLED_TODAY·IDLE) 보류된 안내를 버린다. */
    fun clear() {
        sessionId = null
        targetAtMs = null
        handledThrough = -1L
        visibleSinceMs = null
    }

    /**
     * @param visible ACTIVE이고 화면이 켜져 있으면 true
     * @return 지금 새로 표시할 안내 문구. 없으면 null.
     */
    fun update(nowMs: Long, visible: Boolean): String? {
        val target = targetAtMs ?: return null
        val latest = if (nowMs < target) -1L else (nowMs - target) / intervalMs
        if (!visible) {
            visibleSinceMs = null
            handledThrough = maxOf(handledThrough, latest) // 보이지 않는 동안 지난 시점은 건너뛴다
            return null
        }
        val since = visibleSinceMs ?: nowMs.also { visibleSinceMs = it }
        if (latest <= handledThrough) return null
        handledThrough = latest
        val due = target + latest * intervalMs
        // 보이기 시작하기 전에 이미 지난 시점이면(세션 시작 전·화면 꺼짐 중) 표시하지 않는다.
        if (due < since) return null
        return if (latest == 0L) InterventionMessages.AT_TARGET
        else InterventionMessages.minutesAfterTarget(latest * intervalMs / 60_000L)
    }

    companion object {
        /** 목표 이후 안내 간격 10분(11-30 요청 사양, 이전 20분). */
        const val DEFAULT_INTERVAL_MS = 10 * 60_000L

        /** 벽시계 목표 시각을 단조 증가 시계 값으로 바꾼다(한 번만 계산). */
        fun toMonotonic(target: ZonedDateTime, nowWall: ZonedDateTime, nowMs: Long): Long =
            nowMs + Duration.between(nowWall, target).toMillis()
    }
}
