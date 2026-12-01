package com.example.posturetosleep.ui.candidate

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppCore
import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.core.TargetPosture
import com.example.posturetosleep.data.ApiException
import com.example.posturetosleep.data.ExperimentApi
import com.example.posturetosleep.data.ExperimentSnapshot
import com.example.posturetosleep.data.InterventionEventUpload
import com.example.posturetosleep.data.NetworkException
import com.example.posturetosleep.data.ParticipantNotFoundException
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.data.SensorSampleUpload
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** main AppCoreImpl의 목표 저장 규칙(직접 선택은 기본 후보로 덮어쓰지 않음)만 흉내 낸다. */
private class FakeCore(target: TargetPosture? = null) : AppCore {
    private val flow = MutableStateFlow(
        AppState(ExperimentPhase.INTERVENING, HomeState.HOME, BedState.IN_BED, null, false, SessionState.IDLE, null, target)
    )
    override val state: StateFlow<AppState> = flow
    val commands = mutableListOf<AppCommand>()

    override suspend fun dispatch(command: AppCommand) {
        commands += command
        if (command is AppCommand.CandidateSelected) {
            val existing = flow.value.selectedTarget
            if (!command.isExplicit && existing?.isExplicit == true) return
            flow.value = flow.value.copy(selectedTarget = TargetPosture(command.candidateId, command.gravity, command.isExplicit))
        }
    }
}

private class FakeApi : ExperimentApi {
    var phase = ExperimentPhase.INTERVENING
    var serverSelected: String? = null
    var experimentError: Exception? = null
    var candidates = listOf<PostureCandidate>()
    var selectError: Exception? = null
    val calls = mutableListOf<String>()

    override suspend fun getExperiment(participantId: String): ExperimentSnapshot {
        calls += "experiment"
        experimentError?.let { throw it }
        return ExperimentSnapshot(participantId, phase, null, 0, null, null, serverSelected)
    }

    override suspend fun getCandidates(participantId: String): List<PostureCandidate> {
        calls += "candidates"
        return candidates
    }

    override suspend fun selectCandidate(participantId: String, candidateId: String): String {
        calls += "select:$candidateId"
        selectError?.let { throw it }
        return candidateId
    }

    override suspend fun registerParticipant(participantId: String, targetBedtime: String, wakeTime: String) = error("unused")
    override suspend fun updateSchedule(participantId: String, targetBedtime: String, wakeTime: String) = error("unused")
    override suspend fun startMeasurement(participantId: String): String = error("unused")
    override suspend fun insertSamples(samples: List<SensorSampleUpload>): Set<String> = error("unused")
    override suspend fun insertEvents(events: List<InterventionEventUpload>): Set<String> = error("unused")
    override suspend fun findSamples(sampleIds: Collection<String>): List<SensorSampleUpload> = error("unused")
    override suspend fun findEvents(eventIds: Collection<String>): List<InterventionEventUpload> = error("unused")
}

class ExperimentCandidateRepositoryTest {
    private fun uuid(n: Int) = "00000000-0000-4000-8000-%012x".format(n)

    // 단위 벡터(워커 출력 형태). 빈도: 1번 3회, 2번 5회 → US-08 첫 후보는 2번.
    private val c1 = PostureCandidate(uuid(1), "P001", GravityVector(0.0, 0.0, -1.0), 3, "2026-11-28", "v1")
    private val c2 = PostureCandidate(uuid(2), "P001", GravityVector(0.9, 0.04, 0.42), 5, "2026-11-27", "v1")
    private val other = PostureCandidate(uuid(9), "P999", GravityVector(1.0, 0.0, 0.0), 99, "2026-11-29", "v1")

    private fun repo(api: FakeApi, core: FakeCore, id: String? = "P001", cached: ExperimentPhase? = null) =
        ExperimentCandidateRepository(api, core, { id }, { cached })

