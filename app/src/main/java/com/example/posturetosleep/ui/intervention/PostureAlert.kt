package com.example.posturetosleep.ui.intervention

/** 자세 이탈 알림 단계. */
enum class AlertLevel {
    /** 목표 자세 안. */
    NONE,
    /** 경고: 주황 테두리(선택: 중간 회색 막). 기본 좌우 15°·위아래 30°부터. */
    WARNING,
    /** 흑백: 휴대폰 기본 흑백(켜짐/꺼짐). 기본 좌우 20°·위아래 40°부터. */
    GRAYSCALE
}

/**
 * [시험안] 2026-11-27 결정: 점진적 흑백(회색 막) 대신 단계식.
 * - 경고 경계: [PostureDeviation] 비율 1.0 (좌우 15°, 위아래 30°)
 * - 흑백 경계: 비율 20/15 (좌우 20°, 위아래 40°)
 * - 올라갈 때는 [onDelayMs] 동안 계속 넘어야 바뀐다(순간 흔들림으로 흑백이 깜빡이지 않게).
 * - 내려갈 때는 경계 × 해제 비율 밑으로 와야 바로 바뀐다(경계 근처 깜빡임 방지).
 */
data class AlertConfig(
    val warningRatio: Double = 1.0,
    val grayscaleRatio: Double = 20.0 / 15.0,
    /** 경고 해제 = 경고 경계 × 이 값 (좌우 약 11°). */
    val warningRelease: Double = 0.75,
    /** 흑백 해제 = 흑백 경계 × 이 값 (좌우 18°). */
    val grayscaleRelease: Double = 0.9,
    val onDelayMs: Long = 500L,
    /** [선택] 경고 구간(15~20°)에 덮는 중간 회색 막의 최대 불투명도. 흑백 경계에 가까울수록 진해진다. */
    val midWashMaxAlpha: Double = 0.5,
    /**
     * [시험값, 11-29] 한 단계에 올라가면 최소 이 시간은 유지한다. 자세를 바꾸는 도중 잠깐 경계를 넘었다 돌아와
     * 흑백이 1초도 안 돼 켜졌다 꺼지는 깜빡임을 막는다(기기 시험 로그 11-29 01:27:50, 01:28:05).
     */
    val minHoldMs: Long = 1_000L
) {
    init {
        require(warningRatio > 0 && grayscaleRatio > warningRatio) { "grayscaleRatio must be > warningRatio" }
        require(warningRelease in 0.0..1.0 && grayscaleRelease in 0.0..1.0) { "release must be in 0..1" }
        require(onDelayMs >= 0) { "onDelayMs must be >= 0" }
        require(minHoldMs >= 0) { "minHoldMs must be >= 0" }
        require(midWashMaxAlpha in 0.0..1.0) { "midWashMaxAlpha must be in 0..1" }
    }
}

/** 단계 판정기. 순수 로직이며 시각은 단조 증가 시계(ms)를 넣는다. */
class PostureAlertTracker(val config: AlertConfig = AlertConfig()) {
    var level: AlertLevel = AlertLevel.NONE
        private set
    private var pending: AlertLevel? = null
    private var pendingSinceMs = 0L
    /** 지금 단계로 올라간 시각(최소 유지 시간 계산용). */
    private var levelSinceMs = 0L

    /**
     * @param ratio [PostureDeviation.Result.ratio]. null이면 단계를 바꾸지 않는다.
     * @return 이번 호출 후의 단계
     */
    fun update(ratio: Double?, nowMs: Long): AlertLevel {
        if (ratio == null || !ratio.isFinite()) return level
        val raw = rawLevel(ratio)
        when {
            raw > level -> {
                if (pending != raw) {
                    // 더 높은 단계로 가는 중이면 처음 넘은 시각부터 잰다.
                    if (pending == null || raw < pending!!) pendingSinceMs = nowMs
                    pending = raw
                }
                if (nowMs - pendingSinceMs >= config.onDelayMs) {
                    level = raw
                    levelSinceMs = nowMs
                    pending = null
                }
            }
            raw < level -> {
                // 올라간 지 [AlertConfig.minHoldMs]가 지나기 전에는 내려가지 않는다(깜빡임 방지).
                if (nowMs - levelSinceMs >= config.minHoldMs) {
                    level = raw
                    levelSinceMs = nowMs
                }
                pending = null
            }
            else -> pending = null
        }
        return level
    }

    fun reset() {
        level = AlertLevel.NONE
        pending = null
    }

    /** 현재 단계를 기준으로 해제 비율을 적용한 "지금 있어야 할 단계". */
    private fun rawLevel(ratio: Double): AlertLevel {
        val grayOn = if (level == AlertLevel.GRAYSCALE) config.grayscaleRatio * config.grayscaleRelease else config.grayscaleRatio
        val warnOn = if (level >= AlertLevel.WARNING) config.warningRatio * config.warningRelease else config.warningRatio
        return when {
            ratio > grayOn -> AlertLevel.GRAYSCALE
            ratio > warnOn -> AlertLevel.WARNING
            else -> AlertLevel.NONE
        }
    }

    /**
     * [선택] 경고 구간 중간 회색 막 불투명도. 경고 경계에서 0, 흑백 경계에서 [AlertConfig.midWashMaxAlpha].
     * 흑백 단계에서는 0(기본 흑백이 대신한다).
     */
    fun midWashAlpha(ratio: Double?): Double {
        if (ratio == null || level != AlertLevel.WARNING) return 0.0
        val t = (ratio - config.warningRatio) / (config.grayscaleRatio - config.warningRatio)
        return config.midWashMaxAlpha * t.coerceIn(0.0, 1.0)
    }
}
