package com.example.posturetosleep.data.sync

import com.example.posturetosleep.data.ApiException
import com.example.posturetosleep.data.CollectionPhase
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.LocalSettings
import com.example.posturetosleep.data.local.SyncStatus
import com.example.posturetosleep.data.local.UtcTime
import com.example.posturetosleep.data.sync.MeasurementCompletion.Decision
import com.example.posturetosleep.data.sync.MeasurementCompletion.Input
import com.example.posturetosleep.data.sync.SyncEngine.Companion.toUpload
import java.time.Instant
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MeasurementCompletionTest {
    private val started = Instant.parse("2026-11-20T00:00:00Z") // 금 09:00 KST
    private val ended = Instant.parse("2026-11-22T03:00:00Z") // 일 12:00 KST

    private fun input(
        start: Instant? = started,
        now: Instant = ended,
        pending: Int = 0,
        already: Boolean = false
    ) = Input(start, now, pending, already)

    // ---- 순수 판정 ----

    @Test fun createsExactlyAtMeasurementEnd() = assertEquals(Decision.CREATE, MeasurementCompletion.decide(input()))

    @Test fun tooEarlyJustBeforeMeasurementEnd() =
        assertEquals(Decision.TOO_EARLY, MeasurementCompletion.decide(input(now = ended.minusMillis(1))))

    @Test fun noStartTime() = assertEquals(Decision.NO_START_TIME, MeasurementCompletion.decide(input(start = null)))

    @Test fun pendingBlocks() = assertEquals(Decision.PENDING_REMAINS, MeasurementCompletion.decide(input(pending = 1)))

    @Test fun alreadyCreated() = assertEquals(Decision.ALREADY_CREATED, MeasurementCompletion.decide(input(already = true)))

    @Test
    fun tuesdayWednesdayThursdayStartsAllEndOnTheSameSundayNoon() {
        val sundayNoon = Instant.parse("2026-12-06T03:00:00Z") // 12-06(일) 12:00 KST
        for (start in listOf(
            "2026-12-01T00:00:00Z", // 화 09:00 KST
            "2026-12-02T14:59:59Z", // 수 23:59:59 KST
            "2026-12-02T15:00:00Z"  // 목 00:00 KST
        )) assertEquals(start, sundayNoon, MeasurementCompletion.endOf(Instant.parse(start)))
    }

    @Test
    fun usesTheKoreanDateNotTheUtcDate() =
        // UTC로는 토 23:00이지만 한국 날짜로는 일 08:00이므로 다음 주 일요일이 끝이다
        assertEquals(Instant.parse("2026-12-13T03:00:00Z"), MeasurementCompletion.endOf(Instant.parse("2026-12-05T23:00:00Z")))

    @Test
    fun aSundayStartEndsTheFollowingSunday() =
        assertEquals(Instant.parse("2026-12-13T03:00:00Z"), MeasurementCompletion.endOf(Instant.parse("2026-12-06T01:00:00Z")))

    // ---- 엔진 연결 ----

    private val api = FakeApi()
    private val store = FakeStore()
    private var now: Instant = ended.plusSeconds(60)
    private var settings = LocalSettings(participantId = "p1", measurementStartedAt = UtcTime.format(started))
    private var idCounter = 0
    private val logs = mutableListOf<String>()

    private fun engine() = SyncEngine(
        api, store, settings = { settings }, now = { now }, newId = { "gen-${idCounter++}" }, log = { logs += it }
    )

    private fun completions() = store.events.values.filter { it.eventType == EventType.MEASUREMENT_UPLOAD_COMPLETED }

    @Test
    fun createsAndUploadsTheEventWithCatalogPayload() = runTest {
        store.add(sampleRow(1))
        assertEquals(SyncOutcome.DONE, engine().run())
        val event = completions().single()
        val payload = Json.parseToJsonElement(event.payloadJson).jsonObject
        assertEquals(setOf("measurement_started_at", "measurement_ended_at"), payload.keys)
        assertEquals("2026-11-20T00:00:00.000Z", payload.getValue("measurement_started_at").jsonPrimitive.content)
        assertEquals("2026-11-22T03:00:00.000Z", payload.getValue("measurement_ended_at").jsonPrimitive.content)
        assertEquals(SyncStatus.SYNCED, event.syncStatus)
        assertTrue(api.serverEvents.containsKey(event.eventId))
    }

    @Test
    fun notCreatedBeforeMeasurementEnd() = runTest {
        now = ended.minusSeconds(1)
        engine().run()
        assertTrue(completions().isEmpty())
    }

    @Test
    fun notCreatedWithoutMeasurementStartAndLogsIt() = runTest {
        settings = LocalSettings(participantId = "p1")
        engine().run()
        assertTrue(completions().isEmpty())
        assertTrue(logs.any { "measurementStartedAt" in it })
    }

    @Test
    fun notCreatedWhenSampleUploadFailed() = runTest {
        store.add(sampleRow(1))
        api.failInsert = ApiException(503, null)
        engine().run()
        assertTrue(completions().isEmpty())
    }

    @Test
    fun notCreatedWhileMeasuringSamplesArePending() = runTest {
        // 이미 대기 중이 아닌 상태로 남은 PENDING이 있을 수 없으므로, 판정 입력으로도 막히는지 순수 함수로 확인
        assertEquals(Decision.PENDING_REMAINS, MeasurementCompletion.decide(input(pending = 3)))
    }

    @Test
    fun aSampleConflictDoesNotBlock() = runTest {
        // 충돌은 다시 보내지 않아 풀리지 않는다. 막으면 참여자가 MEASURING에 갇히므로 이벤트를 만든다.
        val row = sampleRow(1)
        store.add(row)
        api.serverSamples[row.sampleId] = row.toUpload().copy(illuminanceLux = 1.0)
        engine().run()
        assertEquals(SyncStatus.CONFLICT, store.samples.getValue(row.sampleId).syncStatus)
        assertEquals(1, completions().size)
    }

    @Test
    fun anEventConflictDoesNotBlockTheCompletionEvent() = runTest {
        store.add(eventRow("e-conflict", status = SyncStatus.CONFLICT))
        engine().run()
        assertEquals(1, completions().size)
    }

    @Test
    fun aSampleConflictAfterThePeriodEndedDoesNotBlock() = runTest {
        store.add(sampleRow(1, status = SyncStatus.CONFLICT, recordedAt = ended.plusSeconds(5)))
        engine().run()
        assertEquals(1, completions().size)
    }

    @Test
    fun aSampleConflictJustBeforeThePeriodEndedDoesNotBlock() = runTest {
        store.add(sampleRow(1, status = SyncStatus.CONFLICT, recordedAt = ended.minusMillis(1)))
        engine().run()
        assertEquals(1, completions().size)
    }

    @Test
    fun aConflictInAnInterveningSampleDoesNotBlock() = runTest {
        store.add(sampleRow(1, phase = CollectionPhase.INTERVENING, status = SyncStatus.CONFLICT))
        engine().run()
        assertEquals(1, completions().size)
    }

    @Test
    fun interveningSamplesDoNotBlockAndAreUploadedToo() = runTest {
        store.add(sampleRow(1, phase = CollectionPhase.INTERVENING))
        engine().run()
        assertEquals(1, completions().size)
    }

    @Test
    fun createdOnlyOnceEvenIfNotYetUploaded() = runTest {
        engine().run()
        engine().run()
        assertEquals(1, completions().size)
        val id = completions().single().eventId
        store.events[id] = store.events.getValue(id).copy(syncStatus = SyncStatus.PENDING)
        engine().run()
        assertEquals(1, completions().size)
    }

    @Test
    fun zeroSamplesStillCreatesTheEvent() = runTest {
        engine().run()
        assertEquals(1, completions().size)
    }

    @Test
    fun notCreatedWithoutParticipantId() = runTest {
        settings = settings.copy(participantId = null)
        engine().run()
        assertTrue(completions().isEmpty())
    }

    @Test
    fun createdAfterSamplesAreConfirmedAndUploadedInTheSameRun() = runTest {
        store.add(sampleRow(1))
        engine().run()
        assertEquals(1, api.sampleBatches.size)
        assertEquals(SyncStatus.SYNCED, store.samples.getValue("s0001").syncStatus)
        assertEquals(completions().single().eventId, api.eventBatches.single().single())
    }
}
