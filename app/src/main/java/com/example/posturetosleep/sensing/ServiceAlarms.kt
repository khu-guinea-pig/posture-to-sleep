package com.example.posturetosleep.sensing

import android.app.AlarmManager
import android.app.Application
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.data.sync.SyncScheduler
import com.example.posturetosleep.recording.ServiceSchedule
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 수집 서비스를 취침 30분 전에 켜고 기상 시각에 끄는 알람(AlarmManager)을 예약한다. 계산은 순수 로직인
 * [ServiceSchedule]이 하고, 여기서는 알람 등록과 서비스 시작·중지만 한다.
 *
 * - 시작 알람: [ServiceAlarmReceiver]가 받아 서비스를 시작하고 다음 날 알람을 다시 예약한다.
 * - 종료 알람: 알람이 시작한 서비스일 때만 멈춘다(수동 시작은 멈추지 않는다).
 * - 알람은 재부팅하면 지워지므로 부팅·앱 업데이트 때 [sync]로 다시 건다.
 *
 * 정확한 알람(`setExactAndAllowWhileIdle`)이 울리면 백그라운드에서도 포그라운드 서비스를 시작할 수 있다.
 * 정확한 알람 권한이 없으면 근사 알람으로 대체하는데, 이 경우 백그라운드 시작이 거부될 수 있어 로그를 남긴다.
 */
object ServiceAlarms {
    const val ACTION_START = "com.example.posturetosleep.action.SERVICE_ALARM_START"
    const val ACTION_END = "com.example.posturetosleep.action.SERVICE_ALARM_END"

    private const val REQUEST_START = 1
    private const val REQUEST_END = 2

    /** 알람이 아주 조금 일찍 울려도 같은 구간으로 판단하도록 알람 처리 때 더하는 여유(초). */
    const val ALARM_TOLERANCE_SECONDS = 2L

    private val mutex = Mutex()

    /** 예약된 시각(epoch ms)과 정확한 알람 여부. 예약이 없으면 null이다. */
    data class Scheduled(val startAtMs: Long?, val endAtMs: Long?, val exact: Boolean)

    /**
     * 설정과 실험 단계를 읽어 알람을 다시 예약한다. 같은 PendingIntent는 덮어쓰므로 여러 번 불러도 알람은
     * 시작·종료 하나씩만 남는다.
     *
     * @param startIfInWindow 지금이 구간 안이고 시작 조건이 맞으면 서비스를 바로 시작한다.
     * @param now 기준 시각. 알람 수신 때는 [ALARM_TOLERANCE_SECONDS]를 더해 넘긴다.
     */
    suspend fun sync(
        context: Context,
        startIfInWindow: Boolean,
        reason: String,
        now: LocalDateTime = LocalDateTime.now()
    ) = mutex.withLock {
        val app = context.applicationContext
        val settings = createLocalSettingsStore(app).settings.first()
        val bedtime = settings.targetBedtime
        val wakeTime = settings.wakeTime
        val alarmManager = app.getSystemService(AlarmManager::class.java)

        if (bedtime == null || wakeTime == null) {
            alarmManager.cancel(pendingIntent(app, ACTION_START, REQUEST_START))
            alarmManager.cancel(pendingIntent(app, ACTION_END, REQUEST_END))
            AlarmStateStore.saveScheduled(app, null, null, false)
            Log.i(CollectionService.TAG, "서비스 알람 해제($reason): 취침·기상 시각 없음")
            return@withLock
        }

        val startAt = ServiceSchedule.nextStartAlarm(now, bedtime)
        val endAt = ServiceSchedule.nextEnd(now, wakeTime)
        val startExact = schedule(app, alarmManager, ACTION_START, REQUEST_START, startAt)
        val endExact = schedule(app, alarmManager, ACTION_END, REQUEST_END, endAt)
        AlarmStateStore.saveScheduled(app, millis(startAt), millis(endAt), startExact && endExact)
        Log.i(CollectionService.TAG, "서비스 알람 예약($reason): 시작 $startAt, 종료 $endAt, " +
            "${if (startExact && endExact) "정확" else "근사"}")

        val inWindow = ServiceSchedule.contains(now, bedtime, wakeTime)
        when {
            inWindow && startIfInWindow -> {
                val phase = AppDatabase.getInstance(app).phaseCacheDao().get()?.phase
                if (ServiceSchedule.canStart(settings.participantId, bedtime, wakeTime, phase)) {
                    startService(app, reason)
                } else {
                    Log.i(CollectionService.TAG, "서비스 시작 안 함($reason): 참여자 ID=${settings.participantId != null}, 단계=$phase")
                }
            }
            // 설정이 바뀌어 지금이 구간 밖이 되면 알람이 시작한 서비스는 멈춘다
            !inWindow -> stopAutoStarted(app, reason)
            else -> Unit
        }
    }

