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

/** 판정에 쓴 방식. */
enum class JudgeMethod(val label: String) {
    /** 목표가 휴대폰을 세워 본(높은 베개) 자세 → 화면 회전만 보정한 중력([BodyFrame.preferContentFrame]). */
    STEEP_CONTENT("중력(세워 봄)"),
    /** 회전 행렬 + 고정한 머리 방향으로 만든 몸 기준 가상 중력([BodyFrame.virtualGravity]). */
    ROTATION_VECTOR("회전벡터"),
    /** 회전 행렬이 없거나 가상 중력을 만들 수 없을 때. 화면 회전만 보정한 중력. */
    GRAVITY("중력")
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
 * @property current 이번 판정에 실제로 쓴 현재 자세(방식에 따라 화면 회전 보정 중력 또는 몸 기준 가상 중력).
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
 *   [InterventionPresenter]가 수락(→ ACTIVE)과 재개(PAUSED → ACTIVE) 때 부른다.
 * - 판정 우선순위([judge]):
 *   1. 목표가 휴대폰을 세워 본 자세([BodyFrame.preferContentFrame]) → [JudgeMethod.STEEP_CONTENT]
 *   2. 회전 행렬과 고정한 머리 방향이 있고 가상 중력을 만들 수 있으면 → [JudgeMethod.ROTATION_VECTOR]
 *   3. 그 밖(회전 행렬이 없는 A 상태 포함) → [JudgeMethod.GRAVITY]
 *
 * [시험 가정] 후보의 대표 중력은 측정 당시 세로 화면(내용 위쪽 = 휴대폰 위쪽)에서 모은 값으로 보고, 내용 기준 좌표로
 * 그대로 쓴다. 수집 때 화면 회전이 섞였는지는 C와 확인이 필요하다.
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

    /** 목표가 없거나 입력이 쓸 수 없으면 null. */
    fun judge(input: PostureInput): Judgement? {
        val goal = target ?: return null
        val from = source ?: return null
        val content = contentGravity(input)
        if (BodyFrame.preferContentFrame(goal)) {
            return content?.let { c -> PostureDeviation.compute(c, goal, thresholds)?.let { Judgement(it, JudgeMethod.STEEP_CONTENT, from, c, goal) } }
        }
        val r = input.rotationMatrix
        val h = head
        if (r != null && h != null) {
            BodyFrame.virtualGravity(r, h)?.let { virtual ->
                PostureDeviation.compute(virtual, goal, thresholds)?.let { return Judgement(it, JudgeMethod.ROTATION_VECTOR, from, virtual, goal) }
            }
        }
        return content?.let { c -> PostureDeviation.compute(c, goal, thresholds)?.let { Judgement(it, JudgeMethod.GRAVITY, from, c, goal) } }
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
