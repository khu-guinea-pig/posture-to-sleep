package com.example.posturetosleep.sensing

import android.app.AlarmManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import java.time.LocalDateTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 서비스 시작·종료 알람을 받는다([ServiceAlarms]).
 *
 * - 시작 알람: 조건이 맞으면 서비스를 시작하고 다음 날 알람을 다시 건다.
 * - 종료 알람: 알람이 시작한 서비스만 멈추고 다음 날 알람을 다시 건다.
 * - 정확한 알람 권한이 허용되었을 때, 시스템 시각·시간대가 바뀌었을 때도 알람을 다시 건다.
 *   (알람은 벽시계 기준이라 시각이 바뀌면 의도한 시각에서 어긋난다)
 */
class ServiceAlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        // 알람이 조금 일찍 울려도 같은 구간으로 판단하도록 여유를 더한다
        val alarmNow = { LocalDateTime.now().plusSeconds(ServiceAlarms.ALARM_TOLERANCE_SECONDS) }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                when (action) {
                    ServiceAlarms.ACTION_START ->
                        ServiceAlarms.sync(context, startIfInWindow = true, reason = "시작 알람", now = alarmNow())
                    ServiceAlarms.ACTION_END -> {
                        ServiceAlarms.stopAutoStarted(context, "종료 알람")
                        ServiceAlarms.sync(context, startIfInWindow = false, reason = "종료 알람", now = alarmNow())
                    }
                    AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED,
                    Intent.ACTION_TIME_CHANGED,
                    Intent.ACTION_TIMEZONE_CHANGED ->
                        ServiceAlarms.sync(context, startIfInWindow = true, reason = action.substringAfterLast('.'))
                }
            } catch (e: Exception) {
                Log.w(CollectionService.TAG, "서비스 알람 처리 실패($action): ${e.javaClass.simpleName}")
            } finally {
                pending.finish()
            }
        }
    }
}
