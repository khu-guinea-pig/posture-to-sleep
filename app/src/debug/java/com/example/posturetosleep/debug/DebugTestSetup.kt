package com.example.posturetosleep.debug

import android.content.Context
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.data.local.PhaseCacheEntity
import com.example.posturetosleep.data.local.UtcTime
import com.example.posturetosleep.data.local.createLocalSettingsStore
import java.time.LocalTime

/**
 * 폰에서 샘플 저장을 시험할 때 필요한 값(참여자 ID, 취침·기상 시각, 실험 단계)을 채우는 debug 전용 도구.
 * 정식 앱에서는 온보딩과 서버 단계 조회가 이 값을 채운다.
 */
object DebugTestSetup {
    private const val TEST_PARTICIPANT = "debug-p1"

    /** 참여자 ID를 넣고, 지금 시각이 취침 구간(취침 30분 전 ~ 기상)에 들어오도록 시각을 잡고, 단계를 측정으로 둔다. */
    suspend fun applyTestSettings(context: Context) {
        val now = LocalTime.now().withSecond(0).withNano(0)
        createLocalSettingsStore(context).update {
            it.copy(
                participantId = TEST_PARTICIPANT,
                // 취침 10분 뒤 -> 구간 시작은 20분 전이라 지금이 구간 안. 기상은 3시간 뒤.
                targetBedtime = now.plusMinutes(10),
                wakeTime = now.plusHours(3)
            )
        }
        setPhase(context, ExperimentPhase.MEASURING)
    }

    /** 실험 단계의 로컬 캐시를 직접 바꾼다. null이면 캐시를 지운다(단계를 모르는 상태). */
    suspend fun setPhase(context: Context, phase: ExperimentPhase?) {
        val dao = AppDatabase.getInstance(context).phaseCacheDao()
        if (phase == null) {
            dao.clear()
        } else {
            dao.upsert(
                PhaseCacheEntity(
                    participantId = TEST_PARTICIPANT,
                    phase = phase,
                    phaseUpdatedAt = null,
                    analysisRetryCount = 0,
                    analysisLastError = null,
                    analysisLastAttemptAt = null,
                    cachedAt = UtcTime.now()
                )
            )
        }
    }

    /** 측정 -> 개입 -> 단계 없음 순으로 돌린다. */
    suspend fun cyclePhase(context: Context) {
        val current = AppDatabase.getInstance(context).phaseCacheDao().get()?.phase
        setPhase(
            context,
            when (current) {
                ExperimentPhase.MEASURING -> ExperimentPhase.INTERVENING
                ExperimentPhase.INTERVENING -> null
                else -> ExperimentPhase.MEASURING
            }
        )
    }

    /** 저장된 샘플·이벤트를 포함해 Room의 모든 테이블을 비운다(DataStore 설정은 그대로). */
    suspend fun clearDb(context: Context) {
        AppDatabase.getInstance(context).clearAllTablesSuspending()
    }

    private suspend fun AppDatabase.clearAllTablesSuspending() {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { clearAllTables() }
    }
}
