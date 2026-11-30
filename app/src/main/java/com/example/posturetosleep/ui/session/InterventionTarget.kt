package com.example.posturetosleep.ui.session

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.core.TargetPosture
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.ui.candidate.CandidateListModel
import com.example.posturetosleep.ui.candidate.CandidateLoad
import com.example.posturetosleep.ui.intervention.InterventionPresenter

/**
 * 후보 선택 → 개입 목표 자세 연결(5단계).
 * - 목표는 후보의 `representativeGravity` 그대로([InterventionPresenter.setCandidateTarget]).
 * - 서버(또는 A의 캐시)에서 받은 후보만 쓴다([CandidateLoad.Loaded]): 확정된 선택, 없으면 US-08 첫 후보
 *   (4단계 [CandidateListModel]과 같은 규칙). 연결 전·분석 전·실패·0개면 목표를 넣지 않는다 → 효과가 켜지지 않는다.
 * - IDLE에서만 넣는다. CONFIRMATION부터는 presenter가 목표를 잠근다(기존 규칙).
 * [A와 확인] `INTERVENTION_STARTED.target_candidate_id`도 같은 규칙으로 정해져야 화면 목표와 기록이 일치한다.
 */
object InterventionTarget {
    private const val G = 9.81

    /**
     * main `AppState.selectedTarget`을 presenter 목표로 넣는다(일반 경로의 기준).
     * - 대표 중력은 C 워커가 단위 벡터로 저장한다(측정 샘플은 m/s²). 판정·3D 안내는 측정 중력과 같은 크기로 비교하도록
     *   B 안에서만 9.81 크기로 맞춘다. main에 저장된 값은 바꾸지 않는다.
     * - IDLE에서 넣는다. 프로세스가 새로 떠서 presenter에 목표가 없을 때는 진행 중 세션이어도 한 번 넣는다.
     * @return 목표를 새로 넣었으면 true
     */
    fun applySelected(presenter: InterventionPresenter, session: SessionState, target: TargetPosture): Boolean {
        if (session != SessionState.IDLE && presenter.controller.target != null) return false
        val g = scaledToGravity(target.gravity) ?: return false
        if (presenter.judge.candidateId == target.candidateId && presenter.controller.target == g) return false
        return presenter.setSelectedTarget(target.candidateId, g)
    }

    /** 방향은 그대로 두고 크기만 9.81로 맞춘다. 길이가 0이거나 유한하지 않으면 null. */
    fun scaledToGravity(v: GravityVector): GravityVector? {
        if (!v.x.isFinite() || !v.y.isFinite() || !v.z.isFinite()) return null
        val n = kotlin.math.sqrt(v.x * v.x + v.y * v.y + v.z * v.z)
        if (n < 1e-6) return null
        return GravityVector(v.x / n * G, v.y / n * G, v.z / n * G)
    }

    /** 이번 개입에 쓸 후보. 없으면 null. */
    fun choose(load: CandidateLoad?): PostureCandidate? {
        val loaded = load as? CandidateLoad.Loaded ?: return null
        return CandidateListModel.items(loaded.candidates, loaded.selectedCandidateId).firstOrNull { it.isCurrent }?.candidate
    }

    /**
     * IDLE이면 [load]의 후보를 presenter 목표로 넣는다(이미 같은 후보면 그대로 둔다: 목표를 다시 넣으면 판정이 초기화된다).
     * @return 목표를 새로 넣었으면 true
     */
    fun apply(presenter: InterventionPresenter, session: SessionState, load: CandidateLoad?): Boolean {
        if (session != SessionState.IDLE) return false
        val candidate = choose(load) ?: return false
        if (presenter.judge.candidateId == candidate.candidateId && presenter.controller.target == candidate.representativeGravity) return false
        return presenter.setCandidateTarget(candidate)
    }
}
