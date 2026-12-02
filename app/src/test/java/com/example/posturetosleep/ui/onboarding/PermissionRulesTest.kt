package com.example.posturetosleep.ui.onboarding

import com.example.posturetosleep.ui.onboarding.PermissionRules.Facts
import com.example.posturetosleep.ui.onboarding.PermissionRules.LocationStep
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PermissionRulesTest {
    private val none = Facts(
        fineLocation = false, backgroundLocation = false, notifications = false, homeSaved = false,
        overlayDeclared = false, overlayGranted = false, secureSettingsDeclared = false, secureSettingsGranted = false, gravitySensor = true,
        batteryUnrestricted = false
    )

    private val ready = Facts(
        fineLocation = true, backgroundLocation = true, notifications = true, homeSaved = true,
        overlayDeclared = true, overlayGranted = true, secureSettingsDeclared = true, secureSettingsGranted = true, gravitySensor = true,
        batteryUnrestricted = true
    )

    private fun missing(f: Facts) = PermissionRules.missingForRegistration { PermissionRules.status(it, f) }

    private fun status(item: PermissionItem, f: Facts = none) = PermissionRules.status(item, f)

    @Test
    fun locationNeedsBothFineAndBackgroundLikeMainGeofence() {
        assertEquals(PermissionState.NEEDED, status(PermissionItem.LOCATION))
        assertEquals(PermissionState.NEEDED, status(PermissionItem.LOCATION, none.copy(fineLocation = true)))
        assertEquals(PermissionState.GRANTED, status(PermissionItem.LOCATION, none.copy(fineLocation = true, backgroundLocation = true)))
    }

    @Test
    fun homeLocationMeansSavedCoordinatesNotPermission() {
        val allPermissions = none.copy(fineLocation = true, backgroundLocation = true)
        assertEquals(PermissionState.NEEDED, status(PermissionItem.HOME_LOCATION, allPermissions))
        assertEquals(PermissionState.GRANTED, status(PermissionItem.HOME_LOCATION, none.copy(homeSaved = true)))
    }

    @Test
    fun undeclaredPermissionsAreShownAsNotSupported() {
        assertEquals(PermissionState.NOT_DECLARED, status(PermissionItem.OVERLAY))
        assertEquals(PermissionState.NOT_DECLARED, status(PermissionItem.GRAYSCALE))
        assertEquals(PermissionState.NEEDED, status(PermissionItem.OVERLAY, none.copy(overlayDeclared = true)))
        assertEquals(PermissionState.GRANTED, status(PermissionItem.OVERLAY, none.copy(overlayDeclared = true, overlayGranted = true)))
        assertEquals(PermissionState.RESEARCHER_GRANT, status(PermissionItem.GRAYSCALE, none.copy(secureSettingsDeclared = true)))
        assertEquals(
            PermissionState.GRANTED,
            status(PermissionItem.GRAYSCALE, none.copy(secureSettingsDeclared = true, secureSettingsGranted = true))
        )
    }

    @Test
    fun motionDependsOnlyOnSensorPresence() {
        assertEquals(PermissionState.GRANTED, status(PermissionItem.MOTION))
        assertEquals(PermissionState.UNAVAILABLE, status(PermissionItem.MOTION, none.copy(gravitySensor = false)))
    }

    @Test
    fun notificationsFollowGrant() {
        assertEquals(PermissionState.NEEDED, status(PermissionItem.NOTIFICATIONS))
        assertEquals(PermissionState.GRANTED, status(PermissionItem.NOTIFICATIONS, none.copy(notifications = true)))
    }

    @Test
    fun batteryFollowsOptimizationExemption() {
        assertEquals(PermissionState.NEEDED, status(PermissionItem.BATTERY))
        assertEquals(PermissionState.GRANTED, status(PermissionItem.BATTERY, none.copy(batteryUnrestricted = true)))
    }

    @Test
    fun registrationNeedsEveryRequiredItem() {
        assertEquals(emptyList<PermissionItem>(), missing(ready))
        assertEquals(listOf(PermissionItem.LOCATION), missing(ready.copy(backgroundLocation = false))) // 앱 사용 중에만 허용
        assertEquals(listOf(PermissionItem.LOCATION), missing(ready.copy(fineLocation = false))) // 대략적인 위치만
        assertEquals(listOf(PermissionItem.HOME_LOCATION), missing(ready.copy(homeSaved = false)))
        assertEquals(listOf(PermissionItem.NOTIFICATIONS), missing(ready.copy(notifications = false)))
        assertEquals(listOf(PermissionItem.OVERLAY), missing(ready.copy(overlayGranted = false)))
        assertEquals(listOf(PermissionItem.GRAYSCALE), missing(ready.copy(secureSettingsGranted = false)))
        assertEquals(listOf(PermissionItem.BATTERY), missing(ready.copy(batteryUnrestricted = false)))
    }

    @Test
    fun registrationDoesNotNeedMotionSensor() {
        assertEquals(emptyList<PermissionItem>(), missing(ready.copy(gravitySensor = false)))
    }

    @Test
    fun locationIsRequestedForegroundFirstThenBackground() {
        assertEquals(LocationStep.FOREGROUND, PermissionRules.nextLocationStep(fine = false, background = false))
        assertEquals(LocationStep.BACKGROUND, PermissionRules.nextLocationStep(fine = true, background = false))
        assertEquals(LocationStep.DONE, PermissionRules.nextLocationStep(fine = true, background = true))
    }

    @Test
    fun opensSettingsOnlyAfterAskingAndNoMoreRationale() {
        assertFalse(PermissionRules.shouldOpenSettings(askedBefore = false, showRationale = false)) // 첫 요청
        assertFalse(PermissionRules.shouldOpenSettings(askedBefore = true, showRationale = true)) // 한 번 거절
        assertTrue(PermissionRules.shouldOpenSettings(askedBefore = true, showRationale = false)) // 다시 묻지 않음
    }
}
