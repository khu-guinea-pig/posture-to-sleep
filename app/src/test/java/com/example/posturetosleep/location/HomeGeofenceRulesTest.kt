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
}
