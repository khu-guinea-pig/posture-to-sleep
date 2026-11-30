package com.example.posturetosleep.data

import com.example.posturetosleep.core.GravityVector
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test

/** B가 쓰는 등록·측정 시작·후보 조회·선택(data-contract 7.2). 요청 형식과 응답 해석만 본다. */
class SupabaseParticipantCandidateApiTest {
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

    private fun json(body: String, code: Int = 200) =
        MockResponse().setResponseCode(code).setHeader("Content-Type", "application/json").setBody(body)

    @Test
    fun `registerParticipant는 participants에 ID와 두 시각을 보낸다`() = runBlocking {
        server.enqueue(MockResponse().setResponseCode(201))
        api.registerParticipant("P001", "23:00", "07:00")

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/rest/v1/participants", req.path)
        assertEquals(KEY, req.getHeader("apikey"))
        assertEquals("return=minimal", req.getHeader("Prefer"))
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(setOf("participant_id", "target_bedtime", "wake_time"), body.keys)
        assertEquals("P001", body["participant_id"]!!.jsonPrimitive.content)
        assertEquals("23:00", body["target_bedtime"]!!.jsonPrimitive.content)
        assertEquals("07:00", body["wake_time"]!!.jsonPrimitive.content)
    }

    @Test
    fun `중복 ID는 409와 23505 ApiException`() = runBlocking {
        server.enqueue(json("""{"code":"23505","message":"duplicate key"}""", 409))
        try {
            api.registerParticipant("P001", "23:00", "07:00")
            fail()
        } catch (e: ApiException) {
            assertEquals(409, e.statusCode)
            assertEquals("23505", e.code)
        }
    }

    @Test
    fun `startMeasurement는 RPC를 부르고 서버 시각을 UTC 형식으로 돌려준다`() = runBlocking {
        server.enqueue(json("\"2026-11-30T12:00:00.123456+09:00\""))
        val startedAt = api.startMeasurement("P001")

        val req = server.takeRequest()
        assertEquals("POST", req.method)
        assertEquals("/rest/v1/rpc/start_measurement", req.path)
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(setOf("p_participant_id"), body.keys)
        assertEquals("P001", body["p_participant_id"]!!.jsonPrimitive.content)
        assertEquals("2026-11-30T03:00:00.123Z", startedAt)
    }

    @Test
    fun `getCandidates는 참여자 필터와 US-08 순서로 조회하고 대표 중력을 그대로 읽는다`() = runBlocking {
        server.enqueue(
            json(
                """[{"candidate_id":"${uuid(1)}","participant_id":"P001","representative_gravity_x":0.9,
                "representative_gravity_y":0.04,"representative_gravity_z":0.42,"frequency":3,
                "last_observed_on":"2026-11-29","analysis_version":"v1"}]"""
            )
        )
        val list = api.getCandidates("P001")

        val req = server.takeRequest()
        assertEquals("GET", req.method)
        assertEquals("/rest/v1/posture_candidates", req.requestUrl!!.encodedPath)
        assertEquals("eq.P001", req.requestUrl!!.queryParameter("participant_id"))
        assertEquals("frequency.desc,last_observed_on.desc,candidate_id.asc", req.requestUrl!!.queryParameter("order"))
        assertTrue(req.requestUrl!!.queryParameter("select")!!.contains("representative_gravity_x"))
        assertEquals(1, list.size)
        val c = list[0]
        assertEquals(uuid(1), c.candidateId)
        assertEquals("P001", c.participantId)
        assertEquals(GravityVector(0.9, 0.04, 0.42), c.representativeGravity)
        assertEquals(3, c.frequency)
        assertEquals("2026-11-29", c.lastObservedOn)
        assertEquals("v1", c.analysisVersion)
    }

    @Test
    fun `후보가 없으면 빈 목록`() = runBlocking {
        server.enqueue(json("[]"))
        assertTrue(api.getCandidates("P001").isEmpty())
    }

    @Test
    fun `selectCandidate는 RPC로 소유권 검사를 맡기고 확정된 ID를 돌려준다`() = runBlocking {
        server.enqueue(json("""{"selected_candidate_id":"${uuid(2)}"}"""))
        val selected = api.selectCandidate("P001", uuid(2))

        val req = server.takeRequest()
        assertEquals("/rest/v1/rpc/select_posture_candidate", req.path)
        val body = Json.parseToJsonElement(req.body.readUtf8()).jsonObject
        assertEquals(setOf("p_participant_id", "p_candidate_id"), body.keys)
        assertEquals(uuid(2), body["p_candidate_id"]!!.jsonPrimitive.content)
        assertEquals(uuid(2), selected)
    }

    @Test
    fun `다른 참여자 후보면 서버 오류가 ApiException으로 온다`() = runBlocking {
        server.enqueue(json("""{"code":"P0001","message":"candidate not found or not owned by participant"}""", 400))
        try {
            api.selectCandidate("P001", uuid(3))
            fail()
        } catch (e: ApiException) {
            assertEquals(400, e.statusCode)
            assertEquals("P0001", e.code)
        }
    }

    @Test
    fun `UUID가 아닌 후보 ID는 요청 없이 거부한다`() = runBlocking {
        try {
            api.selectCandidate("P001", "not-a-uuid")
            fail()
        } catch (e: IllegalArgumentException) {
            // expected
        }
        assertEquals(0, server.requestCount)
    }

    @Test
    fun `응답 형식이 다르면 ResponseFormatException`() = runBlocking {
        server.enqueue(json("""{"unexpected":true}"""))
        try {
            api.selectCandidate("P001", uuid(4))
            fail()
        } catch (e: ResponseFormatException) {
            // expected
        }
    }

    private companion object {
        const val KEY = "test-publishable-key"
    }
}
