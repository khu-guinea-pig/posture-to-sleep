package com.example.posturetosleep.trigger

import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.HomeState
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TriggerEvaluatorTest {

    /** 1초 틱을 흉내 낸다. 기본값은 모든 조건이 충족되는 상태다. */
    private class Sim {
        val evaluator = TriggerEvaluator()
        var nowMs = 0L
        var last = TriggerStatus()

        fun run(
            seconds: Int,
            phase: ExperimentPhase? = ExperimentPhase.INTERVENING,
            time: LocalTime = LocalTime.of(23, 30),
            home: HomeState = HomeState.HOME,
            bed: BedState = BedState.IN_BED,
            screenOn: Boolean = true,
            lux: Float? = 1f
        ): TriggerStatus {
            repeat(seconds) {
                nowMs += 1_000L
                last = evaluator.onTick(
                    TriggerInput(
                        nowMs = nowMs,
                        phase = phase,
                        localTime = time,
                        bedtime = LocalTime.of(23, 0),
                        wakeTime = LocalTime.of(7, 0),
                        home = home,
                        bed = bed,
                        screenOn = screenOn,
                        illuminanceLux = lux
                    )
                )
            }
            return last
        }
    }

    @Test
    fun notSatisfiedBeforeFiveMinutesAndSatisfiedAfter() {
        val sim = Sim()

        assertFalse(sim.run(290).satisfied)
        assertFalse(sim.run(10).satisfied) // 첫 틱은 간격이 없어서 정확히 300틱에서는 299초가 쌓인다
        assertTrue(sim.run(1).satisfied)
    }

    @Test
    fun eachConditionAloneBlocksTheTrigger() {
        fun blockedBy(block: TriggerBlock, setup: Sim.() -> TriggerStatus) {
            val sim = Sim()
            val status = sim.setup()
            assertEquals(block, status.blocked)
            assertFalse(status.satisfied)
            assertEquals(0L, status.accumulatedMs)
        }

        blockedBy(TriggerBlock.PHASE_NOT_INTERVENING) { run(400, phase = ExperimentPhase.MEASURING) }
        blockedBy(TriggerBlock.PHASE_NOT_INTERVENING) { run(400, phase = null) }
        blockedBy(TriggerBlock.OUTSIDE_WINDOW) { run(400, time = LocalTime.of(15, 0)) }
        blockedBy(TriggerBlock.NOT_HOME) { run(400, home = HomeState.AWAY) }
        blockedBy(TriggerBlock.NOT_HOME) { run(400, home = HomeState.UNKNOWN) }
        blockedBy(TriggerBlock.NOT_IN_BED) { run(400, bed = BedState.OUT_OF_BED) }
        blockedBy(TriggerBlock.NOT_IN_BED) { run(400, bed = BedState.UNKNOWN) }
        blockedBy(TriggerBlock.SCREEN_OFF) { run(400, screenOn = false) }
        blockedBy(TriggerBlock.LUX_NOT_DARK) { run(400, lux = 50f) }
        blockedBy(TriggerBlock.LUX_NOT_DARK) { run(400, lux = null) }
    }

    @Test
    fun luxExactlyAtTheThresholdIsNotDark() {
        val sim = Sim()

        assertEquals(TriggerBlock.LUX_NOT_DARK, sim.run(20, lux = 10f).blocked)
        assertNull(Sim().run(20, lux = 9f).blocked)
    }

    @Test
    fun theWindowFollowsMidnightCrossing() {
        assertNull(Sim().run(5, time = LocalTime.of(2, 0)).blocked)
        assertEquals(TriggerBlock.OUTSIDE_WINDOW, Sim().run(5, time = LocalTime.of(7, 0)).blocked)
        assertNull(Sim().run(5, time = LocalTime.of(22, 30)).blocked)
        assertEquals(TriggerBlock.OUTSIDE_WINDOW, Sim().run(5, time = LocalTime.of(22, 29)).blocked)
    }

    @Test
    fun missingSleepTimesMeanOutsideTheWindow() {
        val e = TriggerEvaluator()
        val status = e.onTick(
            TriggerInput(1_000L, ExperimentPhase.INTERVENING, LocalTime.of(23, 30), null, null,
                HomeState.HOME, BedState.IN_BED, true, 1f)
        )

        assertEquals(TriggerBlock.OUTSIDE_WINDOW, status.blocked)
    }

    // ---- 유예 ----

    @Test
    fun aShortBreakKeepsTheAccumulationAndTheBreakIsNotCounted() {
        val sim = Sim()
        sim.run(101) // 100초가 쌓임
        sim.run(20, screenOn = false)
        val resumed = sim.run(101)

        // 100초 + (복귀 첫 틱은 세지 않음) 100초
        assertEquals(200_000L, resumed.accumulatedMs)
        assertFalse(resumed.satisfied)
    }

    @Test
    fun aBreakOfExactlyThirtySecondsStillKeepsTheAccumulation() {
        val sim = Sim()
        sim.run(101)
        sim.run(30, screenOn = false)

        assertEquals(100_000L, sim.run(1).accumulatedMs)
    }

    @Test
    fun aBreakLongerThanThirtySecondsResetsToZero() {
        val sim = Sim()
        sim.run(101)

        val atReset = sim.run(31, screenOn = false)

        assertEquals(0L, atReset.accumulatedMs)
        assertEquals(0L, sim.run(1).accumulatedMs) // 다시 0부터: 복귀 첫 틱은 간격이 없음
        assertEquals(10_000L, sim.run(10).accumulatedMs)
    }

    @Test
    fun repeatedShortBreaksStillAddUpToFiveMinutes() {
        val sim = Sim()
        repeat(4) {
            sim.run(80)
            sim.run(10, screenOn = false)
        }

        assertTrue(sim.run(30).satisfied)
    }

    @Test
    fun satisfiedStaysDuringAShortBreakAndDropsAfterTheReset() {
        val sim = Sim()
        sim.run(310)
        assertTrue(sim.last.satisfied)

        assertTrue(sim.run(20, bed = BedState.OUT_OF_BED).satisfied)
        assertFalse(sim.run(15, bed = BedState.OUT_OF_BED).satisfied)
    }

    @Test
    fun anUnknownBedStateIsABreakLikeAnyOtherAndRecoversWithinTheGrace() {
        val sim = Sim()
        sim.run(101)
        sim.run(10, bed = BedState.UNKNOWN) // 센서가 잠깐 끊겨 윈도우를 다시 채우는 동안

        assertEquals(100_000L, sim.run(1).accumulatedMs)
    }

    @Test
    fun aLongUnknownBedStateNeverTriggers() {
        val sim = Sim()

        assertFalse(sim.run(1_000, bed = BedState.UNKNOWN).satisfied)
    }

    @Test
    fun aStalledTickDoesNotCountTheWholeGapAsUse() {
        val e = TriggerEvaluator()
        fun tick(ms: Long) = e.onTick(
            TriggerInput(ms, ExperimentPhase.INTERVENING, LocalTime.of(23, 30), LocalTime.of(23, 0),
                LocalTime.of(7, 0), HomeState.HOME, BedState.IN_BED, true, 1f)
        )
        tick(1_000L)
        tick(2_000L)

        assertEquals(3_000L, tick(62_000L).accumulatedMs) // 60초 멈춘 뒤에는 최대 2초만 더함
    }

    // ---- 조도 중앙값 ----

    @Test
    fun aBriefBrightSpikeDoesNotBreakTheCondition() {
        val sim = Sim()
        sim.run(20)

        repeat(4) { assertNull(sim.run(1, lux = 100f).blocked) } // 10틱 중 4개가 밝아도 중앙값은 어두움
    }

    @Test
    fun aLongerBrightPeriodBreaksTheConditionAndItRecoversAfterTheWindowClears() {
        val sim = Sim()
        sim.run(20)

        val brightTicks = (1..6).map { sim.run(1, lux = 100f).blocked }
        assertEquals(TriggerBlock.LUX_NOT_DARK, brightTicks.last())

        val darkTicks = (1..10).map { sim.run(1, lux = 1f).blocked }
        assertNull(darkTicks.last())
        assertTrue(darkTicks.any { it == TriggerBlock.LUX_NOT_DARK }) // 윈도우가 비워지는 동안은 아직 밝음
    }

    @Test
    fun theMedianOfAnEvenWindowIsTheAverageOfTheMiddleTwo() {
        val sim = Sim()
        repeat(5) { sim.run(1, lux = 5f) }
        repeat(5) { sim.run(1, lux = 15f) }

        assertEquals(10f, sim.last.medianLux)
        assertEquals(TriggerBlock.LUX_NOT_DARK, sim.last.blocked)
    }

    @Test
    fun theLuxWindowKeepsFillingWhileOtherConditionsAreUnmet() {
        val sim = Sim()
        sim.run(20, screenOn = false, lux = 50f) // 화면이 꺼진 동안 밝았던 기록
        sim.run(20, screenOn = false, lux = 1f) // 어두워진 뒤 화면은 아직 꺼져 있음

        assertEquals(1f, sim.last.medianLux)
    }
}
