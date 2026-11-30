package com.example.posturetosleep.recording

import com.example.posturetosleep.core.AppClock
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.IdGenerator
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.CollectionPhase
import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.SensorSampleEntity
import java.time.LocalTime
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

private class MemorySamples : SampleSink {
    val saved = mutableListOf<SensorSampleEntity>()
    override suspend fun save(samples: List<SensorSampleEntity>) {
        saved += samples
    }
}

private class MemoryEvents : EventSink {
    val saved = mutableListOf<EventEntity>()
    override suspend fun save(event: EventEntity) {
        saved += event
    }
}

private class CountingClock : AppClock {
    private var n = 0
    override fun nowUtc() = "t${n++}"
    override fun elapsedMs() = 0L
}

private class CountingIds : IdGenerator {
    private var n = 0
    override fun newId() = "id-${++n}"
}

class SampleRecorderTest {

    private val samples = MemorySamples()
    private val events = MemoryEvents()
    private val recorder = SampleRecorder(samples, events, CountingIds(), CountingClock())

    private val settings = RecorderSettings("p-001", LocalTime.of(23, 30), LocalTime.of(7, 0))
    private val gravity = GravityVector(0.1, 0.2, 9.7)

    /** 취침 구간 안(23:40), 집 안, 측정 단계, 화면 켜짐인 기본 틱. */
    private fun tick(
        seconds: Int,
        screenOn: Boolean = true,
        home: HomeState = HomeState.HOME,
        phase: ExperimentPhase? = ExperimentPhase.MEASURING,
        time: LocalTime = LocalTime.of(23, 40),
        settings: RecorderSettings = this.settings,
        session: SessionInfo? = null,
        bed: BedState = BedState.IN_BED,
        gravity: GravityVector? = this.gravity,
        lux: Float? = 12f,
        problem: SensorProblem? = null,
        rotation: Int? = null
    ) = TickInput(
        nowMs = seconds * 1_000L,
        gravity = gravity,
        illuminanceLux = lux,
        bed = bed,
        screenOn = screenOn,
        phase = phase,
        home = home,
        settings = settings,
        localTime = time,
        session = session,
        sensorProblem = problem,
        displayRotation = rotation
    )

    // ---- 샘플 ----

    @Test
    fun savesASampleWithTheBedStateAndPhase() = runTest {
        recorder.onTick(tick(0, bed = BedState.IN_BED))

        val s = samples.saved.single()
        assertEquals("p-001", s.participantId)
        assertEquals(BedState.IN_BED, s.bedState)
        assertEquals(CollectionPhase.MEASURING, s.collectionPhase)
        assertEquals(0.1, s.gravityX, 0.0)
        assertEquals(9.7, s.gravityZ, 0.0)
        assertEquals(12.0, s.illuminanceLux!!, 0.0)
        assertNull(s.sessionId)
    }

    @Test
    fun gravityIsStoredInContentAxesWithTheRotation() = runTest {
        // 가로(ROTATION_90): 화면 내용 축으로 돌려 저장하고 회전 값을 함께 남긴다. z는 그대로다.
        recorder.onTick(tick(0, gravity = GravityVector(9.0, 1.0, 2.0), rotation = 1))
        // 세로(ROTATION_0)는 그대로, 회전을 읽지 못하면(null) 보정 없이 원시 값
        recorder.onTick(tick(1, gravity = GravityVector(9.0, 1.0, 2.0), rotation = 0))
        recorder.onTick(tick(2, gravity = GravityVector(9.0, 1.0, 2.0), rotation = null))

        val (landscape, portrait, unknown) = samples.saved
        assertEquals(GravityVector(-1.0, 9.0, 2.0), GravityVector(landscape.gravityX, landscape.gravityY, landscape.gravityZ))
        assertEquals(1, landscape.displayRotation)
        assertEquals(GravityVector(9.0, 1.0, 2.0), GravityVector(portrait.gravityX, portrait.gravityY, portrait.gravityZ))
        assertEquals(0, portrait.displayRotation)
        assertEquals(GravityVector(9.0, 1.0, 2.0), GravityVector(unknown.gravityX, unknown.gravityY, unknown.gravityZ))
        assertNull(unknown.displayRotation)
    }

    @Test
    fun theBedStateIsAlwaysAttachedEvenWhenUnknownOrOut() = runTest {
        recorder.onTick(tick(0, bed = BedState.UNKNOWN))
        recorder.onTick(tick(1, bed = BedState.OUT_OF_BED))

        assertEquals(listOf(BedState.UNKNOWN, BedState.OUT_OF_BED), samples.saved.map { it.bedState })
    }

