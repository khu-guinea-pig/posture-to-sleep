package com.example.posturetosleep.ui.nav

import com.example.posturetosleep.ui.home.OnboardingStep

/**
 * 앱 화면 경로. Android에 의존하지 않는 순수 데이터다.
 *
 * - [key]: 저장·복원용 문자열(화면 회전 때 `onSaveInstanceState`에 문자열 목록으로 담는다, 7단계).
 *   인자가 있는 경로는 `이름:인자` 형식이다.
 * - [devOnly]: 디버그 빌드 전용 개발자 모드 화면. 복원할 때 허용 여부를 호출자가 정한다.
 * - [tab]: 하단 탭의 첫 화면이면 그 탭.
 * - [onboardingStep]: 온보딩 진행 표시(예: 2 / 5)에 쓰는 단계. 순서는 기존 [OnboardingStep]을 따른다.
 *
 * 화면이 아닌 것(개입 시작 확인 바텀시트 등 A 상태로 뜨는 겹침 표시)은 경로로 두지 않는다.
 * 세션·후보 데이터는 경로에 담지 않는다(후보 ID 같은 식별자만). 상태의 주인은 A·presenter다.
 */
sealed class AppRoute(val key: String) {
    open val devOnly: Boolean get() = false
    open val tab: AppTab? get() = null
    open val onboardingStep: OnboardingStep? get() = null

    // 1. 시작·온보딩
    data object Splash : AppRoute("splash")
    /** 실험 안내(최초 진입, 동의 전). [page]는 1부터. */
    data class OnboardingGuide(val page: Int) : AppRoute("$GUIDE_PREFIX$page")
    data object Consent : AppRoute("consent") { override val onboardingStep get() = OnboardingStep.CONSENT }
    data object ParticipantId : AppRoute("participant_id") { override val onboardingStep get() = OnboardingStep.PARTICIPANT_ID }
    data object SleepSchedule : AppRoute("sleep_schedule") { override val onboardingStep get() = OnboardingStep.BEDTIME }
    data object Permissions : AppRoute("permissions") { override val onboardingStep get() = OnboardingStep.HOME_LOCATION }

    // 2. 하단 탭
    data object Home : AppRoute("home") { override val tab get() = AppTab.HOME }
    data object Records : AppRoute("records") { override val tab get() = AppTab.RECORDS }
    data object Settings : AppRoute("settings") { override val tab get() = AppTab.SETTINGS }

    /** 수면 일정 수정(온보딩 후, 설정에서 진입). 온보딩의 [SleepSchedule]과 같은 화면을 다른 맥락으로 쓴다. */
    data object EditSleepSchedule : AppRoute("edit_sleep_schedule")

    /** 설정 → 권한 상태(온보딩 [Permissions] 화면을 "확인" 버튼으로 다시 씀. 진행 표시 없음, 7단계). */
    data object SettingsPermissions : AppRoute("settings_permissions")

    /** 설정 → 실험 안내(온보딩 [OnboardingGuide]와 같은 화면, 마지막 쪽 버튼은 "확인"). */
    data class SettingsGuide(val page: Int) : AppRoute("$SETTINGS_GUIDE_PREFIX$page")

    // 3. 자세 후보
    data object CandidateList : AppRoute("candidate_list")
    data class CandidatePreview(val candidateId: String) : AppRoute("$PREVIEW_PREFIX$candidateId")

    // 4. 개입 상태 화면(앱 안 표시. 실제 효과는 휴대폰 전체 흑백·다른 앱 위 가림)
    data object InterventionGuiding : AppRoute("intervention_guiding")
    data object InterventionObscuring : AppRoute("intervention_obscuring")

