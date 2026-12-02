package com.example.posturetosleep.ui.candidate

import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.ui.home.phaseLabel
import com.example.posturetosleep.ui.intervention.DefaultCandidateOrder
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** 후보 한 줄에 보여 줄 값. */
data class CandidateItem(
    val candidate: PostureCandidate,
    /** 화면용 이름("자세 후보 A"). 서버 값이 아니라 US-08 정렬 순서로 붙인다. */
    val label: String,
    /** "발생 빈도 52%" 또는 합계가 0이면 "관측 3회"·"관측 데이터 없음". */
    val frequencyText: String,
    /** 대표 중력으로 계산한 휴대폰 기울기. 쓸 수 없는 벡터면 null. */
    val tilt: Tilt?,
    /** 지금 개입에 쓰는 후보(확정된 선택, 없으면 자동 선택 후보). */
    val isCurrent: Boolean,
    /** [isCurrent]가 명시적 선택이 아니라 US-08 자동 선택이라서인지. */
    val isAutomatic: Boolean
) {
    val id: String get() = candidate.candidateId
}

/**
 * 후보의 대표 중력(`representativeGravity`)에서 **실제로 계산할 수 있는** 휴대폰 기울기(4단계 결정 1).
 * 몸 관절(상체·무릎) 각도는 이 데이터로 알 수 없으므로 추정하지 않는다.
 *
 * @property rollDegrees 좌우 기울기(−180~180). 0 = 바로 누워 화면을 마주 봄, +90 = 오른쪽·−90 = 왼쪽으로 돌아누움,
 *   ±180 = 화면이 위를 봄. 3D 캐릭터의 몸 구름([com.example.posturetosleep.ui.guide.PostureGuideMath.poseOf])과 같은 기준.
 * @property pitchDegrees 위아래 각도(−90~90). 휴대폰 위쪽(머리 쪽 끝)이 수평보다 들린 정도. 판정의 위아래 각도와 같은 식.
 */
data class Tilt(val rollDegrees: Double, val pitchDegrees: Double)

/** 후보 화면 상태(목록이 있거나, 안내 문구만 있거나). */
sealed interface CandidateScreenState {
    data class Items(val items: List<CandidateItem>) : CandidateScreenState
    /** [canRetry]면 "다시 시도" 버튼을 보인다. */
    data class Message(val title: String, val body: String, val canRetry: Boolean = false) : CandidateScreenState
}

/** 후보 목록·미리보기 화면의 순수 로직(Android 의존 없음). */
object CandidateListModel {

    const val TEST_BANNER = "시험 후보 · 서버 저장 안 함"
    const val TILT_NOTE = "후보의 대표 중력 방향으로 계산한 휴대폰 기울기예요. 좌우 0°는 바로 누워 화면을 마주 본 자세, " +
        "90°는 옆으로 돌아누운 자세, 180°는 화면이 위를 향한 자세예요. 위아래는 휴대폰 위쪽이 수평에서 들린 각도예요. 몸 관절 각도는 아니에요."

    fun state(load: CandidateLoad): CandidateScreenState = when (load) {
        CandidateLoad.NotConnected -> CandidateScreenState.Message(
            "후보 연결 전", "분석이 끝나면 나에게 맞는 자세 후보를 여기에 보여 드려요.")
        is CandidateLoad.NotReady -> CandidateScreenState.Message(
            notReadyTitle(load.phase), "측정과 분석이 끝나면 자세 후보를 고를 수 있어요.")
        is CandidateLoad.Failed -> CandidateScreenState.Message(
            "후보를 불러오지 못했어요", "잠시 후 다시 시도해 주세요. (${load.message})", canRetry = true)
        is CandidateLoad.Loaded ->
            if (load.candidates.isEmpty()) CandidateScreenState.Message(
                "자세 후보가 없어요", "후보가 없으면 개입을 시작하지 않아요. 연구자가 확인 중이에요.")
            else CandidateScreenState.Items(items(load.candidates, load.selectedCandidateId))
    }