    @Test
    fun aMissingLightValueIsStoredAsNull() = runTest {
        recorder.onTick(tick(0, lux = null))

        assertNull(samples.saved.single().illuminanceLux)
    }

    @Test
    fun nothingIsSavedWithoutAParticipant() = runTest {
        recorder.onTick(tick(0, settings = settings.copy(participantId = null)))

        assertEquals(0, samples.saved.size)
    }

    @Test
    fun nothingIsSavedOutsideTheWindowOrAwayFromHome() = runTest {
        recorder.onTick(tick(0, time = LocalTime.of(15, 0)))
        recorder.onTick(tick(1, home = HomeState.AWAY))
        recorder.onTick(tick(2, home = HomeState.UNKNOWN))

        assertEquals(0, samples.saved.size)
    }

    @Test
    fun nothingIsSavedOutsideMeasuringAndIntervening() = runTest {
        recorder.onTick(tick(0, phase = null))
        recorder.onTick(tick(1, phase = ExperimentPhase.ANALYZING))
        recorder.onTick(tick(2, phase = ExperimentPhase.FAILED))

        assertEquals(0, samples.saved.size)
    }

    @Test
    fun interventionSamplesCarryTheActiveSessionId() = runTest {
        recorder.onTick(
            tick(0, phase = ExperimentPhase.INTERVENING, session = SessionInfo(SessionState.ACTIVE, "s-1"))
        )

        val s = samples.saved.single()
        assertEquals(CollectionPhase.INTERVENING, s.collectionPhase)
        assertEquals("s-1", s.sessionId)
    }

    @Test
    fun interventionSamplesWithoutASessionHaveNoSessionId() = runTest {
        recorder.onTick(tick(0, phase = ExperimentPhase.INTERVENING, session = SessionInfo(SessionState.IDLE, null)))

        assertNull(samples.saved.single().sessionId)
    }

    @Test
    fun pausedAndCancelledSessionsStopSampleStorage() = runTest {
        recorder.onTick(tick(0, phase = ExperimentPhase.INTERVENING, session = SessionInfo(SessionState.PAUSED, "s-1")))
        recorder.onTick(
            tick(1, phase = ExperimentPhase.INTERVENING, session = SessionInfo(SessionState.CANCELLED_TODAY, "s-1"))
        )

        assertEquals(0, samples.saved.size)
    }

    @Test
    fun aTickWithoutAFreshGravityValueStoresNothing() = runTest {
        recorder.onTick(tick(0, gravity = null))

        assertEquals(0, samples.saved.size)
    }

    // ---- 화면 꺼짐 유예 ----

    @Test
    fun samplesFromABriefScreenOffAreKeptWhenTheScreenComesBack() = runTest {
        recorder.onTick(tick(0)) // 켜짐: 바로 저장
        for (s in 1..10) recorder.onTick(tick(s, screenOn = false)) // 10초 꺼짐: 보류
        assertEquals(1, samples.saved.size)

        recorder.onTick(tick(11)) // 유예 안에 다시 켜짐

        assertEquals(12, samples.saved.size) // 1 + 보류했던 10 + 지금 1
    }

    @Test
    fun samplesFromALongScreenOffAreDiscarded() = runTest {
        recorder.onTick(tick(0))
        for (s in 1..40) recorder.onTick(tick(s, screenOn = false))
        assertEquals(1, samples.saved.size)

        recorder.onTick(tick(41)) // 유예(30초)가 지난 뒤에 켜짐

        assertEquals(2, samples.saved.size) // 꺼진 동안의 샘플은 저장되지 않는다
    }

    @Test
    fun theStatusReportsHeldSamples() = runTest {
        recorder.onTick(tick(0))
        val status = recorder.onTick(tick(1, screenOn = false))

        assertEquals(1, status.heldSamples)
        assertEquals(1L, status.savedSamples)
    }

    // ---- 화면 이벤트 ----

    @Test
    fun theCurrentScreenStateIsRecordedWhenTheStorageConditionsFirstHold() = runTest {
        recorder.onTick(tick(0, screenOn = true))

        // 구간이 시작될 때 이미 켜져 있던 화면도 분석에서 알 수 있게 한 번 남긴다
        assertEquals(listOf(EventType.SCREEN_TURNED_ON), events.saved.map { it.eventType })
    }

    @Test
    fun anAlreadyOffScreenIsRecordedAsTurnedOffWhenTheConditionsFirstHold() = runTest {
        recorder.onTick(tick(0, screenOn = false))

        assertEquals(listOf(EventType.SCREEN_TURNED_OFF), events.saved.map { it.eventType })
    }

