package com.example.posturetosleep.ui.onboarding

import android.content.Context
import android.view.View
import android.widget.FrameLayout
import com.example.posturetosleep.ui.nav.AppNavigator
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.BedtimeSettingsScreen
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import java.time.LocalDate
import java.time.ZoneId

/**
 * 온보딩 틀(2단계). 순서: Splash → 실험 안내([ExperimentGuideScreen] 4쪽) → Consent → ParticipantId → SleepSchedule → Permissions → (등록).
 * - 화면 이동은 [AppNavigator], 화면 View는 경로가 바뀔 때마다 새로 만든다(상태는 저장소에 있음).
 * - 스플래시 뒤: 이미 온보딩을 마쳤으면 바로 [onComplete], 아니면 아직 끝내지 않은 첫 화면부터.
 * - 권한 화면의 계속하기 → [registrar]로 등록 시도. 결과:
 *   연결 전([RegistrationStatus.NotConnected]) 또는 성공 → 완료, 중복 ID → ID 화면으로(빨간 안내), 실패 → 권한 화면에 안내.
 * - 저장은 [OnboardingStore]·[BedtimeSettingsStore](main 설정 저장소와 B 화면 전용 저장, 앱을 다시 켜도 유지).
 * - 7단계(화면 회전): [saveRoutes]·[idDraft]·[bedtimeDraft]를 Activity가 Bundle에 담고, 다시 만들 때 [restoreRoutes]와
 *   입력 중 값을 넘긴다. 입력 중 값은 그 화면을 처음 다시 그릴 때 한 번만 쓴다. 저장소 값은 바꾸지 않는다.
 */
