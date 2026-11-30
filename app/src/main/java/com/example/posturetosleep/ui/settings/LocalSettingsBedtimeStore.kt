package com.example.posturetosleep.ui.settings

import com.example.posturetosleep.data.local.LocalSettings
import com.example.posturetosleep.data.local.LocalSettingsStore
import com.example.posturetosleep.ui.onboarding.UiPrefs
import java.time.DayOfWeek
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/**
 * main의 [LocalSettingsStore](DataStore)를 B 화면이 쓰는 동기 저장 경계로 잇는 거울.
 *
 * - B 화면은 `load()`를 동기로 부르므로 마지막 값을 메모리에 들고 있다([current]).
 *   처음 값은 만들 때 한 번 읽는다(프로세스당 한 번, 작은 DataStore라 짧다).
 * - 쓰기는 [update]가 메모리에 바로 반영하고, 받은 순서대로 하나씩 DataStore에 저장한다.
 * - 다른 곳(예: debug 도구)이 바꾼 값도 [current]에 반영한다. 내 쓰기가 끝나기 전에는 오래된 값으로 되돌리지 않는다.
 *
 * main 계약(`LocalSettings`)은 바꾸지 않는다. 저장되는 값의 의미도 main을 따른다.
 */
class LocalSettingsMirror(
    private val store: LocalSettingsStore,
    scope: CoroutineScope,
    initial: LocalSettings? = null
) {
    @Volatile
    var current: LocalSettings = initial ?: runBlocking { store.settings.first() }
        private set

    private val writes = Channel<(LocalSettings) -> LocalSettings>(Channel.UNLIMITED)
    private val pending = AtomicInteger(0)

    init {
        scope.launch {
            for (transform in writes) {
                try {
                    store.update(transform)
                } finally {
                    pending.decrementAndGet()
                }
            }
        }
        scope.launch {
            store.settings.collect { if (pending.get() == 0) current = it }
        }
    }

    fun update(transform: (LocalSettings) -> LocalSettings) {
        current = transform(current)
        pending.incrementAndGet()
        writes.trySend(transform)
    }
}

/**
 * 수면 일정 저장.
 * - 공통 목표 취침·기상 시각: main `LocalSettings.targetBedtime`·`wakeTime`(A의 트리거·수집 알람·저장 구간과 서버 등록이 쓴다).
 * - 요일별 목표 취침 시각: main 계약에 자리가 없어 B 화면 전용 저장([prefs])에 둔다. B의 화면(확인 시트·목표 시각 안내·
 *   화면 가림 목표·홈 요약)만 쓰고, A의 트리거 판단 구간·수집 알람은 공통 시각을 따른다(팀 공유·A 확인 항목).
 *   [prefs]가 없으면(시험) 요일별 값은 저장하지 않는다.
 */
class LocalSettingsBedtimeStore(
    private val mirror: LocalSettingsMirror,
    private val prefs: UiPrefs? = null
) : BedtimeSettingsStore {
    override fun load(): BedtimeSettings {
        val s = mirror.current
        return BedtimeSettings(
            commonBedtime = s.targetBedtime,
            wakeTime = s.wakeTime,
            weekdayBedtimes = prefs?.let { decodeWeekdays(it.getString(KEY_WEEKDAYS)) }.orEmpty()
        )
    }

    override fun save(settings: BedtimeSettings) {
        prefs?.putString(KEY_WEEKDAYS, encodeWeekdays(settings.weekdayBedtimes))
        mirror.update { it.copy(targetBedtime = settings.commonBedtime, wakeTime = settings.wakeTime) }
    }

    companion object {
        private const val KEY_WEEKDAYS = "weekday_bedtimes"

        /** "MONDAY=01:00,FRIDAY=02:00". 비어 있으면 null(키 삭제). */
        fun encodeWeekdays(map: Map<DayOfWeek, java.time.LocalTime>): String? =
            DayOfWeek.entries.mapNotNull { d -> map[d]?.let { "${d.name}=${BedtimeSettings.format(it)}" } }
                .joinToString(",").takeIf { it.isNotEmpty() }

        /** 깨진 항목은 건너뛴다. */
        fun decodeWeekdays(raw: String?): Map<DayOfWeek, java.time.LocalTime> {
            if (raw.isNullOrBlank()) return emptyMap()
            return raw.split(',').mapNotNull { part ->
                val day = runCatching { DayOfWeek.valueOf(part.substringBefore('=').trim()) }.getOrNull()
                val time = BedtimeSettings.parse(part.substringAfter('=', ""))
                if (day != null && time != null) day to time else null
            }.toMap()
        }
    }
}
