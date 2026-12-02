package com.example.posturetosleep.ui.session

import android.content.Context
import android.graphics.PixelFormat
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.WindowManager
import android.widget.ImageView
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LineIconDrawable

/**
 * 흑백 단계 3D 자세 안내를 펼칠지, 구석 버블로 접을지 정한다(12-02). Android에 의존하지 않는 순수 로직이다.
 *
 * - 안내가 필요해지면(흑백으로 바뀜) [autoExpandMs] 동안 펼쳤다가 버블로 접는다. 방향을 한 번은 읽게 하려는 것.
 * - 버블을 누르면 [tapExpandMs] 동안 다시 펼친다. 펼친 안내는 화면 전체라 터치를 받지 않으므로 시간이 지나면 스스로 접힌다.
 * - 안내가 필요 없어지면(목표 자세로 돌아옴·일시정지·세션 종료) 둘 다 내리고, 다음에 필요해지면 다시 자동으로 펼친다.
 */
class GuideBubblePolicy(
    private val autoExpandMs: Long = AUTO_EXPAND_MS,
    private val tapExpandMs: Long = TAP_EXPAND_MS
) {
    enum class Mode { HIDDEN, EXPANDED, BUBBLE }

    private var wanted = false
    private var expandedUntilMs = 0L

    /** 버블을 눌렀다. 안내가 필요한 동안에만 펼친다. */
    fun onTap(nowMs: Long) {
        if (wanted) expandedUntilMs = nowMs + tapExpandMs
    }

    /** 틱마다 부른다. [wantGuide]는 흑백 단계 안내가 필요한지. */
    fun update(wantGuide: Boolean, nowMs: Long): Mode {
        if (!wantGuide) {
            wanted = false
            return Mode.HIDDEN
        }
        if (!wanted) {
            wanted = true
            expandedUntilMs = nowMs + autoExpandMs
        }
        return if (nowMs < expandedUntilMs) Mode.EXPANDED else Mode.BUBBLE
    }

    companion object {
        const val AUTO_EXPAND_MS = 3_000L
        const val TAP_EXPAND_MS = 5_000L
    }
}

/**
 * 오른쪽 아래의 작은 자세 안내 버블(다른 앱 위 창). 이 창의 영역만 터치를 받고 나머지 화면은 그대로 쓸 수 있다.
 * 앱 컨텍스트만 쓰고 메인 스레드에서 부른다. 권한이 없으면 띄우지 않는다.
 */
class GuideBubbleWindow(private val app: Context, private val onTap: () -> Unit) {
    private var view: ImageView? = null

    fun show() {
        if (view != null || !Settings.canDrawOverlays(app)) return
        val size = DesignTokens.dp(app, SIZE_DP)
        val v = ImageView(app).apply {
            setImageDrawable(LineIconDrawable.create(app, LineIconDrawable.Icon.BED, 28f, Palette.ON_NIGHT))
            scaleType = ImageView.ScaleType.CENTER
            background = DesignKit.roundRect(app, Palette.NIGHT, SIZE_DP / 2)
            elevation = DesignTokens.dpF(app, 6f)
            contentDescription = "자세 안내 보기"
            setOnClickListener { onTap() }
        }
        val params = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // 이 창 밖의 터치는 아래 앱으로 보낸다(창 안만 받는다).
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.END
            x = DesignTokens.dp(app, MARGIN_END_DP)
            y = DesignTokens.dp(app, MARGIN_BOTTOM_DP)
        }
        try {
            app.getSystemService(WindowManager::class.java).addView(v, params)
            view = v
        } catch (e: RuntimeException) {
            // 권한이 막 회수된 경우 등. 다음 틱에 다시 시도한다.
            Log.w(TAG, "bubble add failed: ${e.javaClass.simpleName}")
        }
    }

    fun hide() {
        val v = view ?: return
        view = null
        try {
            app.getSystemService(WindowManager::class.java).removeView(v)
        } catch (e: IllegalArgumentException) {
            // 이미 시스템이 지운 창
        }
    }

    companion object {
        private const val TAG = "GuideBubble"
        const val SIZE_DP = 56f
        const val MARGIN_END_DP = 16f
        /** 내비게이션 바 위에서 띄우는 거리. 영상 앱의 재생 막대와 겹치지 않게 넉넉히 둔다. */
        const val MARGIN_BOTTOM_DP = 96f
    }
}
