package com.example.posturetosleep.location

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.util.Log
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.sensing.CollectionService
import com.example.posturetosleep.sensing.DeviceInputs
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofenceStatusCodes
import com.google.android.gms.location.GeofencingEvent
import kotlinx.coroutines.flow.update

/** 위치 서비스가 보내는 지오펜스 진입·이탈을 받아 집 안 여부를 갱신한다. */
class GeofenceReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val event = GeofencingEvent.fromIntent(intent) ?: return

        if (event.hasError()) {
            // 위치 서비스가 꺼졌거나 지오펜스를 쓸 수 없는 상태. 집 안 여부를 알 수 없다.
            val message = GeofenceStatusCodes.getStatusCodeString(event.errorCode)
            DeviceInputs.home.value = HomeState.UNKNOWN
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
        DeviceInputs.homeDiagnostics.update {
            it.copy(
                lastTransition = transition,
                lastTransitionAtMs = SystemClock.elapsedRealtime(),
                lastError = null
            )
        }
        Log.i(CollectionService.TAG, "집 안 여부 $state ($transition)")
    }
}
