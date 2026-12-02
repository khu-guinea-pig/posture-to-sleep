package com.example.posturetosleep.ui.session

import android.annotation.SuppressLint
import android.content.Context
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.guide.GuideConfig
import com.example.posturetosleep.ui.guide.GuideInput
import com.example.posturetosleep.ui.guide.PostureGuideView
import com.example.posturetosleep.ui.guide.render
import com.example.posturetosleep.ui.home.ProfileScreen
import com.example.posturetosleep.ui.intervention.BlurCornerWindows
import com.example.posturetosleep.ui.intervention.DevPhoneEffectTest
import com.example.posturetosleep.ui.intervention.GrayscaleOutput
import com.example.posturetosleep.ui.intervention.GrayscaleRequest
import com.example.posturetosleep.ui.intervention.InterventionOverlayView
import com.example.posturetosleep.ui.intervention.InterventionRenderer
import com.example.posturetosleep.ui.intervention.MaskSettings
import com.example.posturetosleep.ui.intervention.MaskSettingsStore
import com.example.posturetosleep.ui.intervention.OverlaySink
import com.example.posturetosleep.ui.intervention.PreferSystemGrayscale
import com.example.posturetosleep.ui.intervention.PreferSystemOverlay
import com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput
import com.example.posturetosleep.ui.intervention.SystemOverlayWindow
import com.example.posturetosleep.ui.intervention.ZoneWindowStore
import com.example.posturetosleep.ui.main.UiStores

/**
 * 실행기를 붙잡고 있는 쪽(12-02). 수집 서비스나 앱 화면 중 하나라도 붙잡고 있으면 돈다. 순수 로직(단위 시험 대상).
 * - 서비스: A의 수집 서비스가 시작될 때 [holdByService] true, 끝날 때 false.
 * - 화면: 일반 개입 층([InterventionHost])이 창에 붙을 때 +1, 떨어질 때 −1.
 */
class RuntimeHolders {
    var service = false
        private set
    var screens = 0
        private set

    val shouldRun: Boolean get() = service || screens > 0

    fun holdByService(on: Boolean) { service = on }
    fun screenAttached() { screens++ }
    fun screenDetached() { if (screens > 0) screens-- }
}

/** 화면이 없을 때 쓰는 빈 흑백 출력(앱 안 미리보기 자리). */
private object NoGrayscale : GrayscaleOutput {
    override val supportsGradual: Boolean get() = false
    override fun isAvailable(): Boolean = true
    override fun apply(request: GrayscaleRequest) = Unit
    override fun restore() = Unit
}

/**
 * 일반 개입의 프로세스 수준 실행기(12-02). 앱 화면(MainActivity)이 닫혀도(뒤로 가기 두 번·최근 앱에서 밀어서 닫기)
 * 수집 서비스가 살아 있는 동안 자세 판단과 휴대폰 전체 효과(흑백·가림·3D 안내 팝업)를 이어 간다.
 *
 * - 흑백 단계 3D 안내는 처음 3초 펼쳤다가 오른쪽 아래 버블로 접고, 버블을 누르면 5초 다시 펼친다([GuideBubblePolicy]).
 * - 판단기([driver])는 프로세스에 하나다. 앱 화면은 이 판단기를 읽기만 하고 직접 진행하지 않으므로
 *   `StageChanged`가 두 번 가거나 흑백이 깜빡이지 않는다. 화면 회전·화면 재생성에도 판단이 처음부터 다시 시작되지 않는다.
 * - 휴대폰 전체 출력은 앱 컨텍스트만 쓴다. 권한이 없을 때 쓰는 앱 안 미리보기는 화면이 붙어 있을 때만 그린다.
 * - 메인 스레드에서 0.2초마다 돈다. 틱에서 예외가 나도 수집 프로세스를 죽이지 않고 다음 틱에 다시 시도한다.
 * - 효과는 세션 상태로만 꺼진다(ACTIVE가 아니면 [InterventionRenderer]가 원래 색·가림 없음으로 그린다).
 *   붙잡는 쪽이 모두 없어지면(서비스 종료 + 화면 없음) 효과를 내리고 멈춘다.
 * - 개발자 시험 화면은 쓰지 않는다(자체 [InterventionHost]와 시험 source를 쓴다).
 */
