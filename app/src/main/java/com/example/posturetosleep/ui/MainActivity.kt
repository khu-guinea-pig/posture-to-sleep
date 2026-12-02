package com.example.posturetosleep.ui

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.example.posturetosleep.core.AppCore
import com.example.posturetosleep.core.AppCoreProvider
import com.example.posturetosleep.data.SupabaseConfig
import com.example.posturetosleep.sensing.DeviceInputs
import com.example.posturetosleep.ui.dev.LiveDebugStatus
import com.example.posturetosleep.ui.candidate.CandidateReadyNotifier
import com.example.posturetosleep.notification.ConfirmationNotification
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.SupabaseExperimentApi
import com.example.posturetosleep.ui.home.ParticipantNavigator
import com.example.posturetosleep.ui.home.AppCoreParticipantInfo
import com.example.posturetosleep.ui.home.ProfileScreen
import com.example.posturetosleep.ui.intervention.DevPhoneEffectTest
import com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput
import com.example.posturetosleep.ui.intervention.ZoneWindowStore
import com.example.posturetosleep.ui.session.InterventionRuntime
import com.example.posturetosleep.ui.intervention.MaskSettingsStore
import com.example.posturetosleep.ui.main.AppPhase
import com.example.posturetosleep.ui.main.AppScreens
import com.example.posturetosleep.ui.main.AppCoreTargetPosture
import com.example.posturetosleep.ui.main.MainShell
import com.example.posturetosleep.ui.main.RetainedUiState
import com.example.posturetosleep.ui.main.SavedUiState
import com.example.posturetosleep.ui.main.ScreenDrafts
import com.example.posturetosleep.ui.main.ScreenHandle
import com.example.posturetosleep.ui.main.StateCodec
import com.example.posturetosleep.ui.nav.AppNavigator
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.nav.RouteNavigator
import com.example.posturetosleep.ui.onboarding.AndroidPermissions
import com.example.posturetosleep.ui.onboarding.NotConnectedRegistrar
import com.example.posturetosleep.ui.onboarding.OnboardingFlow
import com.example.posturetosleep.ui.onboarding.OnboardingHost
import com.example.posturetosleep.ui.onboarding.RegistrationStatus
import com.example.posturetosleep.ui.session.InterventionHost
import com.example.posturetosleep.ui.main.UiStores
import com.example.posturetosleep.ui.onboarding.OnboardingStore
import com.example.posturetosleep.ui.onboarding.ParticipantRegistrar
import com.example.posturetosleep.ui.onboarding.SupabaseRegistrar
import com.example.posturetosleep.ui.session.AppCoreInterventionSource
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore

/**
 * B 시험 진입점.
 * - 시작하면 온보딩 틀([OnboardingHost])을 띄운다: 스플래시 → (마쳤으면 홈) 동의 → ID → 수면 일정 → 권한 → 등록.
 *   등록은 서버 설정(`BuildConfig`의 Supabase 주소·키)이 있으면 [SupabaseRegistrar], 없으면 [NotConnectedRegistrar]
 *   (기기 안에서만 완료, "서버 등록 연결 전" 표시).
 * - 온보딩을 마치면 메인 화면: 경로 기록 하나([main], [AppNavigator])로 탭(홈·기록·설정, [MainShell])과 하위 화면
 *   ([AppScreens])을 함께 쌓는다. 화면은 **경로**로 열고, 맨 위 경로가 바뀔 때마다 화면을 새로 만든다.
 * - 뒤로 가기: 개입 층 → 온보딩 → 메인 경로(하위 화면 → 탭, 기록·설정 탭 → 홈) → 홈에서 2초 안에 한 번 더 누르면 종료.
 * - 개입 층([InterventionHost], 5단계): 모든 화면 위에 겹친다. main `AppCore`의 상태를 읽고 명령을 보낸다
 *   ([AppCoreInterventionSource], 프로세스 단일 객체).
 * - 7단계 2차(화면 회전): [onSaveInstanceState]에 [SavedUiState](경로 문자열·입력 중 값)만 담고, [onCreate]에서 같은
 *   경로의 화면을 새로 만든다. View·Context는 저장하지 않으며, 복원 과정에서 AppCommand·이벤트를 보내지 않는다.
 *   개발자 경로는 디버그 빌드에서만 되살린다. 깨진 값이면 처음(스플래시)부터.
 *   개입 driver와 개발자 시험 내부 상태는 [RetainedUiState]로 회전 동안 같은 객체를 넘긴다(3차).
 * - 저장: 수면 일정·참여자 ID는 main `LocalSettingsStore`(DataStore)에, 동의·등록 상태는 B 화면 전용 저장소에
 *   둔다([UiStores]). 앱을 다시 실행해도 유지된다.
 */
