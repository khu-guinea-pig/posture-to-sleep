package com.example.posturetosleep.ui.session

import android.content.Context
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.candidate.CandidateLoad
import com.example.posturetosleep.ui.candidate.CandidateRepository
import com.example.posturetosleep.ui.guide.GuideConfig
import com.example.posturetosleep.ui.guide.GuideInput
import com.example.posturetosleep.ui.guide.PostureGuideView
import com.example.posturetosleep.ui.guide.render
import com.example.posturetosleep.ui.intervention.BlurCornerWindows
import com.example.posturetosleep.ui.intervention.ConfirmationContent
import com.example.posturetosleep.ui.intervention.DevPhoneEffectTest
import com.example.posturetosleep.ui.intervention.EffectState
import com.example.posturetosleep.ui.intervention.GrayscaleOutput
import com.example.posturetosleep.ui.intervention.GrayscaleRequest
import com.example.posturetosleep.ui.intervention.InterventionFrame
import com.example.posturetosleep.ui.intervention.InterventionOverlayView
import com.example.posturetosleep.ui.intervention.InterventionPresenter
import com.example.posturetosleep.ui.intervention.InterventionRenderer
import com.example.posturetosleep.ui.intervention.MaskSettings
import com.example.posturetosleep.ui.intervention.PreferSystemGrayscale
import com.example.posturetosleep.ui.intervention.PreferSystemOverlay
import com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput
import com.example.posturetosleep.ui.intervention.SystemOverlayWindow
import com.example.posturetosleep.ui.intervention.Judgement
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import com.example.posturetosleep.ui.settings.SleepWindows
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import java.time.ZonedDateTime

/**
 * 개입 한 틱의 순수 로직(Android 의존 없음, 단위 시험 대상).
 * A 상태([InterventionSource.state]) → 목표 연결 → 기존 [InterventionPresenter] → [InterventionView].
 *
 * - state()가 null이면 아무것도 하지 않는다: 화면 None, 명령·기록 없음.
 * - ACTIVE·sessionId는 source가 발행한 값만 쓴다. 버튼은 명령 하나만 보내고 상태를 직접 바꾸지 않는다.
 * - 목표는 main `AppState.selectedTarget`(개발자 시험만 후보 조회 결과).
 * - 11-30: 목표 자세 안/밖(기본 20°·3초 윈도우, main의 화면 내용 축 중력)에 따라 흑백+3D 안내 ↔ 컬러+모서리 가림을 계속 오간다. 30초 유지 조건은 없다.
 */
class InterventionDriver(private val source: InterventionSource) {
    /** 기존 presenter를 그대로 쓴다. 명령은 연결된 source로만 보낸다. */
    val presenter = InterventionPresenter(dispatch = { command -> if (source.state() != null) source.dispatch(command) })

    /** 후보 조회 결과. 목표로 쓰는 것은 selectedTarget을 주지 않는 개발자 시험 source뿐이다. */
    var candidates: CandidateLoad? = null
    /** [개발자 시험] 센서로 저장한 시험 목표를 쓰는 중이면 true(후보로 덮어쓰지 않는다). */
    var manualTarget = false
    var acknowledgedEnd: String? = null
        private set
    var lastJudgement: Judgement? = null
        private set
    var lastState: AppState? = null
        private set
    var lastFrame: InterventionFrame? = null
        private set
    var view: InterventionView = InterventionView.None
        private set
    private var confirmation: ConfirmationContent? = null

