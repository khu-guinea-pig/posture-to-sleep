package com.example.posturetosleep.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.localSettingsDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "local_settings"
)

/** 앱에서 쓰는 저장소를 만든다. */
fun createLocalSettingsStore(context: Context): LocalSettingsStore =
    DataStoreLocalSettingsStore(context.applicationContext.localSettingsDataStore)

internal class DataStoreLocalSettingsStore(
    private val dataStore: DataStore<Preferences>
) : LocalSettingsStore {

    override val settings: Flow<LocalSettings> = dataStore.data.map { it.toSettings() }

    override suspend fun update(transform: (LocalSettings) -> LocalSettings) {
        dataStore.edit { prefs -> prefs.write(transform(prefs.toSettings())) }
    }

    override suspend fun clear() {
        dataStore.edit { it.clear() }
    }

    private companion object {
        val PARTICIPANT_ID = stringPreferencesKey("participant_id")
        val TARGET_BEDTIME = stringPreferencesKey("target_bedtime")
        val WAKE_TIME = stringPreferencesKey("wake_time")
        val HOME_LATITUDE = doublePreferencesKey("home_latitude")
        val HOME_LONGITUDE = doublePreferencesKey("home_longitude")
        val HOME_RADIUS_METERS = intPreferencesKey("home_radius_meters")
        val MEASUREMENT_STARTED_AT = stringPreferencesKey("measurement_started_at")

        /** 시각은 `HH:mm` 문자열로 저장한다. */
        val TIME_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm")
    }

    private fun Preferences.toSettings(): LocalSettings {
        val latitude = this[HOME_LATITUDE]
        val longitude = this[HOME_LONGITUDE]
        return LocalSettings(
            participantId = this[PARTICIPANT_ID],
            targetBedtime = this[TARGET_BEDTIME]?.let { LocalTime.parse(it, TIME_FORMAT) },
            wakeTime = this[WAKE_TIME]?.let { LocalTime.parse(it, TIME_FORMAT) },
            // 위도와 경도가 모두 있어야 집 위치로 본다.
            homeLocation = if (latitude != null && longitude != null) {
                HomeLocation(
                    latitude = latitude,
                    longitude = longitude,
                    radiusMeters = this[HOME_RADIUS_METERS] ?: DEFAULT_HOME_RADIUS_METERS
                )
            } else {
                null
            },
            measurementStartedAt = this[MEASUREMENT_STARTED_AT]
        )
    }

    private fun androidx.datastore.preferences.core.MutablePreferences.write(settings: LocalSettings) {
        setOrRemove(PARTICIPANT_ID, settings.participantId)
        setOrRemove(TARGET_BEDTIME, settings.targetBedtime?.format(TIME_FORMAT))
        setOrRemove(WAKE_TIME, settings.wakeTime?.format(TIME_FORMAT))
        setOrRemove(HOME_LATITUDE, settings.homeLocation?.latitude)
        setOrRemove(HOME_LONGITUDE, settings.homeLocation?.longitude)
        setOrRemove(HOME_RADIUS_METERS, settings.homeLocation?.radiusMeters)
        setOrRemove(MEASUREMENT_STARTED_AT, settings.measurementStartedAt)
    }

    private fun <T> androidx.datastore.preferences.core.MutablePreferences.setOrRemove(
        key: Preferences.Key<T>,
        value: T?
    ) {
        if (value == null) remove(key) else this[key] = value
    }
}
