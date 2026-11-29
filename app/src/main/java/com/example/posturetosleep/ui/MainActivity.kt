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
import com.example.posturetosleep.ui.candidate.NotConnectedCandidates
import com.example.posturetosleep.ui.home.ParticipantNavigator
import com.example.posturetosleep.ui.main.MainShell
import com.example.posturetosleep.ui.main.RetainedUiState
import com.example.posturetosleep.ui.main.NotConnectedTargetPosture
import com.example.posturetosleep.ui.intervention.InterventionFlowScreen
import com.example.posturetosleep.ui.intervention.PostureTestScreen
import com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput
import com.example.posturetosleep.ui.onboarding.InMemoryOnboardingStore
import com.example.posturetosleep.ui.onboarding.NotConnectedPermissions
import com.example.posturetosleep.ui.onboarding.NotConnectedRegistrar
import com.example.posturetosleep.ui.onboarding.OnboardingHost
import com.example.posturetosleep.ui.onboarding.OnboardingParticipantInfo
import com.example.posturetosleep.ui.onboarding.RegistrationStatus
import com.example.posturetosleep.ui.session.InterventionHost
import com.example.posturetosleep.ui.session.NotConnectedIntervention
import com.example.posturetosleep.ui.settings.BedtimeSettingsScreen
import com.example.posturetosleep.ui.settings.InMemoryBedtimeSettingsStore

/**
 * B 시험 진입점. 최종 화면 구조는 단계별로 옮기는 중이다.
 * - 시작하면 온보딩 틀([OnboardingHost])을 띄운다: 스플래시 → (마쳤으면 홈) 동의 → ID → 수면 일정 → 권한 → 등록.
 *   [연결 지점] 등록은 A·C 연결 전이라 [NotConnectedRegistrar](기기 안에서만 완료, "서버 등록 연결 전" 표시).
 * - 온보딩을 마치면 참여자 홈(홈·내 프로필)을 보여 준다.
 * - 뒤로 가기: 이전 화면으로 돌아간다. 첫 화면에서는 2초 안에 한 번 더 눌러야 앱이 종료된다.
 * - 개입 층([InterventionHost], 5단계): 모든 화면 위에 겹친다. A 연결 전([NotConnectedIntervention])이라 아무것도 띄우지 않는다.
 * [연결 지점] 설정·동의·ID 저장은 지금 메모리라 앱을 다시 실행하면 비어 있다(알려진 한계, A의 로컬 저장과 연결 예정).
 */
