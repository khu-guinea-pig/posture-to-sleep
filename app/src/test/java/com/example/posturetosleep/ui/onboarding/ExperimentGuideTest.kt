package com.example.posturetosleep.ui.onboarding

import com.example.posturetosleep.ui.main.StateCodec
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.settings.BedtimeSettings
import java.time.LocalDate
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ExperimentGuideTest {
    private val seoul = ZoneId.of("Asia/Seoul")
    private val today = LocalDate.of(2026, 12, 2)

    @Test
    fun scheduleStartsFromMeasurementStartInLocalDate() {
        // UTC 11-30 16:00 = 서울 12-01 01:00
        val s = ExperimentSchedule.from("2026-11-30T16:00:00.000Z", seoul, today)
        assertTrue(s.fromStartDate)
        assertEquals(LocalDate.of(2026, 12, 1), s.start)
        assertEquals(LocalDate.of(2026, 12, 7), s.measureEnd)
        assertEquals(LocalDate.of(2026, 12, 8), s.interventionStart)
        assertEquals(LocalDate.of(2026, 12, 10), s.interventionEnd)
        assertEquals(10, s.days.size)
        assertTrue(s.isMeasuring(LocalDate.of(2026, 12, 7)))
        assertFalse(s.isMeasuring(LocalDate.of(2026, 12, 8)))
    }

    @Test
    fun scheduleFallsBackToTodayWithoutStart() {
        for (raw in listOf(null, "not-a-time")) {
            val s = ExperimentSchedule.from(raw, seoul, today)
            assertFalse(s.fromStartDate)
            assertEquals(today, s.start)
        }
    }

    @Test
    fun guideRoutesRoundTripAndRejectBadPages() {
        for (page in 1..AppRoute.GUIDE_PAGES) {
            assertEquals(AppRoute.OnboardingGuide(page), AppRoute.fromKey(AppRoute.OnboardingGuide(page).key))
            assertEquals(AppRoute.SettingsGuide(page), AppRoute.fromKey(AppRoute.SettingsGuide(page).key))
        }
        assertNull(AppRoute.fromKey(AppRoute.OnboardingGuide(0).key))
        assertNull(AppRoute.fromKey(AppRoute.SettingsGuide(AppRoute.GUIDE_PAGES + 1).key))
        assertNull(AppRoute.fromKey("experiment_guide:x"))
    }

    @Test
    fun guideRoutesRestoreOnlyInTheirOwnPhase() {
        val onboarding = listOf(AppRoute.Splash, AppRoute.OnboardingGuide(1), AppRoute.OnboardingGuide(2)).map { it.key }
        assertEquals(listOf(AppRoute.Splash, AppRoute.OnboardingGuide(1), AppRoute.OnboardingGuide(2)),
            StateCodec.sanitizeOnboarding(onboarding))
        val main = listOf(AppRoute.Settings, AppRoute.SettingsGuide(1), AppRoute.OnboardingGuide(2), AppRoute.SettingsGuide(2)).map { it.key }
        assertEquals(listOf(AppRoute.Settings, AppRoute.SettingsGuide(1), AppRoute.SettingsGuide(2)),
            StateCodec.sanitizeMain(main, allowDevRoutes = false))
    }

    @Test
    fun guideComesFirstUntilConsent() {
        val bedtime = BedtimeSettings()
        assertEquals(AppRoute.OnboardingGuide(1), OnboardingFlow.firstIncomplete(OnboardingProgress(), bedtime))
        assertEquals(AppRoute.ParticipantId,
            OnboardingFlow.firstIncomplete(OnboardingProgress(consentAccepted = true), bedtime))
    }
}
