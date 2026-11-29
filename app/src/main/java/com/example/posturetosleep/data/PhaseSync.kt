package com.example.posturetosleep.data

import android.content.Context
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.data.local.PhaseCacheDao
import com.example.posturetosleep.data.local.PhaseCacheEntity
import com.example.posturetosleep.data.local.UtcTime
import com.example.posturetosleep.data.local.createLocalSettingsStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first

/**
 * 서버의 실험 단계를 가져와 로컬 `phase_cache`를 갱신한다.
 *
 * 성공하면 캐시를 덮어쓰고, 실패·오프라인·미설정이면 캐시를 그대로 둔다(개입은 캐시가 `INTERVENING`일 때만
 * 허용). 단계 전환은 서버가 소유하므로 앱은 날짜 같은 값으로 단계를 계산하거나 바꾸지 않는다.
 */
class PhaseSync(
    private val api: ExperimentApi,
    private val cache: PhaseCacheDao,
    private val now: () -> String = UtcTime::now
) {
    /** 캐시를 갱신했으면 true. 서버 호출 실패는 예외 없이 false이고 캐시는 그대로다. */
    suspend fun refresh(participantId: String): Boolean {
        val snapshot = try {
            api.getExperiment(participantId)
        } catch (e: ExperimentApiException) {
            return false
        }
        if (snapshot.participantId != participantId) return false
        cache.upsert(
            PhaseCacheEntity(
                participantId = snapshot.participantId,
                phase = snapshot.phase,
                phaseUpdatedAt = snapshot.phaseUpdatedAt,
                analysisRetryCount = snapshot.analysisRetryCount,
                analysisLastError = snapshot.analysisLastError,
                analysisLastAttemptAt = snapshot.analysisLastAttemptAt,
                cachedAt = now()
            )
        )
        return true
    }

    companion object {
        /** 서비스가 도는 동안의 갱신 주기. 단계는 분석이 끝날 때만 바뀌므로 자주 부를 필요가 없다. */
        const val PERIOD_MS = 30 * 60 * 1000L

        /** 앱 시작 때처럼 한 번만 갱신한다. 서버 설정·참여자 ID가 없으면 아무것도 하지 않는다. */
        suspend fun refreshOnce(context: Context): Boolean {
            val (sync, id) = create(context) ?: return false
            return sync.refresh(id)
        }

        /** 서비스가 도는 동안 바로 한 번, 이후 [PERIOD_MS]마다 갱신한다. 코루틴이 취소될 때까지 돈다. */
        suspend fun refreshPeriodically(context: Context) {
            while (true) {
                refreshOnce(context)
                delay(PERIOD_MS)
            }
        }

        private suspend fun create(context: Context): Pair<PhaseSync, String>? {
            val config = SupabaseConfig.fromBuildConfig()
            if (!config.isConfigured) return null
            val id = createLocalSettingsStore(context).settings.first().participantId ?: return null
            return PhaseSync(SupabaseExperimentApi(config), AppDatabase.getInstance(context).phaseCacheDao()) to id
        }
    }
}