class InterventionRuntime private constructor(private val app: Context) {
    private val source = AppCoreInterventionSource.get(app)
    val driver = InterventionDriver(source)
    private val bedtime = UiStores.get(app).bedtime
    private val maskStore = MaskSettingsStore(app)
    private val holders = RuntimeHolders()
    private val ticker = SafeTicker(TICK_MS)
    private val phoneOverlay = SystemOverlayWindow.get(app)

    /** 화면이 붙어 있으면 그 화면의 앱 안 미리보기(권한이 없을 때만 그려진다). */
    private var inAppGrayscale: GrayscaleOutput = NoGrayscale
    private var inAppOverlay: OverlaySink? = null
    private var screen: ScreenLink? = null

    private val renderer = InterventionRenderer(
        PreferSystemGrayscale(SystemGrayscaleOutput.shared(app), object : GrayscaleOutput {
            override val supportsGradual: Boolean get() = false
            override fun isAvailable(): Boolean = true
            override fun apply(request: GrayscaleRequest) = inAppGrayscale.apply(request)
            override fun restore() = inAppGrayscale.restore()
        }),
        PreferSystemOverlay(phoneOverlay, BlurCornerWindows.get(app), object : OverlaySink {
            override fun renderMask(mask: MaskSettings?, keepWindow: Boolean) { inAppOverlay?.renderMask(mask, keepWindow) }
        }),
        mask = { maskStore.load() }
    )

    /** 3D 자세 안내 팝업(목표 밖이고 개입 화면 카드의 안내가 보이지 않을 때). 다른 앱 위 창, 없으면 붙은 화면 층에 띄운다. */
    private var alertGuide: PostureGuideView? = null
    private var alertGuideFading = false
    private val alertGuideConfig = GuideConfig()
    private var effectsShown = false
    /** 12-02: 흑백 단계 안내를 펼칠지 구석 버블로 접을지. 다른 앱 위 창을 쓸 수 있을 때만 버블을 쓴다. */
    private val bubblePolicy = GuideBubblePolicy()
    private val bubble = GuideBubbleWindow(app) { bubblePolicy.onTap(SystemClock.elapsedRealtime()) }
    private var bubbleMode = GuideBubblePolicy.Mode.HIDDEN

    /** 이번 틱에 3D 안내 팝업을 띄웠으면 true(화면 카드의 안내는 내린다). */
    var alertWanted = false
        private set
    /** 마지막 목표 시각 안내. 세션 화면을 떠나면 지운다. */
    var currentGuidance: String? = null
        private set
    /** 틱마다 증가(화면이 새 결과를 다시 그릴지 판단). */
    var tickCount = 0L
        private set

    val running: Boolean get() = ticker.running

    /** 앱 화면이 실행기에 넘기는 것. */
    class ScreenLink(
        val grayscalePreview: GrayscaleOutput,
        val overlayPreview: OverlaySink,
        /** 다른 앱 위 창을 쓸 수 없을 때 3D 안내 팝업을 붙일 화면 층. */
        val guideParent: FrameLayout,
        /** 개입 화면 카드(안내 포함)가 지금 보이는지. */
        val cardVisible: () -> Boolean,
        /** 틱이 끝날 때마다 화면을 다시 그린다. */
        val onTick: () -> Unit
    )

    /** [A 수집 서비스] 서비스가 시작·종료될 때 부른다. */
    fun holdByService(on: Boolean) {
        holders.holdByService(on)
        refresh()
    }

    /** [일반 개입 층] 화면이 창에 붙었다. */
    fun attachScreen(link: ScreenLink) {
        screen?.let { detachPreview(it) }
        screen = link
        inAppGrayscale = link.grayscalePreview
        inAppOverlay = link.overlayPreview
        holders.screenAttached()
        refresh()
    }

    /** [일반 개입 층] 화면이 창에서 떨어졌다. 휴대폰 전체 효과는 그대로 두고 앱 안 미리보기와 화면 층의 팝업만 내린다. */
    fun detachScreen(link: ScreenLink) {
        holders.screenDetached()
        if (screen === link) {
            detachPreview(link)
            screen = null
        }
        refresh()
    }

