package com.example.posturetosleep.ui.session

import com.example.posturetosleep.core.InterventionStage
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.intervention.ConfirmationContent
import com.example.posturetosleep.ui.intervention.EffectState
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.ceil

/** 30초 유지 링 표시. [progress]가 null이면 진행을 그리지 않는다(연결 전). */
data class HoldRing(val progress: Float?, val value: String, val label: String)

/** 개입 화면에 보여 줄 것(5단계, 레퍼런스 9~11번). Android 의존 없음. */
sealed interface InterventionView {
    /** 아무것도 띄우지 않는다(연결 전·IDLE·종료 확인 후). */
    data object None : InterventionView

    /** 화면 9: 시작 확인. 버튼은 수락·거절 둘뿐(세션이 없으므로 일시정지·취소 없음, 문서 5.2). */
    data class Confirm(
        val question: String,
        val notice: String?,
        /** 예: "목표 취침 23:30 · 지금은 취침 판단 시간이에요". 일정이 없으면 null. */
        val targetLine: String?,
        val acceptLabel: String = UiText.ACCEPT,
        val declineLabel: String = UiText.DECLINE,
        val declineNote: String = UiText.DECLINE_NOTE
    ) : InterventionView

    /** 화면 10·11과 일시정지. */
    data class Running(
        val stage: InterventionStage,
        val paused: Boolean,
        val title: String,
        val subtitle: String,
        /** 목표 자세가 없어(후보 연결 전) 효과를 걸지 못하는 중. */
        val targetMissing: Boolean,
        /** 실제로 화면에 건 채도(%). */
        val saturationPercent: Int,
        val obscurePercent: Int,
        /** 목표 시각까지 남은 시간("00:27:36"). 세션 목표를 모르면 null. */
        val remaining: String?,
        val ring: HoldRing,
        val showGuide: Boolean
    ) : InterventionView

    /** 세션 종료(오늘 취소·화면 꺼짐 30분). "확인"을 누를 때까지 한 번 보여 준다. */
    data class Ended(val session: SessionState, val title: String, val body: String, val key: String) : InterventionView
}

object UiText {
    const val ACCEPT = "개입 시작하기"
    const val DECLINE = "나중에 할게요"
    const val DECLINE_NOTE = "10분 뒤 다시 물어볼게요"
    const val TEST_BANNER = "시험 흐름 · 기록·서버 저장 안 함"
    const val HOLD_NOT_CONNECTED = "유지 판정 연결 전"
    const val TARGET_MISSING = "목표 자세 연결 전이라 안내와 효과를 걸지 않아요."
}

/** 입력 한 묶음. 모두 호출자가 넣는다(시각 포함). */
data class InterventionUiInput(
    val session: SessionState,
    val sessionId: String?,
    val effect: EffectState,
    /** 실제로 건 채도(1.0 원래 색 ~ 0.0 흑백, `InterventionRenderer.targetSaturation`). */
    val appliedSaturation: Double,
    val sessionTarget: ZonedDateTime?,
    val hold: HoldStatus,
    val hasTarget: Boolean,
    val now: ZonedDateTime,
    val confirmation: ConfirmationContent?,
    /** 확인 시트에 보여 줄 이번 구간의 목표 취침 시각(기기 수면 일정). */
    val windowTarget: ZonedDateTime?,
    /** 사용자가 이미 "확인"을 누른 종료 화면 키. */
    val acknowledgedEnd: String?
)

object InterventionUiModel {
    private val HM = DateTimeFormatter.ofPattern("HH:mm", Locale.KOREAN)

    fun view(i: InterventionUiInput): InterventionView = when (i.session) {
        SessionState.IDLE -> InterventionView.None
        SessionState.CONFIRMATION -> confirm(i)
        SessionState.ACTIVE, SessionState.PAUSED -> running(i)
        SessionState.CANCELLED_TODAY, SessionState.CLOSED -> ended(i)
    }

    private fun confirm(i: InterventionUiInput): InterventionView {
        val c = i.confirmation ?: return InterventionView.None
        return InterventionView.Confirm(
            question = c.question,
            notice = c.notice,
            targetLine = i.windowTarget?.let { "목표 취침 ${it.format(HM)}까지 화면을 점진적으로 가려요." }
        )
    }

    private fun running(i: InterventionUiInput): InterventionView {
        val paused = i.session == SessionState.PAUSED
        val stage = if (paused) InterventionStage.GUIDING else i.effect.stage
        val (title, subtitle) = when {
            paused -> "일시정지 중" to "판정과 화면 가림이 멈췄어요. 다시 시작하면 유지 시간과 가림이 처음부터 시작돼요."
            !i.hasTarget -> "1단계 자세 유도" to UiText.TARGET_MISSING
            stage == InterventionStage.OBSCURING -> "2단계 화면 가림" to "목표 시간까지 화면이 점진적으로 가려져요."
            else -> "1단계 자세 유도" to "목표 자세를 30초 유지해 주세요."
        }
        return InterventionView.Running(
            stage = stage,
            paused = paused,
            title = title,
            subtitle = subtitle,
            targetMissing = !i.hasTarget,
            saturationPercent = if (paused) 100 else percent(i.appliedSaturation),
            obscurePercent = if (paused) 0 else percent(i.effect.obscureProgress),
            remaining = i.sessionTarget?.let { remaining(i.now, it) },
            ring = if (paused) HoldRing(0f, "--", "일시정지") else ring(i.hold),
            // 1단계(유도)와 2단계(가림) 모두 자세 안내를 보여 준다(11-30 요청). 2단계에서도 자세 판정·흑백은 계속된다.
            showGuide = !paused && i.hasTarget
        )
    }

    private fun ended(i: InterventionUiInput): InterventionView {
        val key = "${i.session}:${i.sessionId ?: "-"}"
        if (key == i.acknowledgedEnd) return InterventionView.None
        return if (i.session == SessionState.CANCELLED_TODAY) InterventionView.Ended(i.session,
            "오늘 개입을 취소했어요", "오늘은 더 이상 자세 유도와 화면 가림을 하지 않아요. 내일 다시 시작해요.", key)
        else InterventionView.Ended(i.session,
            "오늘 개입을 마쳤어요", "화면이 30분 동안 꺼져 있어 이번 개입을 끝냈어요.", key)
    }

    /** A가 준 유지 상태만 보여 준다. 연결 전이면 숫자를 만들지 않는다. */
    fun ring(h: HoldStatus): HoldRing = when (h) {
        HoldStatus.NotConnected -> HoldRing(null, "--", UiText.HOLD_NOT_CONNECTED)
        HoldStatus.Completed -> HoldRing(1f, "완료", "30초 유지")
        is HoldStatus.Progress -> {
            val req = h.requiredMs.coerceAtLeast(1L)
            val elapsed = h.elapsedMs.coerceIn(0L, req)
            val left = ceil((req - elapsed) / 1000.0).toLong()
            HoldRing(elapsed.toFloat() / req, String.format(Locale.US, "00:%02d", left), "30초 유지")
        }
    }

    /** 목표 시각까지 남은 시간 "HH:mm:ss". 지났으면 "00:00:00". */
    fun remaining(now: ZonedDateTime, target: ZonedDateTime): String {
        val d = Duration.between(now, target)
        val s = if (d.isNegative) 0L else d.seconds
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun percent(v: Double) = (v.coerceIn(0.0, 1.0) * 100).let { Math.round(it).toInt() }
}
