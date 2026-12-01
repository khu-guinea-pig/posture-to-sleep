package com.example.posturetosleep.ui.intervention

import com.example.posturetosleep.core.GravityVector
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin

/** 이동평균(시간 기준), 1초마다 판단, 처음 윈도우 수집만, 히스테리시스 15°/10°. 10초 윈도우로 시험(기본은 3초). */
class PostureZoneTest {
    private val goal = GravityVector(0.0, 0.0, -9.81)

    private fun tilt(deg: Double): GravityVector {
        val r = Math.toRadians(deg)
        return GravityVector(9.81 * sin(r), 0.0, -9.81 * cos(r))
    }

    /** [from]부터 [periodMs]마다 [g]를 새 샘플로 넣고 매 200ms 틱도 돌린다. 끝 시각을 돌려준다. */
    private fun PostureZoneTracker.run(g: GravityVector?, from: Long, durationMs: Long, periodMs: Long = 1_000): Long {
        var t = from
        while (t < from + durationMs) {
            val isSampleTick = (t - from) % periodMs == 0L
            update(if (isSampleTick) g else null, goal, t)
            t += 200
        }
        return t
    }

    // ---- 윈도우 ----

    @Test fun windowIsTimeBasedNotCountBased() {
        val w = GravityWindow(10_000)
        for (t in 0..20) w.add(goal, t * 1_000L)
        w.dropOld(20_000)
        assertEquals(11, w.size) // 10초~20초(경계 포함) 샘플만
        // 같은 10초라도 센서가 빠르면 샘플이 더 많다(타이머 횟수가 아니라 실제 샘플)
        val fast = GravityWindow(10_000)
        for (t in 0..100) fast.add(goal, t * 200L)
        fast.dropOld(20_000)
        assertEquals(51, fast.size)
    }

    @Test fun nullAndZeroAreSkipped() {
        val w = GravityWindow()
        assertFalse(w.add(null, 0))
        assertFalse(w.add(GravityVector(0.0, 0.0, 0.0), 0))
        assertFalse(w.add(GravityVector(Double.NaN, 0.0, 1.0), 0))
        assertEquals(0, w.size)
        assertNull(w.mean())
    }

    @Test fun meanIsUnitDirectionAndSpreadIsMaxDeviation() {
        val w = GravityWindow()
        w.add(GravityVector(1.0, 0.0, 0.0), 0)
        w.add(GravityVector(0.0, 5.0, 0.0), 1_000)
        val m = w.mean()!!
        assertEquals(Math.sqrt(0.5), m.x, 1e-9)
        assertEquals(Math.sqrt(0.5), m.y, 1e-9)
        assertEquals(45.0, w.spreadDegrees()!!, 1e-9)
    }

    // ---- 처음 10초 ----

