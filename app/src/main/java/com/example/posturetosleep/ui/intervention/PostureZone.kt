package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import kotlin.math.acos
import kotlin.math.sqrt

/**
 * 지금 자세가 목표 자세 안인지 밖인지(11-30 개입 방식 변경).
 * - [OUTSIDE]: 목표에서 벗어남 → 강한 개입(휴대폰 흑백 + 3D 자세 안내)
 * - [WITHIN]: 목표 자세 → 약한 개입(컬러 화면 + 네 모서리 가림)
 * 처음 윈도우 동안은 판단하지 않는다(영역 = null, "판단 전").
 */
enum class PostureZone { OUTSIDE, WITHIN }

/**
 * [개발자 모드 전용 조절] 판단 윈도우 길이(ms). null이면 [ZoneConfig] 기본값(2초).
 * 개발자 흐름 시험의 슬라이더가 바꾸고 기기에 저장한다(디버그 빌드에서만 메뉴가 보인다).
 */
object ZoneWindowSetting {
    @Volatile var overrideMs: Long? = null
    const val MIN_MS = 2_000L
    const val MAX_MS = 10_000L
}

/**
 * [개발자 모드 전용 조절] 목표 밖 기준 각도와 히스테리시스(12-01 실기기 피드백).
 * 기본은 20°(12-01, 팀 논의 필요), 돌아올 때 기준 = 목표 밖 기준 − [HYSTERESIS_GAP_DEGREES]°(main 설계와 같은 5° 차이).
 * 히스테리시스를 끄면 기준 근처에서 1초마다 목표 안/밖이 바뀌어(흑백·가림·안내·단계 기록 반복) 기본으로 켠다.
 * 개발자 흐름 시험에서 15°/20°/25°/30°와 히스테리시스 켬·끔을 골라 시험한다(디버그 빌드에서는 실제 개입에도 같은 값).
 * 저장·불러오기는 [ZoneWindowStore](디버그 빌드에서만 불러온다).
 */
object ZoneThresholdSetting {
    /** 고를 수 있는 목표 밖 기준(°). */
    val CHOICES = listOf(15.0, 20.0, 25.0, 30.0)
    /** 히스테리시스를 켰을 때 돌아올 때 기준 = 목표 밖 기준 − 이 값. */
    const val HYSTERESIS_GAP_DEGREES = 5.0

    /** null이면 기본값([ZoneConfig.DEFAULT_OUTSIDE_DEGREES]). */
    @Volatile var outsideDegrees: Double? = null
    @Volatile var hysteresis: Boolean = true

    /** 개발자 조절값이 기본(20°, 히스테리시스 켬)과 다르게 정해져 있으면 true. */
    val isOverridden: Boolean get() = outsideDegrees != null || !hysteresis

    /** 지금 설정의 (목표 밖 기준, 돌아올 때 기준). */
    fun thresholds(): Pair<Double, Double> {
        val out = outsideDegrees ?: ZoneConfig.DEFAULT_OUTSIDE_DEGREES
        return out to if (hysteresis) out - HYSTERESIS_GAP_DEGREES else out
    }

    /** 화면 표시용 설명. 예: "15° 초과 → 밖 · 15° 이하 → 안". */
    fun label(): String {
        val (out, back) = thresholds()
        return if (out == back) "${deg(out)}° 초과 → 밖 · ${deg(back)}° 이하 → 안"
        else "${deg(out)}° 초과 → 밖 · 밖에서는 ${deg(back)}° 이하 → 안"
    }

    private fun deg(v: Double) = if (v % 1.0 == 0.0) v.toInt().toString() else v.toString()
}

/**
 * 자세 판단 설정(11-30: 최근 N초 이동평균, 1초마다 다시 계산. 10초는 지연이 커서 줄임. 12-01 사용자 결정: 기본 3초).
 *
 * 기준(12-01): [enterOutsideDegrees](20°)를 넘으면 목표 밖, 목표 밖에서는 [returnWithinDegrees](15°) 이하로 돌아와야 목표 안.
 * 판정 각도는 main 그대로 화면 내용 축 중력의 최근 윈도우 평균과 목표 사이의 전체 각도 하나다(좌우·위아래 따로 보지 않음).
 * 개발자 모드에서 15°/20°/25°/30°·히스테리시스 켬/끔을 시험한다([ZoneThresholdSetting]).
 */
