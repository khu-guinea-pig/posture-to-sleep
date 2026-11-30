package com.example.posturetosleep.data.sync

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.CoroutineWorker
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.posturetosleep.data.SupabaseConfig
import com.example.posturetosleep.data.SupabaseExperimentApi
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.data.local.createLocalSettingsStore
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * 로컬 샘플·이벤트를 서버로 올리는 작업. 실제 일은 [SyncEngine]이 하고, 여기서는 의존성을 연결하고 결과를
 * WorkManager 결과로 바꾼다. 서버 주소·키가 없는 빌드면 요청 없이 바로 성공으로 끝난다.
 *
 * 실패(`FAILED`)는 [androidx.work.ListenableWorker.Result.retry]로 돌려 WorkManager의 지수 백오프에 맡긴다.
 */
class SyncWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val config = SupabaseConfig.fromBuildConfig()
        if (!config.isConfigured) return Result.success()
        val db = AppDatabase.getInstance(applicationContext)
        val engine = SyncEngine(
            api = SupabaseExperimentApi(config),
            store = RoomSyncStore(db.sensorSampleDao(), db.eventDao()),
            settings = { createLocalSettingsStore(applicationContext).settings.first() },
            isConfigured = { config.isConfigured },
            log = { Log.i(TAG, it) }
        )
        return when (engine.run()) {
            SyncOutcome.FAILED -> Result.retry()
            SyncOutcome.DONE, SyncOutcome.NOT_CONFIGURED -> Result.success()
        }
    }

    companion object {
        const val TAG = "SyncWorker"
    }
}

/** [SyncWorker] 예약. 네트워크가 연결됐을 때만 돌고, 실패하면 지수 백오프로 다시 시도한다. */
object SyncScheduler {
    const val PERIODIC_NAME = "sync_periodic"
    const val ONE_TIME_NAME = "sync_now"
    const val PERIOD_HOURS = 3L
    private const val BACKOFF_MINUTES = 15L

    private val constraints = Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()

    /** 3시간마다 도는 작업을 등록한다. 같은 이름이 이미 있으면 그대로 둔다(앱을 열 때마다 불러도 중복되지 않는다). */
    fun schedulePeriodic(context: Context) {
        val request = PeriodicWorkRequestBuilder<SyncWorker>(PERIOD_HOURS, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(PERIODIC_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    /** 즉시 한 번 실행한다(기상 시각 종료 알람, 디버그 버튼). 이미 대기 중인 즉시 작업이 있으면 그것을 쓴다. */
    fun syncNow(context: Context, policy: ExistingWorkPolicy = ExistingWorkPolicy.KEEP) {
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, BACKOFF_MINUTES, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(ONE_TIME_NAME, policy, request)
    }
}
