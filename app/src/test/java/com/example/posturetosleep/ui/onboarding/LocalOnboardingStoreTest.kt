package com.example.posturetosleep.ui.onboarding

import com.example.posturetosleep.data.local.LocalSettings
import com.example.posturetosleep.ui.settings.FakeLocalSettingsStore
import com.example.posturetosleep.ui.settings.LocalSettingsMirror
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

private class MemoryUiPrefs : UiPrefs {
    val values = HashMap<String, String>()
    override fun getString(key: String): String? = values[key]
    override fun putString(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class LocalOnboardingStoreTest {

    private fun store(fake: FakeLocalSettingsStore, prefs: UiPrefs, scope: CoroutineScope) =
        LocalOnboardingStore(LocalSettingsMirror(fake, scope, fake.settings.value), prefs)

    @Test
    fun idIsNotWrittenToMainSettingsBeforeOnboardingFinishes() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val s = store(fake, MemoryUiPrefs(), backgroundScope)

        s.save(OnboardingProgress(consentAccepted = true, participantId = "P001"))

        assertNull(fake.settings.value.participantId)
        assertEquals("P001", s.load().participantId)
        assertTrue(s.load().consentAccepted)
    }

    @Test
    fun finishingWithoutServerWritesIdToMainSettings() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val s = store(fake, MemoryUiPrefs(), backgroundScope)

        s.save(OnboardingProgress(true, "P001", RegistrationStatus.NotConnected))

        assertEquals("P001", fake.settings.value.participantId)
        assertNull(fake.settings.value.measurementStartedAt)
    }

    @Test
    fun registeredWritesIdAndServerMeasurementStart() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val s = store(fake, MemoryUiPrefs(), backgroundScope)

        s.save(OnboardingProgress(true, "P001", RegistrationStatus.Registered("2026-11-30T03:00:00.000Z")))

        assertEquals("P001", fake.settings.value.participantId)
        assertEquals("2026-11-30T03:00:00.000Z", fake.settings.value.measurementStartedAt)
    }

    @Test
    fun duplicateOrFailedRegistrationDoesNotWriteId() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val s = store(fake, MemoryUiPrefs(), backgroundScope)

        s.save(OnboardingProgress(true, "P001", RegistrationStatus.DuplicateId))
        s.save(OnboardingProgress(true, "P001", RegistrationStatus.Failed("timeout")))

        assertNull(fake.settings.value.participantId)
    }

    @Test
    fun progressSurvivesNewStoreInstance() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore()
        val prefs = MemoryUiPrefs()
        store(fake, prefs, backgroundScope).save(OnboardingProgress(true, "P001", RegistrationStatus.NotConnected))

        val reloaded = store(fake, prefs, backgroundScope).load()

        assertEquals(OnboardingProgress(true, "P001", RegistrationStatus.NotConnected), reloaded)
    }

    @Test
    fun fallsBackToMainParticipantIdWhenNoDraft() = runTest(UnconfinedTestDispatcher()) {
        val fake = FakeLocalSettingsStore(LocalSettings(participantId = "debug-p1"))
        val s = store(fake, MemoryUiPrefs(), backgroundScope)

        assertEquals("debug-p1", s.load().participantId)
        assertEquals(RegistrationStatus.NotAttempted, s.load().registration)
    }

    @Test
    fun registrationCodecRoundTrips() {
        val all = listOf(
            RegistrationStatus.NotAttempted,
            RegistrationStatus.NotConnected,
            RegistrationStatus.Registered("2026-11-30T03:00:00.000Z"),
            RegistrationStatus.DuplicateId,
            RegistrationStatus.Failed("NetworkException")
        )
        for (status in all) {
            assertEquals(status, LocalOnboardingStore.decodeRegistration(LocalOnboardingStore.encodeRegistration(status)))
        }
        assertEquals(RegistrationStatus.NotAttempted, LocalOnboardingStore.decodeRegistration("garbage"))
        assertEquals(RegistrationStatus.NotAttempted, LocalOnboardingStore.decodeRegistration(null))
    }
}
