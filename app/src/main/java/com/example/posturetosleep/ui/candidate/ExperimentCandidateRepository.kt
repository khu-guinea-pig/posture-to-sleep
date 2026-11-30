package com.example.posturetosleep.ui.candidate

import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.AppCore
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.TargetPosture
import com.example.posturetosleep.data.ApiException
import com.example.posturetosleep.data.ExperimentApi
import com.example.posturetosleep.data.ExperimentApiException
import com.example.posturetosleep.data.NetworkException
import com.example.posturetosleep.data.ParticipantNotFoundException
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.ui.intervention.DefaultCandidateOrder

/**
 * 실제 후보 조회·선택(US-08, data-contract 3.3·7.1·7.2-4). 기준은 main 계약이다.
 *
 * - [load]: 서버 단계(`getExperiment`, 실패하면 main의 단계 캐시)가 INTERVENING일 때만 `getCandidates`를 부른다.
 *   목록에서 확정된 선택은 main `AppState.selectedTarget`(직접 선택)이며, 이 기기에 없으면 서버의 `selected_candidate_id`를 쓴다.
 * - 기본 후보: 직접 선택이 없으면 [chooseDefaultTarget]으로 고른 후보를 `CandidateSelected(isExplicit = false)`로 보낸다
 *   (main은 저장만 하고 이벤트는 기록하지 않으며, 직접 선택을 덮어쓰지 않는다).
 * - [select]: `selectCandidate` RPC가 성공한 뒤에만 `CandidateSelected(isExplicit = true)`를 보낸다. 실패하면 바꾸지 않는다.
 * - 대표 중력은 서버 값 그대로 저장한다(크기 변환 없음).
 */
class ExperimentCandidateRepository(
    private val api: ExperimentApi,
    private val core: AppCore,
    private val participantId: () -> String?,
    /** 서버 단계 조회가 실패했을 때 쓰는 main 단계 캐시. */
    private val cachedPhase: () -> ExperimentPhase?
) : CandidateRepository {

    @Volatile
    private var last: List<PostureCandidate> = emptyList()

    /** 마지막으로 불러온 목록에서 후보의 화면 이름("자세 후보 A"). 모르면 null. */
    fun labelOf(candidateId: String): String? =
        CandidateListModel.items(last, null).firstOrNull { it.id == candidateId }?.label

    override suspend fun load(): CandidateLoad {
        val id = participantId() ?: return CandidateLoad.NotReady(null)
        val snapshot = try {
            api.getExperiment(id)
        } catch (e: ParticipantNotFoundException) {
            return CandidateLoad.NotReady(null) // 서버에 아직 등록되지 않음
        } catch (e: ExperimentApiException) {
            null // 오프라인 등: 캐시 단계로 판단
        }
        val phase = snapshot?.phase ?: cachedPhase()
        if (phase != ExperimentPhase.INTERVENING) return CandidateLoad.NotReady(phase)

        return try {
            // 다른 참여자의 후보는 쓰지 않는다(서버 필터와 별개로 한 번 더 확인).
            val list = api.getCandidates(id).filter { it.participantId == id }
            last = list
            val serverSelected = snapshot?.selectedCandidateId
            val local = core.state.value.selectedTarget
            chooseDefaultTarget(list, local, serverSelected)?.let {
                core.dispatch(AppCommand.CandidateSelected(it.candidateId, it.representativeGravity, isExplicit = false))
            }
            CandidateLoad.Loaded(list, confirmedSelection(list, local, serverSelected))
        } catch (e: ExperimentApiException) {
            CandidateLoad.Failed(describe(e))
        }
    }

    override suspend fun select(candidateId: String): SelectResult {
        val id = participantId() ?: return SelectResult.Failed("참여자 ID 없음")
        val candidate = last.firstOrNull { it.candidateId == candidateId }
            ?: return SelectResult.Failed("후보 정보를 다시 불러와 주세요")
        return try {
            val confirmed = api.selectCandidate(id, candidateId)
            if (confirmed != candidateId) return SelectResult.Failed("서버 응답이 선택과 달라요")
            core.dispatch(AppCommand.CandidateSelected(candidateId, candidate.representativeGravity, isExplicit = true))
            SelectResult.Saved
        } catch (e: ExperimentApiException) {
            SelectResult.Failed(describe(e))
        }
    }

    companion object {
        /**
         * 이 기기에 저장할 기본 목표. 보낼 필요가 없으면 null.
         * - 이 기기에 직접 선택이 있으면 보내지 않는다(main도 덮어쓰지 않는다).
         * - 서버에 확정된 선택이 있고 목록에 있으면 그 후보(재설치 등으로 이 기기 기록만 사라진 경우).
         * - 아니면 US-08 첫 후보. 후보가 0개면 보내지 않는다(기본 자세로 대체하지 않음).
         * - 이미 같은 후보가 저장돼 있으면 다시 보내지 않는다.
         */
        fun chooseDefaultTarget(
            candidates: List<PostureCandidate>,
            local: TargetPosture?,
            serverSelected: String?
        ): PostureCandidate? {
            if (local?.isExplicit == true) return null
            val pick = candidates.firstOrNull { it.candidateId == serverSelected }
                ?: DefaultCandidateOrder.defaultCandidate(candidates)
                ?: return null
            return pick.takeUnless { local?.candidateId == it.candidateId }
        }

        /** 목록 화면에 "직접 선택"으로 보여 줄 후보 ID. 없으면 null(화면은 US-08 첫 후보를 자동 선택으로 표시). */
        fun confirmedSelection(candidates: List<PostureCandidate>, local: TargetPosture?, serverSelected: String?): String? {
            val id = local?.takeIf { it.isExplicit }?.candidateId ?: serverSelected
            return id?.takeIf { x -> candidates.any { it.candidateId == x } }
        }

        /** 화면 안내용. 서버 본문은 넣지 않는다. */
        fun describe(e: ExperimentApiException): String = when (e) {
            is NetworkException -> if (e.isTimeout) "서버 응답 시간 초과" else "네트워크 연결 실패"
            is ApiException -> "서버 오류(${e.statusCode})"
            else -> "서버 응답 오류"
        }
    }
}
