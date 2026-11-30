package com.example.posturetosleep.ui.intervention

/**
 * 한 프레임의 [EffectState]를 실제 화면 효과로 내보내는 곳. 계산은 하지 않는다(11-30 개입 방식).
 *
 * - 목표 밖([EffectState.grayscale]): 흑백([GrayscaleOutput]). 3D 안내는 host가 띄운다. 모서리 가림 없음.
 * - 목표 안([EffectState.cornerMask]): 컬러 + 네 모서리 가림([OverlaySink], 방식·크기·강도 고정).
 *
 * 출력 대상은 부르는 쪽이 고른다. 일반 개입 층은 휴대폰 전체 출력([PreferSystemOverlay]·[PreferSystemGrayscale]:
 * 권한이 있으면 다른 앱 위 창·휴대폰 기본 흑백, 없으면 앱 안 미리보기), 개발자 시험은 앱 안 미리보기를 쓴다.
 *
 * @param mask 목표 안 상태에서 쓸 가림. 실제 개입은 [MaskSettings.REAL_INTERVENTION](고정), 개발자 시험은 시험 설정.
 */
class InterventionRenderer(
    private val grayscale: GrayscaleOutput,
    private val overlay: OverlaySink?,
    var mask: () -> MaskSettings = { MaskSettings.REAL_INTERVENTION }
) {
    /** 흑백을 실제로 걸 수 있는지(권한). 화면 안내용. */
    val grayscaleAvailable: Boolean get() = grayscale.isAvailable()

    /** 이 상태에서 화면에 걸 채도(1.0 원래 색 ~ 0.0 흑백). 미리보기도 같은 값을 쓴다. */
    fun targetSaturation(state: EffectState): Double =
        GrayscaleRequest.from(state).targetSaturation(grayscale.supportsGradual)

    /**
     * @param keepOverlayWindow 목표 밖 3D 안내를 다른 앱 위 창에 붙여 두는 중이면 true(가림이 없어도 창 유지).
     */
    fun render(state: EffectState, keepOverlayWindow: Boolean = false) {
        grayscale.apply(GrayscaleRequest.from(state))
        overlay?.renderMask(if (state.cornerMask) mask() else null, keepOverlayWindow)
    }

    /** 효과를 모두 내리고 원래 색으로 되돌린다. 화면을 떠날 때·세션이 끝날 때 부른다. */
    fun release() {
        grayscale.restore()
        overlay?.renderMask(null, keepWindow = false)
    }
}
