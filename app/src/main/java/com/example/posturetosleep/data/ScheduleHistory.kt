package com.example.posturetosleep.data

import android.content.Context
import com.example.posturetosleep.core.UuidIdGenerator
import com.example.posturetosleep.data.local.AppDatabase
import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.UtcTime
import com.example.posturetosleep.data.local.createLocalSettingsStore
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/**
 * 수면 일정이 바뀔 때마다 `SCHEDULE_CHANGED` 이벤트를 남긴다. 서버의 `participants`에는 현재 일정만 있으므로,
 * 워커가 과거 밤을 그 당시 일정으로 나누려면 변경 이력이 필요하다.
 *
 * 설정을 쓰는 곳(온보딩, 설정 화면, 디버그 도구)마다 기록 호출을 넣는 대신 저장소 값을 관찰한다
 * ([com.example.posturetosleep.sensing.ServiceAlarms]와 같은 방식). 직전 기록과 일정이 같으면 남기지 않으므로
 * 앱을 다시 시작해도 중복되지 않는다.
 */
object ScheduleHistory {
    private val HH_MM = DateTimeFormatter.ofPattern("HH:mm")

    fun observe(context: Context, scope: CoroutineScope) {
        val events = AppDatabase.getInstance(context).eventDao()
        scope.launch {
            createLocalSettingsStore(context).settings
                .map { Triple(it.participantId, it.targetBedtime, it.wakeTime) }
                .distinctUntilChanged()
                .collect { (participantId, bedtime, wake) ->
                    participantId ?: return@collect
                    val last = events.latestOfType(participantId, EventType.SCHEDULE_CHANGED)?.payloadJson
                    eventFor(participantId, bedtime, wake, last, UtcTime.now(), UuidIdGenerator::newId)
                        ?.let { events.insert(it) }
                }
        }
    }

    /** 기록할 이벤트. 취침·기상 시각 중 하나라도 없거나 직전 기록([lastPayload])과 같으면 null. */
    fun eventFor(
        participantId: String,
        bedtime: LocalTime?,
        wake: LocalTime?,
        lastPayload: String?,
        nowUtc: String,
        newId: () -> String
    ): EventEntity? {
        bedtime ?: return null
        wake ?: return null
        val payload = buildJsonObject {
            put("target_bedtime", HH_MM.format(bedtime))
            put("wake_time", HH_MM.format(wake))
        }.toString()
        if (payload == lastPayload) return null
        return EventEntity(
            eventId = newId(),
            participantId = participantId,
            sessionId = null,
            eventType = EventType.SCHEDULE_CHANGED,
            occurredAt = nowUtc,
            payloadJson = payload
        )
    }
}
