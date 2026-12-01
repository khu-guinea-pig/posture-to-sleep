package com.example.posturetosleep.ui.dev

import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.trigger.TriggerEvaluator
import com.example.posturetosleep.trigger.TriggerStatus
import com.example.posturetosleep.ui.home.DebugStatusSource
import com.example.posturetosleep.ui.intervention.EffectState
import com.example.posturetosleep.ui.intervention.MaskSettings
import com.example.posturetosleep.ui.intervention.PostureZone
import java.util.Locale

/**
 * [개발자 모드 전용] 지금 값. main 값은 읽기만 한다(`AppState`, 수집 서비스 진단 `DeviceInputs`).
 * 화면을 열 때의 값이며, 실제 사용자 흐름에는 아무 영향이 없다. 값이 없으면 null(화면은 "값 없음").
 */
class LiveDebugStatus(
    private val state: () -> AppState,
    /** 수집 서비스가 돌고 있는지(`DeviceInputs.diagnostics.running`). */
    private val collecting: () -> Boolean,
    private val trigger: () -> TriggerStatus,
    /** 일반 개입의 마지막 효과 상태(자세 영역·각도). 개입 화면이 없으면 null. */
    private val effect: () -> EffectState?,
    /** 실제 개입에 쓰는 가림 방식 이름. */
    private val mask: () -> String = { MaskSettings.REAL_INTERVENTION.style.label }
) : DebugStatusSource {

    override fun appState(): String = DebugStatusFormat.appState(state())

    override fun triggerConditions(): String = DebugStatusFormat.trigger(collecting(), trigger())

    override fun illuminanceMedian10s(): String? =
        trigger().medianLux?.takeIf { collecting() }?.let { String.format(Locale.US, "%.1f lux", it) }

    override fun postureAngleDiff(): String? =
        effect()?.angleDegrees?.let { String.format(Locale.US, "%.1f° (이동평균, %s)", it, com.example.posturetosleep.ui.intervention.ZoneThresholdSetting.label()) }

    override fun postureZone(): String? = effect()?.let { DebugStatusFormat.zone(it) }

    override fun maskStatus(): String = mask()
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

    /** 효과가 꺼져 있으면 null(화면은 "값 없음"). */
    fun zone(e: EffectState): String? {
        if (!e.effectsOn) return null
        val zone = when (e.zone) {
            PostureZone.WITHIN -> "목표 안(컬러·모서리 가림)"
            PostureZone.OUTSIDE -> "목표 밖(흑백·3D 안내)"
            null -> "판단 전"
        }
        return "$zone · ${e.status.label} · 최근 윈도우 샘플 ${e.samples}개"
    }
}
