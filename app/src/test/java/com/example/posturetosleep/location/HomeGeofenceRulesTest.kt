package com.example.posturetosleep.location

import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.data.local.HomeLocation
import org.junit.Assert.assertEquals
import org.junit.Test

class HomeGeofenceRulesTest {
    private val home = HomeLocation(37.0, 127.0)

    @Test
    fun withoutAHomeTheGeofenceCannotBeUsedWhateverThePermissions() {
        assertEquals(GeofenceAvailability.NO_HOME, HomeGeofenceRules.availability(null, true, true))
        assertEquals(GeofenceAvailability.NO_HOME, HomeGeofenceRules.availability(null, false, false))
    }

    @Test
    fun bothLocationPermissionsAreRequired() {
        assertEquals(GeofenceAvailability.NO_PERMISSION, HomeGeofenceRules.availability(home, false, false))
        assertEquals(GeofenceAvailability.NO_PERMISSION, HomeGeofenceRules.availability(home, true, false))
        assertEquals(GeofenceAvailability.NO_PERMISSION, HomeGeofenceRules.availability(home, false, true))
    }

    @Test
    fun readyWhenAHomeAndAllPermissionsExist() {
        assertEquals(GeofenceAvailability.READY, HomeGeofenceRules.availability(home, true, true))
    }

    @Test
    fun enterMeansHomeAndExitMeansAway() {
        assertEquals(HomeState.HOME, HomeGeofenceRules.stateAfter(GeofenceTransition.ENTER))
        assertEquals(HomeState.AWAY, HomeGeofenceRules.stateAfter(GeofenceTransition.EXIT))
    }

    @Test
    fun distanceOfTheSamePointIsZero() {
        assertEquals(0.0, HomeGeofenceRules.distanceMeters(37.5, 127.0, 37.5, 127.0), 1e-6)
    }

    @Test
    fun oneDegreeOfLatitudeIsAboutOneHundredElevenKilometres() {
        val meters = HomeGeofenceRules.distanceMeters(37.0, 127.0, 38.0, 127.0)

        assertEquals(111_195.0, meters, 200.0)
    }

    @Test
    fun the1kmDebugOffsetIsAboutOneKilometre() {
        // 디버그 화면이 "1km 밖"을 만들 때 쓰는 위도 차이(0.009도)
        val meters = HomeGeofenceRules.distanceMeters(37.0, 127.0, 37.009, 127.0)

        assertEquals(1_000.0, meters, 10.0)
    }

    @Test
    fun longitudeDistanceShrinksTowardsThePoles() {
        val atEquator = HomeGeofenceRules.distanceMeters(0.0, 127.0, 0.0, 127.001)
        val atSeoul = HomeGeofenceRules.distanceMeters(37.5, 127.0, 37.5, 127.001)

        assertEquals(111.2, atEquator, 0.5)
        assertEquals(88.2, atSeoul, 1.0) // 111.2m * cos(37.5도)
    }

    @Test
    fun keepsOnlyTheMostRecentTransitions() {
        var records = emptyList<TransitionRecord>()
        for (i in 1..12) {
            records = HomeGeofenceRules.withRecord(
                records, TransitionRecord(GeofenceTransition.EXIT, i.toLong(), i.toLong(), i)
            )
        }

        assertEquals(HomeGeofenceRules.MAX_RECENT_TRANSITIONS, records.size)
        assertEquals(3, records.first().distanceMeters)
        assertEquals(12, records.last().distanceMeters)
    }
}