class MainActivity : Activity() {
    private val store = InMemoryBedtimeSettingsStore.shared
    private val onboardingStore = InMemoryOnboardingStore.shared
    /** 온보딩 중이면 그 틀. 뒤로 가기를 먼저 넘긴다. */
    private var onboarding: OnboardingHost? = null
    /** 화면 이동 기록. 마지막 원소가 지금 화면이다. */
    private val history = ArrayDeque<View>()
    private var lastBackAtMs = 0L
    private var backCallback: OnBackInvokedCallback? = null
    /** 지금 화면을 담는 틀. 그 위에 개입 층을 겹친다. */
    private lateinit var screenFrame: FrameLayout
    private lateinit var intervention: InterventionHost
    /**
     * 구성 변경(화면 회전) 동안 넘기는 객체 묶음(7단계 1차: 연결 지점만). View는 넣지 않는다.
     * 2차 이후에 경로·일반 개입 driver·개발자 시험 상태를 여기에 연결한다. 지금은 동작을 바꾸지 않는다.
     */
    private lateinit var retained: RetainedUiState

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        @Suppress("DEPRECATION") // 일반 Activity의 구성 변경 객체 전달(AndroidX 없이). 프로세스 종료 시에는 null.
        retained = lastNonConfigurationInstance as? RetainedUiState ?: RetainedUiState()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+: 시스템 뒤로 가기(버튼·제스처)를 직접 처리한다.
            val callback = OnBackInvokedCallback { handleBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        }
        // 흑백을 켠 채 앱이 강제 종료됐을 때를 대비해 원래 색 보정 설정으로 되돌린다.
        // 우리가 켠 기록이 없거나 권한이 없으면 아무것도 하지 않는다.
        SystemGrayscaleOutput(this).restore()
        screenFrame = FrameLayout(this)
        val rootFrame = FrameLayout(this).apply {
            addView(screenFrame, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
        // [연결 지점] A의 AppCore·C의 후보 연결 전: 개입 화면·명령·기록을 만들지 않는다.
        intervention = InterventionHost(this, NotConnectedIntervention, NotConnectedCandidates, store, filterTarget = rootFrame)
        rootFrame.addView(intervention.layer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        setContentView(rootFrame)
        showRoot(onboardingView())
    }

    @Deprecated("Activity API; used without AndroidX to keep objects across configuration changes")
    @Suppress("DEPRECATION")
    override fun onRetainNonConfigurationInstance(): Any = retained

    override fun onDestroy() {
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
        if (history.size > 1) {
            history.removeLast()
            show(history.last())
            return
        }
        if (onboarding?.handleBack() == true) return // 온보딩 안에서 이전 단계로
        if (shell?.handleBack() == true) return // 기록·설정 탭 → 홈
        // 첫 화면: 두 번 눌러야 종료
        val now = SystemClock.elapsedRealtime()
        if (now - lastBackAtMs <= EXIT_WINDOW_MS) {
            finish()
        } else {
            lastBackAtMs = now
            Toast.makeText(this, "뒤로 가기를 한 번 더 누르면 앱이 종료돼요.", Toast.LENGTH_SHORT).show()
        }
    }

    /** 새 화면으로 이동(기록에 쌓는다). */
    private fun open(view: View) {
        history.addLast(view)
        show(view)
    }

    private fun show(view: View) {
        screenFrame.removeAllViews()
        (view.parent as? ViewGroup)?.removeView(view)
        screenFrame.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    /** 기록을 비우고 첫 화면으로 둔다(온보딩 완료 후 메뉴). */
    private fun showRoot(view: View) {
        history.clear()
        open(view)
    }

    private fun onboardingView(): View =
        OnboardingHost(this, store, onboardingStore, NotConnectedRegistrar, NotConnectedPermissions(this)) { result ->
            onboarding = null
            if (result == RegistrationStatus.NotConnected) {
                Toast.makeText(this, "서버 등록 연결 전이라 기기 안에서만 시작했어요.", Toast.LENGTH_LONG).show()
            }
            showRoot(shell().root)
        }.also { onboarding = it }.root

    /** 참여자 화면(홈·기록·설정 탭, 3단계). 첫 화면으로 쓴다. */
    private var shell: MainShell? = null

    private fun shell(): MainShell =
        MainShell(this, store, OnboardingParticipantInfo(onboardingStore), NotConnectedPermissions(this),
            NotConnectedTargetPosture, NotConnectedCandidates, navigator).also { shell = it }

    private val navigator = object : ParticipantNavigator {
        override fun open(view: View) = this@MainActivity.open(view)
        override fun back() = handleBack()
        override fun editBedtime() = open(
            BedtimeSettingsScreen(this@MainActivity, store, onboarding = false, onCancel = { handleBack() }) { handleBack() }.root
        )
        override fun openInterventionFlowTest() = open(InterventionFlowScreen(this@MainActivity, store) { handleBack() }.root)
        override fun openPostureEffectTest() =
            open(PostureTestScreen(this@MainActivity, header = "뒤로 가기로 개발자 모드에 돌아갑니다.").root)
    }

    private companion object {
        /** 첫 화면에서 두 번째 뒤로 가기를 받아 주는 시간. */
        const val EXIT_WINDOW_MS = 2_000L
    }
}
