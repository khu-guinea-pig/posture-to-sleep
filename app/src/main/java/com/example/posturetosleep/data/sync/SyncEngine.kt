package com.example.posturetosleep.data.sync

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.data.ApiException
import com.example.posturetosleep.data.ApiNotConfiguredException
import com.example.posturetosleep.data.ExperimentApi
import com.example.posturetosleep.data.ExperimentApiException
import com.example.posturetosleep.data.InterventionEventUpload
import com.example.posturetosleep.data.NetworkException
import com.example.posturetosleep.data.ResponseFormatException
import com.example.posturetosleep.data.SensorSampleUpload
import com.example.posturetosleep.data.CollectionPhase
import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.LocalSettings
import com.example.posturetosleep.data.local.SensorSampleEntity
import com.example.posturetosleep.data.local.SyncStatus
import com.example.posturetosleep.data.local.UtcTime
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.UUID
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

/** [SyncEngine.run]의 결과. Worker는 [FAILED]일 때만 재시도(지수 백오프)를 요청한다. */
enum class SyncOutcome { DONE, NOT_CONFIGURED, FAILED }

/**
 * 로컬에 쌓인 샘플·이벤트를 서버로 올린다. WorkManager와 분리해 JVM에서 시험할 수 있게 만든 본체다.
 *
 * 한 번 실행하면 `PENDING` 샘플을 100개씩 올리고, 샘플이 모두 확인됐으면 `MEASUREMENT_UPLOAD_COMPLETED`를
 * 만들 조건인지 [MeasurementCompletion]으로 판정해 로컬에 만들고, 이어서 `PENDING` 이벤트를 같은 방식으로
 * 올린다. 완료 이벤트는 반드시 샘플 확인 뒤에만 만들어진다. 마지막으로 로컬 목표 취침·기상 시각을 서버
 * `participants`에 덮어써, 등록 뒤 설정 화면에서 바꾼 시각이 분석 워커에도 반영되게 한다.
 *
 * 배치마다: 응답에 든 UUID는 `SYNCED`, 빠진 UUID는 조회해 `received_at`을 뺀 내용이 같으면 `SYNCED`, 다르면
 * `CONFLICT`(원본 보존, 재전송 안 함)로 둔다. 실패(4xx·5xx·네트워크)는 배치 전체가 적재되지 않은 것으로 보고
 * `PENDING`을 유지한 채 시도 횟수만 올리고 이번 실행을 중단한다. 같은 UUID를 다시 보내도 서버가 무시하므로 안전하다.
 *
 * 요청에는 DTO에 있는 값만 실린다. 집 좌표·GPS·지오펜스 정보는 어디에도 쓰지 않는다.
 *
 * @param isConfigured 서버 주소·키가 있는지. 없으면 요청 없이 [SyncOutcome.NOT_CONFIGURED].
 */
