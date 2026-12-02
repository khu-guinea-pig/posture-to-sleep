package com.example.posturetosleep.ui.onboarding

import com.example.posturetosleep.data.local.UtcTime
import com.example.posturetosleep.data.sync.MeasurementCompletion
import com.example.posturetosleep.ui.main.StateCodec
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.settings.BedtimeSettings
import java.time.DayOfWeek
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
        assertEquals(LocalDate.of(2026, 12, 5), s.measureEnd) // 토
        assertEquals(LocalDate.of(2026, 12, 6), s.interventionStart) // 일
        assertEquals(LocalDate.of(2026, 12, 8), s.interventionEnd)
        assertEquals(5, s.measureDays)
        assertEquals(8, s.days.size)
        assertTrue(s.isMeasuring(LocalDate.of(2026, 12, 5)))
        assertFalse(s.isMeasuring(LocalDate.of(2026, 12, 6)))
    }

    @Test
    fun everyStartDayEndsMeasurementOnSaturday() {
        for ((day, measureDays) in listOf(2 to 4, 3 to 3, 6 to 7)) { // 수, 목, 일
            val s = ExperimentSchedule(LocalDate.of(2026, 12, day), true)
            assertEquals(measureDays, s.measureDays)
            assertEquals(DayOfWeek.SATURDAY, s.measureEnd.dayOfWeek)
        }
    }

    @Test
    fun interventionStartsOnTheMeasurementEndDate() {
        // 앱의 측정 종료(일 12:00 KST)와 안내 화면의 개입 첫날이 같은 날이어야 한다
        for (raw in listOf("2026-12-01T00:00:00.000Z", "2026-12-02T15:00:00.000Z", "2026-12-05T23:00:00.000Z")) {
            val s = ExperimentSchedule.from(raw, seoul, today)
            assertEquals(MeasurementCompletion.endOf(UtcTime.parse(raw)).atZone(seoul).toLocalDate(), s.interventionStart)
        }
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
