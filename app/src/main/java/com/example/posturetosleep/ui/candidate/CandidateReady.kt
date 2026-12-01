package com.example.posturetosleep.ui.candidate

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.posturetosleep.R
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.data.ExperimentApiException
import com.example.posturetosleep.data.SupabaseConfig
import com.example.posturetosleep.data.SupabaseExperimentApi
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.ui.MainActivity
import com.example.posturetosleep.ui.onboarding.LocalOnboardingStore
import com.example.posturetosleep.ui.onboarding.SharedUiPrefs
import com.example.posturetosleep.ui.onboarding.UiPrefs
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

/**
 * 자세 후보 준비 안내(B). 7일 측정·분석이 끝나 서버 단계가 INTERVENING이 됐는데 참여자가 아직 직접 고른 자세가 없으면
 * "자세 후보가 준비됐어요" 알림을 한 번 보낸다. 누르면 후보 목록으로 간다.
 *
 * - 판단은 서버 단계(`getExperiment`)와 서버의 확정 선택(`selected_candidate_id`, 직접 선택은 RPC를 거치므로 서버에 남는다)으로 한다.
 * - A·C 파일과 Manifest는 건드리지 않는다. main에 이미 있는 WorkManager 의존성으로 B 전용 주기 작업을 둔다.
 * - 선택하지 않아도 main은 US-08 첫 후보를 자동으로 쓰므로, 이 알림은 고를 기회를 알려 주는 용도다.
 */
object CandidateReadyRules {
    /** 알림을 보낼지. 이미 보냈거나 직접 선택이 있으면 보내지 않는다. */
    fun shouldNotify(phase: ExperimentPhase?, hasExplicitSelection: Boolean, alreadyNotified: Boolean): Boolean =
        phase == ExperimentPhase.INTERVENING && !hasExplicitSelection && !alreadyNotified

    /** 홈에 "후보가 준비됐어요" 카드를 보일지. */
    fun showHomeCard(phase: ExperimentPhase?, hasExplicitSelection: Boolean): Boolean =
        phase == ExperimentPhase.INTERVENING && !hasExplicitSelection
}

object CandidateReadyNotifier {
    private const val TAG = "PTS-B"
    private const val WORK_NAME = "candidate-ready-check"
    private const val CHANNEL_ID = "candidate_ready"
    private const val NOTIFICATION_ID = 2101
    private const val KEY_NOTIFIED = "candidate_ready_notified"
    /** 알림을 누르면 MainActivity가 후보 목록을 연다. */
    const val EXTRA_OPEN_CANDIDATES = "open_candidates"
    const val CHECK_INTERVAL_HOURS = 3L

    /** 앱이 열릴 때마다 불러도 된다(이미 예약돼 있으면 그대로 둔다). 재부팅 뒤에도 WorkManager가 이어 간다. */
    fun schedule(context: Context) {
        if (!SupabaseConfig.fromBuildConfig().isConfigured) return
        val request = PeriodicWorkRequestBuilder<CandidateReadyWorker>(CHECK_INTERVAL_HOURS, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancel(context: Context) {
        WorkManager.getInstance(context.applicationContext).cancelUniqueWork(WORK_NAME)
    }

    fun prefs(context: Context): UiPrefs = SharedUiPrefs(context, LocalOnboardingStore.PREFS_NAME)

    /** 알림을 띄운다(권한이 없으면 띄우지 않고 false). 개발자 메뉴의 미리 보기도 이것을 쓴다. */
    fun show(context: Context): Boolean {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            app.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return false
        val manager = app.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL_ID, "자세 후보 안내", NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            app, NOTIFICATION_ID,
            Intent(app, MainActivity::class.java)
                .putExtra(EXTRA_OPEN_CANDIDATES, true)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val notification = android.app.Notification.Builder(app, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentTitle("자세 후보가 준비됐어요")
            .setContentText("7일 동안의 자세를 분석했어요. 목표 자세를 골라 주세요.")
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        manager.notify(NOTIFICATION_ID, notification)
        return true
    }

    /** 한 번 확인한다. 보냈거나 더 확인할 필요가 없으면(직접 선택함) 주기 작업을 멈춘다. */
    suspend fun checkOnce(context: Context) {
        val app = context.applicationContext
        val config = SupabaseConfig.fromBuildConfig()
        if (!config.isConfigured) return
        val id = createLocalSettingsStore(app).settings.first().participantId ?: return
        val snapshot = try {
            SupabaseExperimentApi(config).getExperiment(id)
        } catch (e: ExperimentApiException) {
            Log.i(TAG, "후보 준비 확인: 서버 조회 실패(${e.javaClass.simpleName})")
            return
        }
        val prefs = prefs(app)
        val explicit = snapshot.selectedCandidateId != null
        val notified = prefs.getString(KEY_NOTIFIED) == "1"
        if (CandidateReadyRules.shouldNotify(snapshot.phase, explicit, notified)) {
            if (show(app)) {
                prefs.putString(KEY_NOTIFIED, "1")
                Log.i(TAG, "후보 준비 알림 보냄")
                cancel(app)
            }
        } else if (explicit || notified) {
            cancel(app)
        }
    }
}

/** [CandidateReadyNotifier.checkOnce]를 주기적으로 부르는 B 전용 작업. */
class CandidateReadyWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        CandidateReadyNotifier.checkOnce(applicationContext)
        return Result.success()
    }
}
