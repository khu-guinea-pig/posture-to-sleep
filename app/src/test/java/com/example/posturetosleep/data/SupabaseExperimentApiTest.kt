package com.example.posturetosleep.data

import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.data.local.PhaseCacheDao
import com.example.posturetosleep.data.local.PhaseCacheEntity
import com.example.posturetosleep.data.local.UtcTime
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

class SupabaseExperimentApiTest {
    private lateinit var server: MockWebServer
    private lateinit var api: SupabaseExperimentApi

    @Before
    fun setUp() {
        server = MockWebServer().also { it.start() }
        api = SupabaseExperimentApi(SupabaseConfig(server.url("/").toString(), KEY))
    }

    @After
    fun tearDown() = server.shutdown()

    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012x".format(n)

    private fun sample(n: Int, session: String? = null, lux: Double? = null, rotation: Int? = null) = SensorSampleUpload(
        sampleId = uuid(n), participantId = "p1", sessionId = session,
        occurredAt = "2026-11-28T01:00:00+09:00", gravity = GravityVector(0.1, 0.2, 9.8),
        illuminanceLux = lux, collectionPhase = CollectionPhase.MEASURING, bedState = BedState.IN_BED,
        displayRotation = rotation
    )

    private fun event(n: Int, payload: Map<String, Any?> = emptyMap()) = InterventionEventUpload(
        eventId = uuid(n), participantId = "p1", sessionId = null, eventType = "SESSION_STARTED",
        occurredAt = "2026-11-28T01:00:00.000Z", payload = payload
    )

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    private fun apiError(block: () -> Unit): ApiException {
        try {
            block()
        } catch (e: ApiException) {
            return e
        }
        fail("ApiException expected")
        throw IllegalStateException()
    }

    // 계약 7.3절의 성공 응답 예시
    private val sampleRow = """{"sample_id": "${uuid(14)}", "participant_id": "p1", "session_id": null,
        "occurred_at": "2026-11-27T16:00:00+00:00", "received_at": "2026-11-28T14:03:14.765595+00:00",
        "gravity_x": 0.1, "gravity_y": 0.2, "gravity_z": 9.8, "illuminance_lux": 3.5,
        "collection_phase": "MEASURING", "schema_version": 1, "bed_state": "IN_BED", "display_rotation": 1}"""

