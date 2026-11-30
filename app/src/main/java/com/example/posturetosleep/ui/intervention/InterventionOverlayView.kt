package com.example.posturetosleep.ui.intervention

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.RoundedCorner
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout

/**
 * 오버레이 창 하나에 그리는 B의 화면 효과 전체: 회색 막 + 네 모서리 가림 + (선택) 주황 테두리.
 *
 * 같은 앱의 창이 여러 개 겹치면 터치 통과 판정에서 불투명도가 합산되므로 창은 하나만 쓴다.
 * 터치 통과 판정은 창의 `LayoutParams.alpha`로만 하므로, 창 alpha를 [windowAlpha](0.8과 기기 한도 중
 * 작은 값)로 두고 각 층의 픽셀 불투명도를 그 비율로 나눠 원하는 최종 불투명도를 만든다.
 * - 회색 막: 최종 [GrayWash.alphaFor] (최대 0.8)
 * - 가림: 최종 최대 [OBSCURE_MAX_ALPHA] (0.5, 기존 시험값)
 * - 테두리: 픽셀 불투명 → 최종 [windowAlpha]
 *
 * 다른 앱 위 창으로 띄우는 코드는 [SystemOverlayWindow]. 앱 안 미리보기로 쓸 때는 [windowAlpha] = 1.
 */
class InterventionOverlayView(context: Context, private val windowAlpha: Float) : FrameLayout(context), OverlaySink {
    private val wash = GrayWashView(context)
    private val obscure = CornerObscureView(context)
    private val border = PostureBorderView(context)

    init {
        require(windowAlpha > 0f && windowAlpha <= 1f) { "windowAlpha must be in (0, 1]" }
        val match = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        addView(wash, ViewGroup.LayoutParams(match))
        addView(obscure, ViewGroup.LayoutParams(match))
        addView(border, ViewGroup.LayoutParams(match))
        obscure.alphaCap = (OBSCURE_MAX_ALPHA / windowAlpha).coerceAtMost(1f)
        border.visibility = View.GONE
    }

    /** 효과 상태를 반영한다. 무거운 계산은 값이 바뀔 때만 한다. */
    fun render(state: EffectState, washConfig: GrayWashConfig, showBorder: Boolean) {
        val on = state.effectsOn
        val washAlpha = if (on) GrayWash.alphaFor(state.saturation, washConfig) else 0.0
        wash.set(washConfig.tone, (washAlpha / windowAlpha).toFloat())
        obscure.progress = if (on) state.obscureProgress.toFloat() else 0f
        border.visibility = if (on && showBorder) View.VISIBLE else View.GONE
    }

    /**
     * 단계식 알림([PostureAlertTracker])용. 회색 막 최종 불투명도와 색, 가림 진행률, 테두리를 직접 넣는다.
     */
    override fun renderRaw(washAlpha: Double, tone: GrayTone, obscureProgress: Double, showBorder: Boolean) {
        wash.set(tone, (washAlpha / windowAlpha).toFloat())
        obscure.progress = obscureProgress.toFloat()
        border.visibility = if (showBorder) View.VISIBLE else View.GONE
    }

    /** 아무 효과도 없으면 창을 내려도 된다. */
    fun isEmpty(state: EffectState, washConfig: GrayWashConfig, showBorder: Boolean): Boolean =
        !state.effectsOn ||
            (GrayWash.alphaFor(state.saturation, washConfig) <= 0.0 && state.obscureProgress <= 0.0 && !showBorder)

    companion object {
        /** [시험값] 가림의 최종 최대 불투명도. */
        const val OBSCURE_MAX_ALPHA = 0.5f
        /** [기기 제약] 터치가 통과하는 창 불투명도 상한(대부분 기기 0.8). */
        const val WINDOW_ALPHA_LIMIT = 0.8f
    }
}

/** 화면 전체를 한 가지 회색으로 덮는 층. 불투명도만 바뀐다. */
class GrayWashView(context: Context) : View(context) {
    private var color = GrayTone.DARK.argbOpaque
    private var alpha01 = 0f

    fun set(tone: GrayTone, pixelAlpha: Float) {
        val a = pixelAlpha.coerceIn(0f, 1f)
        if (tone.argbOpaque == color && a == alpha01) return
        color = tone.argbOpaque
        alpha01 = a
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (alpha01 <= 0f) return
        val a = (alpha01 * 255 + 0.5f).toInt()
        canvas.drawColor((a shl 24) or (color and 0x00FFFFFF))
    }
}

/**
 * [시험안] 목표 자세에서 벗어났음을 알리는 테두리(경고 단계, 15~20°). 그라데이션 없는 2색 얇은 실선.
 * 11-28 사용자 피드백(주황이 튐)으로 차분한 밤 계열로 바꿨다: 바깥은 연한 남보라(periwinkle), 안쪽은 짙은 남색.
 * 흑백 단계에서는 밝은 회색·어두운 회색이 되어 밝은 화면·어두운 화면 모두에서 보인다.
 * 둥근 화면 모서리를 따라 그린다.
 */
class PostureBorderView(context: Context) : View(context) {
    private val density = resources.displayMetrics.density
    private val outerPx = 3f * density
    private val innerPx = 2f * density
    private val outer = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = outerPx
        color = ORANGE
    }
    private val inner = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = innerPx
        color = DARK
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val radius = rootWindowInsets
            ?.getRoundedCorner(RoundedCorner.POSITION_TOP_LEFT)?.radius?.toFloat() ?: 0f
        val o = outerPx / 2f
        val ro = (radius - o).coerceAtLeast(0f)
        canvas.drawRoundRect(o, o, width - o, height - o, ro, ro, outer)
        val i = outerPx + innerPx / 2f
        val ri = (radius - i).coerceAtLeast(0f)
        canvas.drawRoundRect(i, i, width - i, height - i, ri, ri, inner)
    }

    companion object {
        /** 바깥선: 연한 남보라(#A5B4EC). 이름은 호출 코드 호환을 위해 그대로 둔다. */
        const val ORANGE = 0xFFA5B4EC.toInt()
        /** 안쪽선: 짙은 남색(#3B4478). */
        const val DARK = 0xFF3B4478.toInt()
    }
}
