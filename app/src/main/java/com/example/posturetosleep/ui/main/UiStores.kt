package com.example.posturetosleep.ui.main

import android.content.Context
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.ui.onboarding.LocalOnboardingStore
import com.example.posturetosleep.ui.onboarding.OnboardingStore
import com.example.posturetosleep.ui.onboarding.SharedUiPrefs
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
    class Stores(val bedtime: BedtimeSettingsStore, val onboarding: OnboardingStore)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var stores: Stores? = null

    @Synchronized
    fun get(context: Context): Stores {
        stores?.let { return it }
        val app = context.applicationContext
        val mirror = LocalSettingsMirror(createLocalSettingsStore(app), scope)
        return Stores(
            bedtime = LocalSettingsBedtimeStore(mirror),
            onboarding = LocalOnboardingStore(mirror, SharedUiPrefs(app, LocalOnboardingStore.PREFS_NAME))
        ).also { stores = it }
    }
}
