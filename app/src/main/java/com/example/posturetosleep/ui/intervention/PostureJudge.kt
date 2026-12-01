package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.data.PostureCandidate

/** 지금 판정에 쓰는 목표 자세가 어디서 왔는지. 실제 후보와 시험용 센서 저장을 섞지 않으려고 명시한다. */
enum class TargetSource {
    /** 참여자의 자세 후보([PostureCandidate.representativeGravity]). 실제 흐름의 목표. */
    CANDIDATE,
    /** [개발자 모드 전용] "지금 자세를 목표로"로 센서값을 저장한 시험 목표. 실제 데이터와 무관하다. */
    DEV_SENSOR_CAPTURE
}

/**
 * 판정에 쓴 값. 12-01부터 모두 main의 화면 내용 축 중력([com.example.posturetosleep.core.ContentAxes])이다.
 * 예전의 회전벡터(몸 기준 가상 중력) 방식은 영역 판정과 값이 달라(가로로 돌리면 안내 숫자는 1°인데 흑백·안내가 뜸) 쓰지 않는다.
 */
enum class JudgeMethod(val label: String) {
    /** 지금 센서값 하나(화면 내용 축 중력). 개입 전·판단 전 표시용. */
    GRAVITY("중력(화면 내용 축)"),
    /** 영역 판정과 같은 최근 윈도우 이동평균([GravityWindow.mean]). 개입 중 3D 안내는 이 값을 쓴다. */
    WINDOW_MEAN("중력 이동평균(영역 판정과 같은 값)")
}

/**
 * 한 시점의 센서 입력.
 * @param gravity 기기 축 원시 중력(m/s²). null이면 [rotationMatrix]에서 구한다.
 * @param rotationMatrix `SensorManager.getRotationMatrixFromVector`의 3×3 행 우선 행렬(world = r · device). 없으면 null.
 *   지금 A의 `AppState`에는 없다(계약 변경 전에는 null → 중력 방식).
 * @param displayRotation Surface.ROTATION_* 값(0~3)
 */
class PostureInput(
    val gravity: GravityVector?,
    val rotationMatrix: DoubleArray?,
    val displayRotation: Int
)

/**
 * @property current 이번 판정에 실제로 쓴 현재 자세(화면 내용 축 중력, 개입 중에는 영역 판정과 같은 이동평균).
 *   3D 안내([com.example.posturetosleep.ui.guide.GuideInput])에 넣으면 판정과 같은 좌표가 된다.
 * @property target 이번 판정의 목표. 후보 목표면 [com.example.posturetosleep.data.PostureCandidate.representativeGravity] 그대로.
 */
data class Judgement(
    val result: PostureDeviation.Result,
    val method: JudgeMethod,
    val source: TargetSource,
    val current: GravityVector,
    val target: GravityVector
)

/**
 * 실제 판정 흐름의 자세 판정기(11-29 높은 베개 대응 포함). Android에 의존하지 않는 순수 로직이다.
 *
 * - 목표: 실제 흐름은 [setCandidateTarget](후보의 대표 중력을 **그대로**, 부호·방향 변환 없음).
 *   [captureCurrentAsTarget]은 개발자 시험 전용이며 [TargetSource.DEV_SENSOR_CAPTURE]로 구분된다.
 * - 머리 방향: [anchorHead]가 그 순간의 "내용 위쪽"을 3D 그대로([BodyFrame.headAxis3D]) 고정한다.
 *   [InterventionPresenter]가 수락(→ ACTIVE)과 재개(PAUSED → ACTIVE) 때 부른다. 12-01부터 판정에도 3D 안내 회전에도
 *   쓰지 않는다(안내는 화면 내용 방향 그대로). 회전 행렬 입력과의 호환을 위해 값만 남겨 둔다.
 * - 판정([judge]·[judgeContent]): 12-01부터 main과 같은 화면 내용 축 중력만 쓴다([JudgeMethod]).
 *   그래서 3D 안내의 좌우·위아래 숫자와 흑백·안내 표시 여부(영역 판정)가 같은 값에서 나온다.
 *
 * 후보의 대표 중력은 main이 화면 내용 축으로 저장한 샘플에서 나온다(같은 축으로 그대로 비교).
 */
