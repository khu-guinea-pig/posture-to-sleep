package com.example.posturetosleep.data

import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.data.local.UtcTime
import java.io.IOException
import java.io.InterruptedIOException
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Supabase REST(PostgREST)로 [ExperimentApi]를 구현한다. 규칙의 기준은 `docs/data-contract.md` 7.2·7.3절이다.
 *
 * A가 쓰는 [insertSamples]·[insertEvents]·[findSamples]·[findEvents]·[getExperiment]와, B가 쓰는 [registerParticipant]·
 * [startMeasurement]·[getCandidates]·[selectCandidate](main이 B 담당으로 남긴 자리)를 구현한다.
 * 요청 본문과 응답 본문은 로그·예외 메시지에 넣지 않는다(오류에는 상태 코드와 PostgREST `code`만 담는다).
 */
class SupabaseExperimentApi(
    private val config: SupabaseConfig,
    private val client: OkHttpClient = defaultClient()
) : ExperimentApi {

    /**
     * `POST /participants`. [targetBedtime]·[wakeTime]은 SQL `time`이 받는 문자열("HH:mm")이다.
     * 이미 있는 ID면 409/`23505` [ApiException]이다(data-contract 7.2-1, 화면은 다른 ID를 입력하게 안내한다).
     */
    override suspend fun registerParticipant(participantId: String, targetBedtime: String, wakeTime: String) {
        val body = JsonObject(
            linkedMapOf(
                "participant_id" to JsonPrimitive(participantId),
                "target_bedtime" to JsonPrimitive(targetBedtime),
                "wake_time" to JsonPrimitive(wakeTime)
            )
        ).toString().toRequestBody(JSON_MEDIA)
        execute(Request.Builder().url(endpoint("participants")).header("Prefer", "return=minimal").post(body))
    }

    /**
     * `PATCH /participants?participant_id=eq.<id>`. DB는 앱에 이 두 컬럼의 UPDATE만 허용한다.
     * 없는 ID면 바뀌는 행 없이 성공한다.
     */
    override suspend fun updateSchedule(participantId: String, targetBedtime: String, wakeTime: String) {
        val url = endpoint("participants").newBuilder()
            .addQueryParameter("participant_id", "eq.$participantId")
            .build()
        val body = JsonObject(
            linkedMapOf(
                "target_bedtime" to JsonPrimitive(targetBedtime),
                "wake_time" to JsonPrimitive(wakeTime)
            )
        ).toString().toRequestBody(JSON_MEDIA)
        execute(Request.Builder().url(url).header("Prefer", "return=minimal").patch(body))
    }

    /**
     * `POST /rpc/start_measurement`. 서버가 처음 한 번 정한 측정 시작 시각을 [UtcTime] 형식으로 돌려준다.
     * 다시 불러도 같은 시각이다. 등록되지 않은 ID면 서버가 오류를 내며 [ApiException]이다.
     */
    override suspend fun startMeasurement(participantId: String): String {
        val text = execute(rpc("start_measurement", "p_participant_id" to participantId))
        return parse { UtcTime.format(UtcTime.parse(Json.parseToJsonElement(text).jsonPrimitive.content)) }
    }

    /**
     * `GET /posture_candidates?participant_id=eq.<id>`. US-08 기본 순서(빈도 내림차순 → 마지막 관측일 내림차순 →
     * 후보 ID 오름차순)로 요청한다. 대표 중력은 서버 값 그대로다(크기 변환 없음).
     */
    override suspend fun getCandidates(participantId: String): List<PostureCandidate> {
        val url = endpoint("posture_candidates").newBuilder()
            .addQueryParameter("participant_id", "eq.$participantId")
            .addQueryParameter("select", CANDIDATE_COLUMNS)
            .addQueryParameter("order", "frequency.desc,last_observed_on.desc,candidate_id.asc")
            .build()
        return execute(Request.Builder().url(url).get()).asArray().map { parse { it.jsonObject.toCandidate() } }
    }

    /**
     * `POST /rpc/select_posture_candidate`. 서버가 후보 소유권을 검사하고 성공하면 확정된 후보 ID를 돌려준다.
     * 이 응답 뒤에만 앱 선택 상태를 바꾼다(data-contract 7.2-4). UUID 형식이 아니면 요청 전에 거부한다.
     */
    override suspend fun selectCandidate(participantId: String, candidateId: String): String {
        UUID.fromString(candidateId)
        val text = execute(
            rpc("select_posture_candidate", "p_participant_id" to participantId, "p_candidate_id" to candidateId)
        )
        return parse { Json.parseToJsonElement(text).jsonObject.str("selected_candidate_id") }
    }

    override suspend fun getExperiment(participantId: String): ExperimentSnapshot {
        val url = endpoint("participants").newBuilder()
            .addQueryParameter("participant_id", "eq.$participantId")
            .addQueryParameter("select", PARTICIPANT_COLUMNS)
            .build()
        val rows = execute(Request.Builder().url(url).get()).asArray()
        val row = rows.firstOrNull() ?: throw ParticipantNotFoundException()
        return parse { row.jsonObject.toSnapshot() }
    }

    /** 요청당 최대 100건이다. 초과하면 쪼개지 않고 [IllegalArgumentException]을 던진다(호출 쪽이 100건씩 보낸다). */
    override suspend fun insertSamples(samples: List<SensorSampleUpload>): Set<String> {
        if (samples.isEmpty()) return emptySet()
        require(samples.size <= MAX_BATCH) { "batch exceeds $MAX_BATCH" }
        return insert("sensor_samples", "sample_id", samples.map { it.toJson() })
    }

    /** 요청당 최대 100건이다. 초과하면 [IllegalArgumentException]을 던진다. */
    override suspend fun insertEvents(events: List<InterventionEventUpload>): Set<String> {
        if (events.isEmpty()) return emptySet()
        require(events.size <= MAX_BATCH) { "batch exceeds $MAX_BATCH" }
        return insert("intervention_events", "event_id", events.map { it.toJson() })
    }

    override suspend fun findSamples(sampleIds: Collection<String>): List<SensorSampleUpload> =
        findByIds("sensor_samples", "sample_id", sampleIds).map { row -> parse { row.toSample() } }

    override suspend fun findEvents(eventIds: Collection<String>): List<InterventionEventUpload> =
        findByIds("intervention_events", "event_id", eventIds).map { row -> parse { row.toEvent() } }

    private suspend fun insert(table: String, idKey: String, rows: List<JsonObject>): Set<String> {
        val body = JsonArray(rows).toString().toRequestBody(JSON_MEDIA)
        val request = Request.Builder().url(endpoint(table))
            .header("Prefer", "resolution=ignore-duplicates, return=representation")
            .post(body)
        return execute(request).asArray().map { parse { it.jsonObject.str(idKey) } }.toSet()
    }

    private suspend fun findByIds(table: String, idKey: String, ids: Collection<String>): List<JsonObject> {
        val unique = ids.distinct()
        // UUID 형식이 아닌 값은 필터 문법에 섞이지 않도록 요청 전에 막는다.
        unique.forEach { UUID.fromString(it) }
        return unique.chunked(MAX_BATCH).flatMap { chunk ->
            val url = endpoint(table).newBuilder()
                .addQueryParameter(idKey, "in.(${chunk.joinToString(",")})")
                .build()
            execute(Request.Builder().url(url).get()).asArray().map { parse { it.jsonObject } }
        }
    }

    private fun rpc(name: String, vararg args: Pair<String, String>): Request.Builder {
        val body = JsonObject(args.associate { (k, v) -> k to JsonPrimitive(v) }).toString().toRequestBody(JSON_MEDIA)
        return Request.Builder().url(endpoint("rpc/$name")).post(body)
    }

    private fun endpoint(path: String): HttpUrl {
        if (!config.isConfigured) throw ApiNotConfiguredException()
        return (config.baseUrl.trimEnd('/') + "/rest/v1/" + path).toHttpUrl()
    }

    /** 요청을 보내고 2xx 본문을 돌려준다. 실패는 [ExperimentApiException]으로 분류한다. */
    private suspend fun execute(builder: Request.Builder): String = withContext(Dispatchers.IO) {
        val request = builder
            .header("apikey", config.publishableKey)
            .header("Accept", "application/json")
            .build()
        try {
            client.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                if (!response.isSuccessful) throw ApiException(response.code, errorCode(text))
                text
            }
        } catch (e: InterruptedIOException) {
            // SocketTimeoutException 등 시간 초과
            throw NetworkException(isTimeout = true, cause = e)
        } catch (e: IOException) {
            throw NetworkException(isTimeout = false, cause = e)
        }
    }

    private fun errorCode(body: String): String? = try {
        Json.parseToJsonElement(body).jsonObject["code"]?.jsonPrimitive?.contentOrNull
    } catch (e: Exception) {
        null
    }

    private fun String.asArray(): JsonArray = parse { Json.parseToJsonElement(this).jsonArray }

    private inline fun <T> parse(block: () -> T): T = try {
        block()
    } catch (e: ExperimentApiException) {
        throw e
    } catch (e: Exception) {
        throw ResponseFormatException(e)
    }

    companion object {
        const val MAX_BATCH = 100
        private val JSON_MEDIA = "application/json".toMediaType()
        private const val PARTICIPANT_COLUMNS =
            "participant_id,experiment_phase,phase_updated_at,analysis_retry_count," +
                "analysis_last_error,analysis_last_attempt_at,selected_candidate_id"
        private const val CANDIDATE_COLUMNS =
            "candidate_id,participant_id,representative_gravity_x,representative_gravity_y," +
                "representative_gravity_z,frequency,last_observed_on,analysis_version"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .callTimeout(40, TimeUnit.SECONDS)
            .build()

        // 한 배치의 모든 객체가 같은 키를 갖도록 값이 없어도 키를 빼지 않고 null로 보낸다. received_at은 서버가 정한다.
        internal fun SensorSampleUpload.toJson(): JsonObject = JsonObject(
            linkedMapOf(
                "sample_id" to JsonPrimitive(sampleId),
                "participant_id" to JsonPrimitive(participantId),
                "session_id" to JsonPrimitive(sessionId),
                "occurred_at" to JsonPrimitive(occurredAt),
                "gravity_x" to JsonPrimitive(gravity.x),
                "gravity_y" to JsonPrimitive(gravity.y),
                "gravity_z" to JsonPrimitive(gravity.z),
                "illuminance_lux" to JsonPrimitive(illuminanceLux),
                "collection_phase" to JsonPrimitive(collectionPhase.name),
                "bed_state" to JsonPrimitive(bedState.name),
                "display_rotation" to JsonPrimitive(displayRotation),
                "schema_version" to JsonPrimitive(schemaVersion)
            )
        )

        internal fun InterventionEventUpload.toJson(): JsonObject = JsonObject(
            linkedMapOf(
                "event_id" to JsonPrimitive(eventId),
                "participant_id" to JsonPrimitive(participantId),
                "session_id" to JsonPrimitive(sessionId),
                "event_type" to JsonPrimitive(eventType),
                "occurred_at" to JsonPrimitive(occurredAt),
                "payload" to payload.toJsonObject(),
                "schema_version" to JsonPrimitive(schemaVersion)
            )
        )

        private fun Map<String, Any?>.toJsonObject(): JsonObject =
            JsonObject(entries.associate { (k, v) -> k to v.toJsonElement() })

        private fun Any?.toJsonElement(): JsonElement = when (this) {
            null -> JsonNull
            is JsonElement -> this
            is Boolean -> JsonPrimitive(this)
            is Number -> JsonPrimitive(this)
            is String -> JsonPrimitive(this)
            is Enum<*> -> JsonPrimitive(name)
            is Map<*, *> -> JsonObject(entries.associate { (k, v) -> k.toString() to v.toJsonElement() })
            is Iterable<*> -> JsonArray(map { it.toJsonElement() })
            else -> throw IllegalArgumentException("unsupported payload value: ${javaClass.simpleName}")
        }

        private fun JsonObject.field(key: String): JsonElement? = this[key]?.takeUnless { it is JsonNull }
        private fun JsonObject.str(key: String): String = field(key)!!.jsonPrimitive.content
        private fun JsonObject.strOrNull(key: String): String? = field(key)?.jsonPrimitive?.content
        private fun JsonObject.dbl(key: String): Double = field(key)!!.jsonPrimitive.doubleOrNull!!
        private fun JsonObject.int(key: String): Int = field(key)!!.jsonPrimitive.intOrNull!!

        private fun JsonObject.toSample() = SensorSampleUpload(
            sampleId = str("sample_id"),
            participantId = str("participant_id"),
            sessionId = strOrNull("session_id"),
            occurredAt = str("occurred_at"), // 서버가 UTC로 바꿔 돌려준 문자열 그대로. 비교는 UtcTime.parse로 한다.
            gravity = GravityVector(dbl("gravity_x"), dbl("gravity_y"), dbl("gravity_z")),
            illuminanceLux = field("illuminance_lux")?.jsonPrimitive?.doubleOrNull,
            collectionPhase = CollectionPhase.valueOf(str("collection_phase")),
            bedState = BedState.valueOf(str("bed_state")),
            displayRotation = field("display_rotation")?.jsonPrimitive?.intOrNull,
            schemaVersion = int("schema_version")
        )

        private fun JsonObject.toEvent() = InterventionEventUpload(
            eventId = str("event_id"),
            participantId = str("participant_id"),
            sessionId = strOrNull("session_id"),
            eventType = str("event_type"),
            occurredAt = str("occurred_at"),
            payload = (field("payload") as JsonObject).mapValues { (_, v) -> v.toPlain() },
            schemaVersion = int("schema_version")
        )

        private fun JsonElement.toPlain(): Any? = when (this) {
            is JsonNull -> null
            is JsonObject -> mapValues { (_, v) -> v.toPlain() }
            is JsonArray -> map { it.toPlain() }
            is JsonPrimitive -> when {
                isString -> content
                booleanOrNull != null -> booleanOrNull
                intOrNull != null -> intOrNull
                else -> doubleOrNull
            }
        }

        private fun JsonObject.toCandidate() = PostureCandidate(
            candidateId = str("candidate_id"),
            participantId = str("participant_id"),
            representativeGravity = GravityVector(
                dbl("representative_gravity_x"), dbl("representative_gravity_y"), dbl("representative_gravity_z")
            ),
            frequency = int("frequency"),
            lastObservedOn = str("last_observed_on"),
            analysisVersion = str("analysis_version")
        )

        private fun JsonObject.toSnapshot() = ExperimentSnapshot(
            participantId = str("participant_id"),
            phase = ExperimentPhase.valueOf(str("experiment_phase")),
            phaseUpdatedAt = strOrNull("phase_updated_at"),
            analysisRetryCount = int("analysis_retry_count"),
            analysisLastError = strOrNull("analysis_last_error"),
            analysisLastAttemptAt = strOrNull("analysis_last_attempt_at"),
            selectedCandidateId = strOrNull("selected_candidate_id")
        )
    }
}
