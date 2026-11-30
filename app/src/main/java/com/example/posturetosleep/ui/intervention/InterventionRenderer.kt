package com.example.posturetosleep.ui.intervention

/**
 * 한 프레임의 [EffectState]를 실제 화면 효과로 내보내는 곳. 계산은 하지 않는다.
 *
 * - 흑백: [GrayscaleOutput]. 단계식(켜짐/꺼짐)이면 [AlertLevel.GRAYSCALE]일 때만 흑백.
 * - 테두리: [AlertLevel.WARNING] 이상일 때 ([InterventionOverlayView]의 2색 테두리)
 * - 점진적 가림: [EffectState.obscureProgress]
 *
 * 출력 대상은 부르는 쪽이 고른다. 일반 개입 층은 휴대폰 전체 출력([PreferSystemOverlay]·[PreferSystemGrayscale]:
 * 권한이 있으면 다른 앱 위 창·휴대폰 기본 흑백, 없으면 앱 안 미리보기), 개발자 시험은 앱 안 미리보기만 쓴다.
 *
 * [연결 지점] 다른 액션을 추가할 때는 [EffectState]에 값을 넣고 여기에서 출력을 하나 더 내보낸다.
 */
class InterventionRenderer(
    private val grayscale: GrayscaleOutput,
    private val overlay: OverlaySink?
) {
    /** 흑백을 실제로 걸 수 있는지(권한). 화면 안내용. */
    val grayscaleAvailable: Boolean get() = grayscale.isAvailable()

    /** 이 상태에서 화면에 걸 채도(1.0 원래 색 ~ 0.0 흑백). 미리보기도 같은 값을 쓴다. */
    fun targetSaturation(state: EffectState): Double =
        GrayscaleRequest.from(state, state.level).targetSaturation(grayscale.supportsGradual)

    fun render(state: EffectState) {
        grayscale.apply(GrayscaleRequest.from(state, state.level))
        val on = state.effectsOn
        overlay?.renderRaw(
            washAlpha = 0.0, // 15~20° 중간 회색 막은 쓰지 않음(시험 결과). AlertConfig.midWashMaxAlpha로 다시 켤 수 있다.
            tone = GrayTone.DARK,
            obscureProgress = if (on) state.obscureProgress else 0.0,
            showBorder = on && state.level >= AlertLevel.WARNING
        )
    }

    /** 효과를 모두 내리고 원래 색으로 되돌린다. 화면을 떠날 때·세션이 끝날 때 부른다. */
    fun release() {
        grayscale.restore()
        overlay?.renderRaw(washAlpha = 0.0, tone = GrayTone.DARK, obscureProgress = 0.0, showBorder = false)
    }
}
