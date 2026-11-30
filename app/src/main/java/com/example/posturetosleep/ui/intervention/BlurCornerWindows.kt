package com.example.posturetosleep.ui.intervention

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.hardware.input.InputManager
import android.provider.Settings
import android.util.Log
import android.view.ContextThemeWrapper
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import java.util.function.Consumer
import kotlin.math.min
import kotlin.math.roundToInt

/** 블러 가림을 지금 걸 수 있는지. */
enum class BlurSupport(val label: String) {
    AVAILABLE("사용 가능"),
    /** 다른 앱 위 표시 권한이 없다. */
    NO_OVERLAY_PERMISSION("다른 앱 위 표시 권한 없음"),
    /**
     * 기기가 cross-window blur를 지금 끄고 있다. 기기 미지원, 절전 모드, 개발자 옵션 "창 수준 블러 허용" 꺼짐,
     * 영상 터널링 등. 이때는 블러를 계산하지 않고 투명하게 그리므로 창을 띄우지 않는다.
     */
    DISABLED_BY_DEVICE("기기에서 창 블러 꺼짐(미지원·절전 모드·설정)")
}

/**
 * B안 블러 가림: 다른 앱의 실제 화면 내용을 네 모서리만 흐리게 한다(Android 12+ `Window.setBackgroundBlurRadius`,
 * cross-window blur). MediaProjection·화면 캡처를 쓰지 않는다. 우리 앱 View에만 걸리는 `RenderEffect`도 쓰지 않는다.
 *
 * 제약과 근사:
 * - 블러 영역은 창 범위(배경 drawable 외곽선)로만 잘린다 → 오목한 곡선을 정확히 만들 수 없다. 모서리마다 가로 띠 창
 *   [MaskSettings.blurSteps]개로 곡선을 계단 근사한다([CornerMaskShape.blurStrips]). 11-30 사용자 승인.
 * - 기기가 블러를 끄면([BlurSupport.DISABLED_BY_DEVICE]) 창을 띄우지 않는다. 반투명 막으로 대신하지 않는다.
 * - 터치 통과: 창마다 `FLAG_NOT_TOUCHABLE` + 창 alpha ≤ 기기 터치 통과 한도. 띠 창끼리는 겹치지 않는다.
 * - 프로세스가 끝나면 시스템이 창을 지운다.
 * 앱 컨텍스트만 쓰고 메인 스레드에서 부른다.
 */
class BlurCornerWindows private constructor(private val app: Context) {
    private val wm = app.getSystemService(WindowManager::class.java)
    private val dialogs = mutableListOf<Dialog>()
    private var shownKey: Any? = null
    private var lastSettings: MaskSettings? = null
    private var listening = false
    private val blurListener = Consumer<Boolean> { enabled ->
        // 절전 모드 등으로 바뀌면 바로 반영한다(개발자 시험처럼 틱이 없는 경우 포함).
        if (!enabled) removeWindows() else lastSettings?.let { render(it) }
    }

    val showing: Boolean get() = dialogs.isNotEmpty()

    fun support(): BlurSupport = when {
        !Settings.canDrawOverlays(app) -> BlurSupport.NO_OVERLAY_PERMISSION
        wm?.isCrossWindowBlurEnabled != true -> BlurSupport.DISABLED_BY_DEVICE
        else -> BlurSupport.AVAILABLE
    }