    @Test
    fun noSnapshotWhileTheConditionsKeepHoldingOrStayClosed() = runTest {
        recorder.onTick(tick(0, home = HomeState.AWAY))
        recorder.onTick(tick(1, home = HomeState.AWAY))
        assertEquals(0, events.saved.size)

        recorder.onTick(tick(2)) // 조건이 처음 충족: 한 번
        recorder.onTick(tick(3))
        recorder.onTick(tick(4))

        assertEquals(1, events.saved.size)
    }

    @Test
    fun aSnapshotIsRecordedAgainWhenTheConditionsReopen() = runTest {
        recorder.onTick(tick(0)) // 시작: ON
        recorder.onTick(tick(1, home = HomeState.AWAY)) // 집 밖으로 나가 조건이 닫힘
        recorder.onTick(tick(2, home = HomeState.AWAY, screenOn = false)) // 닫힌 동안의 변화는 기록하지 않음
        assertEquals(1, events.saved.size)

        recorder.onTick(tick(3, screenOn = false)) // 다시 열림: 현재 상태(꺼짐)를 한 번

        assertEquals(
            listOf(EventType.SCREEN_TURNED_ON, EventType.SCREEN_TURNED_OFF),
            events.saved.map { it.eventType }
        )
    }

    @Test
    fun aRealChangeOnTheTickTheConditionsOpenProducesASingleEvent() = runTest {
        recorder.onTick(tick(0, time = LocalTime.of(15, 0))) // 구간 밖, 켜짐
        recorder.onTick(tick(1, screenOn = false)) // 구간이 열리면서 꺼짐

        assertEquals(listOf(EventType.SCREEN_TURNED_OFF), events.saved.map { it.eventType })
    }

    @Test
    fun screenChangesAreRecordedAsEvents() = runTest {
        recorder.onTick(tick(0))
        recorder.onTick(tick(1, screenOn = false))
        recorder.onTick(tick(2))

        assertEquals(
            listOf(EventType.SCREEN_TURNED_ON, EventType.SCREEN_TURNED_OFF, EventType.SCREEN_TURNED_ON),
            events.saved.map { it.eventType }
        )
        assertEquals("{}", events.saved.first().payloadJson)
        assertEquals("p-001", events.saved.first().participantId)
    }

    @Test
    fun screenEventsAreRecordedEvenWhileTheScreenIsOffAndSamplesAreHeld() = runTest {
        recorder.onTick(tick(0))
        recorder.onTick(tick(1, screenOn = false))

        assertEquals(2, events.saved.size) // 처음 상태(켜짐)와 꺼짐. 꺼짐은 샘플 보류와 상관없이 바로 저장
        assertEquals(1, samples.saved.size)
    }

    @Test
    fun screenEventsFollowTheWindowAndHomeCondition() = runTest {
        recorder.onTick(tick(0, home = HomeState.AWAY))
        recorder.onTick(tick(1, home = HomeState.AWAY, screenOn = false)) // 집 밖에서 꺼짐: 기록 안 함
        recorder.onTick(tick(2, time = LocalTime.of(15, 0))) // 구간 밖에서 켜짐: 기록 안 함

        assertEquals(0, events.saved.size)

        recorder.onTick(tick(3, screenOn = false)) // 구간 안, 집 안에서 조건이 열리며 꺼짐 상태: 기록
        assertEquals(listOf(EventType.SCREEN_TURNED_OFF), events.saved.map { it.eventType })
    }

    @Test
    fun screenEventsAreRecordedInBothMeasuringAndInterventionPhases() = runTest {
        recorder.onTick(tick(0, phase = ExperimentPhase.INTERVENING))
        recorder.onTick(tick(1, phase = ExperimentPhase.INTERVENING, screenOn = false))

        assertEquals(2, events.saved.size) // 처음 상태와 꺼짐
    }

    @Test
    fun screenEventsAreRecordedEvenWhenTheSessionIsPaused() = runTest {
        val paused = SessionInfo(SessionState.PAUSED, "s-1")
        recorder.onTick(tick(0, phase = ExperimentPhase.INTERVENING, session = paused))
        recorder.onTick(tick(1, phase = ExperimentPhase.INTERVENING, session = paused, screenOn = false))

        assertEquals(2, events.saved.size)
        assertEquals(0, samples.saved.size)
    }

    @Test
    fun screenEventsCarryTheActiveSessionId() = runTest {
        val active = SessionInfo(SessionState.ACTIVE, "s-1")
        recorder.onTick(tick(0, phase = ExperimentPhase.INTERVENING, session = active))
        recorder.onTick(tick(1, phase = ExperimentPhase.INTERVENING, session = active, screenOn = false))

        assertEquals(listOf("s-1", "s-1"), events.saved.map { it.sessionId })
    }

