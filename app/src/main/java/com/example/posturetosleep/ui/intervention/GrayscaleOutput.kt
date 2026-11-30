package com.example.posturetosleep.ui.intervention

/**
 * 흑백을 화면에 "실제로 거는 방법". 계산(자세 판정, 채도 곡선, 단계)과 분리해 둔다.
 *
 * 구현:
 * - [SystemGrayscaleOutput]: 휴대폰 기본 흑백(색 보정 → 흑백). 켜짐/꺼짐만 된다. 지금 쓰는 방식.
 * - Shizuku 채도(서서히 흑백): `cugee/posture-grayscale/shizuku` 브랜치의 `rig/ShizukuSaturation.kt`를
 *   이 인터페이스로 감싸서 추가한다. [supportsGradual] = true, [apply]에서 `cmd color_display
 *   set-saturation (targetSaturation × 100)`을 실행, [restore]에서 100으로 되돌린다.
 *   Shizuku 라이브러리(Gradle)와 provider(Manifest)가 필요하므로 팀 합의 후 넣는다.
 *
 * 바꿀 때는 이 인터페이스를 쓰는 쪽(출력 연결 지점)에서 구현만 바꿔 끼우면 된다.
 * 어떤 값을 걸지는 [GrayscaleRequest.targetSaturation]이 정한다(11-30부터 목표 밖 = 흑백, 목표 안 = 컬러).
 */
interface GrayscaleOutput {
    /** true면 채도를 0~1로 서서히 조절할 수 있고, false면 켜짐/꺼짐만 된다. */
    val supportsGradual: Boolean

    /** 지금 걸 수 있는 상태인지(권한·서비스). false면 [apply]는 아무것도 하지 않는다. */
    fun isAvailable(): Boolean

    /** 요청을 반영한다. 같은 값이 이미 적용돼 있으면 다시 쓰지 않아도 된다. */
    fun apply(request: GrayscaleRequest)

    /** 원래 색으로 되돌린다. 세션 종료·앱 시작(비정상 종료 복구) 때 부른다. */
    fun restore()
}

/** 한 시점에 화면에 걸어야 할 흑백. 순수 값. */
data class GrayscaleRequest(
    /** 세션이 ACTIVE이고 목표가 있어 효과를 적용하는 중인지([EffectState.effectsOn]). */
    val effectsOn: Boolean,
    /** 목표 자세 밖이라 흑백으로 바꿔야 하는지([EffectState.grayscale]). */
    val grayscale: Boolean
) {
    /**
     * 구현에 실제로 걸 채도(1.0 = 원래 색, 0.0 = 흑백). 11-30부터 켜짐/꺼짐만 쓴다(목표 밖 = 흑백, 목표 안 = 컬러).
     * [supportsGradual]은 구현 호환을 위해 받지만 결과에 영향을 주지 않는다.
     */
    @Suppress("UNUSED_PARAMETER")
    fun targetSaturation(supportsGradual: Boolean): Double = if (effectsOn && grayscale) 0.0 else 1.0

    companion object {
        val OFF = GrayscaleRequest(effectsOn = false, grayscale = false)
        fun from(state: EffectState) = GrayscaleRequest(state.effectsOn, state.grayscale)
    }
}
