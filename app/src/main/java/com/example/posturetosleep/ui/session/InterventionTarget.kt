package com.example.posturetosleep.ui.session

import com.example.posturetosleep.core.SessionState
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