class SyncEngine(
    private val api: ExperimentApi,
    private val store: SyncStore,
    /** 현재 로컬 설정(참여자 ID, 측정 시작 시각, 수면 일정). 완료 이벤트 판정과 일정 갱신에 쓴다. */
    private val settings: suspend () -> LocalSettings = { LocalSettings() },
    private val isConfigured: () -> Boolean = { true },
    private val now: () -> Instant = Instant::now,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val newId: () -> String = { UUID.randomUUID().toString() },
    private val log: (String) -> Unit = {}
) {
    /** 같은 프로세스에서 주기 작업과 즉시 작업이 겹쳐도 한 번에 하나만 돈다. */
    suspend fun run(): SyncOutcome = runLock.withLock {
        if (!isConfigured()) return@withLock SyncOutcome.NOT_CONFIGURED
        try {
            uploadAll(samples)?.let { return@withLock it }
            createCompletionEventIfDue() // 샘플이 모두 확인된 뒤에만, 이벤트 업로드보다 먼저(같은 실행에 올라가게)
            uploadAll(events)?.let { return@withLock it }
            pushSchedule()
        } catch (e: ApiNotConfiguredException) {
            SyncOutcome.NOT_CONFIGURED
        }
    }

    // ---- 업로드 ----

    /** 모두 올렸으면 null, 중단해야 하면 그 결과. */
    private suspend fun <E, U> uploadAll(channel: Channel<E, U>): SyncOutcome? {
        while (true) {
            val batch = channel.pending(BATCH_SIZE)
            if (batch.isEmpty()) return null
            val ids = batch.map(channel.id)
            val settled = mutableSetOf<String>() // 이번 배치에서 SYNCED/CONFLICT로 확정한 UUID
            val settle: suspend (List<String>, SyncStatus) -> Unit = { target, status ->
                channel.mark(target, status)
                settled += target
            }
            val failure: String? = try {
                val inserted = channel.insert(batch.map(channel.toUpload)).intersect(ids.toSet())
                if (inserted.isNotEmpty()) settle(inserted.toList(), SyncStatus.SYNCED)
                val missing = batch.filter { channel.id(it) !in inserted }
                if (missing.isNotEmpty() && !resolveExisting(channel, missing, settle)) NOT_CONFIRMED else null
            } catch (e: ApiNotConfiguredException) {
                throw e
            } catch (e: ExperimentApiException) {
                errorCode(e)
            }
            if (failure == null) continue
            // 확정되지 않은 행은 PENDING 그대로 두고 시도 횟수만 올린다. 다음 실행에서 같은 UUID로 다시 보낸다.
            val unsettled = batch.filter { channel.id(it) !in settled }
            channel.addAttempts(unsettled.map(channel.id))
            recordUploadFailed(failure, unsettled.maxOfOrNull(channel.attempts) ?: 0, channel.participant(batch.first()))
            return SyncOutcome.FAILED
        }
    }

    /**
     * 응답에서 빠진 행을 서버에서 조회해 같으면 `SYNCED`, 다르면 `CONFLICT`로 둔다.
     * 서버에서 찾지 못한 행이 있으면 false(그 행은 확정하지 않는다).
     */
    private suspend fun <E, U> resolveExisting(
        channel: Channel<E, U>,
        missing: List<E>,
        settle: suspend (List<String>, SyncStatus) -> Unit
    ): Boolean {
        val found = channel.find(missing.map(channel.id)).associateBy(channel.uploadId)
        val same = mutableListOf<String>()
        val different = mutableListOf<String>()
        var allFound = true
        for (row in missing) {
            val server = found[channel.id(row)]
            when {
                server == null -> allFound = false
                channel.same(channel.toUpload(row), server) -> same += channel.id(row)
                else -> different += channel.id(row)
            }
        }
        if (same.isNotEmpty()) settle(same, SyncStatus.SYNCED)
        if (different.isNotEmpty()) {
            settle(different, SyncStatus.CONFLICT)
            log("충돌 ${different.size}건: 로컬 원본 보존")
        }
        return allFound
    }

    // ---- 수면 일정 ----

    /** 로컬 시각을 서버에 덮어쓴다. 참여자 ID나 시각이 없으면 보내지 않는다. 실패하면 다음 실행에서 다시 보낸다. */
    private suspend fun pushSchedule(): SyncOutcome {
        val current = settings()
        val participantId = current.participantId ?: return SyncOutcome.DONE
        val bedtime = current.targetBedtime ?: return SyncOutcome.DONE
        val wake = current.wakeTime ?: return SyncOutcome.DONE
        return try {
            api.updateSchedule(participantId, HH_MM.format(bedtime), HH_MM.format(wake))
            SyncOutcome.DONE
        } catch (e: ExperimentApiException) {
            if (e is ApiNotConfiguredException) throw e
            log("수면 일정 갱신 실패: ${errorCode(e)}")
            SyncOutcome.FAILED
        }
    }

    // ---- UPLOAD_FAILED ----

    /** 같은 원인(error_code)의 실패는 기기 시간대 기준 하루에 한 번만 기록한다. 로컬에만 쌓이고 나중에 일반 경로로 올라간다. */
    private suspend fun recordUploadFailed(errorCode: String, retryCount: Int, participantId: String) {
        val zoneId = zone()
        val current = now()
        val dayStart = current.atZone(zoneId).toLocalDate().atStartOfDay(zoneId).toInstant()
        val already = store.eventsOfTypeSince(EventType.UPLOAD_FAILED, UtcTime.format(dayStart)).any {
            (parseObject(it.payloadJson)["error_code"] as? JsonPrimitive)?.content == errorCode
        }
        if (already) return
        store.addEvent(
            EventEntity(
                eventId = newId(),
                participantId = participantId,
                sessionId = null,
                eventType = EventType.UPLOAD_FAILED,
                occurredAt = UtcTime.format(current),
                payloadJson = buildJsonObject {
                    put("error_code", errorCode)
                    put("retry_count", retryCount)
                }.toString()
            )
        )
    }

    /** 카탈로그의 `error_code`(문자열)로 쓸 짧은 분류 코드. 요청·응답 본문은 넣지 않는다. */
    private fun errorCode(e: ExperimentApiException): String = when (e) {
        is ApiException -> "HTTP_${e.statusCode}" + (e.code?.takeIf { CODE_PATTERN.matches(it) }?.let { "_$it" } ?: "")
        is NetworkException -> if (e.isTimeout) "NETWORK_TIMEOUT" else "NETWORK_ERROR"
        is ResponseFormatException -> "RESPONSE_FORMAT"
        else -> "UNKNOWN"
    }

    // ---- MEASUREMENT_UPLOAD_COMPLETED ----

    private suspend fun createCompletionEventIfDue() {
        val current = settings()
        val participantId = current.participantId ?: return
        val started = current.measurementStartedAt?.let { runCatching { UtcTime.parse(it) }.getOrNull() }
        // 측정 기간(시작 + 5일) 이전에 기록된 MEASURING 샘플만 본다. 시작 시각을 모르면 판정이 NO_START_TIME으로 끝난다.
        val periodEndUtc = started?.let { UtcTime.format(MeasurementCompletion.endOf(it)) }
        val measuringPending = periodEndUtc
            ?.let { store.countSamplesBefore(participantId, SyncStatus.PENDING, CollectionPhase.MEASURING, it) } ?: 0
        val decision = MeasurementCompletion.decide(
            MeasurementCompletion.Input(
                measurementStartedAt = started,
                now = now(),
                measuringPending = measuringPending,
                alreadyCreated = store.countEventsOfType(participantId, EventType.MEASUREMENT_UPLOAD_COMPLETED) > 0
            )
        )
        if (decision == MeasurementCompletion.Decision.NO_START_TIME) {
            log("측정 완료 이벤트를 만들 수 없음: measurementStartedAt 없음")
        }
        if (decision != MeasurementCompletion.Decision.CREATE) return
        store.addEvent(
            EventEntity(
                eventId = newId(),
                participantId = participantId,
                sessionId = null,
                eventType = EventType.MEASUREMENT_UPLOAD_COMPLETED,
                occurredAt = UtcTime.format(now()),
                payloadJson = buildJsonObject {
                    put("measurement_started_at", UtcTime.format(started!!))
                    put("measurement_ended_at", UtcTime.format(MeasurementCompletion.endOf(started)))
                }.toString()
            )
        )
        log("MEASUREMENT_UPLOAD_COMPLETED 이벤트 생성")
    }

    // ---- 샘플·이벤트별 연결 ----

    private class Channel<E, U>(
        val pending: suspend (Int) -> List<E>,
        val id: (E) -> String,
        val participant: (E) -> String,
        val attempts: (E) -> Int,
        val toUpload: (E) -> U,
        val uploadId: (U) -> String,
        val insert: suspend (List<U>) -> Set<String>,
        val find: suspend (List<String>) -> List<U>,
        val same: (U, U) -> Boolean,
        val mark: suspend (List<String>, SyncStatus) -> Unit,
        val addAttempts: suspend (List<String>) -> Unit
    )

    private val samples = Channel<SensorSampleEntity, SensorSampleUpload>(
        pending = { store.pendingSamples(it) },
        id = { it.sampleId },
        participant = { it.participantId },
        attempts = { it.syncAttempts },
        toUpload = { it.toUpload() },
        uploadId = { it.sampleId },
        insert = { api.insertSamples(it) },
        find = { api.findSamples(it) },
        same = { a, b -> sameSample(a, b) },
        mark = { ids, status -> store.markSamples(ids, status) },
        addAttempts = { store.addSampleAttempts(it) }
    )

    private val events = Channel<EventEntity, InterventionEventUpload>(
        pending = { store.pendingEvents(it) },
        id = { it.eventId },
        participant = { it.participantId },
        attempts = { it.syncAttempts },
        toUpload = { it.toUpload() },
        uploadId = { it.eventId },
        insert = { api.insertEvents(it) },
        find = { api.findEvents(it) },
        same = { a, b -> sameEvent(a, b) },
        mark = { ids, status -> store.markEvents(ids, status) },
        addAttempts = { store.addEventAttempts(it) }
    )

    companion object {
        const val BATCH_SIZE = 100
        private val HH_MM = DateTimeFormatter.ofPattern("HH:mm")
        private const val NOT_CONFIRMED = "NOT_CONFIRMED"
        private val CODE_PATTERN = Regex("[A-Za-z0-9]{1,10}")
        private val runLock = Mutex()

        internal fun SensorSampleEntity.toUpload() = SensorSampleUpload(
            sampleId = sampleId,
            participantId = participantId,
            sessionId = sessionId,
            occurredAt = occurredAt,
            gravity = GravityVector(gravityX, gravityY, gravityZ),
            illuminanceLux = illuminanceLux,
            collectionPhase = collectionPhase,
            bedState = bedState,
            displayRotation = displayRotation,
            schemaVersion = schemaVersion
        )

        @Suppress("UNCHECKED_CAST")
        internal fun EventEntity.toUpload() = InterventionEventUpload(
            eventId = eventId,
            participantId = participantId,
            sessionId = sessionId,
            eventType = eventType.name,
            occurredAt = occurredAt,
            payload = toPlain(parseObject(payloadJson)) as Map<String, Any?>,
            schemaVersion = schemaVersion
        )

        /** `received_at`을 뺀 모든 필드를 비교한다. 시각은 시각 값으로 본다. */
        internal fun sameSample(a: SensorSampleUpload, b: SensorSampleUpload): Boolean =
            a.sampleId == b.sampleId && a.participantId == b.participantId && a.sessionId == b.sessionId &&
                sameInstant(a.occurredAt, b.occurredAt) && a.gravity == b.gravity &&
                a.illuminanceLux == b.illuminanceLux && a.collectionPhase == b.collectionPhase &&
                a.bedState == b.bedState && a.displayRotation == b.displayRotation && a.schemaVersion == b.schemaVersion

        /** 시각은 시각 값으로, payload는 JSON 객체로(숫자 1과 1.0은 같은 값) 비교한다. */
        internal fun sameEvent(a: InterventionEventUpload, b: InterventionEventUpload): Boolean =
            a.eventId == b.eventId && a.participantId == b.participantId && a.sessionId == b.sessionId &&
                a.eventType == b.eventType && sameInstant(a.occurredAt, b.occurredAt) &&
                normalize(a.payload) == normalize(b.payload) && a.schemaVersion == b.schemaVersion

        private fun sameInstant(a: String, b: String): Boolean =
            try { UtcTime.parse(a) == UtcTime.parse(b) } catch (e: Exception) { false }

        /** 숫자는 모두 Double로 맞춰 맵·리스트를 구조 비교할 수 있게 한다. */
        private fun normalize(value: Any?): Any? = when (value) {
            is Number -> value.toDouble()
            is Map<*, *> -> value.entries.associate { (k, v) -> k.toString() to normalize(v) }
            is Iterable<*> -> value.map { normalize(it) }
            else -> value
        }

        internal fun parseObject(json: String): JsonObject =
            try { Json.parseToJsonElement(json).jsonObject } catch (e: Exception) { JsonObject(emptyMap()) }

        private fun toPlain(element: JsonElement): Any? = when (element) {
            is JsonNull -> null
            is JsonObject -> element.mapValues { (_, v) -> toPlain(v) }
            is JsonArray -> element.map { toPlain(it) }
            is JsonPrimitive -> when {
                element.isString -> element.content
                element.booleanOrNull != null -> element.booleanOrNull
                element.intOrNull != null -> element.intOrNull
                else -> element.doubleOrNull
            }
        }
    }
}
