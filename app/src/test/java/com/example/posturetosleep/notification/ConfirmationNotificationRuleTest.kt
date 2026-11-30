package com.example.posturetosleep.notification

import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.core.SessionState.ACTIVE
import com.example.posturetosleep.core.SessionState.CANCELLED_TODAY
import com.example.posturetosleep.core.SessionState.CONFIRMATION
import com.example.posturetosleep.core.SessionState.IDLE
import com.example.posturetosleep.notification.NotificationAction.CANCEL
import com.example.posturetosleep.notification.NotificationAction.NONE
import com.example.posturetosleep.notification.NotificationAction.SHOW
import org.junit.Assert.assertEquals
import org.junit.Test

class ConfirmationNotificationRuleTest {
    private val rule = ConfirmationNotificationRule()

    private fun step(s: SessionState, foreground: Boolean = false, can: Boolean = true) =
        rule.onInputs(s, foreground, can)

    @Test
    fun showsOnceWhenEnteringConfirmationInBackground() {
        assertEquals(NONE, step(IDLE))
        assertEquals(SHOW, step(CONFIRMATION))
        assertEquals(NONE, step(CONFIRMATION))
        assertEquals(NONE, step(CONFIRMATION))
    }

    @Test
    fun doesNotShowWhileAppIsInForeground() {
        assertEquals(NONE, step(CONFIRMATION, foreground = true))
    }

    @Test
    fun doesNotShowWithoutNotificationPermission() {
        assertEquals(NONE, step(CONFIRMATION, can = false))
        assertEquals(NONE, step(CONFIRMATION, can = false))
    }

    @Test
    fun cancelsWhenLeavingConfirmation() {
        step(CONFIRMATION)
        assertEquals(CANCEL, step(ACTIVE))
        assertEquals(NONE, step(ACTIVE))
    }

    @Test
    fun cancelsWhenDeclinedOrDayResets() {
        step(CONFIRMATION)
        assertEquals(CANCEL, step(CANCELLED_TODAY))
        step(IDLE)
        step(CONFIRMATION)
        assertEquals(CANCEL, step(IDLE))
    }

    @Test
    fun cancelsWhenAppComesToForeground() {
        step(CONFIRMATION)
        assertEquals(CANCEL, step(CONFIRMATION, foreground = true))
        assertEquals(NONE, step(CONFIRMATION, foreground = true))
    }

    @Test
    fun showsAgainWhenAppGoesBackToBackgroundStillInConfirmation() {
        step(CONFIRMATION)
        step(CONFIRMATION, foreground = true)
        assertEquals(SHOW, step(CONFIRMATION))
    }

    @Test
    fun showsAgainAfterDeclineAndReentry() {
        assertEquals(SHOW, step(CONFIRMATION))
        assertEquals(CANCEL, step(IDLE)) // 거절
        assertEquals(NONE, step(IDLE))
        assertEquals(SHOW, step(CONFIRMATION)) // 10분 뒤 재진입
    }

    @Test
    fun cancelsWhenNotificationsGetDisabledWhileShown() {
        step(CONFIRMATION)
        assertEquals(CANCEL, step(CONFIRMATION, can = false))
    }
}
