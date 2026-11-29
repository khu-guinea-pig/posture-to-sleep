package com.example.posturetosleep.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.sensing.CollectionService
import com.example.posturetosleep.sensing.ServiceAlarms
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 지오펜스와 서비스 알람이 지워지는 일(재부팅, 앱 업데이트) 뒤에 다시 등록한다. 사용자가 다시 설정할 필요가
 * 없게 하려는 것이다. 위치 서비스를 껐다 켠 경우는 [CollectionService]가 따로 처리한다.
 *
 * 같은 두 시점(BOOT_COMPLETED, MY_PACKAGE_REPLACED)에 수집 서비스 알람도 복구하므로 수신기를 따로 두지 않고
 * 여기서 함께 처리한다. 지금이 취침 구간 안이면 서비스도 바로 시작한다. 두 시점은 `specialUse` 서비스를
 * 백그라운드에서 시작할 수 있는 예외다(Android 15가 막는 것은 dataSync·camera 등 일부 유형뿐이다).
 */
class GeofenceRestoreReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED -> Unit
            else -> return
        }
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                val reason = intent.action?.substringAfterLast('.') ?: ""
                // 지오펜스 등록이 오래 걸리거나 실패해도 알람 복구와 서비스 시작이 영향받지 않도록 먼저 한다
                try {
                    ServiceAlarms.sync(context, startIfInWindow = true, reason = reason)
                } catch (e: Exception) {
                    Log.w(CollectionService.TAG, "서비스 알람 복구 실패: ${e.javaClass.simpleName}")
                }
                Log.i(CollectionService.TAG, "지오펜스 복구 ($reason)")
                GeofenceController(context, createLocalSettingsStore(context)).sync(force = true)
            } finally {
                pending.finish()
            }
        }
    }
}