class OnboardingHost(
    private val context: Context,
    private val bedtimeStore: BedtimeSettingsStore,
    private val store: OnboardingStore,
    private val registrar: ParticipantRegistrar,
    private val permissions: PermissionStatusSource,
    /** 7단계: 되살릴 온보딩 경로(이미 정리된 목록). null이면 스플래시부터. */
    restoreRoutes: List<AppRoute>? = null,
    /** 7단계: 회전 전 입력 중이던 참여자 ID. */
    private var pendingIdDraft: String? = null,
    /** 7단계: 회전 전 입력 중이던 수면 일정. */
    private var pendingBedtimeDraft: BedtimeSettings? = null,
    /** 온보딩 완료. 등록 결과(연결 전·성공)를 함께 넘긴다. */
    private val onComplete: (RegistrationStatus) -> Unit
) {
    private val navigator = AppNavigator(AppRoute.Splash)
    private var registering = false
    /** 등록 실패 안내(권한 화면에 표시). */
    private var registrationError: String? = null

    val root: FrameLayout = FrameLayout(context)
    private var idScreen: ParticipantIdScreen? = null
    private var bedtimeScreen: BedtimeSettingsScreen? = null

    init {
        navigator.listener = { show(it) }
        if (restoreRoutes.isNullOrEmpty()) show(navigator.current)
        else navigator.restore(restoreRoutes.map { it.key }, allowDevRoutes = false, fallback = AppRoute.Splash)
    }

    /** 지금 온보딩 경로 목록(저장용). */
    fun saveRoutes(): List<String> = navigator.save()

    /** 지금 ID 화면이면 입력 중 문자열, 아니면 null. */
    fun idDraft(): String? = idScreen?.takeIf { navigator.current == AppRoute.ParticipantId }?.currentText()

    /** 지금 수면 일정 화면이면 입력 중 값, 아니면 null. */
    fun bedtimeDraft(): BedtimeSettings? = bedtimeScreen?.takeIf { navigator.current == AppRoute.SleepSchedule }?.currentDraft()

    /** 시스템 뒤로 가기. 처리했으면 true, 첫 화면이면 false(앱이 종료 여부를 정함). */
    fun handleBack(): Boolean {
        if (navigator.current == AppRoute.Splash) return true // 스플래시 중에는 무시
        return navigator.back()
    }

    private fun show(route: AppRoute) {
        val view = when (route) {
            AppRoute.Splash -> SplashScreen(context) { afterSplash() }.root
            is AppRoute.OnboardingGuide -> {
                // 아직 등록 전이라 측정 시작일이 없다 → 오늘 기준 일정
                val today = LocalDate.now()
                ExperimentGuideScreen(context, route.page, ExperimentSchedule.from(null, ZoneId.systemDefault(), today), today,
                    onBack = if (route.page > 1) ({ navigator.back() }) else null, lastButtonLabel = "다음") {
                    navigator.push(if (route.page < ExperimentGuideScreen.PAGES) AppRoute.OnboardingGuide(route.page + 1) else AppRoute.Consent)
                }.root
            }
            AppRoute.Consent -> ConsentScreen(context) {
                store.save(store.load().copy(consentAccepted = true))
                navigator.push(AppRoute.ParticipantId)
            }.root
            AppRoute.ParticipantId -> {
                val p = store.load()
                val draft = pendingIdDraft.also { pendingIdDraft = null }
                ParticipantIdScreen(
                    context, draft ?: p.participantId, OnboardingFlow.stepOf(route),
                    duplicateMessage = if (p.registration == RegistrationStatus.DuplicateId)
                        "이미 사용 중인 ID예요. 다른 ID를 입력해 주세요." else null,
                    onBack = { navigator.back() }
                ) { id ->
                    store.save(OnboardingFlow.withParticipantId(store.load(), id))
                    navigator.push(AppRoute.SleepSchedule)
                }.also { idScreen = it }.root
            }
            AppRoute.SleepSchedule -> BedtimeSettingsScreen(
                context, bedtimeStore, onboarding = true,
                step = OnboardingFlow.stepOf(route),
                onBack = { navigator.back() },
                initialDraft = pendingBedtimeDraft.also { pendingBedtimeDraft = null }
            ) { navigator.push(AppRoute.Permissions) }.also { bedtimeScreen = it }.root
            AppRoute.Permissions -> PermissionsScreen(
                context, permissions, OnboardingFlow.stepOf(route), registrationError,
                onBack = { navigator.back() }
            ) { register() }.root
            else -> return // 온보딩 밖 경로는 다루지 않는다
        }
        root.removeAllViews()
        root.addView(view, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
    }

    private fun afterSplash() {
        val next = OnboardingFlow.firstIncomplete(store.load(), bedtimeStore.load())
        if (next == null) onComplete(store.load().registration) else navigator.replace(next)
    }

    private fun register() {
        if (registering) return
        val p = store.load()
        val id = p.participantId ?: run { navigator.push(AppRoute.ParticipantId); return }
        // data-contract 3.1·7.2-1: 필수 시각과 로컬 집 위치를 설정한 뒤 등록한다. 측정·개입에 필요한 권한도 함께 확인한다.
        val missing = PermissionRules.missingForRegistration(permissions::status)
        if (missing.isNotEmpty()) {
            registrationError = "등록하려면 먼저 설정해 주세요: ${missing.joinToString(", ") { it.title }}"
            show(navigator.current)
            return
        }
        registering = true
        registrar.register(id, bedtimeStore.load()) { result ->
            registering = false
            val (next, route) = OnboardingFlow.afterRegistration(store.load(), result)
            store.save(next)
            registrationError = (result as? RegistrationStatus.Failed)?.let { "등록하지 못했어요: ${it.reason}. 다시 시도해 주세요." }
            when (route) {
                null -> onComplete(result)
                AppRoute.ParticipantId -> {
                    // 기록을 지우지 않고 ID 화면까지 되돌아간다(없으면 새로 연다)
                    while (navigator.current != AppRoute.ParticipantId && navigator.back()) Unit
                    if (navigator.current != AppRoute.ParticipantId) navigator.push(AppRoute.ParticipantId)
                    else show(AppRoute.ParticipantId) // 중복 안내를 띄우려고 다시 그림
                }
                else -> show(navigator.current) // 실패 안내와 함께 권한 화면 다시 그림
            }
        }
    }
}
