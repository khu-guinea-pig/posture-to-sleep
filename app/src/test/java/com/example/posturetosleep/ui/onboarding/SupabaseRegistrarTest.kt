package com.example.posturetosleep.ui.onboarding

import com.example.posturetosleep.data.ApiException
import com.example.posturetosleep.data.ExperimentApi
import com.example.posturetosleep.data.ExperimentSnapshot
import com.example.posturetosleep.data.InterventionEventUpload
import com.example.posturetosleep.data.NetworkException
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.data.SensorSampleUpload
import com.example.posturetosleep.ui.settings.BedtimeSettings
import java.io.IOException
import java.time.LocalTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

private class FakeRegistrationApi : ExperimentApi {
    val calls = mutableListOf<String>()
    var registerError: Exception? = null
    var startError: Exception? = null

    override suspend fun registerParticipant(participantId: String, targetBedtime: String, wakeTime: String) {
        calls += "register:$participantId:$targetBedtime:$wakeTime"
        registerError?.let { throw it }
    }

    override suspend fun startMeasurement(participantId: String): String {
        calls += "start:$participantId"
        startError?.let { throw it }
        return "2026-11-30T03:00:00.000Z"
    }

    override suspend fun updateSchedule(participantId: String, targetBedtime: String, wakeTime: String) = error("unused")
    override suspend fun getExperiment(participantId: String): ExperimentSnapshot = error("unused")
    override suspend fun getCandidates(participantId: String): List<PostureCandidate> = error("unused")
    override suspend fun selectCandidate(participantId: String, candidateId: String): String = error("unused")
    override suspend fun insertSamples(samples: List<SensorSampleUpload>): Set<String> = error("unused")
    override suspend fun insertEvents(events: List<InterventionEventUpload>): Set<String> = error("unused")
    override suspend fun findSamples(sampleIds: Collection<String>): List<SensorSampleUpload> = error("unused")
    override suspend fun findEvents(eventIds: Collection<String>): List<InterventionEventUpload> = error("unused")
}

private class Prefs : UiPrefs {
    val values = HashMap<String, String>()
    override fun getString(key: String): String? = values[key]
    override fun putString(key: String, value: String?) {
        if (value == null) values.remove(key) else values[key] = value
    }
}

class SupabaseRegistrarTest {
    private val schedule = BedtimeSettings(LocalTime.of(23, 0), LocalTime.of(7, 5))

    @Test
    fun registersThenStartsMeasurementWithHhMmTimes() = runTest {
        val api = FakeRegistrationApi()
        val result = SupabaseRegistrar(api, Prefs(), this).registerNow("P001", schedule)

        assertEquals(listOf("register:P001:23:00:07:05", "start:P001"), api.calls)
        assertEquals(RegistrationStatus.Registered("2026-11-30T03:00:00.000Z"), result)
    }

    @Test
    fun duplicateIdDoesNotStartMeasurement() = runTest {
        val api = FakeRegistrationApi().apply { registerError = ApiException(409, "23505") }
        val result = SupabaseRegistrar(api, Prefs(), this).registerNow("P001", schedule)

        assertEquals(RegistrationStatus.DuplicateId, result)
        assertEquals(listOf("register:P001:23:00:07:05"), api.calls)
    }

    @Test
    fun retryAfterStartFailureSkipsOwnRegistration() = runTest {
        val api = FakeRegistrationApi().apply { startError = NetworkException(isTimeout = false, cause = IOException()) }
        val prefs = Prefs()
        val registrar = SupabaseRegistrar(api, prefs, this)

        val first = registrar.registerNow("P001", schedule)
        assertTrue(first is RegistrationStatus.Failed)

        api.startError = null
        api.registerError = ApiException(409, "23505") // 이미 내가 등록한 ID
        val second = registrar.registerNow("P001", schedule)

        assertEquals(RegistrationStatus.Registered("2026-11-30T03:00:00.000Z"), second)
        assertEquals(listOf("register:P001:23:00:07:05", "start:P001", "start:P001"), api.calls)
    }

    @Test
    fun networkAndServerErrorsBecomeFailedWithoutServerBody() = runTest {
        val timeout = FakeRegistrationApi().apply { registerError = NetworkException(isTimeout = true, cause = IOException()) }
        assertEquals(RegistrationStatus.Failed("서버 응답 시간 초과"), SupabaseRegistrar(timeout, Prefs(), this).registerNow("P001", schedule))

        val server = FakeRegistrationApi().apply { registerError = ApiException(500, null) }
        assertEquals(RegistrationStatus.Failed("서버 오류(500)"), SupabaseRegistrar(server, Prefs(), this).registerNow("P001", schedule))
    }

    @Test
    fun missingScheduleFailsWithoutCallingServer() = runTest {
        val api = FakeRegistrationApi()
        val result = SupabaseRegistrar(api, Prefs(), this).registerNow("P001", BedtimeSettings())

        assertTrue(result is RegistrationStatus.Failed)
        assertTrue(api.calls.isEmpty())
    }
}
