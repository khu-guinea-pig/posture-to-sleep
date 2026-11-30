package com.example.posturetosleep.notification

import com.example.posturetosleep.notification.ConfirmationNotificationController.Companion.settled
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ForegroundCounterTest {
    private val counter = ForegroundCounter()

    @Test
    fun startsInBackground() {
        assertFalse(counter.isForeground)
    }

    @Test
    fun foregroundWhileAnyActivityIsStarted() {
        assertTrue(counter.onStarted())
        assertTrue(counter.onStarted())
        assertTrue(counter.onStopped())
        assertFalse(counter.onStopped())
    }

    @Test
    fun rotationStartingNewBeforeStoppingOldStaysForeground() {
        counter.onStarted()
        counter.onStarted() // 새 Activity
        assertTrue(counter.onStopped()) // 이전 Activity
    }

    @Test
    fun unmatchedStopDoesNotGoNegative() {
        assertFalse(counter.onStopped())
        assertTrue(counter.onStarted())
    }

    @Test
    fun settledSwallowsBriefBackgroundBlipButReportsRealBackground() = runTest {
        val source = MutableStateFlow(true)
        val seen = mutableListOf<Boolean>()
        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { source.settled().toList(seen) }
        source.value = false
        advanceTimeBy(300)
        source.value = true // 회전: 곧바로 다시 시작
        advanceTimeBy(2_000)
        assertEquals(listOf(true), seen.distinct())
        source.value = false
        advanceTimeBy(ConfirmationNotificationController.BACKGROUND_SETTLE_MS + 1)
        assertEquals(false, seen.last())
        job.cancel()
    }
}