    /**
     * @param zoneNowMs 10초 윈도우·영역 전환을 재는 실제 단조 시계. 시험 시계를 멈춰도 판정이 이어지게 한다.
     * @param extraAngle [개발자 시험] 슬라이더 각도(°). 자세 입력이 없을 때만 쓴다.
     */
    fun step(nowMono: Long, nowWall: ZonedDateTime, zoneNowMs: Long, settings: BedtimeSettings, extraAngle: Double? = null): InterventionView {
        val st = source.state()
        lastState = st
        if (st == null) {
            lastJudgement = null
            lastFrame = null
            confirmation = null
            view = InterventionView.None
            return view
        }
        if (!manualTarget) {
            // 일반 경로의 목표는 main `AppState.selectedTarget`(A가 저장한 값, INTERVENTION_STARTED의 target_candidate_id와 같다).
            // 후보 조회 결과로 목표를 정하는 것은 selectedTarget을 주지 않는 개발자 시험 source만이다.
            val selected = st.selectedTarget
            if (selected != null) InterventionTarget.applySelected(presenter, st.session, selected)
            else if (source.isTest) InterventionTarget.apply(presenter, st.session, candidates)
        }
        presenter.onSession(st.session, st.sessionId, source.sessionTarget(), nowMono, nowWall)
        presenter.onScreen(source.screenOn(), nowMono)
        confirmation = if (st.session == SessionState.CONFIRMATION)
            confirmation ?: ConfirmationContent.build(SleepWindows.current(settings, nowWall), nowWall) else null

        val input = source.postureInput()
        lastJudgement = if (input != null && presenter.screenOn) presenter.onPosture(input, zoneNowMs) else null
        if (input == null && presenter.screenOn) {
            if (extraAngle != null) presenter.onAngle(extraAngle, zoneNowMs) else presenter.onNoPosture(zoneNowMs)
        }

        val frame = presenter.frame(nowMono)
        lastFrame = frame
        view = InterventionUiModel.view(InterventionUiInput(
            session = st.session,
            sessionId = st.sessionId,
            effect = frame.effect,
            appliedSaturation = appliedSaturation(frame.effect),
            sessionTarget = presenter.sessionTarget,
            hasTarget = presenter.controller.target != null,
            now = nowWall,
            confirmation = confirmation,
            windowTarget = SleepWindows.current(settings, nowWall)?.target,
            acknowledgedEnd = acknowledgedEnd
        ))
        return view
    }

    /** 수락: CONFIRMATION 시트가 떠 있을 때만 AcceptIntervention 하나. */
    fun accept() = respond(true)
    /** 거절: DeclineIntervention 하나. 재평가 타이머는 A 담당. */
    fun decline() = respond(false)

    private fun respond(accepted: Boolean) {
        val content = confirmation ?: return
        if (source.state()?.session != SessionState.CONFIRMATION) return
        presenter.respond(content, accepted)
    }

    fun pause() { if (source.state()?.session == SessionState.ACTIVE) presenter.pause() }
    fun resume() { if (source.state()?.session == SessionState.PAUSED) presenter.resume() }
    fun cancelToday() {
        val s = source.state()?.session
        if (s == SessionState.ACTIVE || s == SessionState.PAUSED) presenter.cancelToday()
    }

    fun acknowledgeEnd(key: String) { acknowledgedEnd = key }

    companion object {
        /** 앱 안 미리보기는 휴대폰 기본 흑백과 같은 켜짐/꺼짐 방식으로 보여 준다. */
        const val PREVIEW_SUPPORTS_GRADUAL = false

        fun appliedSaturation(effect: EffectState): Double =
            GrayscaleRequest.from(effect).targetSaturation(PREVIEW_SUPPORTS_GRADUAL)
    }
}

/**
 * 흑백 출력의 **앱 안 미리보기**(5단계). 시스템 설정은 건드리지 않는다.
 * 실제 휴대폰 전체 흑백([com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput])은 A의 권한·서비스 연결 후.
 */
class InAppGrayscalePreview(private val target: View) : GrayscaleOutput {
    private val paint = Paint()
    private var applied = 1.0
    override val supportsGradual: Boolean get() = InterventionDriver.PREVIEW_SUPPORTS_GRADUAL
    override fun isAvailable(): Boolean = true

    override fun apply(request: GrayscaleRequest) = set(request.targetSaturation(supportsGradual))
    override fun restore() = set(1.0)

