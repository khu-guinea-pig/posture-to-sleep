package com.example.posturetosleep.ui.dev

import com.example.posturetosleep.core.AppState
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.core.TargetPosture
import com.example.posturetosleep.trigger.TriggerBlock
import com.example.posturetosleep.trigger.TriggerStatus
import com.example.posturetosleep.ui.intervention.EffectState
import com.example.posturetosleep.ui.intervention.PostureZone
import com.example.posturetosleep.ui.intervention.ZoneStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DebugStatusFormatTest {
    @Test
    fun appStateShowsPhaseSessionAndTargetKindWithoutIds() {
        val s = AppState(ExperimentPhase.INTERVENING, HomeState.HOME, BedState.IN_BED, null, false, SessionState.ACTIVE, "secret-session",
            TargetPosture("secret-candidate", GravityVector(0.0, 0.0, 1.0), isExplicit = false))
        assertEquals("단계 INTERVENING · 세션 ACTIVE · 집 HOME · 침대 IN_BED · 목표 자동 선택", DebugStatusFormat.appState(s))
    }

    @Test
    fun triggerShowsServiceStateAccumulationAndBlock() {
        assertEquals("수집 서비스 꺼짐", DebugStatusFormat.trigger(false, TriggerStatus()))
        assertEquals("미충족 (42s / 300s) · 집 안이 아님",
            DebugStatusFormat.trigger(true, TriggerStatus(false, 42_000, TriggerBlock.NOT_HOME, 3f)))
        assertEquals("충족 (300s / 300s)", DebugStatusFormat.trigger(true, TriggerStatus(true, 300_000, null, 3f)))
    }

    @Test
    fun zoneText() {
        assertNull(DebugStatusFormat.zone(EffectState.OFF))
        assertEquals("목표 안(컬러·모서리 가림) · 판단함 · 최근 윈도우 샘플 10개",
            DebugStatusFormat.zone(EffectState(true, PostureZone.WITHIN, 3.0, samples = 10, status = ZoneStatus.JUDGED)))
        assertEquals("판단 전 · 처음 윈도우 수집 중 · 최근 윈도우 샘플 4개",
            DebugStatusFormat.zone(EffectState(true, null, null, samples = 4)))
    }
}
