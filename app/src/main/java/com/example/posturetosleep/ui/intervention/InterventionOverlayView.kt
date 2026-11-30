package com.example.posturetosleep.ui.intervention

import android.content.Context
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * 오버레이 창 하나에 그리는 B의 화면 효과: 네 모서리 가림(검정·불투명 유리, [CornerMaskView]).
 * 목표 밖 상태의 3D 자세 안내([com.example.posturetosleep.ui.guide.PostureGuideView])도 host가 이 창에 붙인다.
 *
 * 같은 앱의 창이 여러 개 겹치면 터치 통과 판정에서 불투명도가 합산되므로 창은 하나만 쓴다.
 * 터치 통과 판정은 창의 `LayoutParams.alpha`로 하므로, 창 alpha를 [windowAlpha](0.8과 기기 한도 중 작은 값)로 두고
 * 가림의 픽셀 불투명도를 그 비율로 나눠 원하는 최종 불투명도를 만든다(최대는 창 alpha).
 *
 * 다른 앱 위 창으로 띄우는 코드는 [SystemOverlayWindow]. 앱 안 미리보기로 쓸 때는 [windowAlpha] = 1.
 * 블러 방식은 이 View가 아니라 [BlurCornerWindows]가 그린다.
 */
class InterventionOverlayView(context: Context, val windowAlpha: Float) : FrameLayout(context), OverlaySink {
    private val mask = CornerMaskView(context, windowAlpha)

    init {
        require(windowAlpha > 0f && windowAlpha <= 1f) { "windowAlpha must be in (0, 1]" }
        addView(mask, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
    }

    /** 검정·유리 가림을 그린다. null·블러·없음이면 지운다. */
    override fun renderMask(mask: MaskSettings?, keepWindow: Boolean) {
        this.mask.settings = mask?.takeIf { it.style == MaskStyle.BLACK || it.style == MaskStyle.FROSTED }
    }

    companion object {
        /** [기기 제약] 터치가 통과하는 창 불투명도 상한(대부분 기기 0.8). */
        const val WINDOW_ALPHA_LIMIT = 0.8f
    }
}