class PostureJudge(private val thresholds: PostureThresholds = PostureThresholds()) {
    var target: GravityVector? = null
        private set
    var source: TargetSource? = null
        private set
    /** 실제 후보 목표일 때의 후보 ID. 시험 목표면 null. */
    var candidateId: String? = null
        private set
    /** 고정한 머리 방향(world, 3D 단위 벡터). 없으면 null. */
    var head: DoubleArray? = null
        private set

    /** 실제 흐름의 목표: 후보의 대표 중력을 그대로 쓴다. 머리 방향은 건드리지 않는다(수락·재개 때 고정). */
    fun setCandidateTarget(candidate: PostureCandidate) = setTarget(candidate.candidateId, candidate.representativeGravity)

    /** 실제 흐름의 목표(main `AppState.selectedTarget`): 후보 ID와 대표 중력. 머리 방향은 건드리지 않는다. */
    fun setTarget(candidateId: String, gravity: GravityVector) {
        target = gravity
        source = TargetSource.CANDIDATE
        this.candidateId = candidateId
    }

    /**
     * [개발자 모드 전용] 지금 자세를 목표로 저장하고 머리 방향도 함께 고정한다.
     * 목표 = 지금의 내용 기준 중력(이 순간 몸 기준 가상 중력과 같다). 값이 없으면 false.
     */
    fun captureCurrentAsTarget(input: PostureInput): Boolean {
        val content = contentGravity(input) ?: return false
        target = content
        source = TargetSource.DEV_SENSOR_CAPTURE
        candidateId = null
        anchorHead(input)
        return true
    }

    /** 지금 회전 상태로 머리 방향을 고정한다. 회전 행렬이 없으면 머리 방향을 비우고 false(중력 방식으로 판정). */
    fun anchorHead(input: PostureInput?): Boolean {
        val r = input?.rotationMatrix
        head = r?.let { BodyFrame.headAxis3D(it, input.displayRotation) }
        return head != null
    }

    fun clearHead() {
        head = null
    }

    /** 지금 센서값 하나로 판정한다(화면 내용 축 중력). 목표가 없거나 입력을 쓸 수 없으면 null. */
    fun judge(input: PostureInput): Judgement? =
        contentGravity(input)?.let { judgeContent(it, JudgeMethod.GRAVITY) }

    /**
     * 이미 화면 내용 축으로 돌린 현재 자세로 판정한다. 개입 중에는 영역 판정의 이동평균([GravityWindow.mean])을 넣어
     * 3D 안내와 흑백·안내 표시가 같은 값을 쓰게 한다. 목표가 없거나 값을 쓸 수 없으면 null.
     */
    fun judgeContent(current: GravityVector, method: JudgeMethod = JudgeMethod.WINDOW_MEAN): Judgement? {
        val goal = target ?: return null
        val from = source ?: return null
        return PostureDeviation.compute(current, goal, thresholds)?.let { Judgement(it, method, from, current, goal) }
    }

    private fun contentGravity(input: PostureInput): GravityVector? {
        val g = input.gravity ?: input.rotationMatrix?.let { gravityFromRotation(it) } ?: return null
        return PostureDeviation.toContent(g, input.displayRotation)
    }

    companion object {
        private const val G = 9.81

        /** 회전 행렬의 셋째 행 = 위쪽(world z)을 기기 좌표로 = 중력 센서값. 별도 센서 없이 구한다. */
        fun gravityFromRotation(r: DoubleArray) = GravityVector(r[6] * G, r[7] * G, r[8] * G)
    }
}
