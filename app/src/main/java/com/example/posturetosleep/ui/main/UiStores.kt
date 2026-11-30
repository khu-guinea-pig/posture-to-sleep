package com.example.posturetosleep.ui.main

import android.content.Context
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.ui.onboarding.LocalOnboardingStore
import com.example.posturetosleep.ui.onboarding.OnboardingStore
import com.example.posturetosleep.ui.onboarding.SharedUiPrefs
import com.example.posturetosleep.ui.onboarding.UiPrefs
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import com.example.posturetosleep.ui.settings.LocalSettingsBedtimeStore
import com.example.posturetosleep.ui.settings.LocalSettingsMirror
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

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
        val prefs: UiPrefs
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var stores: Stores? = null

    @Synchronized
    fun get(context: Context): Stores {
        stores?.let { return it }
        val app = context.applicationContext
        val settingsStore = createLocalSettingsStore(app)
        val mirror = LocalSettingsMirror(settingsStore, scope)
        val prefs = SharedUiPrefs(app, LocalOnboardingStore.PREFS_NAME)
        return Stores(
            bedtime = LocalSettingsBedtimeStore(mirror),
            onboarding = LocalOnboardingStore(mirror, prefs),
            settings = mirror,
            settingsStore = settingsStore,
            prefs = prefs
        ).also { stores = it }
    }
}
