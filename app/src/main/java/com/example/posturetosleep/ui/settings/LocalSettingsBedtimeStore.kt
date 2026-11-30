package com.example.posturetosleep.ui.settings

import com.example.posturetosleep.data.local.LocalSettings
import com.example.posturetosleep.data.local.LocalSettingsStore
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
 * 수면 일정 저장: main `LocalSettings.targetBedtime`·`wakeTime`.
 *
 * main 계약은 공통 시각 한 쌍만 갖는다. 그래서 요일별 재정의([BedtimeSettings.weekdayBedtimes])는 저장하지 않고
 * 읽을 때 늘 비어 있다(일반 경로에서는 입력란도 숨긴다). 요일별 값은 A/C 합의 항목이다.
 */
class LocalSettingsBedtimeStore(private val mirror: LocalSettingsMirror) : BedtimeSettingsStore {
    override fun load(): BedtimeSettings {
        val s = mirror.current
        return BedtimeSettings(commonBedtime = s.targetBedtime, wakeTime = s.wakeTime)
    }

    override fun save(settings: BedtimeSettings) {
        mirror.update { it.copy(targetBedtime = settings.commonBedtime, wakeTime = settings.wakeTime) }
    }
}
