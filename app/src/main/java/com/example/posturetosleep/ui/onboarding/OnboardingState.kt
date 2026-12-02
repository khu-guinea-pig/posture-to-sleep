package com.example.posturetosleep.ui.onboarding

import com.example.posturetosleep.ui.home.OnboardingStep
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.settings.BedtimeSettings

/**
 * 서버 등록 상태(US-05). 실제 등록(`ExperimentApi.registerParticipant` → `startMeasurement`)은 A·C 연결 후 동작한다.
 * 연결 전에는 [NotConnected]로 두며, 등록에 성공한 것처럼 가장하지 않는다.
 */
sealed interface RegistrationStatus {
    /** 아직 등록을 시도하지 않음(온보딩 중). */
    data object NotAttempted : RegistrationStatus
    /** 등록 경로가 연결되지 않아 기기 안에서만 온보딩을 마침. 화면에 "서버 등록 연결 전"으로 표시한다. */
    data object NotConnected : RegistrationStatus
    /** 서버 등록과 측정 시작 성공. [measurementStartedAt]은 `start_measurement`가 돌려준 서버 시각. */
    data class Registered(val measurementStartedAt: String) : RegistrationStatus
    /** 이미 사용 중인 ID(409/23505). ID 화면으로 돌아가 다른 ID를 입력하게 한다. */
    data object DuplicateId : RegistrationStatus
    /** 그 밖의 실패(네트워크 등). 원인은 화면 표시용. */
    data class Failed(val reason: String) : RegistrationStatus
}

/**
 * 온보딩 진행 상태(동의·참여자 ID·등록). 취침·기상 시각은 기존 [BedtimeSettings]가 따로 갖는다.
 * 저장은 [OnboardingStore](일반 경로는 [LocalOnboardingStore], 앱을 다시 켜도 유지).
 */
data class OnboardingProgress(
    val consentAccepted: Boolean = false,
    val participantId: String? = null,
    val registration: RegistrationStatus = RegistrationStatus.NotAttempted
)

/**
 * 참여자 ID 형식 규칙. [B 제안] DB의 `participant_id`는 형식 제약이 없는 text 기본키라 서버 규칙은 없다.
 * 입력 중에는 형식만 검사하고, 중복 여부는 등록할 때 서버 응답으로 판단한다(US-05).
 */
object ParticipantIdRule {
    const val MAX_LENGTH = 32

    fun normalize(raw: String): String = raw.trim()

    /** 문제가 있으면 안내 문구, 형식이 맞으면 null. */
    fun problem(raw: String): String? {
        val id = normalize(raw)
        return when {
            id.isEmpty() -> "참여자 ID를 입력해 주세요."
            id.any { it.isWhitespace() } -> "ID에는 띄어쓰기를 넣을 수 없어요."
            id.length > MAX_LENGTH -> "ID는 ${MAX_LENGTH}자 이하로 입력해 주세요."
            else -> null
        }
    }

    fun isValid(raw: String): Boolean = problem(raw) == null
}

/** 온보딩 순서와 완료 판단. 순서: Splash → 실험 안내(OnboardingGuide 1~4) → Consent → ParticipantId → SleepSchedule → Permissions → (등록). */
object OnboardingFlow {
    /** 온보딩을 마쳤는지. 등록은 성공했거나, 등록 경로가 연결 전이라 기기 안에서 마친 경우. */
    fun isComplete(progress: OnboardingProgress, bedtime: BedtimeSettings): Boolean =
        progress.consentAccepted &&
            progress.participantId?.let { ParticipantIdRule.isValid(it) } == true &&
            bedtime.isComplete &&
            (progress.registration is RegistrationStatus.Registered || progress.registration == RegistrationStatus.NotConnected)

    /** 아직 끝내지 않은 첫 화면(스플래시 다음). 모두 끝났으면 null. */
    fun firstIncomplete(progress: OnboardingProgress, bedtime: BedtimeSettings): AppRoute? = when {
        !progress.consentAccepted -> AppRoute.OnboardingGuide(1)
        progress.participantId?.let { ParticipantIdRule.isValid(it) } != true ||
            progress.registration == RegistrationStatus.DuplicateId -> AppRoute.ParticipantId
        !bedtime.isComplete -> AppRoute.SleepSchedule
        !isComplete(progress, bedtime) -> AppRoute.Permissions
        else -> null
    }

    /**
     * 등록 결과를 반영한다.
     * @return (새 진행 상태, 다음에 보여 줄 온보딩 화면 — null이면 온보딩 완료)
     */
    fun afterRegistration(progress: OnboardingProgress, result: RegistrationStatus): Pair<OnboardingProgress, AppRoute?> {
        val next = progress.copy(registration = result)
        return next to when (result) {
            RegistrationStatus.NotConnected, is RegistrationStatus.Registered -> null
            RegistrationStatus.DuplicateId -> AppRoute.ParticipantId
            is RegistrationStatus.Failed, RegistrationStatus.NotAttempted -> AppRoute.Permissions
        }
    }

    /** 새 ID를 입력하면 이전 등록 결과(중복 등)는 지운다. */
    fun withParticipantId(progress: OnboardingProgress, raw: String): OnboardingProgress =
        progress.copy(participantId = ParticipantIdRule.normalize(raw), registration = RegistrationStatus.NotAttempted)

    /** 상단 바 진행 표시(현재, 전체). 온보딩 화면이 아니면 null. */
    fun stepOf(route: AppRoute): Pair<Int, Int>? =
        route.onboardingStep?.let { it.ordinal + 1 to OnboardingStep.entries.size }

    /** 화면 표시용 등록 상태 문구. */
    fun registrationLabel(status: RegistrationStatus): String = when (status) {
        RegistrationStatus.NotAttempted -> "등록 전"
        RegistrationStatus.NotConnected -> "서버 등록 연결 전"
        is RegistrationStatus.Registered -> "등록 완료"
        RegistrationStatus.DuplicateId -> "이미 사용 중인 ID"
        is RegistrationStatus.Failed -> "등록 실패"
    }
}
