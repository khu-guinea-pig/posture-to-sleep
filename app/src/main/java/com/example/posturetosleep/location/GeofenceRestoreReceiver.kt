package com.example.posturetosleep.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.sensing.CollectionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * 지오펜스가 지워지는 일(재부팅, 앱 업데이트) 뒤에 저장된 집 위치로 다시 등록한다. 사용자가 다시 설정할 필요가
 * 없게 하려는 것이다. 위치 서비스를 껐다 켠 경우는 [CollectionService]가 따로 처리한다.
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
                Log.i(CollectionService.TAG, "지오펜스 복구 (${intent.action?.substringAfterLast('.')})")
                GeofenceController(context, createLocalSettingsStore(context)).sync(force = true)
            } finally {
                pending.finish()
            }
        }
    }
}
