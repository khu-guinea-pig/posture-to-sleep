package com.example.posturetosleep.ui

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import android.window.OnBackInvokedCallback
import android.window.OnBackInvokedDispatcher
import com.example.posturetosleep.ui.home.NotConnectedParticipantInfo
import com.example.posturetosleep.ui.home.ParticipantNavigator
import com.example.posturetosleep.ui.home.ParticipantShell
import com.example.posturetosleep.ui.intervention.InterventionFlowScreen
import com.example.posturetosleep.ui.intervention.PostureTestScreen
import com.example.posturetosleep.ui.intervention.SystemGrayscaleOutput
import com.example.posturetosleep.ui.settings.BedtimeSettingsScreen
import com.example.posturetosleep.ui.settings.InMemoryBedtimeSettingsStore

/**
 * B 시험 진입점. 최종 화면 구조는 팀 통합 후 정한다.
 * - 취침·기상 시각이 없으면 온보딩 입력부터, 있으면 참여자 홈(홈·내 프로필)을 보여 준다(US-01).
 *   [연결 지점] 최초 실행 순서(안내·동의 → ID → 시각 → 집 위치·권한 → 등록·측정 시작 → 홈)는
 *   [com.example.posturetosleep.ui.home.OnboardingStep] 참고. 지금은 시각 입력만 있다.
 * - 뒤로 가기: 이전 화면으로 돌아간다. 첫 화면에서는 2초 안에 한 번 더 눌러야 앱이 종료된다.
 * [연결 지점] 설정 저장은 지금 가짜(프로세스 메모리)라 앱을 다시 실행하면 비어 있다.
 */
class MainActivity : Activity() {
    private val store = InMemoryBedtimeSettingsStore.shared
    /** 화면 이동 기록. 마지막 원소가 지금 화면이다. */
    private val history = ArrayDeque<View>()
    private var lastBackAtMs = 0L
    private var backCallback: OnBackInvokedCallback? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            // Android 13+: 시스템 뒤로 가기(버튼·제스처)를 직접 처리한다.
            val callback = OnBackInvokedCallback { handleBack() }
            onBackInvokedDispatcher.registerOnBackInvokedCallback(OnBackInvokedDispatcher.PRIORITY_DEFAULT, callback)
            backCallback = callback
        }
        // 흑백을 켠 채 앱이 강제 종료됐을 때를 대비해 원래 색 보정 설정으로 되돌린다.
        // 우리가 켠 기록이 없거나 권한이 없으면 아무것도 하지 않는다.
        SystemGrayscaleOutput(this).restore()
        if (store.load().isComplete) showRoot(shell().root) else showRoot(onboardingView())
    }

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
        if (history.size > 1) {
            history.removeLast()
            setContentView(history.last())
            return
        }
        if (shell?.handleBack() == true) return // '내 프로필' → '홈'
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
        setContentView(view)
    }

    /** 기록을 비우고 첫 화면으로 둔다(온보딩 완료 후 메뉴). */
    private fun showRoot(view: View) {
        history.clear()
        open(view)
    }

    private fun onboardingView(): View =
        BedtimeSettingsScreen(this, store, onboarding = true) { showRoot(shell().root) }.root

    /** 참여자 홈(홈·내 프로필 탭). 첫 화면으로 쓴다. */
    private var shell: ParticipantShell? = null

    private fun shell(): ParticipantShell =
        ParticipantShell(this, store, NotConnectedParticipantInfo, navigator).also { shell = it }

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