    @Test
    fun noParticipantIsNotReadyWithoutServerCalls() = runTest {
        val api = FakeApi()
        assertEquals(CandidateLoad.NotReady(null), repo(api, FakeCore(), id = null).load())
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun notInterveningDoesNotFetchCandidates() = runTest {
        val api = FakeApi().apply { phase = ExperimentPhase.MEASURING }
        assertEquals(CandidateLoad.NotReady(ExperimentPhase.MEASURING), repo(api, FakeCore()).load())
        assertEquals(listOf("experiment"), api.calls)
    }

    @Test
    fun unregisteredParticipantIsNotReady() = runTest {
        val api = FakeApi().apply { experimentError = ParticipantNotFoundException() }
        assertEquals(CandidateLoad.NotReady(null), repo(api, FakeCore(), cached = ExperimentPhase.INTERVENING).load())
    }

    @Test
    fun offlinePhaseFallsBackToMainCache() = runTest {
        val api = FakeApi().apply {
            experimentError = NetworkException(isTimeout = false, cause = IOException())
            candidates = listOf(c1)
        }
        assertEquals(CandidateLoad.NotReady(null), repo(api, FakeCore(), cached = null).load())
        val loaded = repo(api, FakeCore(), cached = ExperimentPhase.INTERVENING).load()
        assertTrue(loaded is CandidateLoad.Loaded)
    }

    @Test
    fun storesUs08DefaultAsNonExplicitAndShowsItAsAutomatic() = runTest {
        val api = FakeApi().apply { candidates = listOf(c1, c2, other) }
        val core = FakeCore()
        val load = repo(api, core).load()

        assertEquals(CandidateLoad.Loaded(listOf(c1, c2), null), load) // 다른 참여자 후보는 빠진다
        assertEquals(listOf<AppCommand>(AppCommand.CandidateSelected(c2.candidateId, c2.representativeGravity, false)), core.commands)
        assertEquals(TargetPosture(c2.candidateId, c2.representativeGravity, false), core.state.value.selectedTarget)
    }

    @Test
    fun serverSelectionIsRestoredWhenThisDeviceHasNone() = runTest {
        val api = FakeApi().apply { candidates = listOf(c1, c2); serverSelected = c1.candidateId }
        val core = FakeCore()
        val load = repo(api, core).load() as CandidateLoad.Loaded

        assertEquals(c1.candidateId, load.selectedCandidateId)
        assertEquals(c1.candidateId, core.state.value.selectedTarget?.candidateId)
    }

    @Test
    fun explicitLocalSelectionIsKept() = runTest {
        val api = FakeApi().apply { candidates = listOf(c1, c2) }
        val core = FakeCore(TargetPosture(c1.candidateId, c1.representativeGravity, true))
        val load = repo(api, core).load() as CandidateLoad.Loaded

        assertTrue(core.commands.isEmpty())
        assertEquals(c1.candidateId, load.selectedCandidateId)
    }

    @Test
    fun sameDefaultIsNotSentAgain() = runTest {
        val api = FakeApi().apply { candidates = listOf(c1, c2) }
        val core = FakeCore(TargetPosture(c2.candidateId, c2.representativeGravity, false))
        repo(api, core).load()
        assertTrue(core.commands.isEmpty())
    }

    @Test
    fun noCandidatesMeansNoTarget() = runTest {
        val api = FakeApi()
        val core = FakeCore()
        assertEquals(CandidateLoad.Loaded(emptyList(), null), repo(api, core).load())
        assertTrue(core.commands.isEmpty())
        assertNull(core.state.value.selectedTarget)
    }

    @Test
    fun selectSendsExplicitCommandOnlyAfterRpcSuccess() = runTest {
        val api = FakeApi().apply { candidates = listOf(c1, c2) }
        val core = FakeCore()
        val repo = repo(api, core)
        repo.load()
        core.commands.clear()

        assertEquals(SelectResult.Saved, repo.select(c1.candidateId))
        assertEquals("select:${c1.candidateId}", api.calls.last())
        assertEquals(listOf<AppCommand>(AppCommand.CandidateSelected(c1.candidateId, c1.representativeGravity, true)), core.commands)
    }

    @Test
    fun failedSelectDoesNotChangeTarget() = runTest {
        val api = FakeApi().apply { candidates = listOf(c1, c2); selectError = ApiException(400, "P0001") }
        val core = FakeCore()
        val repo = repo(api, core)
        repo.load()
        core.commands.clear()

        assertEquals(SelectResult.Failed("서버 오류(400)"), repo.select(c1.candidateId))
        assertTrue(core.commands.isEmpty())
        assertEquals(c2.candidateId, core.state.value.selectedTarget?.candidateId)
    }

    @Test
    fun selectUnknownCandidateFailsWithoutServerCall() = runTest {
        val api = FakeApi()
        val result = repo(api, FakeCore()).select(c1.candidateId)
        assertTrue(result is SelectResult.Failed)
        assertTrue(api.calls.isEmpty())
    }

    @Test
    fun labelsFollowUs08Order() = runTest {
        val api = FakeApi().apply { candidates = listOf(c1, c2) }
        val repo = repo(api, FakeCore())
        assertNull(repo.labelOf(c2.candidateId))
        repo.load()
        assertEquals("자세 후보 A", repo.labelOf(c2.candidateId))
        assertEquals("자세 후보 B", repo.labelOf(c1.candidateId))
    }
}
