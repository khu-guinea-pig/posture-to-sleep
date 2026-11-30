package com.example.posturetosleep.recording

import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.SessionState
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class StorageGateTest {
    private val settings = RecorderSettings("p-001", LocalTime.of(23, 30), LocalTime.of(7, 0))

    private fun ctx(
        phase: ExperimentPhase? = ExperimentPhase.MEASURING,
        time: LocalTime = LocalTime.of(23, 40),
        settings: RecorderSettings = this.settings,
        home: HomeState = HomeState.HOME,
        session: SessionInfo? = null
    ) = StorageContext(phase, time, settings, home, session)

    @Test
    fun allowedWhenEverythingIsMet() {
        assertTrue(StorageGate.forEvents(ctx()).allowed)
        assertTrue(StorageGate.forSamples(ctx()).allowed)
        assertTrue(StorageGate.forSamples(ctx(phase = ExperimentPhase.INTERVENING)).allowed)
    }

    @Test
    fun blockedWithoutAParticipantOrSleepTimes() {
        assertEquals(
            BlockReason.NO_PARTICIPANT,
            StorageGate.forSamples(ctx(settings = settings.copy(participantId = null))).reason
        )
        assertEquals(
            BlockReason.NO_SLEEP_TIME,
            StorageGate.forSamples(ctx(settings = settings.copy(bedtime = null))).reason
        )
        assertEquals(
            BlockReason.NO_SLEEP_TIME,
            StorageGate.forSamples(ctx(settings = settings.copy(wakeTime = null))).reason
        )
    }

    @Test
    fun blockedOutsideMeasuringAndIntervening() {
        for (phase in listOf(null, ExperimentPhase.ANALYZING, ExperimentPhase.FAILED)) {
            assertEquals(BlockReason.PHASE_NOT_COLLECTING, StorageGate.forSamples(ctx(phase = phase)).reason)
        }
    }

    @Test
    fun onlyHomeAllowsStoringAwayAndUnknownDoNot() {
        assertEquals(BlockReason.NOT_HOME, StorageGate.forSamples(ctx(home = HomeState.AWAY)).reason)
        assertEquals(BlockReason.NOT_HOME, StorageGate.forSamples(ctx(home = HomeState.UNKNOWN)).reason)
    }

    @Test
    fun blockedOutsideTheSleepWindow() {
        assertEquals(
            BlockReason.OUTSIDE_WINDOW,
            StorageGate.forSamples(ctx(time = LocalTime.of(15, 0))).reason
        )
        assertTrue(StorageGate.forSamples(ctx(time = LocalTime.of(2, 0))).allowed)
    }

    @Test
    fun pausedAndCancelledSessionsBlockSamplesButNotEvents() {
        for (state in listOf(SessionState.PAUSED, SessionState.CANCELLED_TODAY)) {
            val session = SessionInfo(state, "s-1")
            assertEquals(
                BlockReason.SESSION_PAUSED_OR_CANCELLED,
                StorageGate.forSamples(ctx(session = session)).reason
            )
            // 화면 이벤트는 세션 상태와 상관없이 저장한다
            assertTrue(StorageGate.forEvents(ctx(session = session)).allowed)
        }
    }

    @Test
    fun otherSessionStatesDoNotBlockSamples() {
        for (state in listOf(SessionState.IDLE, SessionState.CONFIRMATION, SessionState.ACTIVE, SessionState.CLOSED)) {
            assertTrue(StorageGate.forSamples(ctx(session = SessionInfo(state, "s-1"))).allowed)
        }
    }
}