    /** 종료 알람 처리: 알람이 시작한 서비스일 때만 멈춘다. */
    fun stopAutoStarted(context: Context, reason: String) {
        if (!AlarmStateStore.isAutoStarted(context)) return
        Log.i(CollectionService.TAG, "알람이 시작한 서비스 중지($reason)")
        CollectionService.stop(context)
        SyncScheduler.syncNow(context) // 기상 시각에 쌓인 샘플을 바로 한 번 올린다
    }

    /**
     * 앱 프로세스가 시작될 때부터 설정·단계가 바뀔 때마다 알람을 다시 예약한다. 지금이 구간 안이고 시작 조건이
     * 맞으면 서비스도 바로 켠다. 알람이 지워졌거나 서비스가 죽은 날에도 앱을 열면 수집이 복구되게 하려는
     * 것이다. 이미 수집 중이면 서비스 시작은 아무 일도 하지 않는다.
     */
    fun observeChanges(app: Application, scope: CoroutineScope) {
        scope.launch {
            val settings = createLocalSettingsStore(app).settings
                .map { Triple(it.participantId, it.targetBedtime, it.wakeTime) }
                .distinctUntilChanged()
            val phase = AppDatabase.getInstance(app).phaseCacheDao().observe()
                .map { it?.phase }
                .distinctUntilChanged()
            var first = true
            combine(settings, phase) { s, p -> s to p }.collect {
                val reason = if (first) "앱 시작" else "설정 변경"
                first = false
                try {
                    sync(app, startIfInWindow = true, reason = reason)
                } catch (e: Exception) {
                    Log.w(CollectionService.TAG, "서비스 알람 예약 실패: ${e.javaClass.simpleName}")
                }
            }
        }
    }

    fun scheduled(context: Context): Scheduled = AlarmStateStore.scheduled(context)

    fun canScheduleExact(context: Context): Boolean =
        context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms()

    private fun startService(app: Context, reason: String) {
        try {
            CollectionService.start(app, auto = true)
            Log.i(CollectionService.TAG, "알람 방식으로 서비스 시작($reason)")
        } catch (e: Exception) {
            // 근사 알람 등 예외가 적용되지 않는 경로에서는 백그라운드 포그라운드 서비스 시작이 거부될 수 있다.
            Log.w(CollectionService.TAG, "서비스 시작 거부($reason): ${e.javaClass.simpleName}")
        }
    }

    /** 알람을 건다. 정확한 알람을 걸 수 있으면 true, 근사 알람으로 대체했으면 false. */
    private fun schedule(
        app: Context,
        alarmManager: AlarmManager,
        action: String,
        requestCode: Int,
        at: LocalDateTime
    ): Boolean {
        val pending = pendingIntent(app, action, requestCode)
        val triggerAt = millis(at)
        if (alarmManager.canScheduleExactAlarms()) {
            try {
                alarmManager.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
                return true
            } catch (e: SecurityException) {
                // 확인 직후 권한이 회수된 경우
                Log.w(CollectionService.TAG, "정확한 알람 거부: 근사 알람으로 대체")
            }
        } else {
            Log.w(CollectionService.TAG, "정확한 알람 권한 없음: 근사 알람으로 대체(시작이 늦거나 거부될 수 있음)")
        }
        alarmManager.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, triggerAt, pending)
        return false
    }

    private fun pendingIntent(app: Context, action: String, requestCode: Int): PendingIntent =
        PendingIntent.getBroadcast(
            app,
            requestCode,
            Intent(app, ServiceAlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

    private fun millis(at: LocalDateTime): Long = at.atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
}

/** 알람 예약 결과와 "알람이 시작한 서비스" 표시를 프로세스가 죽어도 남도록 SharedPreferences에 둔다. */
object AlarmStateStore {
    private const val NAME = "service_alarms"
    private const val START_AT = "start_at_ms"
    private const val END_AT = "end_at_ms"
    private const val EXACT = "exact"
    private const val AUTO_STARTED = "auto_started"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(NAME, Context.MODE_PRIVATE)

    fun saveScheduled(context: Context, startAtMs: Long?, endAtMs: Long?, exact: Boolean) {
        prefs(context).edit().apply {
            if (startAtMs == null) remove(START_AT) else putLong(START_AT, startAtMs)
            if (endAtMs == null) remove(END_AT) else putLong(END_AT, endAtMs)
            putBoolean(EXACT, exact)
        }.apply()
    }

    fun scheduled(context: Context): ServiceAlarms.Scheduled {
        val p = prefs(context)
        return ServiceAlarms.Scheduled(
            startAtMs = if (p.contains(START_AT)) p.getLong(START_AT, 0) else null,
            endAtMs = if (p.contains(END_AT)) p.getLong(END_AT, 0) else null,
            exact = p.getBoolean(EXACT, false)
        )
    }

    fun isAutoStarted(context: Context): Boolean = prefs(context).getBoolean(AUTO_STARTED, false)

    fun setAutoStarted(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(AUTO_STARTED, value).apply()
    }
}