    private fun detachPreview(link: ScreenLink) {
        if (alertGuide?.parent === link.guideParent) removeAlertGuide()
        link.grayscalePreview.restore()
        link.overlayPreview.renderMask(null)
        inAppGrayscale = NoGrayscale
        inAppOverlay = null
    }

    private fun refresh() {
        if (holders.shouldRun && !ticker.running) {
            ticker.start({ holders.shouldRun }) { safeTick() }
        } else if (!holders.shouldRun && ticker.running) {
            ticker.stop()
            release()
        }
    }

    private fun safeTick() {
        try {
            tick()
        } catch (e: Exception) {
            Log.w(TAG, "개입 틱 실패: ${e.javaClass.simpleName}", e)
        }
        tickCount++
        screen?.let { s ->
            try { s.onTick() } catch (e: Exception) { Log.w(TAG, "개입 화면 그리기 실패: ${e.javaClass.simpleName}", e) }
        }
    }

    private fun tick() {
        val v = driver.step(SystemInterventionClock.mono(), SystemInterventionClock.wall(), SystemClock.elapsedRealtime(), bedtime.load())
        val st = driver.lastState
        if (st == null) {
            alertWanted = false
            currentGuidance = null
            if (effectsShown) release()
            return
        }
        val inSession = st.session == SessionState.ACTIVE || st.session == SessionState.PAUSED
        // 개발자 모드의 다른 앱 위 시험이 켜져 있으면: 실제 세션이 있으면 시험을 끄고, 없으면 휴대폰 전체 효과를 건드리지 않는다.
        if (DevPhoneEffectTest.active && inSession) DevPhoneEffectTest.stop("실제 개입 세션 시작")
        val phoneBusy = DevPhoneEffectTest.active
        alertWanted = !phoneBusy && wantsAlertGuide(v)
        if (!phoneBusy) driver.lastFrame?.let {
            renderer.render(it.effect, keepOverlayWindow = alertWanted)
            effectsShown = true
        }
        renderAlertGuide()
        if (v is InterventionView.Running) {
            driver.lastFrame?.guidance?.let {
                // 목표 시각 안내: 시점마다 한 번만 나오므로 나온 그 틱에 토스트로도 띄운다(앱 화면이 없어도).
                currentGuidance = it
                Toast.makeText(app, it, Toast.LENGTH_LONG).show()
            }
        } else {
            currentGuidance = null
        }
    }

    /**
     * 3D 안내를 그린다. 다른 앱 위 창을 쓸 수 있으면 펼침(화면 전체 안내) ↔ 버블(오른쪽 아래)로 오가고,
     * 없으면(앱 화면 층에 그리는 경우) 예전처럼 안내가 필요한 동안 펼쳐 둔다.
     */
    private fun renderAlertGuide() {
        if (!phoneOverlay.isAvailable()) {
            bubble.hide()
            if (alertWanted) showAlertGuide() else hideAlertGuide()
            return
        }
        val mode = bubblePolicy.update(alertWanted, SystemClock.elapsedRealtime())
        if (mode != bubbleMode) {
            Log.i(TAG, "자세 안내: $bubbleMode → $mode")
            bubbleMode = mode
        }
        if (mode == GuideBubblePolicy.Mode.EXPANDED) showAlertGuide() else hideAlertGuide()
        if (mode == GuideBubblePolicy.Mode.BUBBLE) bubble.show() else bubble.hide()
    }

    /** 목표 밖(흑백) 상태로 개입 중인데 개입 화면 카드의 안내가 보이지 않으면 true. */
    private fun wantsAlertGuide(v: InterventionView): Boolean {
        val effect = driver.lastFrame?.effect ?: return false
        if (v !is InterventionView.Running || v.paused || !v.showGuide) return false
        if (!effect.grayscale) return false
        return screen?.cardVisible?.invoke() != true
    }

    private fun alertGuideParent(): FrameLayout? =
        phoneOverlay.takeIf { it.isAvailable() }?.windowView ?: screen?.guideParent

