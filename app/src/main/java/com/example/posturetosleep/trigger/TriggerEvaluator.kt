package com.example.posturetosleep.trigger

import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.recording.SleepWindow
import java.time.LocalTime

/** 이번 틱에 트리거 조건이 충족되지 않은 이유(가장 먼저 걸린 하나). 디버그 화면과 로그에서 쓴다. */
enum class TriggerBlock(val label: String) {
    PHASE_NOT_INTERVENING("실험 단계가 개입이 아님"),
    OUTSIDE_WINDOW("취침 구간 밖(또는 취침·기상 시각 없음)"),
    NOT_HOME("집 안이 아님"),
    NOT_IN_BED("침대 판정이 IN_BED가 아님"),
    SCREEN_OFF("화면 꺼짐"),
    LUX_NOT_DARK("조도 중앙값이 기준 이상이거나 조도 값 없음")
}

data class TriggerInput(
    /** 단조 증가 시계(ms). */
    val nowMs: Long,
    val phase: ExperimentPhase?,
    val localTime: LocalTime,
    val bedtime: LocalTime?,
    val wakeTime: LocalTime?,
    val home: HomeState,
    /** 히스테리시스를 거친 확정 침대 상태. */
    val bed: BedState,
    val screenOn: Boolean,
    /** 이번 틱의 최신 조도. 센서가 없거나 아직 값을 받지 못했으면 null. */
    val illuminanceLux: Float?
)

data class TriggerStatus(
    val satisfied: Boolean = false,
    /** 조건이 충족된 채로 누적된 시간(ms). 깨져 있던 시간은 세지 않는다. */
    val accumulatedMs: Long = 0L,
    /** 이번 틱에 조건이 깨진 이유. 충족이면 null. */
    val blocked: TriggerBlock? = null,
    val medianLux: Float? = null
)

/**
 * 개입 시작 조건(`triggerSatisfied`)을 1초 틱마다 계산한다. Android에 의존하지 않는 순수 로직이다.
 *
 * 한 틱의 조건은 모두 만족해야 한다: 실험 단계 개입, 취침 30분 전 ~ 기상 시각, 집 안(`HOME`), 침대 판정
 * `IN_BED`, 화면 켜짐, 최근 10틱 조도 중앙값이 10 lux 미만. 침대 판정이 `UNKNOWN`이면(센서가 끊겼거나 막 시작해
 * 윈도우가 차지 않았을 때) 충족하지 않은 것으로 본다.
 *
 * 충족한 시간이 [requiredMs](5분) 쌓이면 트리거가 충족된다. 조건이 깨져도 [graceMs](30초) 안에 돌아오면 쌓은 시간을
 * 유지한 채 이어서 세고(깨져 있던 시간은 세지 않는다), 30초를 넘기면 0부터 다시 센다. 조도는 한 틱 값 대신 중앙값을
 * 써서 손으로 잠깐 가리는 정도의 변화에 흔들리지 않게 한다. 세션이 `IDLE`인지, 목표 자세가 있는지는 세션 상태
 * 머신이 따로 확인한다.
 */
class TriggerEvaluator(
    private val requiredMs: Long = REQUIRED_MS,
    private val graceMs: Long = GRACE_MS,
    private val luxWindowSize: Int = LUX_WINDOW_TICKS,
    private val luxThreshold: Float = LUX_THRESHOLD
) {
    private val luxWindow = ArrayDeque<Float>()
    private var lastTickMs: Long? = null
    private var lastMetMs: Long? = null
    private var previousMet = false
    private var accumulatedMs = 0L

    fun onTick(input: TriggerInput): TriggerStatus {
        val now = input.nowMs
        val delta = lastTickMs?.let { (now - it).coerceIn(0L, MAX_COUNTED_DELTA_MS) } ?: 0L
        lastTickMs = now

        input.illuminanceLux?.let {
            luxWindow.addLast(it)
            while (luxWindow.size > luxWindowSize) luxWindow.removeFirst()
        }
        val median = median(luxWindow)

        val blocked = firstBlock(input, median)
        if (blocked == null) {
            // 직전 틱도 충족이었을 때만 시간을 더한다. 깨졌다 돌아온 첫 틱의 간격은 세지 않는다.
            if (previousMet) accumulatedMs += delta
            lastMetMs = now
            previousMet = true
        } else {
            previousMet = false
            val lastMet = lastMetMs
            if (lastMet == null || now - lastMet > graceMs) accumulatedMs = 0L
        }
        return TriggerStatus(accumulatedMs >= requiredMs, accumulatedMs, blocked, median)
    }

    private fun firstBlock(input: TriggerInput, median: Float?): TriggerBlock? {
        if (input.phase != ExperimentPhase.INTERVENING) return TriggerBlock.PHASE_NOT_INTERVENING
        val bedtime = input.bedtime
        val wake = input.wakeTime
        if (bedtime == null || wake == null || !SleepWindow.contains(input.localTime, bedtime, wake)) {
            return TriggerBlock.OUTSIDE_WINDOW
        }
        if (input.home != HomeState.HOME) return TriggerBlock.NOT_HOME
        if (input.bed != BedState.IN_BED) return TriggerBlock.NOT_IN_BED
        if (!input.screenOn) return TriggerBlock.SCREEN_OFF
        if (median == null || median >= luxThreshold) return TriggerBlock.LUX_NOT_DARK
        return null
    }

    private fun median(values: Collection<Float>): Float? {
        if (values.isEmpty()) return null
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2f
    }

    companion object {
        const val REQUIRED_MS = 5 * 60_000L
        const val GRACE_MS = 30_000L
        const val LUX_WINDOW_TICKS = 10
        const val LUX_THRESHOLD = 10f

        /** 틱이 오래 멈췄다 돌아왔을 때 그 공백을 사용 시간으로 세지 않기 위한 한 번에 더할 수 있는 최대 간격. */
        private const val MAX_COUNTED_DELTA_MS = 2_000L
    }
}
