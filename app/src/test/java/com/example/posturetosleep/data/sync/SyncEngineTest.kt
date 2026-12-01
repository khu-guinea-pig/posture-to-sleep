package com.example.posturetosleep.data.sync

import com.example.posturetosleep.data.ApiException
import com.example.posturetosleep.data.ApiNotConfiguredException
import com.example.posturetosleep.data.NetworkException
import com.example.posturetosleep.data.SensorSampleUpload
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.LocalSettings
import com.example.posturetosleep.data.local.SyncStatus
import com.example.posturetosleep.data.sync.SyncEngine.Companion.toUpload
import java.io.IOException
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SyncEngineTest {
    private val api = FakeApi()
    private val store = FakeStore()
    private var now: Instant = Instant.parse("2026-11-21T03:00:00Z")
    private var settings = LocalSettings(participantId = "p1")
    private var configured = true
    private var idCounter = 0

    private fun engine() = SyncEngine(
        api = api,
        store = store,
        settings = { settings },
        isConfigured = { configured },
        now = { now },
        zone = { ZoneId.of("Asia/Seoul") },
        newId = { "gen-${idCounter++}" }
    )

    private fun failedEvents() = store.events.values.filter { it.eventType == EventType.UPLOAD_FAILED }

    @Test
    fun splitsTwoHundredFiftySamplesIntoThreeBatches() = runTest {
        (0 until 250).forEach { store.add(sampleRow(it)) }
        val outcome = engine().run()
        assertEquals(SyncOutcome.DONE, outcome)
        assertEquals(listOf(100, 100, 50), api.sampleBatches.map { it.size })
        assertTrue(store.samples.values.all { it.syncStatus == SyncStatus.SYNCED })
        assertEquals(0, api.sampleFinds.size)
        // 오래된 것부터 보낸다
        assertEquals("s0000", api.sampleBatches.first().first())
        assertEquals("s0249", api.sampleBatches.last().last())
    }

    @Test
    fun existingIdenticalRowWithOffsetAndZSpellingBecomesSynced() = runTest {
        val row = sampleRow(1)
        store.add(row)
        // 서버는 같은 시각을 +00:00 표기로 돌려준다
        api.serverSamples[row.sampleId] = row.toUpload().copy(occurredAt = "2026-11-20T00:00:01+00:00")
        assertEquals(SyncOutcome.DONE, engine().run())
        assertEquals(SyncStatus.SYNCED, store.samples.getValue(row.sampleId).syncStatus)
        assertEquals(1, api.sampleFinds.size)
    }

    @Test
    fun existingDifferentRowBecomesConflictAndIsNotResent() = runTest {
        val row = sampleRow(1)
        store.add(row)
        api.serverSamples[row.sampleId] = row.toUpload().copy(illuminanceLux = 99.0)
        assertEquals(SyncOutcome.DONE, engine().run())
        assertEquals(SyncStatus.CONFLICT, store.samples.getValue(row.sampleId).syncStatus)
        assertEquals(row, store.samples.getValue(row.sampleId).copy(syncStatus = SyncStatus.PENDING))
        engine().run()
        assertEquals(1, api.sampleBatches.size)
    }

    @Test
    fun mixedBatchSettlesEachRowByItsOwnComparison() = runTest {
        (0 until 3).forEach { store.add(sampleRow(it)) }
        api.serverSamples["s0001"] = sampleRow(1).toUpload()
        api.serverSamples["s0002"] = sampleRow(2).toUpload().copy(sessionId = "other")
        engine().run()
        assertEquals(SyncStatus.SYNCED, store.samples.getValue("s0000").syncStatus)
        assertEquals(SyncStatus.SYNCED, store.samples.getValue("s0001").syncStatus)
        assertEquals(SyncStatus.CONFLICT, store.samples.getValue("s0002").syncStatus)
        assertEquals(listOf("s0001", "s0002"), api.sampleFinds.single())
    }

    @Test
    fun eventPayloadNumberOneAndOnePointZeroAreTheSame() = runTest {
        val row = eventRow("e1", EventType.TARGET_POSTURE_HELD, """{"held_duration_ms":30000}""")
        store.add(row)
        api.serverEvents["e1"] = row.toUpload().copy(
            occurredAt = "2026-11-20T00:00:00+00:00",
            payload = mapOf("held_duration_ms" to 30000.0)
        )
        engine().run()
        assertEquals(SyncStatus.SYNCED, store.events.getValue("e1").syncStatus)
    }

    @Test
    fun eventPayloadWithDifferentValueIsConflict() = runTest {
        val row = eventRow("e1", EventType.CONFIRMATION_RESPONDED, """{"response":"ACCEPT"}""")
        store.add(row)
        api.serverEvents["e1"] = row.toUpload().copy(payload = mapOf("response" to "DECLINE"))
        engine().run()
        assertEquals(SyncStatus.CONFLICT, store.events.getValue("e1").syncStatus)
    }

    @Test
    fun eventPayloadJsonIsSentAsMap() = runTest {
        store.add(eventRow("e1", EventType.INTERVENTION_STAGE_CHANGED, """{"from_stage":"GUIDING","to_stage":"OBSCURING","n":2,"x":1.5,"ok":true,"none":null}"""))
        engine().run()
        val sent = api.serverEvents.getValue("e1")
        assertEquals("INTERVENTION_STAGE_CHANGED", sent.eventType)
        assertEquals(
            mapOf("from_stage" to "GUIDING", "to_stage" to "OBSCURING", "n" to 2, "x" to 1.5, "ok" to true, "none" to null),
            sent.payload
        )
    }

    @Test
    fun failureKeepsPendingCountsAttemptAndStopsTheRun() = runTest {
        (0 until 250).forEach { store.add(sampleRow(it)) }
        store.add(eventRow("e1"))
        api.failInsert = ApiException(503, null)
        assertEquals(SyncOutcome.FAILED, engine().run())
        // 첫 배치만 시도하고 멈춘다. 이벤트도 보내지 않는다.
        assertEquals(1, api.sampleBatches.size)
        assertEquals(0, api.eventBatches.size)
        assertTrue(store.samples.values.all { it.syncStatus == SyncStatus.PENDING })
        assertEquals(100, store.samples.values.count { it.syncAttempts == 1 })
        assertEquals(150, store.samples.values.count { it.syncAttempts == 0 })
        assertEquals(SyncStatus.PENDING, store.events.getValue("e1").syncStatus)
    }

    @Test
    fun retryAfterFailureResendsTheSameIds() = runTest {
        (0 until 5).forEach { store.add(sampleRow(it)) }
        api.failInsert = ApiException(500, null)
        engine().run()
        api.failInsert = null
        assertEquals(SyncOutcome.DONE, engine().run())
        assertEquals(api.sampleBatches[0], api.sampleBatches[1])
        assertTrue(store.samples.values.all { it.syncStatus == SyncStatus.SYNCED })
    }

    @Test
    fun lostResponseIsResolvedThroughTheComparisonPathOnTheNextRun() = runTest {
        (0 until 3).forEach { store.add(sampleRow(it)) }
        api.storeThenFail = NetworkException(true, IOException("timeout"))
        assertEquals(SyncOutcome.FAILED, engine().run())
        assertTrue(store.samples.values.all { it.syncStatus == SyncStatus.PENDING })
        assertEquals(SyncOutcome.DONE, engine().run())
        assertEquals(1, api.sampleFinds.size) // 서버에 이미 있으므로 응답에서 빠져 조회로 확인
        assertTrue(store.samples.values.all { it.syncStatus == SyncStatus.SYNCED })
    }

    @Test
    fun failureOfLookupKeepsOnlyUnresolvedRowsPendingAndKeepsInsertedOnesSynced() = runTest {
        (0 until 3).forEach { store.add(sampleRow(it)) }
        api.serverSamples["s0002"] = sampleRow(2).toUpload()
        api.failFind = NetworkException(false, IOException("down"))
        assertEquals(SyncOutcome.FAILED, engine().run())
        assertEquals(SyncStatus.SYNCED, store.samples.getValue("s0000").syncStatus)
        assertEquals(SyncStatus.PENDING, store.samples.getValue("s0002").syncStatus)
        assertEquals(1, store.samples.getValue("s0002").syncAttempts)
        assertEquals(0, store.samples.getValue("s0000").syncAttempts)
    }

    @Test
    fun rowMissingFromBothInsertAndLookupStaysPending() = runTest {
        store.add(sampleRow(1))
        // 서버가 적재도 안 했고 조회에도 없는 비정상 응답: 확인 안 된 것으로 보고 재시도
        val broken = object : com.example.posturetosleep.data.ExperimentApi by api {
            override suspend fun insertSamples(samples: List<SensorSampleUpload>): Set<String> = emptySet()
        }
        val outcome = SyncEngine(broken, store, now = { now }, newId = { "gen-${idCounter++}" }).run()
        assertEquals(SyncOutcome.FAILED, outcome)
        assertEquals(SyncStatus.PENDING, store.samples.getValue("s0001").syncStatus)
        assertEquals(1, store.samples.getValue("s0001").syncAttempts)
    }

    @Test
    fun uploadFailedEventHasOnlyCatalogKeys() = runTest {
        store.add(sampleRow(1))
        api.failInsert = ApiException(409, "23505")
        engine().run()
        val event = failedEvents().single()
        assertEquals("p1", event.participantId)
        val payload = Json.parseToJsonElement(event.payloadJson).jsonObject
        assertEquals(setOf("error_code", "retry_count"), payload.keys)
        assertEquals("HTTP_409_23505", payload.getValue("error_code").jsonPrimitive.content)
        assertEquals(0, payload.getValue("retry_count").jsonPrimitive.int)
    }

    @Test
    fun uploadFailedIsRecordedOncePerDayForTheSameCause() = runTest {
        store.add(sampleRow(1))
        api.failInsert = ApiException(503, null)
        engine().run()
        now = now.plusSeconds(3600)
        engine().run()
        assertEquals(1, failedEvents().size)
        // retry_count는 첫 기록 시점의 값 그대로이고, 시도는 계속 센다
        assertEquals(2, store.samples.getValue("s0001").syncAttempts)
    }

    @Test
    fun uploadFailedIsRecordedAgainWhenTheLocalDateChanges() = runTest {
        store.add(sampleRow(1))
        api.failInsert = ApiException(503, null)
        now = Instant.parse("2026-11-21T14:00:00Z") // 서울 23:00
        engine().run()
        now = Instant.parse("2026-11-21T16:00:00Z") // 서울 다음 날 01:00
        engine().run()
        assertEquals(2, failedEvents().size)
        assertEquals(1, failedEvents().last().payloadJson.let { Json.parseToJsonElement(it).jsonObject.getValue("retry_count").jsonPrimitive.int })
    }

    @Test
    fun uploadFailedIsRecordedAgainForADifferentCauseOnTheSameDay() = runTest {
        store.add(sampleRow(1))
        api.failInsert = ApiException(503, null)
        engine().run()
        api.failInsert = NetworkException(true, IOException("t"))
        engine().run()
        assertEquals(2, failedEvents().size)
    }

    @Test
    fun uploadFailedEventsThemselvesAreUploadedLater() = runTest {
        store.add(sampleRow(1))
        api.failInsert = ApiException(503, null)
        engine().run()
        api.failInsert = null
        assertEquals(SyncOutcome.DONE, engine().run())
        assertEquals(1, api.serverEvents.values.count { it.eventType == "UPLOAD_FAILED" })
    }

    @Test
    fun notConfiguredSendsNothingAndLeavesRowsUntouched() = runTest {
        store.add(sampleRow(1))
        store.add(eventRow("e1"))
        configured = false
        assertEquals(SyncOutcome.NOT_CONFIGURED, engine().run())
        assertEquals(0, api.requestCount)
        assertEquals(0, store.samples.getValue("s0001").syncAttempts)
        assertTrue(failedEvents().isEmpty())
    }

    @Test
    fun apiNotConfiguredExceptionIsSilent() = runTest {
        store.add(sampleRow(1))
        api.failInsert = ApiNotConfiguredException()
        assertEquals(SyncOutcome.NOT_CONFIGURED, engine().run())
        assertEquals(0, store.samples.getValue("s0001").syncAttempts)
        assertTrue(failedEvents().isEmpty())
    }

    @Test
    fun interveningSamplesAreUploadedToo() = runTest {
        store.add(sampleRow(1, phase = com.example.posturetosleep.data.CollectionPhase.INTERVENING))
        engine().run()
        assertEquals(SyncStatus.SYNCED, store.samples.getValue("s0001").syncStatus)
        assertEquals("INTERVENING", api.serverSamples.getValue("s0001").collectionPhase.name)
    }

    @Test
    fun samplesAreUploadedBeforeEvents() = runTest {
        store.add(sampleRow(1))
        store.add(eventRow("e1"))
        engine().run()
        assertEquals(1, api.sampleBatches.size)
        assertEquals(1, api.eventBatches.size)
        assertEquals(SyncStatus.SYNCED, store.events.getValue("e1").syncStatus)
    }

    @Test
    fun localScheduleIsPushedAfterUploads() = runTest {
        settings = LocalSettings(participantId = "p1", targetBedtime = LocalTime.of(2, 0), wakeTime = LocalTime.of(9, 30))
        store.add(sampleRow(1))
        assertEquals(SyncOutcome.DONE, engine().run())
        assertEquals(listOf(Triple("p1", "02:00", "09:30")), api.scheduleUpdates)
    }

    @Test
    fun scheduleIsNotPushedWithoutParticipantOrTimes() = runTest {
        settings = LocalSettings(participantId = "p1", targetBedtime = LocalTime.of(23, 0))
        assertEquals(SyncOutcome.DONE, engine().run())
        settings = LocalSettings(targetBedtime = LocalTime.of(23, 0), wakeTime = LocalTime.of(7, 0))
        assertEquals(SyncOutcome.DONE, engine().run())
        assertTrue(api.scheduleUpdates.isEmpty())
    }

    @Test
    fun scheduleFailureAsksForRetryButKeepsUploadedRows() = runTest {
        settings = LocalSettings(participantId = "p1", targetBedtime = LocalTime.of(23, 0), wakeTime = LocalTime.of(7, 0))
        store.add(sampleRow(1))
        api.failSchedule = NetworkException(isTimeout = false, cause = IOException("offline"))
        assertEquals(SyncOutcome.FAILED, engine().run())
        assertEquals(SyncStatus.SYNCED, store.samples.getValue("s0001").syncStatus)
    }
}
