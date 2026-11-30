package com.example.posturetosleep.ui.onboarding

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette

/**
 * 1. 스플래시(레퍼런스 1번). 달·구름 그림과 앱 이름을 [durationMs] 동안 보여 준 뒤 [onFinished]를 부른다.
 * 다음 화면(온보딩 이어 하기 또는 홈)은 부르는 쪽이 정한다. 화면에서 떨어지면 예약을 취소한다.
 */
class SplashScreen(
    context: Context,
    private val durationMs: Long = DEFAULT_DURATION_MS,
    private val onFinished: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val finish = Runnable { onFinished() }

    val root: View = FrameLayout(context).apply {
        setBackgroundColor(Palette.BACKGROUND)
        addView(WaveBackgroundView(context), FrameLayout.LayoutParams(
            FrameLayout.LayoutParams.MATCH_PARENT, DesignTokens.dp(context, 260f), Gravity.BOTTOM
        ))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            addView(SplashMoonView(context))
            // 앱 이름: 사용자 결정(11-29)으로 "posture-to-sleep"을 그대로 쓴다(strings.xml은 바꾸지 않음).
            addView(DesignKit.text(context, APP_NAME, 30f, Palette.TEXT, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, DesignTokens.dp(context, 12f), 0, 0)
            })
        }, FrameLayout.LayoutParams(FrameLayout.LayoutParams.WRAP_CONTENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.CENTER).apply {
            bottomMargin = DesignTokens.dp(context, 80f)
        })
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { handler.postDelayed(finish, durationMs) }
            override fun onViewDetachedFromWindow(v: View) { handler.removeCallbacks(finish) }
        })
    }

    companion object {
        const val APP_NAME = "posture-to-sleep"
        const val DEFAULT_DURATION_MS = 1_200L
    }
}
