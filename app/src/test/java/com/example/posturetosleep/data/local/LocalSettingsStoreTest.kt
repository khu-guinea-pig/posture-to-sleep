package com.example.posturetosleep.data.local

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import java.time.LocalTime
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** 파일 입출력 없이 메모리에서 동작하는 DataStore. 값↔키 변환 로직만 검증한다. */
private class InMemoryPreferencesDataStore : DataStore<Preferences> {
    private val state = MutableStateFlow(emptyPreferences())
    override val data: Flow<Preferences> = state

    override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
        val updated = transform(state.value)
        state.value = updated
        return updated
    }
}

class LocalSettingsStoreTest {
    private fun newStore(): LocalSettingsStore =
        DataStoreLocalSettingsStore(InMemoryPreferencesDataStore())

    @Test
    fun startsEmpty() = runTest {
        assertEquals(LocalSettings(), newStore().settings.first())
    }

    @Test
    fun savesAndReadsAllFields() = runTest {
        val store = newStore()
        val expected = LocalSettings(
            participantId = "p-001",
            targetBedtime = LocalTime.of(23, 30),
            wakeTime = LocalTime.of(7, 0),
            homeLocation = HomeLocation(37.5665, 126.9780, 150),
            measurementStartedAt = "2026-11-27T16:00:00.000Z"
        )

        store.update { expected }

        assertEquals(expected, store.settings.first())
    }

    @Test
    fun updateKeepsFieldsItDoesNotChange() = runTest {
        val store = newStore()
        store.update { it.copy(participantId = "p-001", wakeTime = LocalTime.of(7, 0)) }

        store.update { it.copy(targetBedtime = LocalTime.of(0, 10)) }

        val settings = store.settings.first()
        assertEquals("p-001", settings.participantId)
        assertEquals(LocalTime.of(7, 0), settings.wakeTime)
        assertEquals(LocalTime.of(0, 10), settings.targetBedtime)
    }

    @Test
    fun homeLocationUsesDefaultRadius() = runTest {
        val store = newStore()

        store.update { it.copy(homeLocation = HomeLocation(37.0, 127.0)) }

        assertEquals(DEFAULT_HOME_RADIUS_METERS, store.settings.first().homeLocation?.radiusMeters)
    }

    @Test
    fun settingNullRemovesTheValue() = runTest {
        val store = newStore()
        store.update { it.copy(homeLocation = HomeLocation(37.0, 127.0), participantId = "p-001") }

        store.update { it.copy(homeLocation = null) }

        val settings = store.settings.first()
        assertNull(settings.homeLocation)
        assertEquals("p-001", settings.participantId)
    }

    @Test
    fun clearRemovesEverything() = runTest {
        val store = newStore()
        store.update { it.copy(participantId = "p-001", homeLocation = HomeLocation(37.0, 127.0)) }

        store.clear()

        assertEquals(LocalSettings(), store.settings.first())
    }
}