class MainActivity : Activity() {
    private lateinit var appCore: AppCore
    private lateinit var appInterventionSource: AppCoreInterventionSource
    private lateinit var store: BedtimeSettingsStore
    private lateinit var onboardingStore: OnboardingStore
    private lateinit var permissions: AndroidPermissions
    private lateinit var registrar: ParticipantRegistrar
    private lateinit var stores: UiStores.Stores
    /** 후보 준비 알림을 눌러 들어왔으면 메인에 들어가자마자 후보 목록을 연다. */
    private var openCandidatesOnEnter = false
    /** 온보딩 중이면 그 틀. 뒤로 가기를 먼저 넘긴다. */
    private var onboarding: OnboardingHost? = null
    private var phase = AppPhase.ONBOARDING
    /** 메인 경로 기록(탭 + 하위 화면). 맨 위가 지금 화면. */
    private val main = AppNavigator(AppRoute.Home)
    private var shell: MainShell? = null
    private lateinit var screens: AppScreens
    /** 지금 보이는 하위 화면(탭이면 null). 입력 중 값을 저장할 때 읽는다. */
    private var currentHandle: ScreenHandle? = null
    /** 복원 직후 맨 위 화면에 한 번만 넘길 입력 중 값. */
    private var pendingDrafts: ScreenDrafts? = null
    /** 지금 그린 경로의 키(화면을 떠날 때 후보 목록의 보고 있는 후보를 기억하려고). */
    private var currentRouteKey: String? = null
    /** 후보 목록 경로별 보고 있던 후보 ID. 미리보기에서 돌아오거나 회전 뒤 같은 후보에 초점(View 대신 경로 기준). */
    private val listFocus = HashMap<String, String>()
    /** 기록하지 않고 잠깐 보여 주는 화면(이전 연결 지점 [ParticipantNavigator.open]용, 회전 때 복원하지 않음). */
    private var transientView: View? = null
    private var lastBackAtMs = 0L
    private var backCallback: OnBackInvokedCallback? = null
    /** 지금 화면을 담는 틀. 그 위에 개입 층을 겹친다. */
    private lateinit var screenFrame: FrameLayout
    private lateinit var intervention: InterventionHost
    /** 구성 변경(화면 회전) 동안 넘기는 객체 묶음. View는 넣지 않는다(7단계). */
    private lateinit var retained: RetainedUiState
    private val allowDevRoutes: Boolean by lazy { ProfileScreen.isDebugBuild(this) }
    private val maskStore by lazy { MaskSettingsStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        appCore = AppCoreProvider.get(this)
        appInterventionSource = AppCoreInterventionSource.get(this)
        openCandidatesOnEnter = intent?.getBooleanExtra(CandidateReadyNotifier.EXTRA_OPEN_CANDIDATES, false) == true
        CandidateReadyNotifier.schedule(this) // 후보 준비 확인(B 전용 주기 작업, 이미 있으면 그대로)
        UiStores.get(this).let {
            stores = it
            store = it.bedtime
            onboardingStore = it.onboarding
            permissions = AndroidPermissions(this, it.settings, it.settingsStore, it.prefs)
            val server = SupabaseConfig.fromBuildConfig()
            registrar = if (server.isConfigured) SupabaseRegistrar(SupabaseExperimentApi(server), it.prefs) else NotConnectedRegistrar
        }
        @Suppress("DEPRECATION") // 일반 Activity의 구성 변경 객체 전달(AndroidX 없이). 프로세스 종료 시에는 null.
        retained = lastNonConfigurationInstance as? RetainedUiState ?: RetainedUiState()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+: 시스템 뒤로 가기(버튼·제스처)를 직접 처리한다.
            val callback = OnBackInvokedCallback { handleBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        }
        // 흑백을 켠 채 앱이 강제 종료됐을 때를 대비해 원래 색 보정 설정으로 되돌린다(새로 시작할 때만, 회전은 제외).
        // 우리가 켠 기록이 없거나 권한이 없으면 아무것도 하지 않는다.
        @Suppress("DEPRECATION")
        // 개발자 모드의 다른 앱 위 시험이 켜져 있으면 그 시험이 흑백을 관리한다(자동 종료 때 되돌림).
        // 12-02: 개입 실행기가 이미 돌고 있으면(수집 서비스가 먼저 띄웠거나 앱 화면을 닫았다 다시 연 경우) 그 실행기가
        // 흑백을 관리하므로 되돌리지 않는다(되돌리면 개입 중 흑백이 깜빡인다).
        if (lastNonConfigurationInstance == null && !DevPhoneEffectTest.active && !InterventionRuntime.isRunning) {
            SystemGrayscaleOutput.shared(this).restore()
        }
        // [개발자 모드] 판단 윈도우 길이 조절값(디버그 빌드에서만 바꿀 수 있다. 없으면 기본 3초).
        if (allowDevRoutes) ZoneWindowStore.load(this)
        screenFrame = FrameLayout(this)
        val rootFrame = FrameLayout(this).apply {
            addView(screenFrame, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        // 12-02: 일반 개입은 프로세스 수준 실행기([InterventionRuntime])가 판단하고 휴대폰 전체 효과를 건다. 앱 화면을 닫아도
        // (뒤로 가기 두 번·최근 앱에서 밀어서 닫기) 개입이 이어진다. 이 층은 실행기의 판단기를 읽어 시트·카드만 그린다.
        // 판단기가 프로세스에 하나라 화면 회전·화면 재생성에도 같은 객체를 쓴다(명령 재발행 없음).
        val runtime = InterventionRuntime.get(this)
        retained.interventionDriver = runtime.driver
        intervention = InterventionHost(this, appInterventionSource, stores.candidates, store, filterTarget = rootFrame,
            runtime = runtime)
        rootFrame.addView(intervention.layer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(rootFrame)
        screens = AppScreens(this, store, permissions, stores.candidates, retained, routes, legacy, allowDevRoutes,
            debugStatus = LiveDebugStatus(
                state = { appCore.state.value },
                collecting = { DeviceInputs.diagnostics.value.running },
                trigger = { DeviceInputs.triggerStatus.value },
                effect = { retained.interventionDriver?.lastFrame?.effect },
                mask = { maskStore.load().style.label }
            ),
            measurementStartedAt = { stores.settings.current.measurementStartedAt })

        handleConfirmationIntent(intent) // 확인 알림을 눌러 열었으면(새로 열림)

        val saved = runCatching { savedInstanceState?.let { readSaved(it) } }.getOrNull()
        if (saved == null) {
            startOnboarding(null) // 새로 시작(또는 깨진 값): 스플래시부터
            return
        }
        val complete = OnboardingFlow.firstIncomplete(onboardingStore.load(), store.load()) == null
        when (StateCodec.phaseToRestore(saved, complete)) {
            AppPhase.MAIN -> enterMain(saved)
            AppPhase.ONBOARDING -> startOnboarding(saved.takeIf { it.phase == AppPhase.ONBOARDING })
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val host = onboarding
        val bedtime = if (phase == AppPhase.ONBOARDING) host?.bedtimeDraft() else currentHandle?.bedtimeDraft?.invoke()
        val saved = SavedUiState(
            phase = phase,
            onboardingRoutes = host?.saveRoutes().orEmpty(),
            mainRoutes = if (phase == AppPhase.MAIN) main.save() else emptyList(),
            participantIdDraft = host?.idDraft(),
            bedtimeDraft = bedtime?.let { StateCodec.encodeBedtime(it) },
            candidateFocus = currentHandle?.candidateFocus?.invoke()
                ?: main.history.firstNotNullOfOrNull { listFocus[it.key] }.takeIf { phase == AppPhase.MAIN }
        )
        for ((k, v) in saved.toMap()) {
            when (v) {
                is String -> outState.putString(k, v)
                is ArrayList<*> -> outState.putStringArrayList(k, ArrayList(v.filterIsInstance<String>()))
            }
        }
    }

    @Deprecated("Activity API; used without AndroidX to keep objects across configuration changes")
    @Suppress("DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any = retained

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.getBooleanExtra(CandidateReadyNotifier.EXTRA_OPEN_CANDIDATES, false)) {
            if (phase == AppPhase.MAIN) routes.go(AppRoute.CandidateList) else openCandidatesOnEnter = true
        }
        handleConfirmationIntent(intent) // 이미 열려 있던 앱(SINGLE_TOP)
    }

    /**
     * main 확인 알림(PR #22)을 눌러 열렸을 때. 확인 카드를 띄우는 기준은 세션 상태(`CONFIRMATION`)이고 개입 층이 모든 화면
     * 위에서 그 상태를 그리므로, 여기서는 보조 신호로 개입 층을 바로 한 번 다시 그리고, 그 사이 확인 대기가 해제됐으면
     * (재확인 해제·응답 완료) 안내만 보여 준다. 회전으로 다시 처리하지 않도록 extra를 지운다.
     */
    private fun handleConfirmationIntent(intent: android.content.Intent?) {
        if (intent?.getBooleanExtra(ConfirmationNotification.EXTRA_OPEN_CONFIRMATION, false) != true) return
        intent.removeExtra(ConfirmationNotification.EXTRA_OPEN_CONFIRMATION)
        intervention.layer.post { intervention.tick() }
        intervention.layer.postDelayed({
            if (!isFinishing && appCore.state.value.session != SessionState.CONFIRMATION &&
                appCore.state.value.session != SessionState.ACTIVE
            ) Toast.makeText(this, "개입 확인 시간이 지났어요. 조건이 다시 맞으면 알려 드릴게요.", Toast.LENGTH_LONG).show()
        }, CONFIRMATION_SETTLE_MS)
    }

    override fun onResume() {
        super.onResume()
        // 앱 설정 화면 등에서 돌아오면 권한 상태를 다시 그린다.
        if (::permissions.isInitialized) permissions.notifyChanged()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        this.permissions.onPermissionResult(requestCode)
    }

    override fun onDestroy() {
        if (::permissions.isInitialized) permissions.release()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            backCallback?.let { onBackInvokedDispatcher.unregisterOnBackInvokedCallback(it) }
        }
        super.onDestroy()
    }

    /** Android 12(API 31·32)용. 13 이상에서는 위의 콜백이 대신 불린다. */
    @Deprecated("Android 13+ uses OnBackInvokedCallback")
    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        handleBack()
    }

    private fun handleBack() {
        if (intervention.handleBack()) return // 개입 확인 시트·종료 화면
        if (transientView != null) { renderMain(); return }
        if (phase == AppPhase.ONBOARDING) {
            if (onboarding?.handleBack() == true) return // 온보딩 안에서 이전 단계로
        } else if (main.back()) return // 하위 화면 → 탭, 기록·설정 탭 → 홈
        // 첫 화면: 두 번 눌러야 종료
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackAtMs <= EXIT_WINDOW_MS) {
            finish()
        } else {
            lastBackAtMs = now
            Toast.makeText(this, "뒤로 가기를 한 번 더 누르면 앱이 종료돼요.", Toast.LENGTH_SHORT).show()
        }
    }