    private fun notReadyTitle(phase: ExperimentPhase?) = when (phase) {
        ExperimentPhase.FAILED -> "연구자 확인 중"
        else -> phaseLabel(phase)
    }

    /**
     * US-08 순서([DefaultCandidateOrder])로 정렬하고 A, B, C… 이름을 붙인다.
     * 확정된 선택([selectedId])이 목록에 있으면 그 후보가 현재 목표, 없거나 목록에 없으면 정렬의 첫 후보가 자동 선택이다.
     */
    fun items(candidates: List<PostureCandidate>, selectedId: String?): List<CandidateItem> {
        val sorted = DefaultCandidateOrder.sorted(candidates)
        val explicit = selectedId?.takeIf { id -> sorted.any { it.candidateId == id } }
        val currentId = explicit ?: sorted.firstOrNull()?.candidateId
        val total = totalFrequency(candidates)
        return sorted.mapIndexed { i, c ->
            CandidateItem(
                candidate = c,
                label = "자세 후보 ${letter(i)}",
                frequencyText = frequencyText(c.frequency, total),
                tilt = tiltOf(c.representativeGravity),
                isCurrent = c.candidateId == currentId,
                isAutomatic = explicit == null && c.candidateId == currentId
            )
        }
    }

    /** 0 → A, 25 → Z, 그 뒤는 숫자(27번째 → "27"). */
    fun letter(index: Int): String = if (index in 0..25) ('A' + index).toString() else (index + 1).toString()

    /**
     * 발생 빈도 백분율(4단계 결정 2).
     * - 근거: 서버 `frequency`는 분석 구간(측정 마지막 72시간) 중 그 후보(군집)로 분류된 관측 횟수다. 화면의 %는
     *   **그 후보의 frequency ÷ 이 참여자 후보 전체 frequency 합계 × 100**을 반올림한 값이다(표시용 계산, 서버 값은 그대로).
     * - 합계가 0 이하(값이 없거나 비정상)면 %를 만들지 않고 관측 횟수 또는 "관측 데이터 없음"을 보여 준다.
     */
    fun frequencyText(frequency: Int, total: Long): String = when {
        total > 0 -> "발생 빈도 ${(frequency * 100.0 / total).roundToInt()}%"
        frequency > 0 -> "관측 ${frequency}회"
        else -> "관측 데이터 없음"
    }

    fun totalFrequency(candidates: List<PostureCandidate>): Long = candidates.sumOf { it.frequency.toLong() }

    /** 대표 중력 → 휴대폰 기울기. 길이가 0이거나 유한하지 않으면 null. */
    fun tiltOf(g: GravityVector): Tilt? {
        if (!g.x.isFinite() || !g.y.isFinite() || !g.z.isFinite()) return null
        val len = sqrt(g.x * g.x + g.y * g.y + g.z * g.z)
        if (len < 1e-6) return null
        val roll = Math.toDegrees(atan2(-g.x, -g.z))
        val pitch = Math.toDegrees(asin((g.y / len).coerceIn(-1.0, 1.0)))
        return Tilt(roll, pitch)
    }

    /** 예: "좌우 오른쪽 45° · 위아래 위로 30°", 쓸 수 없으면 "각도 정보 없음". */
    fun tiltText(t: Tilt?): String {
        if (t == null) return "각도 정보 없음"
        val r = t.rollDegrees.roundToInt()
        val p = t.pitchDegrees.roundToInt()
        val roll = when {
            r == 0 || abs(r) == 180 -> "${abs(r)}°"
            r > 0 -> "오른쪽 $r°"
            else -> "왼쪽 ${-r}°"
        }
        val pitch = when {
            p == 0 -> "0°"
            p > 0 -> "위로 $p°"
            else -> "아래로 ${-p}°"
        }
        return "좌우 $roll · 위아래 $pitch"
    }
}
