package com.example.posturetosleep.location

import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.data.local.HomeLocation
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

enum class GeofenceTransition { ENTER, EXIT }

/** 지오펜스를 등록할 수 있는 상태인지. */
enum class GeofenceAvailability { NO_HOME, NO_PERMISSION, READY }

/**
 * 지오펜스가 진입·이탈을 알려 준 기록. 반경이 적절한지 판단하는 데 쓰는 진단 값이다.
 * 집 좌표는 담지 않고, 집까지의 거리만 남긴다.
 */
data class TransitionRecord(
    val transition: GeofenceTransition,
    val atElapsedMs: Long,
    val atWallMs: Long,
    /** 알림이 발생한 순간의 위치에서 집까지의 거리(m). 위치를 알 수 없으면 null. */
    val distanceMeters: Int?
)

/** 지오펜스 상태를 보여 주기 위한 진단 값. 집 좌표는 담지 않는다. */
data class HomeDiagnostics(
    val availability: GeofenceAvailability = GeofenceAvailability.NO_HOME,
    val registered: Boolean = false,
    val radiusMeters: Int? = null,
    val fineGranted: Boolean = false,
    val backgroundGranted: Boolean = false,
    /** 오래된 것이 앞에 오는 최근 기록(최대 [HomeGeofenceRules.MAX_RECENT_TRANSITIONS]개). */
    val recentTransitions: List<TransitionRecord> = emptyList(),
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
    const val MAX_RECENT_TRANSITIONS = 10
    private const val EARTH_RADIUS_METERS = 6_371_000.0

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

    /** 두 지점 사이의 거리(m). 대원 거리(haversine)로 계산한다. */
    fun distanceMeters(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(dLon / 2).pow(2)
        return 2 * EARTH_RADIUS_METERS * asin(sqrt(a))
    }

    /** 새 기록을 붙이고 오래된 것부터 잘라 최근 [MAX_RECENT_TRANSITIONS]개만 남긴다. */
    fun withRecord(records: List<TransitionRecord>, record: TransitionRecord): List<TransitionRecord> =
        (records + record).takeLast(MAX_RECENT_TRANSITIONS)
}