    private fun set(saturation: Double) {
        if (saturation == applied) return
        applied = saturation
        if (saturation >= 1.0) {
            target.setLayerType(View.LAYER_TYPE_NONE, null)
        } else {
            paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(saturation.toFloat()) })
            target.setLayerType(View.LAYER_TYPE_HARDWARE, paint)
        }
    }
}

/**
 * 개입 화면 층(5단계). 앱 화면 위에 겹쳐 놓는 [layer]에 확인 시트·개입 화면·모서리 가림 미리보기를 담는다.
 * - 일반 사용자 경로: [AppCoreInterventionSource](main `AppCore`). 세션이 IDLE이면 아무것도 띄우지 않는다.
 * - 개발자 시험: 같은 부품을 시험 source로 쓴다([com.example.posturetosleep.ui.session.dev.DevInterventionScreen]).
 * - 3D 안내는 [PostureGuideView] 하나. 판정([Judgement.current]/[Judgement.target])과 같은 좌표를 [GuideInput]으로 넘긴다.
 * - 흑백은 [filterTarget]에 앱 안 미리보기로 건다. 모서리 가림은 [InterventionOverlayView](앱 안).
 * - 휴대폰 전체 출력(phoneWide)은 개발자 모드의 다른 앱 위 시험([DevPhoneEffectTest])이 켜져 있는 동안 건드리지 않는다.
 *   실제 세션(ACTIVE·PAUSED)이 시작되면 그 시험을 먼저 끈다.
 * 화면 회전: driver를 [com.example.posturetosleep.ui.main.RetainedUiState]로 넘겨 같은 객체를 다시 쓴다.
 */
