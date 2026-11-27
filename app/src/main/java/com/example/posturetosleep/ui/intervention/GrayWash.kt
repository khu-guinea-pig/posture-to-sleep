package com.example.posturetosleep.ui.intervention

/**
 * [시험안] 시스템 채도 대신 쓰는 "회색 막". 화면 위에 회색을 반투명하게 덮어 색을 서서히 뺀다.
 *
 * 왜: 일반 앱은 시스템 채도를 조절할 수 없다(시스템 전용 권한. Shizuku 시험 참고).
 * 휴대폰 기본 흑백 기능은 켜짐/꺼짐뿐이다. 오버레이는 점진적으로 조절할 수 있다.
 *
 * 결과 색 = (1 − a)·원래 색 + a·회색 → 원래 색의 비율이 (1 − a)로 줄어든다.
 * 진짜 흑백과 달리 밝기·대비도 회색 쪽으로 당겨진다(중간 회색: 뿌옇게, 어두운 회색: 어둡게).
 *
 * [기기 제약] 다른 앱 위 창의 불투명도가 기기 한도(보통 0.8)를 넘으면 터치가 막힌다.
 * 그래서 [maxAlpha]는 0.8이며, 색이 완전히 사라지지 않고 20%가 남는다.
 */
data class GrayWashConfig(
    val tone: GrayTone = GrayTone.DARK,
    val maxAlpha: Double = 0.8
) {
    init {
        require(maxAlpha in 0.0..1.0) { "maxAlpha must be in 0..1" }
    }
}

enum class GrayTone(val argbOpaque: Int) {
    /** 중간 회색(#808080): 색이 빠지며 뿌옇게 된다. */
    MID(0xFF808080.toInt()),
    /** 어두운 회색(#282828): 색이 빠지며 어두워진다. */
    DARK(0xFF282828.toInt())
}

object GrayWash {
    /**
     * 채도 값(1.0 = 원래 색, 0.0 = 최대 흑백, [SaturationCurve] 결과)을 회색 막 불투명도로 바꾼다.
     * 같은 곡선을 쓰므로 경계를 넘는 순간 빠르게 흐려지는 느낌이 유지된다.
     */
    fun alphaFor(saturation: Double, config: GrayWashConfig = GrayWashConfig()): Double {
        require(saturation.isFinite()) { "saturation must be finite" }
        return config.maxAlpha * (1.0 - saturation.coerceIn(0.0, 1.0))
    }
}
