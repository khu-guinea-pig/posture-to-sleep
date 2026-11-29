package com.example.posturetosleep.location

import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.data.local.HomeLocation

enum class GeofenceTransition { ENTER, EXIT }

/** 지오펜스를 등록할 수 있는 상태인지. */
enum class GeofenceAvailability { NO_HOME, NO_PERMISSION, READY }

/** 지오펜스 상태를 보여 주기 위한 진단 값. 집 좌표는 담지 않는다. */
data class HomeDiagnostics(
    val availability: GeofenceAvailability = GeofenceAvailability.NO_HOME,
    val registered: Boolean = false,
    val radiusMeters: Int? = null,
    val fineGranted: Boolean = false,
    val backgroundGranted: Boolean = false,
    val lastTransition: GeofenceTransition? = null,
    val lastTransitionAtMs: Long? = null,
    val lastError: String? = null
)

/**
 * 집 안 여부를 정하는 규칙(`docs/architecture.md` 2절). Android에 의존하지 않아 JVM에서 테스트한다.
 *
 * 집 위치가 없거나 위치 권한이 없으면 지오펜스를 쓸 수 없고, 그때의 집 안 여부는 `UNKNOWN`이다.
 * 정확한 위치와 백그라운드 위치가 모두 있어야 한다. 백그라운드 위치가 없으면 앱이 꺼져 있는 동안의
 * 진입·이탈을 놓쳐 오래된 `HOME` 상태가 남을 수 있어서, 그 경우도 알 수 없는 것으로 본다.
 */
object HomeGeofenceRules {
    const val GEOFENCE_ID = "home"

    fun availability(
        home: HomeLocation?,
        fineLocationGranted: Boolean,
        backgroundLocationGranted: Boolean
    ): GeofenceAvailability = when {
        home == null -> GeofenceAvailability.NO_HOME
        !fineLocationGranted || !backgroundLocationGranted -> GeofenceAvailability.NO_PERMISSION
        else -> GeofenceAvailability.READY
    }

    fun stateAfter(transition: GeofenceTransition): HomeState = when (transition) {
        GeofenceTransition.ENTER -> HomeState.HOME
        GeofenceTransition.EXIT -> HomeState.AWAY
    }
}