    // ---- 센서 문제 ----

    private fun sensorEvents() = events.saved.filter { it.eventType == EventType.SENSOR_UNAVAILABLE }

    private fun reasonOf(event: EventEntity) =
        Json.parseToJsonElement(event.payloadJson).jsonObject.getValue("reason").jsonPrimitive.content

    @Test
    fun aSensorProblemIsRecordedOnceWithItsCatalogPayload() = runTest {
        recorder.onTick(tick(0))
        recorder.onTick(tick(1, gravity = null, problem = SensorProblem.READ_ERROR))
        recorder.onTick(tick(2, gravity = null, problem = SensorProblem.READ_ERROR))
        recorder.onTick(tick(3, gravity = null, problem = SensorProblem.READ_ERROR))

        val event = sensorEvents().single()
        val payload = Json.parseToJsonElement(event.payloadJson).jsonObject
        assertEquals("GRAVITY", payload.getValue("sensor_type").jsonPrimitive.content)
        assertEquals("READ_ERROR", payload.getValue("reason").jsonPrimitive.content)
        assertEquals(setOf("sensor_type", "reason"), payload.keys)
        assertEquals("p-001", event.participantId)
    }

    @Test
    fun anUnsupportedSensorIsRecordedFromTheFirstTickAndNoSamplesAreMade() = runTest {
        recorder.onTick(tick(0, gravity = null, problem = SensorProblem.UNSUPPORTED))

        assertEquals("UNSUPPORTED", reasonOf(sensorEvents().single()))
        assertEquals(0, samples.saved.size)
    }

    @Test
    fun aSensorThatRecoversAndFailsAgainIsRecordedAgain() = runTest {
        recorder.onTick(tick(0, problem = SensorProblem.READ_ERROR))
        recorder.onTick(tick(1, problem = null))
        recorder.onTick(tick(2, problem = SensorProblem.READ_ERROR))

        assertEquals(2, sensorEvents().size)
    }

    @Test
    fun aChangedProblemIsRecordedAsANewEvent() = runTest {
        recorder.onTick(tick(0, problem = SensorProblem.UNSUPPORTED))
        recorder.onTick(tick(1, problem = SensorProblem.READ_ERROR))

        assertEquals(listOf("UNSUPPORTED", "READ_ERROR"), sensorEvents().map { reasonOf(it) })
    }

    @Test
    fun noSensorEventIsRecordedOutsideTheStorageConditionsButItIsRecordedWhenTheyOpen() = runTest {
        recorder.onTick(tick(0, home = HomeState.AWAY, problem = SensorProblem.READ_ERROR))
        recorder.onTick(tick(1, time = LocalTime.of(15, 0), problem = SensorProblem.READ_ERROR))
        assertEquals(0, sensorEvents().size)

        recorder.onTick(tick(2, problem = SensorProblem.READ_ERROR)) // 조건이 열렸고 문제가 계속됨
        recorder.onTick(tick(3, problem = SensorProblem.READ_ERROR))

        assertEquals(1, sensorEvents().size)
    }

    @Test
    fun aSensorEventCarriesTheActiveSessionId() = runTest {
        val active = SessionInfo(SessionState.ACTIVE, "s-1")
        recorder.onTick(
            tick(0, phase = ExperimentPhase.INTERVENING, session = active, problem = SensorProblem.READ_ERROR)
        )

        assertEquals("s-1", sensorEvents().single().sessionId)
    }

    @Test
    fun noSensorEventWithoutAParticipant() = runTest {
        recorder.onTick(tick(0, settings = settings.copy(participantId = null), problem = SensorProblem.UNSUPPORTED))

        assertEquals(0, events.saved.size)
    }

    @Test
    fun theStatusReportsTheSensorProblem() = runTest {
        val status = recorder.onTick(tick(0, problem = SensorProblem.READ_ERROR))

        assertEquals(SensorProblem.READ_ERROR, status.sensorProblem)
        assertNull(recorder.onTick(tick(1, problem = null)).sensorProblem)
    }

    @Test
    fun nothingIsRecordedWithoutAParticipant() = runTest {
        val noParticipant = settings.copy(participantId = null)
        recorder.onTick(tick(0, settings = noParticipant))
        recorder.onTick(tick(1, settings = noParticipant, screenOn = false))

        assertEquals(0, events.saved.size)
        assertEquals(0, samples.saved.size)
    }
}
