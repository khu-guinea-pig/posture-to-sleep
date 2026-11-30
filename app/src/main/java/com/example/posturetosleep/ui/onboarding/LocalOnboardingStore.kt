package com.example.posturetosleep.ui.onboarding

import android.content.Context
import com.example.posturetosleep.ui.settings.LocalSettingsMirror

/** B 화면 전용 작은 키-값 저장. 실제는 [SharedUiPrefs], 시험은 메모리 구현을 쓴다. */
interface UiPrefs {
    fun getString(key: String): String?
    fun putString(key: String, value: String?)
}

class SharedUiPrefs(context: Context, name: String) : UiPrefs {
    private val prefs = context.applicationContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    override fun getString(key: String): String? = prefs.getString(key, null)
    override fun putString(key: String, value: String?) {
        prefs.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply()
    }
}

/**
 * 온보딩 진행 저장.
 *
 * - 참여자 ID: 온보딩을 마친 순간(등록 성공, 또는 서버 미설정으로 기기 안에서 완료)에만 main
 *   `LocalSettings.participantId`에 쓴다. 등록 전 ID를 main에 먼저 쓰면 A의 수집·단계 조회가 등록되지 않은 ID로
 *   시작되기 때문이다. 입력 중인 ID는 [UiPrefs]에 둔다.
 * - 등록 성공 시 서버 측정 시작 시각을 `LocalSettings.measurementStartedAt`에 쓴다(data-contract 7.2-1).
 * - 동의 여부와 등록 상태는 main `LocalSettings`에 필드가 없어 B 화면 전용 [UiPrefs]에 둔다.
 */
class LocalOnboardingStore(
    private val mirror: LocalSettingsMirror,
    private val prefs: UiPrefs
) : OnboardingStore {

    override fun load(): OnboardingProgress = OnboardingProgress(
        consentAccepted = prefs.getString(KEY_CONSENT) == "1",
        participantId = prefs.getString(KEY_PARTICIPANT) ?: mirror.current.participantId,
        registration = decodeRegistration(prefs.getString(KEY_REGISTRATION))
    )

    override fun save(progress: OnboardingProgress) {
        prefs.putString(KEY_CONSENT, if (progress.consentAccepted) "1" else null)
        prefs.putString(KEY_PARTICIPANT, progress.participantId)
        prefs.putString(KEY_REGISTRATION, encodeRegistration(progress.registration))

        val id = progress.participantId?.takeIf { ParticipantIdRule.isValid(it) } ?: return
        val registration = progress.registration
        val finished = registration is RegistrationStatus.Registered || registration == RegistrationStatus.NotConnected
        if (!finished) return
        mirror.update {
            it.copy(
                participantId = id,
                measurementStartedAt = (registration as? RegistrationStatus.Registered)?.measurementStartedAt
                    ?: it.measurementStartedAt
            )
        }
    }

    companion object {
        const val PREFS_NAME = "ui_onboarding"
        private const val KEY_CONSENT = "consent"
        private const val KEY_PARTICIPANT = "participant_id"
        private const val KEY_REGISTRATION = "registration"

        fun encodeRegistration(status: RegistrationStatus): String = when (status) {
            RegistrationStatus.NotAttempted -> "NOT_ATTEMPTED"
            RegistrationStatus.NotConnected -> "NOT_CONNECTED"
            is RegistrationStatus.Registered -> "REGISTERED|${status.measurementStartedAt}"
            RegistrationStatus.DuplicateId -> "DUPLICATE_ID"
            is RegistrationStatus.Failed -> "FAILED|${status.reason}"
        }

        fun decodeRegistration(raw: String?): RegistrationStatus {
            if (raw == null) return RegistrationStatus.NotAttempted
            val kind = raw.substringBefore('|')
            val value = raw.substringAfter('|', "")
            return when (kind) {
                "NOT_CONNECTED" -> RegistrationStatus.NotConnected
                "REGISTERED" -> if (value.isNotEmpty()) RegistrationStatus.Registered(value) else RegistrationStatus.NotAttempted
                "DUPLICATE_ID" -> RegistrationStatus.DuplicateId
                "FAILED" -> RegistrationStatus.Failed(value)
                else -> RegistrationStatus.NotAttempted
            }
        }
    }
}
