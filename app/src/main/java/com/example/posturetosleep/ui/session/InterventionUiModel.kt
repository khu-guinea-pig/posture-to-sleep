package com.example.posturetosleep.ui.session

import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.intervention.ConfirmationContent
import com.example.posturetosleep.ui.intervention.EffectState
import com.example.posturetosleep.ui.intervention.PostureZone
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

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

    /** 개입 중(목표 밖·목표 안)과 일시정지. */
    data class Running(
        /** 지금 자세 영역. 처음 윈도우(판단 전)·일시정지 중이면 null. */
        val zone: PostureZone?,
        val paused: Boolean,
        val title: String,
        val subtitle: String,
        /** 목표 자세가 없어(후보 연결 전) 효과를 걸지 못하는 중. */
        val targetMissing: Boolean,
        /** 실제로 화면에 건 채도(%). */
        val saturationPercent: Int,
        /** 목표 시각까지 남은 시간("00:27:36"). 세션 목표를 모르면 null. */
        val remaining: String?,
        /** 3D 자세 안내를 보여 줄지(목표 밖일 때만). */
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
    const val TARGET_MISSING = "목표 자세 연결 전이라 안내와 효과를 걸지 않아요."
    /** 개입 시작 알림의 효과 설명(12-01 사용자 확정 문구). */
    const val INTERVENTION_EFFECT = "목표 자세에서 벗어나면 화면이 흑백으로 바뀌고 자세 안내가 나와요. 목표 자세일 때는 화면을 살짝 가려요."
}

/** 입력 한 묶음. 모두 호출자가 넣는다(시각 포함). */
data class InterventionUiInput(
    val session: SessionState,
    val sessionId: String?,
    val effect: EffectState,
    /** 실제로 건 채도(1.0 원래 색 ~ 0.0 흑백, `InterventionRenderer.targetSaturation`). */
    val appliedSaturation: Double,
    val sessionTarget: ZonedDateTime?,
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
            targetLine = i.windowTarget?.let { "목표 취침 ${it.format(HM)} · ${UiText.INTERVENTION_EFFECT}" }
        )
    }

    private fun running(i: InterventionUiInput): InterventionView {
        val paused = i.session == SessionState.PAUSED
        val zone = if (paused || !i.effect.effectsOn) null else i.effect.zone
        val (title, subtitle) = when {
            paused -> "일시정지 중" to "자세 판정과 화면 효과가 멈췄어요. 다시 시작하면 지금 자세부터 다시 판단해요."
            !i.hasTarget -> "목표 자세로 안내" to UiText.TARGET_MISSING
            zone == PostureZone.WITHIN -> "목표 자세예요" to "이 자세를 유지해 주세요. 화면을 살짝 가려요."
            zone == PostureZone.OUTSIDE -> "목표 자세로 바꿔 주세요" to "목표 자세가 되면 화면 색이 돌아와요."
            else -> "자세를 확인하고 있어요" to "잠시 자세를 살펴본 뒤 화면 효과를 시작해요."
        }
        return InterventionView.Running(
            zone = zone,
            paused = paused,
            title = title,
            subtitle = subtitle,
            targetMissing = !i.hasTarget,
            saturationPercent = if (paused) 100 else percent(i.appliedSaturation),
            remaining = i.sessionTarget?.let { remaining(i.now, it) },
            // 12-01 결정: 3D 자세 안내는 목표 밖(흑백)이라고 판단했을 때만. 판단 전·목표 안에서는 보이지 않는다.
            // 다른 앱 위 3D 팝업도 같은 조건이다(InterventionHost.wantsAlertGuide).
            showGuide = !paused && i.hasTarget && zone == PostureZone.OUTSIDE
        )
    }

    private fun ended(i: InterventionUiInput): InterventionView {
        val key = "${i.session}:${i.sessionId ?: "-"}"
        if (key == i.acknowledgedEnd) return InterventionView.None
        return if (i.session == SessionState.CANCELLED_TODAY) InterventionView.Ended(i.session,
            "오늘 개입을 취소했어요", "오늘은 더 이상 자세 안내와 화면 효과를 하지 않아요. 내일 다시 시작해요.", key)
        else InterventionView.Ended(i.session,
            "오늘 개입을 마쳤어요", "화면이 30분 동안 꺼져 있어 이번 개입을 끝냈어요.", key)
    }

    /** 목표 시각까지 남은 시간 "HH:mm:ss". 지났으면 "00:00:00". */
    fun remaining(now: ZonedDateTime, target: ZonedDateTime): String {
        val d = Duration.between(now, target)
        val s = if (d.isNegative) 0L else d.seconds
        return String.format(Locale.US, "%02d:%02d:%02d", s / 3600, (s % 3600) / 60, s % 60)
    }

    private fun percent(v: Double) = (v.coerceIn(0.0, 1.0) * 100).let { Math.round(it).toInt() }
}