data class ZoneConfig(
    /** 이 각도를 넘으면 목표 밖(흑백 + 3D 안내). */
    val enterOutsideDegrees: Double = DEFAULT_OUTSIDE_DEGREES,
    /** 목표 밖에서 이 각도 이하로 돌아오면 목표 안(컬러 + 모서리 가림). 기본은 [enterOutsideDegrees] − 5°. */
    val returnWithinDegrees: Double = enterOutsideDegrees - ZoneThresholdSetting.HYSTERESIS_GAP_DEGREES,
    /** 평균 대상 윈도우(시간 기준). 항상 최근 [windowMs]. 11-30: 10초 → 2초(사용자 실기기 선택). */
    val windowMs: Long = DEFAULT_WINDOW_MS,
    /** 판단 주기. 1초마다 최근 윈도우 이동평균을 다시 계산한다. */
    val decisionIntervalMs: Long = 1_000L,
    /** 수집을 시작한 뒤 이 시간이 지나야 첫 평균을 낸다(처음 윈도우 길이만큼은 수집만). */
    val warmupMs: Long = windowMs,
    /**
     * [제안] 최근 윈도우 안에 이보다 적은 샘플이 있으면 판단하지 않고 지금 상태를 유지한다.
     * 일반 경로의 입력(`AppState.gravity`)은 A가 1초마다 갱신하므로 정상이면 초당 1개 → 윈도우 초 수의 절반 이상.
     */
    val minSamples: Int = ((windowMs / 1_000L + 1) / 2).toInt().coerceAtLeast(2),
    /** [제안] 가장 최근 샘플이 이보다 오래됐으면(센서 끊김) 판단하지 않고 지금 상태를 유지한다. */
    val maxSampleAgeMs: Long = 3_000L
) {
    init {
        require(enterOutsideDegrees > 0 && returnWithinDegrees > 0) { "thresholds must be > 0" }
        require(returnWithinDegrees <= enterOutsideDegrees) { "returnWithinDegrees must be <= enterOutsideDegrees" }
        require(windowMs > 0 && decisionIntervalMs > 0 && warmupMs >= 0) { "durations must be positive" }
        require(minSamples >= 1) { "minSamples must be >= 1" }
        require(maxSampleAgeMs > 0) { "maxSampleAgeMs must be > 0" }
    }

    companion object {
        /** 12-01 사용자 결정 3초: A가 1초마다 주는 값 3개를 평균(2초는 2개뿐이라 손떨림이 그대로 반영됨). */
        const val DEFAULT_WINDOW_MS = 3_000L
        /**
         * 목표 밖 기준 기본값. 12-01 실기기 시험(유지 중 흔들림 약 6°, 의도적 이탈 25° 이상)으로 사용자가 15° → 20°로 정함
         * (돌아올 때 15°). 팀은 15°로 합의했었으므로 팀 논의 필요.
         */
        const val DEFAULT_OUTSIDE_DEGREES = 20.0

        /** 윈도우 길이만 바꾼 설정(처음 수집 시간·최소 샘플 수도 같이 맞춘다). */
        fun forWindow(windowMs: Long) = ZoneConfig(windowMs = windowMs)
    }
}

/**
 * 최근 [ZoneConfig.windowMs] 동안 실제로 들어온 중력 샘플(시간 기준). 순수 로직이며 시각은 단조 증가 시계(ms).
 * 타이머 횟수가 아니라 새 센서값이 들어올 때만 넣고([add]), 받은 시각으로 오래된 것을 버린다.
 * 값은 화면 내용 축 중력([com.example.posturetosleep.core.ContentAxes])을 단위벡터로 바꿔 보관한다(후보의 대표 벡터도 같은 축을 정규화한 값).
 */
class GravityWindow(var windowMs: Long = ZoneConfig.DEFAULT_WINDOW_MS) {
    private class Sample(val atMs: Long, val x: Double, val y: Double, val z: Double)

    private val samples = ArrayDeque<Sample>()

    val size: Int get() = samples.size
    /** 가장 최근 샘플 시각. 없으면 null. */
    val newestAtMs: Long? get() = samples.lastOrNull()?.atMs

    /** 새 샘플을 넣는다. null·0 벡터·NaN이면 넣지 않고 false. */
    fun add(gravity: GravityVector?, nowMs: Long): Boolean {
        val g = gravity ?: return false
        val n = sqrt(g.x * g.x + g.y * g.y + g.z * g.z)
        if (!n.isFinite() || n < MIN_MAGNITUDE) return false
        samples.addLast(Sample(nowMs, g.x / n, g.y / n, g.z / n))
        return true
    }