    /** [settings]가 블러 방식이고 지금 쓸 수 있으면 창을 띄우고, 아니면 내린다. */
    fun render(settings: MaskSettings?) {
        val s = settings?.sanitized()?.takeIf { it.style == MaskStyle.BLUR }
        lastSettings = s
        if (s == null) { remove(); return }
        listen()
        if (support() != BlurSupport.AVAILABLE) { removeWindows(); return }
        val bounds = wm.maximumWindowMetrics.bounds
        val key = listOf(s.sizeFraction, s.shapeExponent, s.blurSteps, s.blurRadiusPx, bounds.width(), bounds.height())
        if (key == shownKey && dialogs.isNotEmpty()) return
        removeWindows()
        val w = bounds.width()
        val h = bounds.height()
        val size = CornerMaskShape.cornerSizePx(w, h, s.sizeFraction)
        val strips = CornerMaskShape.blurStrips(size, s.shapeExponent, s.blurSteps)
        val alpha = windowAlpha()
        for (flipX in listOf(false, true)) for (flipY in listOf(false, true)) {
            for (raw in strips) {
                // 모서리 크기가 화면 절반을 넘으면 이웃한 모서리 창과 겹친다. 겹치면 블러가 두 번 걸리고 터치 통과 판정의
                // 불투명도가 합산되므로, 각 모서리 창은 화면 절반까지만 쓴다.
                val strip = CornerMaskShape.Strip(raw.left, raw.top, min(raw.right, w / 2f), min(raw.bottom, h / 2f))
                if (strip.right - strip.left < 1f || strip.bottom - strip.top < 1f) continue
                val left = if (flipX) w - strip.right else strip.left
                val top = if (flipY) h - strip.bottom else strip.top
                val ww = (strip.right - strip.left).roundToInt().coerceAtLeast(1)
                val hh = (strip.bottom - strip.top).roundToInt().coerceAtLeast(1)
                show(left.roundToInt(), top.roundToInt(), ww, hh, s.blurRadiusPx, alpha)?.let { dialogs += it }
            }
        }
        shownKey = key
        Log.i(TAG, "blur corners shown windows=${dialogs.size} radius=${s.blurRadiusPx} alpha=$alpha")
    }

    /** 창을 모두 내리고 블러 상태 감시도 멈춘다. */
    fun remove() {
        lastSettings = null
        removeWindows()
        if (listening) {
            wm?.removeCrossWindowBlurEnabledListener(blurListener)
            listening = false
        }
    }

    private fun removeWindows() {
        for (d in dialogs) runCatching { d.dismiss() }
        dialogs.clear()
        shownKey = null
    }

    private fun listen() {
        if (listening || wm == null) return
        wm.addCrossWindowBlurEnabledListener(app.mainExecutor, blurListener)
        listening = true
    }

    /** 0.8과 기기 터치 통과 한도 중 작은 값. */
    private fun windowAlpha(): Float {
        val limit = app.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
            ?: InterventionOverlayView.WINDOW_ALPHA_LIMIT
        return min(InterventionOverlayView.WINDOW_ALPHA_LIMIT, limit)
    }

    private fun show(x: Int, y: Int, width: Int, height: Int, radius: Int, alpha: Float): Dialog? {
        val dialog = Dialog(ContextThemeWrapper(app, android.R.style.Theme_Translucent_NoTitleBar))
        val window = dialog.window ?: return null
        window.setType(WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY)
        window.setFormat(PixelFormat.TRANSLUCENT)
        window.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        window.clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        window.addFlags(
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS
        )
        dialog.setContentView(View(dialog.context))
        dialog.setCancelable(false)
        window.attributes = window.attributes.apply {
            gravity = Gravity.TOP or Gravity.START
            this.x = x
            this.y = y
            this.width = width
            this.height = height
            this.alpha = alpha
            dimAmount = 0f
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            windowAnimations = 0
        }
        window.setBackgroundBlurRadius(radius)
        return try {
            dialog.show()
            dialog
        } catch (e: RuntimeException) {
            Log.w(TAG, "blur window add failed: ${e.javaClass.simpleName}")
            null
        }
    }

    companion object {
        private const val TAG = "BlurCorners"
        @SuppressLint("StaticFieldLeak") // 앱 컨텍스트만 든다
        private var shared: BlurCornerWindows? = null

        @Synchronized
        fun get(context: Context): BlurCornerWindows =
            shared ?: BlurCornerWindows(context.applicationContext).also { shared = it }
    }
}