    private fun show(view: View) {
        screenFrame.removeAllViews()
        (view.parent as? ViewGroup)?.removeView(view)
        screenFrame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    // ---- 온보딩 ----

    private fun startOnboarding(saved: SavedUiState?) {
        phase = AppPhase.ONBOARDING
        currentHandle = null
        val host = OnboardingHost(this, store, onboardingStore, registrar, permissions,
            restoreRoutes = saved?.let { StateCodec.sanitizeOnboarding(it.onboardingRoutes) },
            pendingIdDraft = saved?.participantIdDraft,
            pendingBedtimeDraft = saved?.bedtimeDraft?.let { StateCodec.decodeBedtime(it) }
        ) { result ->
            if (result == RegistrationStatus.NotConnected) {
                Toast.makeText(this, "서버 등록 연결 전이라 기기 안에서만 시작했어요.", Toast.LENGTH_LONG).show()
            }
            enterMain(null)
        }
        onboarding = host
        show(host.root)
    }

    // ---- 메인(탭 + 하위 화면) ----

    /** 메인으로 들어간다. [saved]가 있으면 그 경로·입력 중 값으로 되살리고, 없으면 홈부터. */
    private fun enterMain(saved: SavedUiState?) {
        phase = AppPhase.MAIN
        onboarding = null
        shell = MainShell(this, store, AppCoreParticipantInfo(onboardingStore, appCore, stores.cachedPhase),
            AppCoreTargetPosture(appCore, stores::candidateLabel, stores.cachedPhase), main, routes,
            measurementStartedAt = { stores.settings.current.measurementStartedAt })
        main.listener = { renderMain() }
        if (saved == null) {
            main.resetTo(AppRoute.Home)
            if (openCandidatesOnEnter) {
                openCandidatesOnEnter = false
                routes.go(AppRoute.CandidateList)
            }
            return
        }
        pendingDrafts = ScreenDrafts(bedtime = saved.bedtimeDraft?.let { StateCodec.decodeBedtime(it) })
        val restored = StateCodec.sanitizeMain(saved.mainRoutes, allowDevRoutes)
        saved.candidateFocus?.let { focus ->
            restored.filter { it == AppRoute.CandidateList || it == AppRoute.DevCandidateTest }.forEach { listFocus[it.key] = focus }
        }
        main.restore(restored.map { it.key }, allowDevRoutes, fallback = AppRoute.Home)
    }

    /** 맨 위 경로를 그린다. 탭이면 [MainShell], 아니면 [AppScreens]. 만들 수 없는 경로면 홈으로. */
    private fun renderMain() {
        transientView = null
        // 떠나는 화면이 후보 목록이면 보고 있던 후보를 기억한다
        val leaving = currentRouteKey
        currentHandle?.candidateFocus?.invoke()?.let { if (leaving != null) listFocus[leaving] = it }
        val route = main.current
        currentRouteKey = route.key
        retained.prune(main.history) // 기록에서 빠진 시험 상태는 버린다
        val alive = main.history.map { it.key }.toSet()
        listFocus.keys.retainAll(alive)
        val drafts = (pendingDrafts.also { pendingDrafts = null } ?: ScreenDrafts())
            .let { if (it.candidateFocus == null) it.copy(candidateFocus = listFocus[route.key]) else it }
        val tab = route.tab
        if (tab != null) {
            currentHandle = null
            val s = shell ?: return
            show(s.root)
            s.showTab(tab)
            return
        }
        val handle = screens.create(route, drafts)
        if (handle == null) {
            main.resetTo(AppRoute.Home) // 다시 renderMain이 불린다
            return
        }
        currentHandle = handle
        show(handle.view)
    }

    /** 화면 이동은 경로로(회전 뒤 같은 화면을 다시 만들 수 있게). */
    private val routes = object : RouteNavigator {
        override fun go(route: AppRoute) {
            if (route.devOnly && !allowDevRoutes) return
            main.push(route)
        }
        override fun back() = handleBack()
    }

    /** 이전 개발자 화면([com.example.posturetosleep.ui.home.DeveloperModeScreen])이 쓰는 기존 연결 지점 → 경로. */
    private val legacy = object : ParticipantNavigator {
        override fun open(view: View) { transientView = view; show(view) }
        override fun back() = handleBack()
        override fun editBedtime() = routes.go(AppRoute.EditSleepSchedule)
        override fun openInterventionFlowTest() = routes.go(AppRoute.DevFlowTest)
        override fun openPostureEffectTest() = routes.go(AppRoute.DevPostureTest)
    }

    private fun readSaved(b: Bundle): SavedUiState? {
        val map = HashMap<String, Any?>()
        for (k in SavedUiState.STRING_KEYS) map[k] = b.getString(k)
        for (k in SavedUiState.LIST_KEYS) map[k] = b.getStringArrayList(k)
        return SavedUiState.fromMap(map)
    }

    private companion object {
        /** 첫 화면에서 두 번째 뒤로 가기를 받아 주는 시간. */
        const val EXIT_WINDOW_MS = 2_000L
        /** 알림으로 열린 뒤 저장된 세션 복구를 기다리는 시간(앱이 새로 뜬 경우). */
        const val CONFIRMATION_SETTLE_MS = 1_500L
    }
}
