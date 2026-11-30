package com.example.posturetosleep.notification

import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.core.SessionState.ACTIVE
import com.example.posturetosleep.core.SessionState.CONFIRMATION
import com.example.posturetosleep.core.SessionState.IDLE
import com.example.posturetosleep.notification.RecheckAction.EXPIRE
import com.example.posturetosleep.notification.RecheckAction.NONE
import com.example.posturetosleep.notification.RecheckAction.RENOTIFY
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ConfirmationRecheckRuleTest {
    private val interval = 600_000L
    private val rule = ConfirmationRecheckRule { interval }

    private fun tick(
        at: Long,
        session: SessionState = CONFIRMATION,
        foreground: Boolean = false,
        trigger: Boolean = true
    ) = rule.onTick(at, session, foreground, trigger)

    @Test
    fun renotifiesTwiceThenOnlyChecks() {
        assertEquals(NONE, tick(0))
        assertEquals(NONE, tick(interval - 1))
        assertEquals(RENOTIFY, tick(interval))
        assertEquals(NONE, tick(interval + 1))
        assertEquals(RENOTIFY, tick(2 * interval))
        assertEquals(NONE, tick(3 * interval)) // 세 번째부터 알림 없음
        assertEquals(NONE, tick(4 * interval))
        assertEquals(2, rule.status.renotifications)
    }

    @Test
    fun intervalBoundaryIsInclusive() {
        tick(1_000)
        assertEquals(NONE, tick(1_000 + interval - 1))
        assertEquals(RENOTIFY, tick(1_000 + interval))
    }

    @Test
    fun expiresWhenConditionDroppedAtAnyCheck() {
        tick(0)
        assertEquals(EXPIRE, tick(interval, trigger = false))
    }

    @Test
    fun expiresAfterRenotificationsAreUsedUp() {
        tick(0)
        tick(interval)
        tick(2 * interval)
        assertEquals(NONE, tick(3 * interval))
        assertEquals(EXPIRE, tick(4 * interval, trigger = false))
    }

    @Test
    fun expiresAfterOneRenotification() {
        tick(0)
        assertEquals(RENOTIFY, tick(interval))
        assertEquals(EXPIRE, tick(2 * interval, trigger = false))
    }

    @Test
    fun conditionDropBetweenChecksIsNotActedOnUntilTheNextCheck() {
        tick(0)
        assertEquals(NONE, tick(interval / 2, trigger = false))
        assertEquals(EXPIRE, tick(interval, trigger = false))
    }

    @Test
    fun doesNothingWhileInForegroundAndRestartsTheCountOnReturn() {
        tick(0)
        assertEquals(NONE, tick(interval - 1_000))
        assertEquals(NONE, tick(interval, foreground = true))
        assertEquals(NONE, tick(5 * interval, foreground = true, trigger = false))
        assertNull(rule.status.nextCheckAtMs)

        // 백그라운드 복귀 시점부터 다시 센다
        val back = 6 * interval
        assertEquals(NONE, tick(back))
        assertEquals(NONE, tick(back + interval - 1))
        assertEquals(RENOTIFY, tick(back + interval))
    }

    @Test
    fun renotificationCountSurvivesForegroundWithinOneConfirmation() {
        tick(0)
        assertEquals(RENOTIFY, tick(interval))
        tick(interval + 1, foreground = true)
        tick(interval + 2)
        assertEquals(RENOTIFY, tick(interval + 2 + interval))
        tick(5 * interval, foreground = true)
        tick(5 * interval + 1)
        assertEquals(NONE, tick(6 * interval + 1)) // 이미 2번 썼다
    }

    @Test
    fun leavingConfirmationResetsTimerAndCount() {
        tick(0)
        tick(interval)
        tick(2 * interval)
        assertEquals(2, rule.status.renotifications)

        assertEquals(NONE, tick(2 * interval + 1, session = IDLE))
        assertEquals(RecheckStatus(), rule.status)

        val start = 10 * interval
        assertEquals(NONE, tick(start))
        assertEquals(RENOTIFY, tick(start + interval)) // 횟수가 다시 0부터
        assertEquals(RENOTIFY, tick(start + 2 * interval))
        assertEquals(NONE, tick(start + 3 * interval))
    }

    @Test
    fun otherStatesNeverAct() {
        assertEquals(NONE, tick(0, session = ACTIVE, trigger = false))
        assertEquals(NONE, tick(interval, session = ACTIVE, trigger = false))
        assertEquals(NONE, tick(2 * interval, session = IDLE, trigger = false))
    }

    @Test
    fun statusShowsNextCheckTime() {
        tick(1_000)
        assertEquals(1_000 + interval, rule.status.nextCheckAtMs)
        tick(1_000 + interval)
        assertEquals(1_000 + 2 * interval, rule.status.nextCheckAtMs)
    }

    @Test
    fun intervalIsReadOnEveryTick() {
        var shortInterval = 600_000L
        val r = ConfirmationRecheckRule { shortInterval }
        r.onTick(0, CONFIRMATION, false, true)
        shortInterval = 5_000L
        assertEquals(RENOTIFY, r.onTick(5_000, CONFIRMATION, false, true))
    }
}
