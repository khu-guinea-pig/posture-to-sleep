package com.example.posturetosleep.ui.intervention

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log

/** [개발자 시험] 다른 앱 위에서 시험할 효과. */
enum class DevEffectMode(val label: String) {
    /** 목표 밖 상태: 휴대폰 흑백. */
    GRAYSCALE("흑백 (목표 밖)"),
    /** 목표 안 상태: 네 모서리 가림(선택한 방식). */
    MASK("모서리 가림 (목표 안)"),
    /** 둘을 [DevPhoneEffectTest.ALTERNATE_MS]마다 번갈아. */
    ALTERNATE("번갈아 보기")
}

/**
 * [개발자 모드 전용] 실제 개입 세션 없이 휴대폰 전체(다른 앱 위)에 흑백·모서리 가림을 걸어 보는 시험(11-30 요청).
 *
 * - 실제 세션·AppCore·이벤트 기록·서버와 연결하지 않는다(명령을 보내지 않는다).
 * - 실제 세션(ACTIVE·PAUSED) 중에는 시작하지 않고, 시험 중 실제 세션이 시작되면 일반 개입 층이 이 시험을 끈다
 *   ([com.example.posturetosleep.ui.session.InterventionHost]). 시험이 켜진 동안 일반 개입 층은 휴대폰 전체 효과를 건드리지 않는다.
 * - 자동 종료 시간이 지나면 스스로 끈다(다른 앱으로 나간 뒤에도 원래대로 돌아오게). 앱 프로세스가 끝나면 창은 시스템이
 *   지우고, 흑백은 다음 앱 시작 때 [SystemGrayscaleOutput.restore]로 돌아온다(기존 복구 경로).
 * 앱 컨텍스트만 쓰고 메인 스레드에서 부른다.
 */
@SuppressLint("StaticFieldLeak") // 앱 컨텍스트만 든다
object DevPhoneEffectTest {
    const val ALTERNATE_MS = 5_000L
    private const val TAG = "DevPhoneEffectTest"

    private val handler = Handler(Looper.getMainLooper())
    private var app: Context? = null
    private var settings: MaskSettings = MaskSettings()
    private var showingGray = false

    var active = false
        private set
    var mode: DevEffectMode = DevEffectMode.MASK
        private set
    /** 자동 종료 시각(`SystemClock.elapsedRealtime`). */
    var endsAtMs: Long? = null
        private set
    /** 마지막으로 끝난 이유(화면 표시용). */
    var lastStopReason: String? = null
        private set
    /** 상태가 바뀌면 부른다(시험 화면이 붙어 있는 동안만 설정). */
    var onChange: (() -> Unit)? = null

    private val autoStop = Runnable { stop("자동 종료 시간이 지남") }
    private val alternate = object : Runnable {
        override fun run() {
            if (!active || mode != DevEffectMode.ALTERNATE) return
            apply(!showingGray)
            handler.postDelayed(this, ALTERNATE_MS)
        }
    }

    /**
     * 시험을 시작한다. 시작하지 못하면 이유를 돌려준다(null이면 시작함).
     * @param realSessionRunning 실제 개입 세션이 ACTIVE·PAUSED인지. true면 시작하지 않는다.
     */
    fun start(context: Context, mode: DevEffectMode, settings: MaskSettings, durationMs: Long, realSessionRunning: Boolean): String? {
        if (realSessionRunning) return "실제 개입 세션 중에는 시험할 수 없어요."
        val ctx = context.applicationContext
        val overlayOk = SystemOverlayWindow.get(ctx).isAvailable()
        val grayOk = SystemGrayscaleOutput.shared(ctx).isAvailable()
        if (mode != DevEffectMode.GRAYSCALE && !overlayOk) return "다른 앱 위 표시 권한이 없어요(설정에서 허용)."
        if (mode != DevEffectMode.MASK && !grayOk) return "휴대폰 흑백 권한이 없어요(adb로 WRITE_SECURE_SETTINGS 허용)."
        stopInternal()
        app = ctx
        this.mode = mode
        this.settings = settings.sanitized()
        active = true
        lastStopReason = null
        endsAtMs = SystemClock.elapsedRealtime() + durationMs
        handler.postDelayed(autoStop, durationMs)
        when (mode) {
            DevEffectMode.GRAYSCALE -> apply(gray = true)
            DevEffectMode.MASK -> apply(gray = false)
            DevEffectMode.ALTERNATE -> { apply(gray = true); handler.postDelayed(alternate, ALTERNATE_MS) }
        }
        Log.i(TAG, "start mode=$mode style=${this.settings.style} duration=$durationMs")
        onChange?.invoke()
        return null
    }

    /** 시험 중이면 설정을 바로 반영한다(슬라이더 실시간). */
    fun update(settings: MaskSettings) {
        this.settings = settings.sanitized()
        if (active) apply(showingGray)
    }

    fun stop(reason: String) {
        if (!active) return
        stopInternal()
        lastStopReason = reason
        Log.i(TAG, "stop: $reason")
        onChange?.invoke()
    }

    private fun stopInternal() {
        handler.removeCallbacks(autoStop)
        handler.removeCallbacks(alternate)
        val ctx = app
        if (active && ctx != null) {
            SystemGrayscaleOutput.shared(ctx).restore()
            SystemOverlayWindow.get(ctx).renderMask(null)
            BlurCornerWindows.get(ctx).remove()
        }
        active = false
        endsAtMs = null
        showingGray = false
    }

    private fun apply(gray: Boolean) {
        val ctx = app ?: return
        showingGray = gray
        SystemGrayscaleOutput.shared(ctx).apply(GrayscaleRequest(effectsOn = true, grayscale = gray))
        val mask = if (gray) null else settings
        SystemOverlayWindow.get(ctx).renderMask(mask)
        BlurCornerWindows.get(ctx).render(mask)
    }

    /** 지금 흑백을 보여 주는 중인지(번갈아 보기 표시용). */
    val showingGrayscale: Boolean get() = active && showingGray
}
