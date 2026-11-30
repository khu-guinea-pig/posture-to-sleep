package com.example.posturetosleep.location

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.util.Log
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.data.local.HomeLocation
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.sensing.CollectionService
import com.example.posturetosleep.sensing.DeviceInputs
import com.google.android.gms.location.Geofence
import com.google.android.gms.location.GeofencingRequest
import com.google.android.gms.location.LocationServices
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/**
 * 저장된 집 위치로 반경 안/밖 지오펜스를 등록하고 [DeviceInputs.home]을 채운다.
 *
 * [sync]는 집 위치나 권한이 바뀐 뒤, 그리고 지오펜스가 지워질 수 있는 일(재부팅, 앱 업데이트, 위치 서비스
 * 껐다 켜기) 뒤에 부른다. 같은 설정으로 이미 등록되어 있으면 아무것도 하지 않는다([sync]의 force가 true면
 * 다시 등록한다). 새로 등록하면 첫 진입·이탈 판정이 올 때까지 집 안 여부는 `UNKNOWN`이다. 집 좌표는 이
 * 기기 안에서만 쓰고 로그에도 남기지 않는다.
 */
class GeofenceController(
    context: Context,
    private val settings: LocalSettingsStore
) {
    private val appContext = context.applicationContext
    private val client = LocationServices.getGeofencingClient(appContext)

    suspend fun sync(force: Boolean = false) {
        val home = settings.settings.first().homeLocation
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        val background = granted(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
        val availability = HomeGeofenceRules.availability(home, fine, background)

        DeviceInputs.homeDiagnostics.update {
            it.copy(
                availability = availability,
                radiusMeters = home?.radiusMeters,
                fineGranted = fine,
                backgroundGranted = background
            )
        }

        if (availability != GeofenceAvailability.READY || home == null) {
            unregister()
            return
        }
        if (!force && registeredFor == home && DeviceInputs.homeDiagnostics.value.registered) return
        register(home)
    }

    /** 지오펜스를 해제하고 집 안 여부를 알 수 없는 상태로 돌린다. */
    suspend fun unregister() {
        try {
            client.removeGeofences(pendingIntent()).await()
        } catch (e: Exception) {
            // 등록된 것이 없을 때의 실패는 무시한다.
        }
        registeredFor = null
        DeviceInputs.home.value = HomeState.UNKNOWN
        DeviceInputs.homeDiagnostics.update { it.copy(registered = false) }
    }

    private suspend fun register(home: HomeLocation) {
        try {
            client.removeGeofences(pendingIntent()).await()
        } catch (e: Exception) {
            // 처음 등록할 때는 지울 것이 없다.
        }
        // 새로 등록하면 첫 판정이 올 때까지 모른다.
        DeviceInputs.home.value = HomeState.UNKNOWN

        val geofence = Geofence.Builder()
            .setRequestId(HomeGeofenceRules.GEOFENCE_ID)
            .setCircularRegion(home.latitude, home.longitude, home.radiusMeters.toFloat())
            .setExpirationDuration(Geofence.NEVER_EXPIRE)
            .setTransitionTypes(Geofence.GEOFENCE_TRANSITION_ENTER or Geofence.GEOFENCE_TRANSITION_EXIT)
            .build()
        // 등록 순간 이미 안에 있으면 ENTER, 밖에 있으면 EXIT를 바로 받는다.
        val request = GeofencingRequest.Builder()
            .setInitialTrigger(GeofencingRequest.INITIAL_TRIGGER_ENTER or GeofencingRequest.INITIAL_TRIGGER_EXIT)
            .addGeofence(geofence)
            .build()

        try {
            client.addGeofences(request, pendingIntent()).await()
            registeredFor = home
            DeviceInputs.homeDiagnostics.update { it.copy(registered = true, lastError = null) }
            Log.i(CollectionService.TAG, "지오펜스 등록 radius=${home.radiusMeters}m")
        } catch (e: SecurityException) {
            fail("권한 없음")
        } catch (e: Exception) {
            fail(e.message ?: e.javaClass.simpleName)
        }
    }

    private fun fail(message: String) {
        registeredFor = null
        DeviceInputs.home.value = HomeState.UNKNOWN
        DeviceInputs.homeDiagnostics.update { it.copy(registered = false, lastError = message) }
        Log.w(CollectionService.TAG, "지오펜스 등록 실패: $message")
    }

    private fun granted(permission: String) =
        appContext.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun pendingIntent(): PendingIntent = PendingIntent.getBroadcast(
        appContext,
        REQUEST_CODE,
        Intent(appContext, GeofenceReceiver::class.java),
        // 위치 서비스가 인텐트에 결과를 채워 넣으므로 변경 가능해야 한다.
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
    )

    companion object {
        private const val REQUEST_CODE = 1001

        /** 지금 등록되어 있는 집 위치. 같은 설정으로 다시 등록하지 않기 위해 둔다. */
        @Volatile
        private var registeredFor: HomeLocation? = null

        /**
         * 위치 서비스가 지오펜스를 쓸 수 없다고 알린 경우(예: 위치 끔) 등록이 사라진 것으로 표시한다.
         * 다음 [sync]가 다시 등록한다.
         */
        fun markRegistrationLost() {
            registeredFor = null
            DeviceInputs.homeDiagnostics.update { it.copy(registered = false) }
        }
    }
}
