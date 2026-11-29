package com.example.posturetosleep.sensing

import com.example.posturetosleep.core.BedClassifier
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.GravityBedClassifier
import com.example.posturetosleep.core.GravityVector

/** 값과 그 값을 받은 단조 시계 시각(ms). 값이 오래됐는지 판단하는 데 쓴다. */
data class Timed<T>(val value: T, val atMs: Long)

data class TickResult(
    val bed: BedState,
    /** 이번 틱에 쓸 수 있는 최신 중력 값이 있었는지. */
    val gravityFresh: Boolean,
    /** 직전 틱과의 간격(ms). 첫 틱이면 null. */
    val gapMs: Long?,
    /** 윈도우가 가득 찼을 때의 z축 평균(m/s²). 침대 규칙이 임계값과 비교하는 값이다. 덜 찼으면 null. */
    val zMean: Double? = null
)

data class SamplingStats(
    val ticks: Long = 0,
    val freshTicks: Long = 0,
    val staleTicks: Long = 0,
    val maxGapMs: Long = 0,
    /** 침대 판정용 윈도우에 모인 샘플 수(최대 [GravityBedClassifier.WINDOW]). */
    val windowFill: Int = 0
)

/**
 * 1초 틱마다 최신 중력 값을 받아 침대 판정용 윈도우(최근 10개)를 관리한다. Android API에 의존하지 않는 순수
 * 로직이라 JVM에서 테스트한다.
 *
 * 센서 값이 [staleAfterMs]보다 오래됐으면(예: CPU가 잠들어 이벤트가 끊김) 그 틱은 샘플로 쓰지 않고
 * 윈도우를 비운다. 오래된 값을 반복해서 넣으면 판정이 틀리기 때문이다.
 */
class SamplingSession(
    private val classifier: BedClassifier,
    private val windowSize: Int = GravityBedClassifier.WINDOW,
    private val staleAfterMs: Long = 2_000L
) {
    private val window = ArrayDeque<GravityVector>()
    private var lastTickAt: Long? = null
    private var stats = SamplingStats()

    fun onTick(gravity: Timed<GravityVector>?, nowMs: Long): TickResult {
        val gap = lastTickAt?.let { nowMs - it }
        lastTickAt = nowMs

        val fresh = gravity != null && nowMs - gravity.atMs <= staleAfterMs
        if (fresh) {
            window.addLast(gravity.value)
            while (window.size > windowSize) window.removeFirst()
        } else {
            window.clear()
        }

        val bed = classifier.classify(window.toList())

        stats = stats.copy(
            ticks = stats.ticks + 1,
            freshTicks = stats.freshTicks + if (fresh) 1 else 0,
            staleTicks = stats.staleTicks + if (fresh) 0 else 1,
            maxGapMs = maxOf(stats.maxGapMs, gap ?: 0L),
            windowFill = window.size
        )
        val zMean = if (window.size == windowSize) window.sumOf { it.z } / windowSize else null
        return TickResult(bed, fresh, gap, zMean)
    }

    fun stats(): SamplingStats = stats
}