    /** [nowMs] 기준 최근 [windowMs]보다 오래된 샘플을 버린다. */
    fun dropOld(nowMs: Long) {
        while (samples.isNotEmpty()) {
            val age = nowMs - samples.first().atMs
            if (age > windowMs || age < 0) samples.removeFirst() else break
        }
    }

    /** 윈도우 평균 방향(단위벡터). 비었거나 방향이 상쇄되면 null. */
    fun mean(): GravityVector? {
        if (samples.isEmpty()) return null
        var x = 0.0; var y = 0.0; var z = 0.0
        for (s in samples) { x += s.x; y += s.y; z += s.z }
        val n = sqrt(x * x + y * y + z * z)
        if (n < MIN_MAGNITUDE) return null
        return GravityVector(x / n, y / n, z / n)
    }

    /** 평균 방향에서 가장 많이 벗어난 샘플까지의 각도(°, 표시용). 비었으면 null. */
    fun spreadDegrees(): Double? {
        val m = mean() ?: return null
        return samples.maxOf { Math.toDegrees(acos((it.x * m.x + it.y * m.y + it.z * m.z).coerceIn(-1.0, 1.0))) }
    }

    fun clear() = samples.clear()

    private companion object {
        const val MIN_MAGNITUDE = 1e-6
    }
}

/** 이번 판단을 하지 못했거나 한 이유. */
enum class ZoneStatus(val label: String) {
    /** 최근 윈도우 이동평균으로 판단했다. */
    JUDGED("판단함"),
    /** 처음 윈도우(또는 끊긴 뒤 다시 모으는 10초): 수집만. */
    WARMING_UP("처음 윈도우 수집 중"),
    /** 최근 윈도우 샘플이 너무 적다. 지금 상태 유지. */
    TOO_FEW_SAMPLES("샘플 부족(상태 유지)"),
    /** 가장 최근 샘플이 오래됐다(센서 끊김). 지금 상태 유지. */
    STALE("센서값 끊김(상태 유지)"),
    /** 목표 자세가 없다. */
    NO_TARGET("목표 없음")
}

/** 한 번의 판단 결과(화면·개발자 표시용). */
data class ZoneReading(
    /** 지금 영역. 처음 윈도우가 지나기 전(한 번도 판단하지 않음)이면 null. */
    val zone: PostureZone?,
    /** 최근 윈도우 이동평균과 목표 사이 각도(°). 이번에 판단하지 못했으면 null. */
    val angleDegrees: Double?,
    /** 윈도우 흩어짐(°, 표시용). */
    val spreadDegrees: Double?,
    val samples: Int,
    val status: ZoneStatus
)

/**
 * 자세 영역 판단기(이동평균). 순수 로직이며 시각은 단조 증가 시계(ms)를 넣는다.
 *
 * - 새 센서값이 들어올 때마다 [update]의 `sample`로 넣는다(시각과 함께, 최근 윈도우만 보관).
 * - 수집 시작 후 [ZoneConfig.warmupMs](윈도우 길이) 동안은 판단하지 않는다.
 * - 그 뒤로는 [ZoneConfig.decisionIntervalMs](1초)마다 최근 윈도우 샘플만으로 평균을 다시 내 목표와 비교한다.
 *   윈도우마다 한 번 내는 고정 구간 평균이 아니다. 순간값으로는 판단하지 않는다.
 * - 기준: 20° 초과 → 목표 밖, 목표 밖에서는 [ZoneConfig.returnWithinDegrees](기본 15°) 이하로 와야 목표 안.
 * - 데이터 부족·끊김: 판단하지 않고 지금 영역을 유지한다. 윈도우가 완전히 비면(윈도우 넘게 샘플 없음) 다시
 *   10초를 모은 뒤 판단한다(그동안도 마지막 영역 유지).
 */
class PostureZoneTracker(config: ZoneConfig = ZoneConfig()) {
    var config: ZoneConfig = config
        private set
    val window = GravityWindow(config.windowMs)

