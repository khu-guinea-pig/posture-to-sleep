package com.example.posturetosleep.ui.candidate

import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.ui.intervention.FakeCandidateSource

/** 후보 조회 결과. 화면은 이 상태만 보고 그린다(4단계). */
sealed interface CandidateLoad {
    /** A·C 연결 전. 가짜 후보를 만들지 않는다. */
    data object NotConnected : CandidateLoad
    /** 분석이 끝나지 않았다(INTERVENING 전). [phase]가 null이면 단계 확인 전. */
    data class NotReady(val phase: ExperimentPhase?) : CandidateLoad
    /**
     * 후보 조회 성공. [candidates]가 비어 있으면 "후보 0개 → 개입하지 않음"(US-08)이다.
     * [selectedCandidateId]는 서버 저장에 성공해 확정된 선택(A의 `AppState.selectedCandidateId`)이다.
     */
    data class Loaded(val candidates: List<PostureCandidate>, val selectedCandidateId: String?) : CandidateLoad
    /** 조회 실패(네트워크 등). 다시 시도할 수 있다. */
    data class Failed(val message: String) : CandidateLoad
}

/** 후보 선택 저장 결과. [Saved]일 때만 선택이 확정된다(data-contract 3.3, 7.2-4). */
sealed interface SelectResult {
    data object Saved : SelectResult
    data object NotConnected : SelectResult
    data class Failed(val message: String) : SelectResult
}

/**
 * 자세 후보 조회·선택 연결 지점(B 화면 ↔ A·C).
 *
 * [연결 지점] 실제 구현은 A·C 연결 때 만든다(B는 만들지 않는다):
 * - [load]: 단계 확인 → `ExperimentApi.getCandidates(participantId)`(오프라인이면 A의 후보 캐시) +
 *   `AppState.selectedCandidateId`
 * - [select]: `ExperimentApi.selectCandidate(participantId, id)` 성공 → `AppCore.dispatch(AppCommand.CandidateSelected(id))`
 *   → [SelectResult.Saved]. 실패하면 선택을 바꾸지 않는다.
 */
interface CandidateRepository {
    /** 개발자 시험 후보면 true. 화면에 "시험 후보 · 서버 저장 안 함"을 표시한다. */
    val isTest: Boolean get() = false
    suspend fun load(): CandidateLoad
    suspend fun select(candidateId: String): SelectResult
}

/** 지금 일반 사용자 경로에서 쓰는 구현: 항상 연결 전. */
object NotConnectedCandidates : CandidateRepository {
    override suspend fun load(): CandidateLoad = CandidateLoad.NotConnected
    override suspend fun select(candidateId: String): SelectResult = SelectResult.NotConnected
}

/**
 * 개발자 모드(디버그 빌드) 전용 시험 후보. 기존 [FakeCandidateSource]를 읽기만 한다.
 * 선택은 이 객체 안에만 기억한다: 홈 목표 자세·AppState·A 상태·서버에 아무 영향이 없다.
 */
class DevTestCandidates(private val source: FakeCandidateSource = FakeCandidateSource()) : CandidateRepository {
    private var selectedId: String? = null
    override val isTest: Boolean get() = true

    override suspend fun load(): CandidateLoad = try {
        CandidateLoad.Loaded(source.candidates(), selectedId)
    } catch (e: Exception) {
        CandidateLoad.Failed(e.javaClass.simpleName)
    }

    override suspend fun select(candidateId: String): SelectResult {
        selectedId = candidateId
        return SelectResult.Saved
    }
}
