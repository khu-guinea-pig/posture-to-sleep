package com.example.posturetosleep.data.sync

import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.data.CollectionPhase
import com.example.posturetosleep.data.ExperimentApi
import com.example.posturetosleep.data.ExperimentApiException
import com.example.posturetosleep.data.ExperimentSnapshot
import com.example.posturetosleep.data.InterventionEventUpload
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.data.SensorSampleUpload
import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.SensorSampleEntity
import com.example.posturetosleep.data.local.SyncStatus
import com.example.posturetosleep.data.local.UtcTime
import java.time.Instant

/** 서버 대신 쓰는 가짜. 실제 HTTP는 보내지 않는다. */
class FakeApi : ExperimentApi {
    val serverSamples = linkedMapOf<String, SensorSampleUpload>()
    val serverEvents = linkedMapOf<String, InterventionEventUpload>()
    val sampleBatches = mutableListOf<List<String>>()
    val eventBatches = mutableListOf<List<String>>()
    val sampleFinds = mutableListOf<List<String>>()
    /** updateSchedule로 받은 (참여자 ID, 취침, 기상). */
    val scheduleUpdates = mutableListOf<Triple<String, String, String>>()
    var failSchedule: ExperimentApiException? = null

    /** 값이 있으면 다음 insert 호출이 이 예외로 실패한다(적재는 일어나지 않는다). */
    var failInsert: ExperimentApiException? = null
    var failFind: ExperimentApiException? = null

    /** insert 응답을 못 받은 것처럼 서버에는 적재하되 예외를 던진다. */
    var storeThenFail: ExperimentApiException? = null

    val requestCount: Int get() = sampleBatches.size + eventBatches.size + sampleFinds.size

    override suspend fun insertSamples(samples: List<SensorSampleUpload>): Set<String> {
        sampleBatches += samples.map { it.sampleId }
        storeThenFail?.let { e -> samples.forEach { serverSamples.putIfAbsent(it.sampleId, it) }; storeThenFail = null; throw e }
        failInsert?.let { throw it }
        val added = samples.filter { serverSamples.putIfAbsent(it.sampleId, it) == null }
        return added.map { it.sampleId }.toSet()
    }

    override suspend fun insertEvents(events: List<InterventionEventUpload>): Set<String> {
        eventBatches += events.map { it.eventId }
        failInsert?.let { throw it }
        val added = events.filter { serverEvents.putIfAbsent(it.eventId, it) == null }
        return added.map { it.eventId }.toSet()
    }

    override suspend fun findSamples(sampleIds: Collection<String>): List<SensorSampleUpload> {
        sampleFinds += sampleIds.toList()
        failFind?.let { throw it }
        return sampleIds.mapNotNull { serverSamples[it] }
    }

    override suspend fun findEvents(eventIds: Collection<String>): List<InterventionEventUpload> =
        eventIds.mapNotNull { serverEvents[it] }

    override suspend fun registerParticipant(participantId: String, targetBedtime: String, wakeTime: String) = error("unused")
    override suspend fun updateSchedule(participantId: String, targetBedtime: String, wakeTime: String) {
        failSchedule?.let { throw it }
        scheduleUpdates += Triple(participantId, targetBedtime, wakeTime)
    }
    override suspend fun startMeasurement(participantId: String): String = error("unused")
    override suspend fun getExperiment(participantId: String): ExperimentSnapshot = error("unused")
    override suspend fun getCandidates(participantId: String): List<PostureCandidate> = error("unused")
    override suspend fun selectCandidate(participantId: String, candidateId: String): String = error("unused")
}

/** 메모리 안의 로컬 저장소. 정렬·상태 전이는 Room 쿼리와 같게 맞춘다. */
class FakeStore : SyncStore {
    val samples = linkedMapOf<String, SensorSampleEntity>()
    val events = linkedMapOf<String, EventEntity>()

    fun add(vararg rows: SensorSampleEntity) = rows.forEach { samples[it.sampleId] = it }
    fun add(vararg rows: EventEntity) = rows.forEach { events[it.eventId] = it }

    override suspend fun pendingSamples(limit: Int) =
        samples.values.filter { it.syncStatus == SyncStatus.PENDING }.sortedBy { it.occurredAt }.take(limit)

    override suspend fun markSamples(ids: List<String>, status: SyncStatus) =
        ids.forEach { samples[it] = samples.getValue(it).copy(syncStatus = status) }

    override suspend fun addSampleAttempts(ids: List<String>) =
        ids.forEach { samples[it] = samples.getValue(it).let { s -> s.copy(syncAttempts = s.syncAttempts + 1) } }

    override suspend fun countSamplesBefore(
        participantId: String,
        status: SyncStatus,
        phase: CollectionPhase,
        beforeUtc: String
    ) = samples.values.count {
        it.participantId == participantId && it.syncStatus == status && it.collectionPhase == phase &&
            it.occurredAt < beforeUtc
    }

    override suspend fun pendingEvents(limit: Int) =
        events.values.filter { it.syncStatus == SyncStatus.PENDING }.sortedBy { it.occurredAt }.take(limit)

    override suspend fun markEvents(ids: List<String>, status: SyncStatus) =
        ids.forEach { events[it] = events.getValue(it).copy(syncStatus = status) }

    override suspend fun addEventAttempts(ids: List<String>) =
        ids.forEach { events[it] = events.getValue(it).let { e -> e.copy(syncAttempts = e.syncAttempts + 1) } }

    override suspend fun countEventsOfType(participantId: String, type: EventType) =
        events.values.count { it.participantId == participantId && it.eventType == type }

    override suspend fun eventsOfTypeSince(type: EventType, sinceUtc: String) =
        events.values.filter { it.eventType == type && it.occurredAt >= sinceUtc }

    override suspend fun addEvent(event: EventEntity) {
        events.putIfAbsent(event.eventId, event)
    }
}

fun sampleRow(
    index: Int,
    participantId: String = "p1",
    phase: CollectionPhase = CollectionPhase.MEASURING,
    status: SyncStatus = SyncStatus.PENDING,
    /** 기록 시각을 직접 정할 때. 없으면 2026-11-20T00:00:00Z에서 [index]초 뒤. */
    recordedAt: Instant? = null
): SensorSampleEntity {
    val at = UtcTime.format(recordedAt ?: Instant.parse("2026-11-20T00:00:00Z").plusSeconds(index.toLong()))
    return SensorSampleEntity(
        sampleId = "s%04d".format(index),
        participantId = participantId,
        sessionId = null,
        occurredAt = at,
        gravityX = 0.1 * index,
        gravityY = 0.2,
        gravityZ = 9.8,
        illuminanceLux = 3.5,
        collectionPhase = phase,
        bedState = BedState.IN_BED,
        syncStatus = status
    )
}

fun eventRow(
    id: String,
    type: EventType = EventType.SESSION_STARTED,
    payloadJson: String = "{}",
    occurredAt: String = "2026-11-20T00:00:00.000Z",
    status: SyncStatus = SyncStatus.PENDING,
    participantId: String = "p1"
) = EventEntity(
    eventId = id,
    participantId = participantId,
    sessionId = null,
    eventType = type,
    occurredAt = occurredAt,
    payloadJson = payloadJson,
    syncStatus = status
)
