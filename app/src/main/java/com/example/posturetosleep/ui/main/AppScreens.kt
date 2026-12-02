package com.example.posturetosleep.ui.main

import android.content.Context
import android.view.View
import com.example.posturetosleep.data.sync.SyncScheduler
import com.example.posturetosleep.ui.candidate.CandidateListScreen
import com.example.posturetosleep.ui.candidate.CandidatePreviewScreen
import com.example.posturetosleep.ui.candidate.CandidateRepository
import com.example.posturetosleep.ui.candidate.DevTestCandidates
import com.example.posturetosleep.ui.dev.DevGuideScreen
import com.example.posturetosleep.ui.dev.DevGuideState
import com.example.posturetosleep.ui.dev.DevMaskScreen
import com.example.posturetosleep.ui.dev.DevMenuScreen
import com.example.posturetosleep.ui.home.DeveloperModeScreen
import com.example.posturetosleep.ui.home.DebugStatusSource
import com.example.posturetosleep.ui.home.NotConnectedDebugStatus
import com.example.posturetosleep.ui.home.ParticipantNavigator
import com.example.posturetosleep.ui.intervention.InterventionFlowScreen
import com.example.posturetosleep.ui.intervention.PostureTestScreen
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.nav.RouteNavigator
import com.example.posturetosleep.ui.onboarding.ExperimentGuideScreen
import com.example.posturetosleep.ui.onboarding.ExperimentSchedule
import com.example.posturetosleep.ui.onboarding.PermissionStatusSource
import com.example.posturetosleep.ui.onboarding.PermissionsScreen
import com.example.posturetosleep.ui.session.dev.DevInterventionScreen
import com.example.posturetosleep.ui.session.dev.DevInterventionState
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.BedtimeSettingsScreen
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import java.time.LocalDate
import java.time.ZoneId

/** 만든 화면과, 회전 때 Bundle에 담을 입력 중 값을 읽는 방법. View는 저장하지 않는다. */
class ScreenHandle(
    val view: View,
    val bedtimeDraft: (() -> BedtimeSettings)? = null,
    val candidateFocus: (() -> String?)? = null
)

/** 화면을 다시 만들 때 쓸 입력 중 값(복원 직후 맨 위 화면에 한 번만). */
data class ScreenDrafts(val bedtime: BedtimeSettings? = null, val candidateFocus: String? = null)

/**
 * 메인 경로(탭 아래 하위 화면) → 화면(7단계 2차). 탭 첫 화면은 [MainShell]이 그린다.
 * - 경로만으로 화면을 다시 만든다. 후보는 경로의 ID로 저장소에서 다시 조회한다.
 * - 일반 후보 경로는 [candidates](서버 설정이 없으면 NotConnectedCandidates), 시험 후보 경로는 시험 저장소만 쓴다.
 *   시험 저장소는 [retained]에 두어 회전 뒤에도 같은 시험 선택·같은 ID(시험 경로가 기록에 있는 동안만).
 * - 개발자 경로는 [allowDevRoutes](디버그 빌드)일 때만 만든다. 아니면 null → 호출자가 홈으로 대체.
 * - 이전 시험 3개(개입 흐름 진단·자세·효과 시험·이전 개발자 화면)는 경로만 복원하고 내부 값은 새로 시작한다.
 * - 개발자 개입 시험·3D 시험의 내부 상태는 [retained]의 시험 묶음으로 회전 동안 보존한다(7단계 3차).
 * 화면을 만드는 것만 하며 AppCommand·이벤트를 보내지 않는다.
 */
