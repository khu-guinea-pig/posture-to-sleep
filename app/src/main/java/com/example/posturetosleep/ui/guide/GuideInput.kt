package com.example.posturetosleep.ui.guide

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.ui.intervention.BodyFrame
import com.example.posturetosleep.ui.intervention.Judgement
import com.example.posturetosleep.ui.intervention.PostureThresholds
import kotlin.math.hypot

/**
 * 3D 자세 안내([PostureGuideView])에 넣는 입력. 순수 데이터.
 *
 * 이 컴포넌트는 그리기만 한다. 언제 보일지(예: 흑백 단계에서만), 세션·A 상태·후보 조회·개발자 모드 화면은
 * 부르는 쪽이 정한다.
 *
 * @property current 판정에 쓴 현재 자세. [Judgement.current]를 넣으면 판정과 같은 좌표다. 없으면 목표 자세만 그린다.
 * @property target 목표 자세. [Judgement.target](후보의 대표 중력 그대로)을 넣는다.
 * @property viewRotationDeg 안내 화면을 시계 방향으로 돌릴 각도(0/90/180/270). 사용자 눈 기준으로 바로 보이게.
 *   회전 행렬이 있으면 [GuideOrientationTracker]로 구한다.
 * @property phoneSpinDeg 캐릭터 손의 휴대폰 방향(0 = 세로, ±90 = 가로). 표시만.
 */
data class GuideInput(
    val current: GravityVector?,
    val target: GravityVector,
    val thresholds: PostureThresholds = PostureThresholds(),
    val model: CharacterModel = CharacterModel.MAN,
    val config: GuideConfig = GuideConfig(),
    val viewRotationDeg: Int = 0,
    val phoneSpinDeg: Int = 0
) {
    companion object {
        /** 판정 결과로 입력을 만든다. 좌표 변환은 하지 않는다(판정에 쓴 벡터를 그대로). */
        fun from(
            judgement: Judgement,
            thresholds: PostureThresholds = PostureThresholds(),
            model: CharacterModel = CharacterModel.MAN,
            config: GuideConfig = GuideConfig(),
            orientation: GuideOrientationTracker? = null
        ) = GuideInput(
            current = judgement.current,
            target = judgement.target,
            thresholds = thresholds,
            model = model,
            config = config,
            viewRotationDeg = orientation?.viewRotationDeg ?: 0,
            phoneSpinDeg = orientation?.phoneSpinDeg ?: 0
        )
    }
}

/**
 * [input]을 반영해 한 프레임 그린다. 매 프레임(화면 갱신마다) 불러도 된다:
 * 설정·모델·방향은 바뀐 경우에만 다시 적용된다. [nowMs]는 단조 증가 시계(SystemClock.elapsedRealtime 등).
 * 숨길 때는 [PostureGuideView.fadeOut] 후 부모에서 뗀다(떼면 Filament 엔진·모델이 해제된다).
 */
fun PostureGuideView.render(input: GuideInput, nowMs: Long) {
    if (config != input.config) applyConfig(input.config)
    setCharacter(input.model)
    setOrientation(input.viewRotationDeg, input.phoneSpinDeg)
    update(input.current, input.target, nowMs, input.thresholds)
}

/**
 * 회전 행렬과 고정한 머리 방향으로 안내 화면 회전([viewRotationDeg])과 캐릭터 휴대폰 방향([phoneSpinDeg])을 정한다.
 * 기기 시험 앱 TestRig의 방향 계산만 떼어 낸 순수 로직이다(90° 단위, 경계 근처 흔들림 방지).
 *
 * - 자동 회전을 끈 채 휴대폰을 가로로 들면 안내 전체가 90° 돌아 사용자 눈 기준으로 바로 보인다.
 * - 머리 방향이 화면과 거의 수직이면(고개를 든 채 휴대폰을 세워 봄) 하늘 방향을 위쪽으로 쓴다.
 * - 회전 행렬이나 머리 방향이 없으면 바꾸지 않는다(처음값 0).
 */
class GuideOrientationTracker {
    private val viewTurn = QuarterTurnTracker()
    private val spinTurn = QuarterTurnTracker()

    val viewRotationDeg: Int get() = viewTurn.degrees
    val phoneSpinDeg: Int get() = spinTurn.degrees

    /**
     * @param r `SensorManager.getRotationMatrixFromVector`의 3×3 행 우선 행렬(world = r · device)
     * @param head 고정한 머리 방향(world 단위 벡터, [com.example.posturetosleep.ui.intervention.PostureJudge.head])
     * @param displayRotation Surface.ROTATION_* 값(0~3)
     */
    fun update(r: DoubleArray?, head: DoubleArray?, displayRotation: Int) {
        if (r == null || head == null) return
        // world = r · device 이므로 device = rᵀ · world
        var hx = r[0] * head[0] + r[3] * head[1] + r[6] * head[2]
        var hy = r[1] * head[0] + r[4] * head[1] + r[7] * head[2]
        if (hypot(hx, hy) < MIN_IN_SCREEN) {
            val ux = r[6]
            val uy = r[7]
            if (hypot(ux, uy) < MIN_IN_SCREEN) return
            hx = ux
            hy = uy
        }
        spinTurn.update(PostureGuideMath.screenAngle(hx, hy))
        val up = BodyFrame.contentUp(displayRotation)
        val right = BodyFrame.contentRight(displayRotation)
        viewTurn.update(PostureGuideMath.screenAngle(hx * right[0] + hy * right[1], hx * up[0] + hy * up[1]))
    }

    fun reset() {
        viewTurn.reset()
        spinTurn.reset()
    }

    private companion object {
        /** 화면 안 성분이 이보다 작으면 그 방향을 믿지 않는다. */
        const val MIN_IN_SCREEN = 0.5
    }
}
