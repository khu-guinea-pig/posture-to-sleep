package com.example.posturetosleep.ui.candidate

import com.example.posturetosleep.core.ExperimentPhase
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CandidateReadyRulesTest {
    @Test
    fun notifiesOnceWhenInterveningWithoutExplicitSelection() {
        assertTrue(CandidateReadyRules.shouldNotify(ExperimentPhase.INTERVENING, hasExplicitSelection = false, alreadyNotified = false))
        assertFalse(CandidateReadyRules.shouldNotify(ExperimentPhase.INTERVENING, hasExplicitSelection = false, alreadyNotified = true))
        assertFalse(CandidateReadyRules.shouldNotify(ExperimentPhase.INTERVENING, hasExplicitSelection = true, alreadyNotified = false))
    }

    @Test
    fun noNoticeBeforeAnalysisFinishesOrWhenFailed() {
        for (phase in listOf(null, ExperimentPhase.MEASURING, ExperimentPhase.ANALYZING, ExperimentPhase.FAILED)) {
            assertFalse(CandidateReadyRules.shouldNotify(phase, hasExplicitSelection = false, alreadyNotified = false))
            assertFalse(CandidateReadyRules.showHomeCard(phase, hasExplicitSelection = false))
        }
    }

    @Test
    fun homeCardUntilParticipantPicks() {
        assertTrue(CandidateReadyRules.showHomeCard(ExperimentPhase.INTERVENING, hasExplicitSelection = false))
        assertFalse(CandidateReadyRules.showHomeCard(ExperimentPhase.INTERVENING, hasExplicitSelection = true))
    }
}
