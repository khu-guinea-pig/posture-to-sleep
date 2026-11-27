package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.data.PostureCandidate

/**
 * 목표 자세 후보 공급원.
 *
 * 실제 연결 시 교체할 구현:
 * - 온라인: `ExperimentApi.getCandidates(participantId)`
 * - 오프라인: A의 Room 후보 캐시 (읽기 함수 이름·형태 미확정)
 */
fun interface CandidateSource {
    suspend fun candidates(): List<PostureCandidate>
}

/** US-08: 선택이 없을 때 빈도 내림차순 → 마지막 관측일 내림차순 → 후보 ID 오름차순의 첫 후보. */
object DefaultCandidateOrder {
    // lastObservedOn은 "YYYY-MM-DD" 문자열이라 문자열 비교가 날짜 순서와 같다.
    private val comparator: Comparator<PostureCandidate> =
        compareByDescending<PostureCandidate> { it.frequency }
            .thenByDescending { it.lastObservedOn }
            .thenBy { it.candidateId }

    fun sorted(candidates: List<PostureCandidate>): List<PostureCandidate> =
        candidates.sortedWith(comparator)

    /** 후보가 없으면 null. [문서] 후보 0개면 기본 자세로 대체하지 않고 개입하지 않는다. */
    fun defaultCandidate(candidates: List<PostureCandidate>): PostureCandidate? =
        candidates.minWithOrNull(comparator)
}

/** 시험용 가짜 후보. 값은 실제 분석 결과가 아니다. */
class FakeCandidateSource(
    private val participantId: String = "test-participant"
) : CandidateSource {
    override suspend fun candidates(): List<PostureCandidate> = listOf(
        candidate("00000000-0000-4000-8000-000000000001", GravityVector(0.0, 0.0, 9.81), 120, "2026-11-20"),
        candidate("00000000-0000-4000-8000-000000000002", GravityVector(0.0, 6.94, 6.94), 120, "2026-11-22"),
        candidate("00000000-0000-4000-8000-000000000003", GravityVector(6.94, 0.0, 6.94), 45, "2026-11-23")
    )

    private fun candidate(id: String, gravity: GravityVector, frequency: Int, lastObservedOn: String) =
        PostureCandidate(
            candidateId = id,
            participantId = participantId,
            representativeGravity = gravity,
            frequency = frequency,
            lastObservedOn = lastObservedOn,
            analysisVersion = "fake"
        )
}