    @Test
    fun `수면 일정 갱신은 참여자 행에 두 시각만 PATCH한다`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(204))
        api.updateSchedule("p1", "02:00", "09:30")

        val req = server.takeRequest()
        assertEquals("PATCH", req.method)
        assertEquals("/rest/v1/participants?participant_id=eq.p1", req.path)
        assertEquals(KEY, req.getHeader("apikey"))
        assertEquals("return=minimal", req.getHeader("Prefer"))
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(setOf("target_bedtime", "wake_time"), body.keys)
        assertEquals("02:00", body.getValue("target_bedtime").jsonPrimitive.content)
        assertEquals("09:30", body.getValue("wake_time").jsonPrimitive.content)
    }

    @Test
    fun `샘플 적재 요청은 계약대로 헤더와 본문을 만든다`() = runBlocking {
        server.enqueue(json("[$sampleRow]", 201))
        val result = api.insertSamples(listOf(sample(14, lux = 3.5, rotation = 1), sample(15, session = uuid(99))))

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/rest/v1/sensor_samples", req.path)
        assertEquals(KEY, req.getHeader("apikey"))
        assertNull(req.getHeader("Authorization"))
        assertEquals("resolution=ignore-duplicates, return=representation", req.getHeader("Prefer"))
        assertTrue(req.getHeader("Content-Type")!!.startsWith("application/json"))
        assertFalse(req.path!!.contains("on_conflict"))

        val rows = Json.parseToJsonElement(req.body.readUtf8()).jsonArray.map { it.jsonObject }
        assertEquals(2, rows.size)
        // 모든 객체가 같은 키를 갖고, 없는 값은 키를 빼지 않고 null
        assertEquals(rows[0].keys, rows[1].keys)
        assertEquals(
            setOf(
                "sample_id", "participant_id", "session_id", "occurred_at", "gravity_x", "gravity_y", "gravity_z",
                "illuminance_lux", "collection_phase", "bed_state", "display_rotation", "schema_version"
            ),
            rows[0].keys
        )
        assertEquals(JsonNull, rows[0]["session_id"])
        assertEquals(JsonNull, rows[1]["illuminance_lux"])
        assertEquals("3.5", rows[0]["illuminance_lux"]!!.jsonPrimitive.content)
        assertEquals("9.8", rows[0]["gravity_z"]!!.jsonPrimitive.content)
        assertFalse(rows[0].containsKey("gravity"))
        assertFalse(rows[0].containsKey("received_at"))
        assertEquals("2026-11-28T01:00:00+09:00", rows[0]["occurred_at"]!!.jsonPrimitive.content)
        assertEquals("IN_BED", rows[0]["bed_state"]!!.jsonPrimitive.content)
        assertEquals("1", rows[0]["display_rotation"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, rows[1]["display_rotation"]) // 회전을 읽지 못한 샘플
        assertEquals("MEASURING", rows[0]["collection_phase"]!!.jsonPrimitive.content)
        assertEquals(setOf(uuid(14)), result)
    }

    @Test
    fun `중복이 섞이면 응답에 있는 새 UUID만 반환한다`() = runBlocking {
        server.enqueue(json("[$sampleRow]", 201))
        val result = api.insertSamples((14..15).map { sample(it) })
        assertEquals(setOf(uuid(14)), result)
    }

    @Test
    fun `전부 중복이면 빈 배열 응답을 빈 집합으로 처리한다`() = runBlocking {
        server.enqueue(json("[]", 201))
        assertEquals(emptySet<String>(), api.insertSamples(listOf(sample(1))))
    }

    @Test
    fun `이벤트 적재는 payload를 JSON 객체로 보내고 키 집합이 같다`() = runBlocking {
        server.enqueue(json("""[{"event_id":"${uuid(1)}"},{"event_id":"${uuid(2)}"}]""", 201))
        val result = api.insertEvents(
            listOf(
                event(1, mapOf("end_reason" to "CANCELLED_TODAY", "count" to 2, "ratio" to 0.5, "ok" to true, "none" to null)),
                event(2)
            )
        )
        val req = server.takeRequest()
        assertEquals("/rest/v1/intervention_events", req.path)
        assertEquals("resolution=ignore-duplicates, return=representation", req.getHeader("Prefer"))
        val rows = Json.parseToJsonElement(req.body.readUtf8()).jsonArray.map { it.jsonObject }
        assertEquals(rows[0].keys, rows[1].keys)
        assertEquals(
            setOf("event_id", "participant_id", "session_id", "event_type", "occurred_at", "payload", "schema_version"),
            rows[0].keys
        )
        val payload = rows[0]["payload"]!!.jsonObject
        assertEquals("CANCELLED_TODAY", payload["end_reason"]!!.jsonPrimitive.content)
        assertEquals("2", payload["count"]!!.jsonPrimitive.content)
        assertEquals(JsonNull, payload["none"])
        assertEquals(JsonObject(emptyMap()), rows[1]["payload"])
        assertEquals(setOf(uuid(1), uuid(2)), result)
    }

    @Test
    fun `100건은 한 번에 보내고 101건은 요청 없이 거부한다`() = runBlocking {
        val ids = (1..100).joinToString(",") { """{"sample_id":"${uuid(it)}"}""" }
        server.enqueue(json("[$ids]", 201))
        assertEquals(100, api.insertSamples((1..100).map { sample(it) }).size)
        assertEquals(1, server.requestCount)

        try {
            api.insertSamples((1..101).map { sample(it) })
            fail()
        } catch (e: IllegalArgumentException) {
            // expected
        }
        try {
            api.insertEvents((1..101).map { event(it) })
            fail()
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertEquals(1, server.requestCount)
    }

    @Test
    fun `빈 목록은 요청하지 않는다`() = runBlocking {
        assertEquals(emptySet<String>(), api.insertSamples(emptyList()))
        assertEquals(emptySet<String>(), api.insertEvents(emptyList()))
        assertEquals(emptyList<SensorSampleUpload>(), api.findSamples(emptyList()))
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `findSamples는 in 필터로 조회하고 UTC 시각과 필드를 읽는다`() = runBlocking {
        server.enqueue(json("[$sampleRow]"))
        val found = api.findSamples(listOf(uuid(14), uuid(15)))

        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals(KEY, req.getHeader("apikey"))
        assertEquals("/rest/v1/sensor_samples", req.requestUrl!!.encodedPath)
        assertEquals("in.(${uuid(14)},${uuid(15)})", req.requestUrl!!.queryParameter("sample_id"))

        val s = found.single()
        assertEquals(uuid(14), s.sampleId)
        assertNull(s.sessionId)
        assertEquals("2026-11-27T16:00:00+00:00", s.occurredAt)
        assertEquals(UtcTime.parse("2026-11-28T01:00:00+09:00"), UtcTime.parse(s.occurredAt))
        assertEquals(GravityVector(0.1, 0.2, 9.8), s.gravity)
        assertEquals(3.5, s.illuminanceLux!!, 0.0)
        assertEquals(CollectionPhase.MEASURING, s.collectionPhase)
        assertEquals(BedState.IN_BED, s.bedState)
        assertEquals(1, s.displayRotation)
        assertEquals(1, s.schemaVersion)
    }

    @Test
    fun `findEvents는 payload를 객체로 읽는다`() = runBlocking {
        server.enqueue(
            json(
                """[{"event_id":"${uuid(1)}","participant_id":"p1","session_id":"${uuid(9)}","event_type":"SESSION_ENDED",
                "occurred_at":"2026-11-27T16:00:00+00:00","received_at":"2026-11-28T14:03:14+00:00",
                "payload":{"end_reason":"CANCELLED_TODAY","n":3,"x":null},"schema_version":1}]"""
            )
        )
        val e = api.findEvents(listOf(uuid(1))).single()
        assertEquals("/rest/v1/intervention_events", server.takeRequest().requestUrl!!.encodedPath)
        assertEquals(uuid(9), e.sessionId)
        assertEquals("SESSION_ENDED", e.eventType)
        assertEquals(mapOf("end_reason" to "CANCELLED_TODAY", "n" to 3, "x" to null), e.payload)
    }

    @Test
    fun `find는 100개 단위로 나누고 UUID가 아닌 값은 요청 전에 거부한다`() = runBlocking {
        server.enqueue(json("[]"))
        server.enqueue(json("[]"))
        api.findSamples((1..150).map { uuid(it) })
        assertEquals(2, server.requestCount)
        val first = server.takeRequest().requestUrl!!.queryParameter("sample_id")!!
        assertEquals(100, first.removePrefix("in.(").removeSuffix(")").split(",").size)

        try {
            api.findSamples(listOf("1),(x"))
            fail()
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertEquals(2, server.requestCount)
    }

    @Test
    fun `getExperiment는 참여자 행을 스냅샷으로 읽는다`() = runBlocking {
        server.enqueue(
            json(
                """[{"participant_id":"p1","experiment_phase":"INTERVENING","phase_updated_at":"2026-11-28T14:03:14+00:00",
                "analysis_retry_count":1,"analysis_last_error":null,"analysis_last_attempt_at":"2026-11-28T13:00:00+00:00",
                "selected_candidate_id":"${uuid(5)}"}]"""
            )
        )
        val snap = api.getExperiment("p1")
        val req = server.takeRequest()
        assertEquals("/rest/v1/participants", req.requestUrl!!.encodedPath)
        assertEquals("eq.p1", req.requestUrl!!.queryParameter("participant_id"))
        assertEquals(KEY, req.getHeader("apikey"))
        assertEquals(ExperimentPhase.INTERVENING, snap.phase)
        assertEquals(1, snap.analysisRetryCount)
        assertNull(snap.analysisLastError)
        assertEquals(uuid(5), snap.selectedCandidateId)
    }

    @Test
    fun `getExperiment는 행이 없으면 ParticipantNotFoundException`() = runBlocking {
        server.enqueue(json("[]"))
        try {
            api.getExperiment("nobody")
            fail()
        } catch (e: ParticipantNotFoundException) {
            // expected
        }
    }

    @Test
    fun `4xx와 5xx는 상태 코드와 PostgREST code를 담은 ApiException이다`() = runBlocking {
        server.enqueue(json("""{"code":"23505","message":"duplicate key value violates unique constraint","details":"p1 secret"}""", 409))
        val conflict = apiError { runBlocking { api.insertSamples(listOf(sample(1))) } }
        assertEquals(409, conflict.statusCode)
        assertEquals("23505", conflict.code)
        assertTrue(conflict.isClientError)
        // 응답·요청 본문 내용은 메시지에 없다
        assertFalse(conflict.message!!.contains("p1"))
        assertFalse(conflict.message!!.contains("duplicate"))

        server.enqueue(json("""{"code":"22P02","message":"invalid input syntax"}""", 400))
        assertEquals("22P02", apiError { runBlocking { api.insertEvents(listOf(event(1))) } }.code)

        server.enqueue(MockResponse().setResponseCode(500).setBody("<html>oops</html>"))
        val server500 = apiError { runBlocking { api.getExperiment("p1") } }
        assertEquals(500, server500.statusCode)
        assertNull(server500.code)
        assertTrue(server500.isServerError)
    }

    @Test
    fun `연결 실패는 NetworkException`() = runBlocking {
        server.shutdown()
        try {
            api.insertSamples(listOf(sample(1)))
            fail()
        } catch (e: NetworkException) {
            assertFalse(e.isTimeout)
            assertFalse(e.message!!.contains("p1"))
        }
    }

    @Test
    fun `응답이 없으면 타임아웃 NetworkException`() = runBlocking {
        val fast = OkHttpClient.Builder().readTimeout(200, TimeUnit.MILLISECONDS).build()
        val quick = SupabaseExperimentApi(SupabaseConfig(server.url("/").toString(), KEY), fast)
        server.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        try {
            quick.insertSamples(listOf(sample(1)))
            fail()
        } catch (e: NetworkException) {
            assertTrue(e.isTimeout)
        }
    }

    @Test
    fun `2xx인데 본문이 계약과 다르면 ResponseFormatException`() = runBlocking {
        server.enqueue(json("""{"not":"an array"}""", 201))
        try {
            api.insertSamples(listOf(sample(1)))
            fail()
        } catch (e: ResponseFormatException) {
            // expected
        }
    }

    @Test
    fun `설정이 비어 있으면 요청 없이 ApiNotConfiguredException`() = runBlocking {
        for (config in listOf(SupabaseConfig("", ""), SupabaseConfig("https://x.supabase.co", ""), SupabaseConfig("", KEY))) {
            val unconfigured = SupabaseExperimentApi(config)
            assertFalse(config.isConfigured)
            try {
                unconfigured.insertSamples(listOf(sample(1)))
                fail()
            } catch (e: ApiNotConfiguredException) {
                // expected
            }
        }
        assertEquals(0, server.requestCount)
    }

    // ---- PhaseSync ----

    private class FakeCache(var row: PhaseCacheEntity? = null) : PhaseCacheDao {
        override suspend fun upsert(cache: PhaseCacheEntity) { row = cache }
        override suspend fun get(): PhaseCacheEntity? = row
        override fun observe(): Flow<PhaseCacheEntity?> = emptyFlow()
        override suspend fun clear() { row = null }
    }

    private fun cached(phase: ExperimentPhase) = PhaseCacheEntity(
        participantId = "p1", phase = phase, phaseUpdatedAt = null, analysisRetryCount = 0,
        analysisLastError = null, analysisLastAttemptAt = null, cachedAt = "old"
    )

    private val participantRow = """[{"participant_id":"p1","experiment_phase":"INTERVENING",
        "phase_updated_at":"2026-11-28T14:03:14+00:00","analysis_retry_count":0,"analysis_last_error":null,
        "analysis_last_attempt_at":null,"selected_candidate_id":null}]"""

    @Test
    fun `단계 조회가 성공하면 캐시를 갱신한다`() = runBlocking {
        val cache = FakeCache(cached(ExperimentPhase.MEASURING))
        server.enqueue(json(participantRow))
        assertTrue(PhaseSync(api, cache) { "now" }.refresh("p1"))
        assertEquals(ExperimentPhase.INTERVENING, cache.row!!.phase)
        assertEquals("now", cache.row!!.cachedAt)
        assertEquals("2026-11-28T14:03:14+00:00", cache.row!!.phaseUpdatedAt)
    }

    @Test
    fun `캐시가 비어 있어도 성공하면 채운다`() = runBlocking {
        val cache = FakeCache()
        server.enqueue(json(participantRow))
        assertTrue(PhaseSync(api, cache).refresh("p1"))
        assertNotNull(cache.row)
    }

    @Test
    fun `단계 조회가 실패하면 캐시를 그대로 둔다`() = runBlocking {
        val cache = FakeCache(cached(ExperimentPhase.INTERVENING))
        val before = cache.row
        val sync = PhaseSync(api, cache)

        server.enqueue(MockResponse().setResponseCode(503))
        assertFalse(sync.refresh("p1"))
        server.enqueue(json("[]"))
        assertFalse(sync.refresh("p1"))
        server.enqueue(json("garbage"))
        assertFalse(sync.refresh("p1"))
        assertFalse(PhaseSync(SupabaseExperimentApi(SupabaseConfig("", "")), cache).refresh("p1"))
        server.shutdown()
        assertFalse(sync.refresh("p1"))

        assertEquals(before, cache.row)
    }

    private companion object {
        const val KEY = "sb_publishable_test"
    }
}
