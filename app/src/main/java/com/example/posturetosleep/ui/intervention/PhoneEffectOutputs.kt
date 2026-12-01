package com.example.posturetosleep.ui.intervention

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.PixelFormat
import android.hardware.input.InputManager
import android.provider.Settings
import android.util.Log
import android.view.WindowManager
import kotlin.math.min

/** 네 모서리 가림을 그리는 곳. 앱 안 뷰([InterventionOverlayView])와 다른 앱 위 창([SystemOverlayWindow])이 같은 값을 받는다. */
interface OverlaySink {
    /**
     * @param mask 그릴 가림. null이면 가림 없음.
     * @param keepWindow 가림이 없어도 다른 앱 위 창을 유지한다(목표 밖 상태의 3D 안내를 그 창에 붙일 때).
     */
    fun renderMask(mask: MaskSettings?, keepWindow: Boolean = false)
}

/**
 * 다른 앱 위에 띄우는 효과 창 하나(`TYPE_APPLICATION_OVERLAY`, Manifest `SYSTEM_ALERT_WINDOW`).
 *
 * - 참여자가 "다른 앱 위에 표시"를 허용했을 때만 띄운다. 허용 전에는 아무것도 하지 않는다.
 * - 터치는 통과한다(`FLAG_NOT_TOUCHABLE`). Android 12부터 터치를 통과시키는 창의 불투명도가 기기 한도
 *   (`InputManager.maximumObscuringOpacityForTouch`, 보통 0.8)를 넘으면 시스템이 아래 앱 터치를 막으므로, 창 불투명도를
 *   0.8과 기기 한도 중 작은 값으로 둔다. 그래서 모서리 가림의 최종 불투명도도 이 값을 넘지 않고, 아래 앱을 계속 쓸 수 있다
 *   (요구사항: 사용을 막지 않는다).
 * - 같은 앱의 창이 겹치면 터치 판정에서 불투명도가 합산되므로 창은 하나만 쓴다.
 * - 보여 줄 효과가 없으면 창을 내린다. 프로세스가 끝나면 시스템이 창을 지운다(남지 않는다).
 * - 앱 컨텍스트만 쓰고 메인 스레드에서 부른다. 창을 띄우는 일만 하고 판정·기록은 하지 않는다.
 */
class SystemOverlayWindow private constructor(private val app: Context) : OverlaySink {
    private var view: InterventionOverlayView? = null

    /** 지금 떠 있는 창의 뷰(흑백 단계 3D 안내를 여기에 붙인다). 창이 없으면 null. */
    val windowView: InterventionOverlayView? get() = view

    fun isAvailable(): Boolean = Settings.canDrawOverlays(app)

    override fun renderMask(mask: MaskSettings?, keepWindow: Boolean) {
        val fill = mask?.sanitized()?.takeIf { it.style != MaskStyle.BLUR && it.style != MaskStyle.NONE && it.fillAlpha() > 0f }
        if (fill == null && !keepWindow) {
            remove()
            return
        }
        val v = view ?: create() ?: return
        v.renderMask(fill, keepWindow)
    }

    /** 지금 창의 터치 통과 한도(0.8과 기기 한도 중 작은 값). 다른 앱 위 가림의 최대 불투명도이기도 하다. */
    fun windowAlphaLimit(): Float {
        val deviceLimit = app.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
            ?: InterventionOverlayView.WINDOW_ALPHA_LIMIT
        return min(InterventionOverlayView.WINDOW_ALPHA_LIMIT, deviceLimit)
    }

    fun remove() {
        val v = view ?: return
        view = null
        try {
            app.getSystemService(WindowManager::class.java).removeView(v)
        } catch (e: IllegalArgumentException) {
            // 이미 시스템이 지운 창
        }
    }

    private fun create(): InterventionOverlayView? {
        if (!isAvailable()) return null
        val windowAlpha = windowAlphaLimit()
        val v = InterventionOverlayView(app, windowAlpha)
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                // 3D 안내(TextureView)는 하드웨어 가속 창에서만 그려진다.
                WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply {
            alpha = windowAlpha
            fitInsetsTypes = 0 // 상태 표시줄·내비게이션 바 영역까지 덮는다
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        return try {
            app.getSystemService(WindowManager::class.java).addView(v, params)
            view = v
            Log.i(TAG, "overlay shown windowAlpha=$windowAlpha")
            v
        } catch (e: RuntimeException) {
            // 권한이 막 회수된 경우 등. 다음 프레임에 다시 시도한다.
            Log.w(TAG, "overlay add failed: ${e.javaClass.simpleName}")
            null
        }
    }

    companion object {
        private const val TAG = "PhoneOverlay"
        // 앱 컨텍스트와 그 컨텍스트로 만든 창 뷰만 들고 있어 Activity가 새지 않는다(프로세스 수명 객체).
        @SuppressLint("StaticFieldLeak")
        private var shared: SystemOverlayWindow? = null

        /** 프로세스에서 하나. 화면 회전과 관계없이 같은 창을 쓴다. */
        @Synchronized
        fun get(context: Context): SystemOverlayWindow =
            shared ?: SystemOverlayWindow(context.applicationContext).also { shared = it }
    }
}

/**
 * 다른 앱 위 창을 쓸 수 있으면 그 창에(블러는 [BlurCornerWindows]), 아니면 앱 안 미리보기에 그린다.
 * 둘이 겹치지 않게 다른 쪽은 비운다. 앱 안 미리보기는 블러를 그리지 않는다(반투명 막으로 대신하지 않는다).
 */
class PreferSystemOverlay(
    private val system: SystemOverlayWindow,
    private val blur: BlurCornerWindows?,
    private val inApp: OverlaySink?
) : OverlaySink {
    override fun renderMask(mask: MaskSettings?, keepWindow: Boolean) {
        if (system.isAvailable()) {
            system.renderMask(mask, keepWindow)
            blur?.render(mask?.takeIf { it.style == MaskStyle.BLUR })
            inApp?.renderMask(null)
        } else {
            system.remove()
            blur?.remove()
            inApp?.renderMask(mask)
        }
    }
}

/**
 * 휴대폰 기본 흑백을 쓸 수 있으면(연구자가 `WRITE_SECURE_SETTINGS` 부여) 그것을, 아니면 앱 안 미리보기를 쓴다.
 * 둘 다 켜짐/꺼짐 방식이다. 휴대폰 흑백이 켜지면 우리 앱 화면도 흑백이 되므로 미리보기는 끈다.
 */
class PreferSystemGrayscale(
    private val system: GrayscaleOutput,
    private val preview: GrayscaleOutput
) : GrayscaleOutput {
    override val supportsGradual: Boolean get() = false
    override fun isAvailable(): Boolean = true

    override fun apply(request: GrayscaleRequest) {
        if (system.isAvailable()) {
            preview.restore()
            system.apply(request)
        } else {
            preview.apply(request)
        }
    }

    override fun restore() {
        system.restore()
        preview.restore()
    }
}
