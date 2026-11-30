package com.example.posturetosleep.ui.settings

import com.example.posturetosleep.data.local.LocalSettings
import com.example.posturetosleep.data.local.LocalSettingsStore
import java.time.DayOfWeek
import java.time.LocalTime
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 파일 없이 동작하는 main [LocalSettingsStore] 가짜. */
class FakeLocalSettingsStore(initial: LocalSettings = LocalSettings()) : LocalSettingsStore {
    private val state = MutableStateFlow(initial)
    override val settings: StateFlow<LocalSettings> = state
    var updates = 0
        private set

    override suspend fun update(transform: (LocalSettings) -> LocalSettings) {
        updates++
        state.value = transform(state.value)
    }

    override suspend fun clear() {
        state.value = LocalSettings()
    }

    /** 다른 곳(debug 도구 등)이 값을 바꾼 상황. */
    fun externalChange(value: LocalSettings) {
        state.value = value
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LocalSettingsBedtimeStoreTest {

    @Test
    fun savesCommonTimesIntoMainSettings() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore(LocalSettings(participantId = "P001"))
        val store = LocalSettingsBedtimeStore(LocalSettingsMirror(fake, backgroundScope, fake.settings.value))

        store.save(BedtimeSettings(LocalTime.of(23, 0), LocalTime.of(7, 0)))

        val saved = fake.settings.value
        assertEquals(LocalTime.of(23, 0), saved.targetBedtime)
        assertEquals(LocalTime.of(7, 0), saved.wakeTime)
        assertEquals("P001", saved.participantId) // 다른 필드는 그대로
        assertEquals(BedtimeSettings(LocalTime.of(23, 0), LocalTime.of(7, 0)), store.load())
    }

    @Test
    fun weekdayOverridesGoToUiPrefsAndMainKeepsCommonTimes() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val prefs = object : com.example.posturetosleep.ui.onboarding.UiPrefs {
            val values = HashMap<String, String>()
            override fun getString(key: String) = values[key]
            override fun putString(key: String, value: String?) { if (value == null) values.remove(key) else values[key] = value }
        }
        val store = LocalSettingsBedtimeStore(LocalSettingsMirror(fake, backgroundScope, fake.settings.value), prefs)
        val withFriday = BedtimeSettings(LocalTime.of(23, 0), LocalTime.of(7, 0)).withWeekday(DayOfWeek.FRIDAY, LocalTime.of(1, 0))

        store.save(withFriday)

        assertEquals(withFriday, store.load())
        assertEquals(LocalTime.of(23, 0), fake.settings.value.targetBedtime) // main에는 공통 시각만

        store.save(withFriday.withWeekday(DayOfWeek.FRIDAY, null))
        assertTrue(store.load().weekdayBedtimes.isEmpty())
    }

    @Test
    fun withoutPrefsWeekdaysAreNotStored() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val store = LocalSettingsBedtimeStore(LocalSettingsMirror(fake, backgroundScope, fake.settings.value))
        store.save(BedtimeSettings(LocalTime.of(23, 0), LocalTime.of(7, 0)).withWeekday(DayOfWeek.FRIDAY, LocalTime.of(1, 0)))
        assertTrue(store.load().weekdayBedtimes.isEmpty())
    }

    @Test
    fun weekdayCodecRoundTripsAndSkipsBrokenParts() {
        val map = mapOf(DayOfWeek.MONDAY to LocalTime.of(0, 30), DayOfWeek.SATURDAY to LocalTime.of(23, 45))
        assertEquals(map, LocalSettingsBedtimeStore.decodeWeekdays(LocalSettingsBedtimeStore.encodeWeekdays(map)))
        assertEquals(mapOf(DayOfWeek.MONDAY to LocalTime.of(1, 0)), LocalSettingsBedtimeStore.decodeWeekdays("MONDAY=01:00,FUNDAY=02:00,TUESDAY=xx"))
        assertEquals(null, LocalSettingsBedtimeStore.encodeWeekdays(emptyMap()))
    }

    @Test
    fun loadReflectsChangesMadeElsewhere() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val store = LocalSettingsBedtimeStore(LocalSettingsMirror(fake, backgroundScope, fake.settings.value))
        assertNull(store.load().commonBedtime)

        fake.externalChange(LocalSettings(targetBedtime = LocalTime.of(0, 30), wakeTime = LocalTime.of(8, 0)))

        assertEquals(LocalTime.of(0, 30), store.load().commonBedtime)
        assertEquals(LocalTime.of(8, 0), store.load().wakeTime)
    }

    @Test
    fun writesAreAppliedInOrder() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val store = LocalSettingsBedtimeStore(LocalSettingsMirror(fake, backgroundScope, fake.settings.value))

        store.save(BedtimeSettings(LocalTime.of(22, 0), LocalTime.of(6, 0)))
        store.save(BedtimeSettings(LocalTime.of(23, 30), LocalTime.of(7, 30)))

        assertEquals(2, fake.updates)
        assertEquals(LocalTime.of(23, 30), fake.settings.value.targetBedtime)
        assertEquals(LocalTime.of(7, 30), store.load().wakeTime)
    }
}