    // 5. 개발자 모드(디버그 빌드 전용). 화면 연결은 7단계:
    //    DevMode → 개발자 메뉴, DevFlowTest·DevPostureTest·DevLegacyMode → 보존된 이전 시험(경로만 복원),
    //    DevInterventionTest·DevGuideTest·DevCandidateTest(·DevCandidatePreview) → 새 시험(상태 보존 대상)
    data object DevMode : AppRoute("dev_mode") { override val devOnly get() = true }
    data object DevFlowTest : AppRoute("dev_flow_test") { override val devOnly get() = true }
    data object DevPostureTest : AppRoute("dev_posture_test") { override val devOnly get() = true }
    data object DevGuideTest : AppRoute("dev_guide_test") { override val devOnly get() = true }
    data object DevInterventionTest : AppRoute("dev_intervention_test") { override val devOnly get() = true }
    data object DevCandidateTest : AppRoute("dev_candidate_test") { override val devOnly get() = true }
    /** 후보 화면 시험의 3D 미리보기. 실제 후보 미리보기([CandidatePreview])와 경로를 나눠 시험 후보가 섞이지 않게 한다. */
    data class DevCandidatePreview(val candidateId: String) : AppRoute("$DEV_PREVIEW_PREFIX$candidateId") {
        override val devOnly get() = true
    }
    data object DevLegacyMode : AppRoute("dev_legacy_mode") { override val devOnly get() = true }
    /** 11-30: 화면 가림 비교 시험(검정·블러·불투명 유리·없음). */
    data object DevMaskTest : AppRoute("dev_mask_test") { override val devOnly get() = true }

    companion object {
        private const val PREVIEW_PREFIX = "candidate_preview:"
        private const val DEV_PREVIEW_PREFIX = "dev_candidate_preview:"
        private const val GUIDE_PREFIX = "experiment_guide:"
        private const val SETTINGS_GUIDE_PREFIX = "settings_guide:"

        private val SIMPLE: Map<String, AppRoute> by lazy {
            listOf(
                Splash, Consent, ParticipantId, SleepSchedule, Permissions,
                Home, Records, Settings, EditSleepSchedule, SettingsPermissions, CandidateList,
                InterventionGuiding, InterventionObscuring,
                DevMode, DevFlowTest, DevPostureTest, DevGuideTest,
                DevInterventionTest, DevCandidateTest, DevLegacyMode, DevMaskTest
            ).associateBy { it.key }
        }

        /** [key]로 경로를 되살린다. 모르는 값이면 null. */
        fun fromKey(key: String): AppRoute? {
            SIMPLE[key]?.let { return it }
            guidePage(key, GUIDE_PREFIX)?.let { return OnboardingGuide(it) }
            guidePage(key, SETTINGS_GUIDE_PREFIX)?.let { return SettingsGuide(it) }
            if (key.startsWith(PREVIEW_PREFIX)) {
                val id = key.removePrefix(PREVIEW_PREFIX)
                return if (id.isNotBlank()) CandidatePreview(id) else null
            }
            if (key.startsWith(DEV_PREVIEW_PREFIX)) {
                val id = key.removePrefix(DEV_PREVIEW_PREFIX)
                return if (id.isNotBlank()) DevCandidatePreview(id) else null
            }
            return null
        }

        private fun guidePage(key: String, prefix: String): Int? =
            if (key.startsWith(prefix)) key.removePrefix(prefix).toIntOrNull()?.takeIf { it in 1..GUIDE_PAGES } else null

        /** 실험 안내 쪽 수. */
        const val GUIDE_PAGES = 4

        /** 온보딩 진행 표시의 전체 단계 수([OnboardingStep] 개수). */
        val ONBOARDING_TOTAL: Int get() = OnboardingStep.entries.size
    }
}

/** 하단 탭(레퍼런스: 홈·기록·설정). */
enum class AppTab(val label: String) {
    HOME("홈"),
    RECORDS("기록"),
    SETTINGS("설정");

    val root: AppRoute
        get() = when (this) {
            HOME -> AppRoute.Home
            RECORDS -> AppRoute.Records
            SETTINGS -> AppRoute.Settings
        }
}
