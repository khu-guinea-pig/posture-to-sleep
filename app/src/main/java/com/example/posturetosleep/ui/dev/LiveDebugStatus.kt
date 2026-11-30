package com.example.posturetosleep.ui.dev

import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.trigger.TriggerEvaluator
import com.example.posturetosleep.trigger.TriggerStatus
import com.example.posturetosleep.ui.home.DebugStatusSource
import com.example.posturetosleep.ui.session.HoldStatus
import java.util.Locale
import kotlin.math.roundToInt

/**
 * [개발자 모드 전용] 지금 값. main 값은 읽기만 한다(`AppState`, 수집 서비스 진단 `DeviceInputs`).
 * 화면을 열 때의 값이며, 실제 사용자 흐름에는 아무 영향이 없다. 값이 없으면 null(화면은 "값 없음").
 */
class LiveDebugStatus(
    private val state: () -> AppState,
    /** 수집 서비스가 돌고 있는지(`DeviceInputs.diagnostics.running`). */
    private val collecting: () -> Boolean,
    private val trigger: () -> TriggerStatus,
    private val hold: () -> HoldStatus,
    /** B 판정값(20 = 경계). 판정이 없으면 null. */
    private val deviation: () -> Double?,
    /** 가림 진행률(0~1). 개입 화면이 아니면 null. */
    private val obscure: () -> Double?
) : DebugStatusSource {

    override fun appState(): String = DebugStatusFormat.appState(state())

    override fun triggerConditions(): String = DebugStatusFormat.trigger(collecting(), trigger())

    override fun illuminanceMedian10s(): String? =
        trigger().medianLux?.takeIf { collecting() }?.let { String.format(Locale.US, "%.1f lux", it) }

    override fun postureAngleDiff(): String? =
        deviation()?.let { String.format(Locale.US, "판정값 %.1f (경계 20)", it) }

    override fun holdTimer30s(): String? = DebugStatusFormat.hold(hold())

    override fun obscureProgress(): String? = obscure()?.let { "${(it.coerceIn(0.0, 1.0) * 100).roundToInt()}%" }
}

/** 개발자 모드 상태 문구(순수 로직, 단위 시험 대상). */
object DebugStatusFormat {
    fun appState(s: AppState): String {
        val target = s.selectedTarget?.let { if (it.isExplicit) "직접 선택" else "자동 선택" } ?: "없음"
        return "단계 ${s.phase ?: "없음"} · 세션 ${s.session} · 집 ${s.home} · 침대 ${s.bed} · 목표 $target"
    }

    fun trigger(collecting: Boolean, t: TriggerStatus): String {
        if (!collecting) return "수집 서비스 꺼짐"
        val seconds = "${t.accumulatedMs / 1000}s / ${TriggerEvaluator.REQUIRED_MS / 1000}s"
        return if (t.satisfied) "충족 ($seconds)" else "미충족 ($seconds) · ${t.blocked?.label ?: "누적 중"}"
    }

    fun hold(h: HoldStatus): String? = when (h) {
        HoldStatus.NotConnected -> null
        HoldStatus.Completed -> "완료"
        is HoldStatus.Progress -> String.format(Locale.US, "%.1fs / %ds", h.elapsedMs / 1000.0, h.requiredMs / 1000)
    }
}