class AppScreens(
    private val context: Context,
    private val store: BedtimeSettingsStore,
    private val permissions: PermissionStatusSource,
    private val candidates: CandidateRepository,
    private val retained: RetainedUiState,
    private val routes: RouteNavigator,
    /** 이전 개발자 화면([DeveloperModeScreen])이 쓰는 기존 연결 지점. 경로로 이어 준다. */
    private val legacy: ParticipantNavigator,
    private val allowDevRoutes: Boolean,
    /** [개발자 모드] 상태 값. */
    private val debugStatus: DebugStatusSource = NotConnectedDebugStatus,
    /** 실험 안내 일정의 기준. main `LocalSettings.measurementStartedAt`(없으면 오늘 기준). */
    private val measurementStartedAt: () -> String? = { null }
) {
    private val c = context

    /** @return 이 경로의 화면. 만들 수 없는 경로(탭·온보딩·개입·허용되지 않은 개발자 경로)면 null. */
    fun create(route: AppRoute, drafts: ScreenDrafts = ScreenDrafts()): ScreenHandle? {
        if (route.devOnly && !allowDevRoutes) return null
        return when (route) {
            AppRoute.EditSleepSchedule -> {
                val screen = BedtimeSettingsScreen(c, store, onboarding = false, onCancel = { routes.back() },
                    initialDraft = drafts.bedtime) {
                    SyncScheduler.syncNow(c) // 바뀐 시각을 서버 participants에도 반영한다
                    routes.back()
                }
                ScreenHandle(screen.root, bedtimeDraft = { screen.currentDraft() })
            }
            AppRoute.SettingsPermissions -> ScreenHandle(PermissionsScreen(c, permissions, step = null, errorMessage = null,
                onBack = { routes.back() }, buttonLabel = "확인") { routes.back() }.root)
            is AppRoute.SettingsGuide -> {
                val today = LocalDate.now()
                val schedule = ExperimentSchedule.from(measurementStartedAt(), ZoneId.systemDefault(), today)
                ScreenHandle(ExperimentGuideScreen(c, route.page, schedule, today, onBack = { routes.back() },
                    lastButtonLabel = "확인") {
                    // 마지막 쪽이면 쌓인 안내 쪽을 모두 내려 설정으로 돌아간다
                    if (route.page < ExperimentGuideScreen.PAGES) routes.go(AppRoute.SettingsGuide(route.page + 1))
                    else repeat(route.page) { routes.back() }
                }.root)
            }
            AppRoute.CandidateList -> candidateList(candidates, drafts)
            is AppRoute.CandidatePreview -> ScreenHandle(CandidatePreviewScreen(c, route.candidateId, candidates) { routes.back() }.root)

            AppRoute.DevMode -> ScreenHandle(DevMenuScreen(c, routes, debugStatus).root)
            // 7단계 3차: 새 시험 두 개는 보존 상태를 받는다(시험 경로가 기록에 있는 동안만, 빠지면 버림).
            AppRoute.DevInterventionTest -> ScreenHandle(DevInterventionScreen(c, store,
                retained.devState(route) { DevInterventionState(DevInterventionState.startTime(store.load())) }) { routes.back() }.root)
            AppRoute.DevGuideTest -> ScreenHandle(DevGuideScreen(c, retained.devState(route) { DevGuideState() }) { routes.back() }.root)
            AppRoute.DevCandidateTest -> candidateList(devCandidates(), drafts)
            is AppRoute.DevCandidatePreview ->
                ScreenHandle(CandidatePreviewScreen(c, route.candidateId, devCandidates()) { routes.back() }.root)
            AppRoute.DevFlowTest -> ScreenHandle(InterventionFlowScreen(c, store) { routes.back() }.root)
            AppRoute.DevPostureTest -> ScreenHandle(PostureTestScreen(c, header = "뒤로 가기로 개발자 모드에 돌아갑니다.").root)
            AppRoute.DevLegacyMode -> ScreenHandle(DeveloperModeScreen(c, debugStatus, legacy).root)
            AppRoute.DevMaskTest -> ScreenHandle(DevMaskScreen(c) { routes.back() }.root)
            else -> null
        }
    }

    private fun candidateList(repo: CandidateRepository, drafts: ScreenDrafts): ScreenHandle {
        val screen = CandidateListScreen(c, repo, routes, initialFocus = drafts.candidateFocus)
        return ScreenHandle(screen.root, candidateFocus = { screen.focusedCandidateId })
    }

    /** 후보 화면 시험 저장소. 시험 경로가 기록에 있는 동안 같은 객체(회전 뒤에도 같은 시험 선택). */
    private fun devCandidates(): DevTestCandidates = retained.devState(AppRoute.DevCandidateTest) { DevTestCandidates() }
}