    @Test fun firstTenSecondsOnlyCollect() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        z.run(goal, 0, 9_800)
        assertNull(z.zone)
        assertEquals(ZoneStatus.WARMING_UP, z.last.status)
        z.update(goal, goal, 10_000) // 10초가 지나면 첫 평균
        assertEquals(PostureZone.WITHIN, z.zone)
        assertEquals(ZoneStatus.JUDGED, z.last.status)
    }

    // ---- 1초마다 이동평균 ----

    @Test fun reevaluatesEverySecondFromLastTenSeconds() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        var t = z.run(goal, 0, 10_200)           // 0~10초 목표 자세 → 목표 안
        assertEquals(PostureZone.WITHIN, z.zone)
        // 이제 40°로 옮긴다. 10초 고정 구간이면 10초 뒤에야 바뀌지만, 이동평균은 평균이 15°를 넘는 순간 바뀐다.
        var switchedAt: Long? = null
        while (t < 30_000) {
            z.update(if ((t / 200) % 5 == 0L) tilt(40.0) else null, goal, t)
            if (switchedAt == null && z.zone == PostureZone.OUTSIDE) switchedAt = t
            t += 200
        }
        assertTrue(switchedAt!! < 10_200 + 10_000)   // 다음 10초 경계를 기다리지 않는다
        assertTrue(switchedAt > 10_200 + 1_000)       // 순간값(한 샘플)으로 바꾸지 않는다
    }

    @Test fun decisionRunsAtMostOncePerSecond() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        z.run(goal, 0, 10_200)
        val before = z.last
        z.update(tilt(90.0), goal, 10_400) // 판단 사이(1초 안): 샘플은 쌓이지만 판단은 그대로
        assertEquals(before.zone, z.zone)
        assertEquals(before.angleDegrees, z.last.angleDegrees)
    }

    // ---- 히스테리시스 ----

    @Test fun defaultIsTwentyOutFifteenBack() {
        val c = ZoneConfig()
        assertEquals(20.0, c.enterOutsideDegrees, 0.0)   // 12-01 사용자 결정(팀 논의 필요)
        assertEquals(15.0, c.returnWithinDegrees, 0.0)   // 기준 − 5°
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        var t = z.run(tilt(18.0), 0, 10_200)
        assertEquals(PostureZone.WITHIN, z.zone)          // 18° ≤ 20°
        t = z.run(tilt(25.0), t, 12_000)
        assertEquals(PostureZone.OUTSIDE, z.zone)         // 25° > 20°
        t = z.run(tilt(17.0), t, 12_000)
        assertEquals(PostureZone.OUTSIDE, z.zone)         // 밖에서는 15° 이하로 와야 안
        z.run(tilt(13.0), t, 12_000)
        assertEquals(PostureZone.WITHIN, z.zone)
    }

    @Test fun noFlappingNearBoundaryWithDefaultHysteresis() {
        // 평균 각도가 15° 근처에서 ±2° 흔들려도 한 번 밖으로 나간 뒤에는 10° 이하가 되기 전까지 바뀌지 않는다.
        val z = PostureZoneTracker(ZoneConfig.forWindow(2_000))
        var t = 0L
        var changes = 0
        var last: PostureZone? = null
        repeat(60) { i ->
            z.update(tilt(if (i % 2 == 0) 17.0 else 13.0), goal, t)
            if (z.zone != last) { if (last != null) changes++; last = z.zone }
            t += 1_000
        }
        assertTrue(changes <= 1)
    }

    @Test fun hysteresisWhenReturnIsLower() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        z.setThresholds(15.0, 10.0)
        var t = z.run(tilt(20.0), 0, 10_200)
        assertEquals(PostureZone.OUTSIDE, z.zone)
        t = z.run(tilt(12.0), t, 12_000)
        assertEquals(PostureZone.OUTSIDE, z.zone)         // 밖에서는 10° 이하로 와야 안
        z.run(tilt(8.0), t, 12_000)
        assertEquals(PostureZone.WITHIN, z.zone)
    }

    @Test fun twentyDegreeThreshold() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        z.setThresholds(20.0, 20.0)
        val t = z.run(tilt(18.0), 0, 10_200)
        assertEquals(PostureZone.WITHIN, z.zone)          // 18° ≤ 20°
        z.run(tilt(25.0), t, 12_000)
        assertEquals(PostureZone.OUTSIDE, z.zone)
    }

    @Test fun windowChangeKeepsThresholds() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        z.setThresholds(20.0, 15.0)
        z.setWindowMs(4_000)
        assertEquals(20.0, z.config.enterOutsideDegrees, 0.0)
        assertEquals(15.0, z.config.returnWithinDegrees, 0.0)
        assertEquals(4_000L, z.config.windowMs)
    }

    @Test fun thresholdSettingLabelsAndPairs() {
        assertEquals(listOf(15.0, 20.0, 25.0, 30.0), ZoneThresholdSetting.CHOICES)
        try {
            assertEquals(20.0 to 15.0, ZoneThresholdSetting.thresholds())
            assertFalse(ZoneThresholdSetting.isOverridden)
            ZoneThresholdSetting.outsideDegrees = 25.0
            assertEquals(25.0 to 20.0, ZoneThresholdSetting.thresholds())
            assertEquals("25° 초과 → 밖 · 밖에서는 20° 이하 → 안", ZoneThresholdSetting.label())
            ZoneThresholdSetting.hysteresis = false
            assertEquals(25.0 to 25.0, ZoneThresholdSetting.thresholds())
            assertEquals("25° 초과 → 밖 · 25° 이하 → 안", ZoneThresholdSetting.label())
        } finally {
            ZoneThresholdSetting.outsideDegrees = null
            ZoneThresholdSetting.hysteresis = true
        }
        assertEquals("20° 초과 → 밖 · 밖에서는 15° 이하 → 안", ZoneThresholdSetting.label())
    }

    @Test fun thirtyDegreeThreshold() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        z.setThresholds(30.0, 25.0)
        val t = z.run(tilt(28.0), 0, 10_200)
        assertEquals(PostureZone.WITHIN, z.zone)
        z.run(tilt(32.0), t, 12_000)
        assertEquals(PostureZone.OUTSIDE, z.zone)
    }

    @Test fun exactlyFifteenStaysWithin() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        z.run(tilt(15.0), 0, 10_200)
        assertEquals(PostureZone.WITHIN, z.zone)
    }

    // ---- 데이터 부족·끊김 ----

    @Test fun tooFewSamplesDoesNotJudge() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        // 센서가 4초에 한 번만 온다: 10초 동안 샘플 3개 → 5개 미만이라 판단하지 않는다(효과도 걸지 않음).
        z.run(tilt(40.0), 0, 12_000, periodMs = 4_000)
        assertEquals(ZoneStatus.TOO_FEW_SAMPLES, z.last.status)
        assertNull(z.zone)
    }

    @Test fun staleSensorHoldsZoneThenRewarmsAfterGap() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        var t = z.run(goal, 0, 10_200)
        t = z.run(null, t, 4_000)                         // 4초 끊김
        assertEquals(ZoneStatus.STALE, z.last.status)
        assertEquals(PostureZone.WITHIN, z.zone)
        t = z.run(null, t, 8_000)                         // 10초 넘게 끊겨 윈도우가 빔
        t = z.run(tilt(40.0), t, 9_000)                   // 다시 10초를 모으는 동안은 판단하지 않음
        assertEquals(ZoneStatus.WARMING_UP, z.last.status)
        assertEquals(PostureZone.WITHIN, z.zone)
        z.run(tilt(40.0), t, 2_000)
        assertEquals(PostureZone.OUTSIDE, z.zone)
    }

    @Test fun noTargetMeansNoDecision() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        var t = 0L
        while (t < 15_000) { z.update(goal, null, t); t += 1_000 }
        assertNull(z.zone)
        assertEquals(ZoneStatus.NO_TARGET, z.last.status)
    }

    @Test fun resetAndClearWindow() {
        val z = PostureZoneTracker(ZoneConfig.forWindow(10_000))
        z.run(goal, 0, 10_200)
        z.clearWindow()
        assertEquals(PostureZone.WITHIN, z.zone)          // 화면 꺼짐·켜짐: 영역 유지, 다시 수집
        assertEquals(ZoneStatus.WARMING_UP, z.last.status)
        z.reset()
        assertNull(z.zone)
        assertEquals(0, z.window.size)
    }
}
