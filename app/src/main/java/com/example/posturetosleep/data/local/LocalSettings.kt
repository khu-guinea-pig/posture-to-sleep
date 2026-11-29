package com.example.posturetosleep.data.local

import java.time.LocalTime
import kotlinx.coroutines.flow.Flow

const val DEFAULT_HOME_RADIUS_METERS = 100

/**
 * 집 위치. 이 기기의 로컬 저장소에만 둔다. 서버 업로드 DTO(`data` 패키지)에는 어떤 형태로도
 * 연결하지 않는다.
 */
data class HomeLocation(
    val latitude: Double,
    val longitude: Double,
    val radiusMeters: Int = DEFAULT_HOME_RADIUS_METERS
)

/** 이 기기에 저장하는 참여자 설정. 값이 없으면 아직 입력하지 않은 것이다. */
data class LocalSettings(
    val participantId: String? = null,
    /** 목표 취침 시각(로컬 시각). 기상 시각보다 늦어도(자정 넘김) 하나의 구간으로 본다. */
    val targetBedtime: LocalTime? = null,
    val wakeTime: LocalTime? = null,
    val homeLocation: HomeLocation? = null,
    /** `start_measurement`가 돌려준 서버 측정 시작 시각(UTC 문자열, [UtcTime] 형식). */
    val measurementStartedAt: String? = null
)

/** 로컬 설정 저장소. 다른 코드는 이 인터페이스에만 의존해 가짜로 바꿔 테스트할 수 있다. */
interface LocalSettingsStore {
    val settings: Flow<LocalSettings>

    /** 현재 값을 읽어 [transform]을 적용한 결과를 한 번에 저장한다. */
    suspend fun update(transform: (LocalSettings) -> LocalSettings)

    /** 모든 설정을 지운다(참여자 변경 등). */
    suspend fun clear()
}
