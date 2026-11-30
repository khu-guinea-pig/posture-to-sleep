package com.example.posturetosleep.ui.main

import android.content.Context
import com.example.posturetosleep.core.AppCoreProvider
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.data.SupabaseConfig
import com.example.posturetosleep.data.SupabaseExperimentApi
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.ui.candidate.CandidateRepository
import com.example.posturetosleep.ui.candidate.ExperimentCandidateRepository
import com.example.posturetosleep.ui.candidate.NotConnectedCandidates
import com.example.posturetosleep.ui.onboarding.LocalOnboardingStore
import com.example.posturetosleep.ui.onboarding.OnboardingStore
import com.example.posturetosleep.ui.onboarding.SharedUiPrefs
import com.example.posturetosleep.ui.onboarding.UiPrefs
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import com.example.posturetosleep.ui.settings.LocalSettingsBedtimeStore
import com.example.posturetosleep.ui.settings.LocalSettingsMirror
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 프로세스에서 하나뿐인 B 화면 저장소 묶음. 화면 회전·Activity 재생성과 관계없이 같은 객체를 쓴다.
 * 실제 저장은 main의 `LocalSettingsStore`(DataStore)이며, 여기는 B 화면용 adapter만 묶는다.
 */
object UiStores {
    class Stores(
        val bedtime: BedtimeSettingsStore,
        val onboarding: OnboardingStore,
        /** main 설정의 동기 거울(집 위치 표시 등). */
        val settings: LocalSettingsMirror,
        /** main 설정 저장소 자체(저장이 끝난 뒤 이어서 할 일이 있을 때, 예: 집 위치 저장 후 지오펜스 갱신). */
        val settingsStore: LocalSettingsStore,
        /** B 화면 전용 작은 저장(동의·등록 상태·권한 요청 기록). */
        val prefs: UiPrefs,
        /** main 단계 캐시(`phase_cache`)의 마지막 값. 수집 서비스가 꺼져 있으면 `AppState.phase`가 비어 있어 표시에 보조로 쓴다. */
        val cachedPhase: () -> ExperimentPhase?,
        /** 후보 조회·선택. 서버 설정이 없으면 연결 전. */
        val candidates: CandidateRepository
    ) {
        /** 홈 "목표 자세" 이름("자세 후보 A"). 후보를 아직 불러오지 않았으면 null. */
        fun candidateLabel(candidateId: String): String? =
            (candidates as? ExperimentCandidateRepository)?.labelOf(candidateId)
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var stores: Stores? = null

    @Synchronized
    fun get(context: Context): Stores {
        stores?.let { return it }
        val app = context.applicationContext
        val settingsStore = createLocalSettingsStore(app)
        val mirror = LocalSettingsMirror(settingsStore, scope)
        val prefs = SharedUiPrefs(app, LocalOnboardingStore.PREFS_NAME)

        // main 단계 캐시를 읽기만 한다(쓰기는 main PhaseSync가 한다).
        val phase = AtomicReference<ExperimentPhase?>(null)
        scope.launch { AppDatabase.getInstance(app).phaseCacheDao().observe().collect { phase.set(it?.phase) } }
        val cachedPhase: () -> ExperimentPhase? = { phase.get() }

        val server = SupabaseConfig.fromBuildConfig()
        val candidates = if (server.isConfigured) {
            ExperimentCandidateRepository(
                api = SupabaseExperimentApi(server),
                core = AppCoreProvider.get(app),
                participantId = { mirror.current.participantId },
                cachedPhase = cachedPhase
            )
        } else {
            NotConnectedCandidates
        }
        return Stores(
            bedtime = LocalSettingsBedtimeStore(mirror, prefs),
            onboarding = LocalOnboardingStore(mirror, prefs),
            settings = mirror,
            settingsStore = settingsStore,
            prefs = prefs,
            cachedPhase = cachedPhase,
            candidates = candidates
        ).also { stores = it }
    }
}