    private fun showAlertGuide() {
        val parent = alertGuideParent() ?: return
        var g = alertGuide
        if (g != null && g.parent !== parent) {
            removeAlertGuide() // 창이 바뀌었으면(다른 앱 위 창이 새로 뜸 등) 새 자리에 다시 만든다
            g = null
        }
        if (g != null && alertGuideFading) {
            g.cancelFadeOut()
            alertGuideFading = false
        }
        val view = g ?: PostureGuideView(parent.context, (parent as? InterventionOverlayView)?.windowAlpha ?: 1f).also {
            parent.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
            alertGuide = it
        }
        guideInput()?.let { view.render(it, SystemClock.elapsedRealtime()) }
    }

    private fun hideAlertGuide() {
        val g = alertGuide ?: return
        if (!g.isAttachedToWindow) { removeAlertGuide(); return } // 창이 먼저 내려간 경우
        if (alertGuideFading) return
        alertGuideFading = true
        g.fadeOut {
            (g.parent as? ViewGroup)?.removeView(g) // 떼면 Filament 엔진·모델이 해제된다
            if (alertGuide === g) alertGuide = null
            alertGuideFading = false
        }
    }

    private fun removeAlertGuide() {
        val g = alertGuide ?: return
        alertGuide = null
        alertGuideFading = false
        g.animate().cancel()
        (g.parent as? ViewGroup)?.removeView(g)
    }

    /** 판정과 같은 좌표의 3D 안내 입력(화면 카드와 같은 규칙). */
    private fun guideInput(): GuideInput? {
        val j = driver.lastJudgement
        val limit = driver.presenter.controller.tracker.config.enterOutsideDegrees
        if (j != null) return GuideInput.from(j, config = alertGuideConfig, limitDegrees = limit)
        val target = driver.presenter.judge.target ?: driver.presenter.controller.target ?: return null
        return GuideInput(current = null, target = target, config = alertGuideConfig)
    }

    /** 효과를 모두 내린다. 개발자 모드의 다른 앱 위 시험 중이면 휴대폰 전체 효과는 그 시험에 맡긴다. */
    private fun release() {
        if (!DevPhoneEffectTest.active) renderer.release()
        effectsShown = false
        alertWanted = false
        removeAlertGuide()
        bubblePolicy.update(false, SystemClock.elapsedRealtime())
        bubbleMode = GuideBubblePolicy.Mode.HIDDEN
        bubble.hide()
    }

    companion object {
        private const val TAG = "InterventionRuntime"
        private const val TICK_MS = 200L

        // 앱 컨텍스트와 그 컨텍스트로 만든 창 뷰만 들고 있어 Activity가 새지 않는다(프로세스 수명 객체).
        @SuppressLint("StaticFieldLeak")
        @Volatile private var shared: InterventionRuntime? = null

        /** 실행기가 이미 만들어져 돌고 있으면 true(앱 시작 때 흑백 복원을 건너뛰는 데 쓴다). */
        val isRunning: Boolean get() = shared?.running == true

        /** 프로세스에서 하나. 메인 스레드에서 부른다. */
        @Synchronized
        fun get(context: Context): InterventionRuntime =
            shared ?: InterventionRuntime(context.applicationContext).also {
                shared = it
                // [개발자 모드] 판단 윈도우·기준 조절값(디버그 빌드에서만). 서비스가 먼저 실행기를 만들어도 같은 값을 쓴다.
                if (ProfileScreen.isDebugBuild(it.app)) ZoneWindowStore.load(it.app)
            }

        /**
         * [A 수집 서비스 연결] 수집 서비스가 시작될 때 true, 끝날 때 false로 부른다. 메인 스레드에서 부른다.
         * 서비스가 살아 있는 동안은 앱 화면이 없어도 개입이 이어진다.
         */
        @JvmStatic
        fun onCollectionService(context: Context, running: Boolean) {
            // A의 수집이 B 때문에 멈추면 안 된다: 실행기를 만들거나 켜다 실패해도 예외를 밖으로 내보내지 않는다.
            try {
                if (!running && shared == null) return
                get(context).holdByService(running)
            } catch (e: Throwable) {
                Log.e(TAG, "개입 실행기 연결 실패(수집은 계속): ${e.javaClass.simpleName}", e)
            }
        }
    }
}
