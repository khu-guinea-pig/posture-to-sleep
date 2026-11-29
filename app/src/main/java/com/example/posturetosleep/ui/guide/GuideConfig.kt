package com.example.posturetosleep.ui.guide

/**
 * [시험값] 3D 자세 안내 설정. 한곳에서 바꿀 수 있게 모았다.
 *
 * 표시 조건은 기존 단계식 알림을 따른다: [com.example.posturetosleep.ui.intervention.AlertLevel.GRAYSCALE]일 때
 * 보여 주고, 흑백이 꺼질 때 함께 끈다(흑백 경계 좌우 20°·위아래 40°, 해제는 좌우 18°).
 */
data class GuideConfig(
    /** 캐릭터 불투명도(최종 값). 다른 앱 위 창에서는 창 불투명도(최대 0.8)를 넘을 수 없다. */
    val characterAlpha: Float = 0.8f, // 11-28: 흰 화면에서 비쳐 보여 0.75 → 0.8(창 한도)
    /** 캐릭터 크기 배율. 1 = 기본. */
    val characterScale: Float = 1f,
    /** 화살표 최대 불투명도(최종 값). 다른 앱 위 창에서는 최대 0.8로 보인다. */
    val arrowMaxAlpha: Float = 1f,
    /** 화살표 크기 배율. */
    val arrowScale: Float = 1f,
    /** 화살표 반복 주기(ms). */
    val arrowPeriodMs: Long = 1_000L,
    /** 화살표가 한 주기 동안 움직이는 거리(dp). */
    val arrowTravelDp: Float = 14f, // 11-28 피드백: 25dp는 둥둥 떠다니는 느낌이라 줄임
    /** 현재 자세 흔들림을 줄이는 지수 이동 평균의 시간 상수(ms). */
    val smoothingMs: Double = 250.0,
    /** 다른 축으로 화살표를 바꾸려면 기준 대비 이 배수 이상 더 벗어나야 한다. */
    val axisSwitchRatio: Double = 1.25,
    /** 이보다 작은 각도 차이는 방향을 안내하지 않는다(°). */
    val deadbandDegrees: Double = 3.0,
    /**
     * 자세 변화 애니메이션(A 방식): 캐릭터 하나가 현재 자세 → 목표 자세로 움직이는 장면을 반복한다.
     * 끄면 캐릭터는 목표 자세에 멈춰 있고 화살표만 [arrowPeriodMs] 주기로 움직인다.
     */
    val animate: Boolean = true,
    /** 애니메이션: 현재 → 목표로 움직이는 시간(ms). 화살표도 이 시간 동안 같은 박자로 흐른다. */
    val animMoveMs: Long = 2_000L,
    /** 애니메이션: 목표 자세에서 멈춰 보여 주는 시간(ms). 이 동안 화살표는 쉰다. */
    val animHoldMs: Long = 700L,
    /**
     * 안내 뒤의 은은한 어두운 그림자(가운데 불투명도, 가장자리로 갈수록 0). 흰 화면에서 캐릭터·문구가 묻히지 않게.
     * 오버레이는 아래 화면 색을 읽을 수 없으므로 항상 깐다(어두운 화면에서는 거의 티가 나지 않음).
     */
    // 11-28 피드백: 처음 0.45는 네이버 같은 흰 화면에서 약했고, 0.8(창 한도)은 너무 진해 거부감 → 원래보다 살짝 진한 0.55.
    val backdropAlpha: Float = 0.55f,
    /** 안내가 나타날 때 서서히 보이는 시간(ms). */
    val fadeInMs: Long = 600L,
    /** 안내가 사라질 때 서서히 사라지는 시간(ms). */
    val fadeOutMs: Long = 400L,
    /** 목표 방향선(현재 가슴 방향 → 목표 가슴 방향, 호 끝에 화살촉)을 보일지. */
    val showDial: Boolean = true,
    /**
     * 몸 옆에 따로 떠 있는 교정 화살표(이전 방식)를 보일지. 11-28 피드백(헷갈림)으로 기본 끔:
     * 방향선의 호가 화살촉을 달고 같은 정보를 보여 준다.
     */
    val showSideArrow: Boolean = false,
    /**
     * 안내 자체 제목·보조 문구([TITLE]·[SUBTITLE])를 보일지. 기본 표시(다른 앱 위 안내·시험 화면은 지금과 같음).
     * 앱 안 1단계 개입 화면은 화면 제목이 따로 있어 끈다(최종 시각 보정). 각도 글자는 계속 보인다.
     */
    val showTitle: Boolean = true
) {
    init {
        require(animMoveMs > 0 && animHoldMs >= 0) { "animation times must be positive" }
        require(characterAlpha in 0f..1f && arrowMaxAlpha in 0f..1f) { "alpha must be in 0..1" }
        require(characterScale > 0f && arrowScale > 0f) { "scale must be > 0" }
        require(arrowPeriodMs > 0) { "arrowPeriodMs must be > 0" }
        require(axisSwitchRatio >= 1.0) { "axisSwitchRatio must be >= 1" }
    }

    companion object {
        const val TITLE = "화면 속 자세를 따라 해주세요"
        /** 11-28 사용자 제안: 휴대폰이 아니라 몸의 자세를 바꾸라는 취지. */
        const val SUBTITLE = "자세의 방향을 조정해 주세요"
    }
}
