package com.example.posturetosleep.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.data.local.createLocalSettingsStore
import com.example.posturetosleep.sensing.CollectionService
import com.example.posturetosleep.sensing.DeviceInputs
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** 위치 서비스가 보내는 지오펜스 진입·이탈을 받아 집 안 여부를 갱신한다. */
class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return

        if (event.hasError()) {
            // 위치 서비스가 꺼졌거나 지오펜스를 쓸 수 없는 상태. 이때 등록이 사라지므로 집 안 여부를 알 수 없다.
            val message = GeofenceStatusCodes.getStatusCodeString(event.errorCode)
            DeviceInputs.home.value = HomeState.UNKNOWN
            GeofenceController.markRegistrationLost()
            DeviceInputs.homeDiagnostics.update { it.copy(lastError = message) }
            Log.w(CollectionService.TAG, "지오펜스 오류: $message")
            return
        }

        val transition = when (event.geofenceTransition) {
            Geofence.GEOFENCE_TRANSITION_ENTER -> GeofenceTransition.ENTER
            Geofence.GEOFENCE_TRANSITION_EXIT -> GeofenceTransition.EXIT
            else -> return
        }
        val state = HomeGeofenceRules.stateAfter(transition)
        DeviceInputs.home.value = state

        // 알림이 발생한 순간의 위치에서 집까지의 거리를 남긴다(반경이 적절한지 보기 위한 진단 값).
        val triggeringLocation = event.triggeringLocation
        val pending = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            try {
                val home = createLocalSettingsStore(context).settings.first().homeLocation
                val distance = if (home != null && triggeringLocation != null) {
                    HomeGeofenceRules.distanceMeters(
                        home.latitude, home.longitude, triggeringLocation.latitude, triggeringLocation.longitude
                    ).toInt()
                } else {
                    null
                }
                val record = TransitionRecord(
                    transition = transition,
                    atElapsedMs = SystemClock.elapsedRealtime(),
                    atWallMs = System.currentTimeMillis(),
                    distanceMeters = distance
                )
                DeviceInputs.homeDiagnostics.update {
                    it.copy(
                        recentTransitions = HomeGeofenceRules.withRecord(it.recentTransitions, record),
                        lastError = null
                    )
                }
                Log.i(CollectionService.TAG, "집 안 여부 $state ($transition) 집까지 ${distance ?: "?"}m")
            } finally {
                pending.finish()
            }
        }
    }
}
