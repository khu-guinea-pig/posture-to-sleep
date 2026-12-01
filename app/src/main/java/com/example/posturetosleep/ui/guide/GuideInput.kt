package com.example.posturetosleep.ui.guide

import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.ui.intervention.Judgement
import com.example.posturetosleep.ui.intervention.PostureThresholds

/**
 * 3D 자세 안내([PostureGuideView])에 넣는 입력. 순수 데이터.
 *
 * 이 컴포넌트는 그리기만 한다. 언제 보일지(예: 흑백 단계에서만), 세션·A 상태·후보 조회·개발자 모드 화면은
 * 부르는 쪽이 정한다.
 *
 * 12-01: 현재·목표 자세는 main의 화면 내용 축 중력이다. 그래서 안내는 화면 내용 방향 그대로 그린다(배경 앱과 같은 방향).
 * 예전에는 회전 행렬과 공간에 고정한 머리 방향으로 안내 화면 전체를 0/90/180/270° 돌렸는데([viewRotationDeg]),
 * 머리 방향을 고정한 뒤 돌아눕거나 다른 방향에서 목표를 저장하면 180° 뒤집혔고, 실제 개입(회전 행렬 없음)과도 달랐다.
 * 그 처리는 뺐고 두 값은 기본 0이다.
 *
 * @property current 판정에 쓴 현재 자세. [Judgement.current]를 넣으면 판정과 같은 좌표다. 없으면 목표 자세만 그린다.
 * @property target 목표 자세. [Judgement.target](후보의 대표 중력 그대로)을 넣는다.
 * @property limitDegrees 지금 목표 밖 기준(°). 주면 각도 글자에 "(전체 X° / 기준 Y°)"를 붙인다.
 * @property viewRotationDeg 안내 화면 회전(시계 방향 0/90/180/270). 12-01부터 쓰지 않는다(0).
 * @property phoneSpinDeg 캐릭터 손의 휴대폰 방향(0 = 세로, ±90 = 가로). 12-01부터 쓰지 않는다(0).
 */
data class GuideInput(
    val current: GravityVector?,
    val target: GravityVector,
    val thresholds: PostureThresholds = PostureThresholds(),
    val model: CharacterModel = CharacterModel.MAN,
    val config: GuideConfig = GuideConfig(),
    val limitDegrees: Double? = null,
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
            limitDegrees: Double? = null
        ) = GuideInput(
            current = judgement.current,
            target = judgement.target,
            thresholds = thresholds,
            model = model,
            config = config,
            limitDegrees = limitDegrees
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
    update(input.current, input.target, nowMs, input.thresholds, input.limitDegrees)
}