    /** [개발자 모드] 윈도우 길이를 바꾼다. 바뀌면 처음부터 다시 모은다(마지막 영역은 유지). */
    fun setWindowMs(ms: Long) {
        if (ms == config.windowMs) return
        config = ZoneConfig.forWindow(ms).copy(
            enterOutsideDegrees = config.enterOutsideDegrees,
            returnWithinDegrees = config.returnWithinDegrees
        )
        window.windowMs = ms
        clearWindow()
    }

    /** [개발자 모드] 기준 각도를 바꾼다. 윈도우는 그대로 두고 다음 판단부터 새 기준을 쓴다. */
    fun setThresholds(outsideDegrees: Double, returnDegrees: Double) {
        if (outsideDegrees == config.enterOutsideDegrees && returnDegrees == config.returnWithinDegrees) return
        config = config.copy(enterOutsideDegrees = outsideDegrees, returnWithinDegrees = returnDegrees)
    }

    var zone: PostureZone? = null
        private set
    /** 이번 수집을 시작한 시각(첫 샘플). 수집 중이 아니면 null. */
    private var collectingSinceMs: Long? = null
    private var lastDecisionMs: Long? = null
    var last: ZoneReading = ZoneReading(null, null, null, 0, ZoneStatus.WARMING_UP)
        private set

    /**
     * @param sample 이번에 새로 들어온 센서값. 새 값이 없으면 null(같은 값을 다시 넣지 않는다).
     * @param target 후보의 대표 중력(크기 무관).
     */
    fun update(sample: GravityVector?, target: GravityVector?, nowMs: Long): ZoneReading {
        if (window.add(sample, nowMs) && collectingSinceMs == null) collectingSinceMs = nowMs
        window.dropOld(nowMs)
        if (window.size == 0) collectingSinceMs = null // 윈도우 넘게 끊김: 다시 윈도우만큼 모은다
        val decided = lastDecisionMs
        if (decided != null && nowMs - decided < config.decisionIntervalMs) {
            last = last.copy(samples = window.size)
            return last
        }
        lastDecisionMs = nowMs
        last = decide(target, nowMs)
        return last
    }

    private fun decide(target: GravityVector?, nowMs: Long): ZoneReading {
        val since = collectingSinceMs
        val status = when {
            target == null -> ZoneStatus.NO_TARGET
            since == null || nowMs - since < config.warmupMs -> ZoneStatus.WARMING_UP
            (window.newestAtMs?.let { nowMs - it } ?: Long.MAX_VALUE) > config.maxSampleAgeMs -> ZoneStatus.STALE
            window.size < config.minSamples -> ZoneStatus.TOO_FEW_SAMPLES
            else -> ZoneStatus.JUDGED
        }
        if (status != ZoneStatus.JUDGED) return ZoneReading(zone, null, null, window.size, status)
        val mean = window.mean()
        val angle = mean?.let { PostureAngle.degreesBetween(it, target!!) }
            ?: return ZoneReading(zone, null, null, window.size, ZoneStatus.TOO_FEW_SAMPLES)
        zone = next(zone, angle)
        return ZoneReading(zone, angle, window.spreadDegrees(), window.size, ZoneStatus.JUDGED)
    }

    /** 기준 비교(히스테리시스가 있으면 밖에서는 돌아올 때 기준). 부동소수 오차로 정확히 기준값인 각도가 반대로 판정되지 않게 아주 작은 여유를 둔다. */
    private fun next(current: PostureZone?, angle: Double): PostureZone = when (current) {
        PostureZone.OUTSIDE -> if (angle <= config.returnWithinDegrees + EPS) PostureZone.WITHIN else PostureZone.OUTSIDE
        else -> if (angle > config.enterOutsideDegrees + EPS) PostureZone.OUTSIDE else PostureZone.WITHIN
    }

    /** 처음 상태(판단 전, 빈 윈도우). 새 세션·재개·목표 변경 때 부른다. */
    fun reset() {
        window.clear()
        zone = null
        collectingSinceMs = null
        lastDecisionMs = null
        last = ZoneReading(null, null, null, 0, ZoneStatus.WARMING_UP)
    }

    /** 화면이 꺼지거나 켜질 때: 윈도우를 비우고 다시 윈도우만큼를 모은다. 그동안 마지막 영역은 유지한다. */
    fun clearWindow() {
        window.clear()
        collectingSinceMs = null
        lastDecisionMs = null
        last = ZoneReading(zone, null, null, 0, ZoneStatus.WARMING_UP)
    }

    private companion object {
        const val EPS = 1e-6
    }
}