class InterventionHost(
    private val context: Context,
    private val source: InterventionSource,
    private val candidates: CandidateRepository,
    private val settingsStore: BedtimeSettingsStore,
    filterTarget: View,
    private val clock: InterventionClock = SystemInterventionClock,
    /** false면 호출자가 [tick]을 부른다(개발자 시험: 가짜 A를 먼저 진행). */
    private val autoTick: Boolean = true,
    /**
     * 7단계 3차: 화면 회전 동안 보존한 driver(presenter·controller·judge). 같은 객체를 다시 쓰므로 단계·가림 시작 시각·
     * 머리 방향이 이어지고 명령(Accept·TargetPostureHeld·StageChanged·Pause·Resume·CancelToday)을 다시 보내지 않는다.
     * driver와 source에는 View·Activity·Context를 넣지 않는다. 없으면 새로 만든다.
     */
    driver: InterventionDriver? = null,
    /**
     * true면 휴대폰 전체에 효과를 건다(권한이 있으면 다른 앱 위 창·휴대폰 기본 흑백, 없으면 앱 안 미리보기).
     * 일반 개입 층만 true다. 개발자 시험은 앱 안 미리보기만 써서 실제 효과와 겹치지 않는다.
     */
    phoneWide: Boolean = false,
    /** true를 돌려주는 동안(화면 회전 중) 떨어져도 휴대폰 전체 효과를 내리지 않는다(흑백 깜빡임 방지). */
    private val keepPhoneEffects: () -> Boolean = { false },
    /** 목표 안 상태의 가림. 실제 개입은 고정값([MaskSettings.REAL_INTERVENTION]), 개발자 시험은 시험 설정. */
    mask: () -> MaskSettings = { MaskSettings.REAL_INTERVENTION },
    /**
     * [12-01 시험] 3D 안내 화면을 시계 방향으로 돌릴 90° 단위 횟수(0~3). 가상 자동 회전으로 판정할 때
     * (가상 회전 − 실제 화면 회전)을 넘겨 안내가 사용자 눈 기준으로 바로 보이게 한다. 기본 0(실제 개입).
     */
    private val guideQuarterTurns: () -> Int = { 0 },
    /**
     * 12-02: 일반 개입의 프로세스 수준 실행기. 있으면 판단·휴대폰 전체 효과·3D 안내 팝업은 실행기가 하고(앱 화면이 닫혀도 이어짐),
     * 이 층은 실행기의 판단기를 읽어 확인 시트·개입 화면 카드·앱 안 미리보기만 그린다. 개발자 시험은 null.
     */
    private val runtime: InterventionRuntime? = null
) {
    val driver: InterventionDriver = runtime?.driver ?: driver ?: InterventionDriver(source)
    /** 붙어 있는 동안만 도는 틱(떨어진 뒤 다시 예약되지 않음, 누수 수정). */
    private val ticker = SafeTicker(TICK_MS)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val overlayView = InterventionOverlayView(context, windowAlpha = 1f)
    /** 휴대폰 전체 출력일 때 다른 앱 위 창(흑백 단계 3D 안내를 이 창에 띄운다). */
    private val phoneOverlay: SystemOverlayWindow? = if (phoneWide) SystemOverlayWindow.get(context) else null
    private val phoneWide = phoneWide
    private val renderer = if (phoneWide) {
        InterventionRenderer(
            PreferSystemGrayscale(SystemGrayscaleOutput.shared(context), InAppGrayscalePreview(filterTarget)),
            PreferSystemOverlay(phoneOverlay!!, BlurCornerWindows.get(context), overlayView),
            mask
        )
    } else {
        InterventionRenderer(InAppGrayscalePreview(filterTarget), overlayView, mask)
    }
    /** 실행기에 넘기는 이 화면의 연결(실행기가 있을 때만). 층이 창에 붙을 때 처음 만든다. */
    private val runtimeLink: InterventionRuntime.ScreenLink? by lazy {
        runtime?.let {
            InterventionRuntime.ScreenLink(
                grayscalePreview = InAppGrayscalePreview(filterTarget),
                overlayPreview = overlayView,
                guideParent = layer,
                cardVisible = { screen.root.visibility == View.VISIBLE && layer.hasWindowFocus() },
                onTick = { tick() }
            )
        }
    }
    // 12-02: 생성자 안의 `driver`는 생성자 인자(기본값으로 새로 만든 판단기)를 가리키므로, 실행기가 있을 때도 같은 판단기에
    // 명령이 가도록 버튼은 반드시 속성(this.driver)을 쓴다.
    private val sheet = ConfirmSheet(context, onAccept = { this.driver.accept() }, onDecline = { this.driver.decline() })
    private val screen = InterventionScreen(context,
        onPause = { this.driver.pause() }, onResume = { this.driver.resume() }, onCancelToday = { this.driver.cancelToday() },
        onAcknowledgeEnd = { this.driver.acknowledgeEnd(it); tick() })
    /** 1단계 화면에는 화면 제목이 있으므로 안내 자체 제목은 끈다(최종 시각 보정). */
    private val guideConfig = GuideConfig(backdropAlpha = 0f, showTitle = false)
    private var guide: PostureGuideView? = null
    /**
     * 3D 자세 안내 팝업(목표 밖 상태). 개입 화면 카드의 안내가 보이지 않을 때(개입 화면을 내렸거나 다른 앱을
     * 쓰는 중) 목표 밖이 되면 화면 위에 띄우고, 목표 안으로 들어오면 서서히 내린다. 다른 앱 위 창을 쓸 수 있으면 그 창에,
     * 아니면 이 층([layer]) 맨 위에 띄운다. 터치는 받지 않는다.
     */
    private var alertGuide: PostureGuideView? = null
    private var alertGuideFading = false
    private val alertGuideConfig = GuideConfig()
    private var effectsShown = false
    private var lastSession: SessionState? = null
    /** [개발자 시험] 개입 화면을 내려 아래 앱 화면(흑백·가림 미리보기)을 본다. */
    var screenCollapsed = false
    /** [개발자 시험] 슬라이더 각도(°). */
    var extraAngle: (() -> Double?)? = null

    val layer: FrameLayout = object : FrameLayout(context) {
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            val link = runtimeLink
            // 실행기가 있으면 실행기의 틱이 끝날 때마다 이 층을 다시 그린다(이 층은 판단기를 진행하지 않는다).
            if (runtime != null && link != null) runtime.attachScreen(link)
            else if (autoTick) ticker.start({ isAttachedToWindow }) { tick() }
        }
        override fun onDetachedFromWindow() {
            ticker.stop()
            scope.coroutineContext.cancelChildren() // 후보 조회 취소(결과가 떨어진 화면에 반영되지 않게)
            val link = runtimeLink
            if (runtime != null && link != null) {
                // 12-02: 휴대폰 전체 효과는 실행기가 계속 건다(앱을 닫아도 개입 유지). 이 층의 3D 엔진만 해제한다.
                runtime.detachScreen(link)
                removeGuide()
            } else {
                // 효과 해제·3D 엔진 해제(새 화면이 새로 만든다). 회전 중에는 휴대폰 전체 효과를 그대로 두고 새 화면이 이어 그린다.
                if (keepPhoneEffects()) removeGuide() else release()
            }
            super.onDetachedFromWindow()
        }
    }.apply {
        addView(screen.root, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(overlayView, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        addView(sheet.view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        screen.root.visibility = View.GONE
    }

    fun tick() {
        // 12-02: 실행기가 있으면 실행기가 이미 진행한 판단기 결과를 그대로 그린다(여기서 진행하지 않는다).
        val v = if (runtime != null) driver.view
        else driver.step(clock.mono(), clock.wall(), SystemClock.elapsedRealtime(), settingsStore.load(), extraAngle?.invoke())
        val st = driver.lastState
        if (st == null) {
            // 상태 없음: 아무것도 띄우지 않고 후보도 조회하지 않는다.
            hideAll()
            return
        }
        if (st.session == SessionState.IDLE && lastSession != SessionState.IDLE) loadCandidates()
        lastSession = st.session
        if (runtime != null) {
            renderScreen(v, alertWanted = runtime.alertWanted, guidance = runtime.currentGuidance)
            return
        }
        val inSession = st.session == SessionState.ACTIVE || st.session == SessionState.PAUSED
        // 개발자 모드의 다른 앱 위 시험이 켜져 있으면: 실제 세션이 있으면 시험을 끄고, 없으면 휴대폰 전체 효과를 건드리지 않는다.
        if (phoneWide && DevPhoneEffectTest.active && inSession) DevPhoneEffectTest.stop("실제 개입 세션 시작")
        val phoneBusy = phoneWide && DevPhoneEffectTest.active
        val alertWanted = !phoneBusy && wantsAlertGuide(v)
        if (!phoneBusy) driver.lastFrame?.let {
            renderer.render(it.effect, keepOverlayWindow = alertWanted)
            effectsShown = true
        }
        if (alertWanted) showAlertGuide() else hideAlertGuide()
        if (v is InterventionView.Running) driver.lastFrame?.guidance?.let {
            // 목표 시각 안내(TargetTimeGuidance): 시점마다 한 번만 나오므로 나온 그 프레임에 토스트로도 띄운다.
            currentGuidance = it
            Toast.makeText(context.applicationContext, it, Toast.LENGTH_LONG).show()
        }
        renderScreen(v, alertWanted, currentGuidance)
    }

    /** 확인 시트·개입 화면 카드(앱 안). [alertWanted]면 3D 안내 팝업이 떠 있으므로 카드 안내는 내린다. */
    private fun renderScreen(v: InterventionView, alertWanted: Boolean, guidance: String?) {
        when (v) {
            InterventionView.None -> { sheet.hide(); showScreen(false); removeGuide() }
            is InterventionView.Confirm -> { showScreen(false); removeGuide(); sheet.show(v) }
            is InterventionView.Running -> {
                sheet.hide()
                screen.setGuidance(if (v.paused) null else guidance)
                screen.render(v)
                showScreen(true)
                // 흑백 단계 안내가 떠 있으면 카드 안내는 내린다(3D 엔진을 둘 띄우지 않는다).
                if (v.showGuide && !alertWanted) renderGuide() else removeGuide()
            }
            is InterventionView.Ended -> {
                sheet.hide(); removeGuide()
                screen.render(v)
                showScreen(true)
            }
        }
        if (v !is InterventionView.Running) currentGuidance = null
    }

    /** 마지막으로 받은 목표 시각 안내. 세션 화면을 떠나면 지운다. */
    private var currentGuidance: String? = null

    /** @return 여기서 처리했으면 true. 확인 시트는 응답이 필요하고, 종료 화면은 "확인"과 같다. */
    fun handleBack(): Boolean = when (val v = driver.view) {
        is InterventionView.Confirm -> {
            Toast.makeText(context, "개입을 시작할지 골라 주세요.", Toast.LENGTH_SHORT).show(); true
        }
        is InterventionView.Ended -> { driver.acknowledgeEnd(v.key); tick(); true }
        else -> false
    }

    /** 효과를 모두 내리고 3D 엔진을 해제한다. 개발자 모드의 다른 앱 위 시험 중이면 휴대폰 전체 효과는 그 시험에 맡긴다. */
    fun release() {
        if (runtime != null) { removeGuide(); return } // 휴대폰 전체 효과·팝업은 실행기가 관리한다
        if (!(phoneWide && DevPhoneEffectTest.active)) renderer.release()
        effectsShown = false
        removeGuide()
        removeAlertGuide()
    }

    /** 목표 밖(흑백) 상태로 개입 중인데 개입 화면 카드의 안내가 보이지 않으면 true(3D 자세 안내 팝업). */
    private fun wantsAlertGuide(v: InterventionView): Boolean {
        val effect = driver.lastFrame?.effect ?: return false
        if (v !is InterventionView.Running || v.paused || !v.showGuide) return false
        if (!effect.grayscale) return false
        val cardVisible = screen.root.visibility == View.VISIBLE && layer.hasWindowFocus()
        return !cardVisible
    }

    /** 다른 앱 위 창이 있으면 그 창, 없으면 이 층. */
    private fun alertGuideParent(): FrameLayout = phoneOverlay?.takeIf { it.isAvailable() }?.windowView ?: layer

    private fun showAlertGuide() {
        val parent = alertGuideParent()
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
        guideInput(alertGuideConfig)?.let { view.render(it, SystemClock.elapsedRealtime()) }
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

    private fun hideAll() {
        sheet.hide()
        showScreen(false)
        if (effectsShown) release()
    }

    private fun showScreen(show: Boolean) {
        screen.root.visibility = if (show && !screenCollapsed) View.VISIBLE else View.GONE
    }

    private fun renderGuide() {
        val g = guide ?: PostureGuideView(context).also {
            guide = it
            screen.guideBox.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        guideInput(guideConfig)?.let { g.render(it, SystemClock.elapsedRealtime()) }
    }

    /**
     * 판정과 같은 좌표의 3D 안내 입력. 판정이 없으면(슬라이더·센서 없음) 목표 자세만. 목표도 없으면 null.
     * 12-01: 화면 내용 축 그대로 그린다(안내 화면 회전 없음). 각도 글자에는 지금 판정 기준을 함께 보여 준다.
     */
    private fun guideInput(config: GuideConfig): GuideInput? {
        val j = driver.lastJudgement
        val limit = driver.presenter.controller.tracker.config.enterOutsideDegrees
        val turn = Math.floorMod(guideQuarterTurns(), 4) * 90
        if (j != null) return GuideInput.from(j, config = config, limitDegrees = limit).copy(viewRotationDeg = turn)
        val target = driver.presenter.judge.target ?: driver.presenter.controller.target ?: return null
        return GuideInput(current = null, target = target, config = config, viewRotationDeg = turn)
    }

    private fun removeGuide() {
        val g = guide ?: return
        guide = null
        screen.guideBox.removeView(g) // 떼면 Filament 엔진·모델이 해제된다
    }

    private fun loadCandidates() {
        scope.launch {
            val load = try { candidates.load() } catch (e: Exception) { CandidateLoad.Failed(e.javaClass.simpleName) }
            layer.post { if (layer.isAttachedToWindow) driver.candidates = load }
        }
    }

    private companion object {
        const val TICK_MS = 200L
    }
}
