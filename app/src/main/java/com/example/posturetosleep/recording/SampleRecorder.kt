package com.example.posturetosleep.recording

import com.example.posturetosleep.core.AppClock
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ContentAxes
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.core.IdGenerator
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.CollectionPhase
import com.example.posturetosleep.data.local.EventEntity
import com.example.posturetosleep.data.local.EventType
import com.example.posturetosleep.data.local.SensorSampleEntity
import java.time.LocalTime
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** 샘플을 저장하는 곳. Room 구현은 [RoomSampleSink]이고, 테스트는 메모리 가짜를 쓴다. */
fun interface SampleSink {
    suspend fun save(samples: List<SensorSampleEntity>)
}

/** 이벤트를 저장하는 곳. Room 구현은 [RoomEventSink]이다. */
fun interface EventSink {
    suspend fun save(event: EventEntity)
}

/** 1초 틱 하나에서 저장 여부를 정하는 데 필요한 값들. */
data class TickInput(
    /** 단조 증가 시계(ms). 화면 꺼짐 유예 시간 계산에 쓴다. */
    val nowMs: Long,
    /** 이번 틱에 쓸 수 있는 최신 중력 값(기기 축 원시). 센서 값이 오래돼서 쓸 수 없으면 null. */
    val gravity: GravityVector?,
    val illuminanceLux: Float?,
    /** 히스테리시스를 거친 확정 침대 상태. */
    val bed: BedState,
    val screenOn: Boolean,
    val phase: ExperimentPhase?,
    val home: HomeState,
    val settings: RecorderSettings,
    val localTime: LocalTime,
    val session: SessionInfo?,
    /** 이번 틱에 중력 센서에 문제가 있는지. 없으면 null. */
    val sensorProblem: SensorProblem? = null,
    /** 화면 회전(Surface.ROTATION_* 0~3). 읽지 못했으면 null이고, 그때는 중력을 보정하지 않고 저장한다. */
    val displayRotation: Int? = null
)

data class RecorderStatus(
    val sampleGate: GateDecision = GateDecision.blocked(BlockReason.NO_PARTICIPANT),
    val eventGate: GateDecision = GateDecision.blocked(BlockReason.NO_PARTICIPANT),
    val heldSamples: Int = 0,
    val savedSamples: Long = 0,
    val savedEvents: Long = 0,
    val sensorProblem: SensorProblem? = null
)

/**
 * 1초 틱마다 호출되어 샘플과 화면 켜짐·꺼짐 이벤트를 저장 조건([StorageGate])에 따라 저장한다.
 *
 * - 샘플: 조건을 만족하고 화면이 켜져 있을 때 저장한다. 화면이 꺼지면 [ScreenGraceBuffer]가 유예 동안
 *   보류하고, 유예 안에 다시 켜지면 함께 저장하고 아니면 버린다. 모든 샘플에 그 순간의 `bed_state`를
 *   붙이고, 진행 중인(`ACTIVE`) 세션이 있으면 세션 ID를 붙인다.
 * - 화면 이벤트: 화면 상태가 바뀐 순간을 기록하고, 저장 조건이 처음 충족된 순간(구간 시작 등)에는 현재 화면
 *   상태를 한 번 기록한다. 샘플 저장 조건 가운데 화면과 세션 상태는 보지 않는다. 이벤트 시각은 틱이 알아챈
 *   시각이라 최대 1초의 오차가 있다.
 *
 * - 센서 문제: 이벤트를 저장할 수 있는 조건에서 중력 센서를 쓸 수 없으면(없음, 읽기 실패) 문제의 종류를
 *   `SENSOR_UNAVAILABLE` 이벤트로 한 번 기록한다. 샘플이 비는 이유를 분석에서 알 수 있게 하려는 것이다.
 *   같은 문제는 조건이 열려 있는 동안 반복해서 기록하지 않고, 문제가 사라지거나 조건이 닫혔다 열리면 다시
 *   기록한다.
 *
 * 참여자 ID가 없으면 아무것도 저장하지 않는다.
 */
class SampleRecorder(
    private val samples: SampleSink,
    private val events: EventSink,
    private val ids: IdGenerator,
    private val clock: AppClock,
    graceMs: Long = SCREEN_OFF_GRACE_MS
) {
    private val buffer = ScreenGraceBuffer<SensorSampleEntity>(graceMs)
    private val screen = ScreenEventDetector()
    private var eventGateWasOpen = false
    private var lastRecordedProblem: SensorProblem? = null
    private var savedSamples = 0L
    private var savedEvents = 0L

    suspend fun onTick(input: TickInput): RecorderStatus {
        val ctx = StorageContext(input.phase, input.localTime, input.settings, input.home, input.session)
        val eventGate = StorageGate.forEvents(ctx)
        val sampleGate = StorageGate.forSamples(ctx)
        val participantId = input.settings.participantId
        val sessionId = input.session?.takeIf { it.state == SessionState.ACTIVE }?.sessionId

        // 화면 상태는 저장 조건과 상관없이 매 틱 갱신해서, 조건이 바뀐 직후 잘못된 변화를 만들지 않게 한다.
        val screenChange = screen.onTick(input.screenOn)

        // 저장 조건이 막 충족되었다면(구간 시작, 집 안 진입, 서비스 시작 시점 포함) 바뀐 것이 없어도 현재 화면
        // 상태를 한 번 남긴다. 구간이 시작될 때 이미 켜져 있던 화면을 분석에서 알 수 있게 하려는 것이다.
        // 같은 틱에 실제 변화도 있었다면 이벤트는 하나만 만든다.
        val gateOpened = eventGate.allowed && !eventGateWasOpen
        eventGateWasOpen = eventGate.allowed
        val screenEvent = when {
            gateOpened -> if (input.screenOn) EventType.SCREEN_TURNED_ON else EventType.SCREEN_TURNED_OFF
            else -> screenChange
        }
        if (screenEvent != null && eventGate.allowed && participantId != null) {
            events.save(
                EventEntity(
                    eventId = ids.newId(),
                    participantId = participantId,
                    sessionId = sessionId,
                    eventType = screenEvent,
                    occurredAt = clock.nowUtc()
                )
            )
            savedEvents++
        }

        val problem = input.sensorProblem
        if (problem == null || !eventGate.allowed) {
            lastRecordedProblem = null
        } else if (participantId != null && problem != lastRecordedProblem) {
            events.save(
                EventEntity(
                    eventId = ids.newId(),
                    participantId = participantId,
                    sessionId = sessionId,
                    eventType = EventType.SENSOR_UNAVAILABLE,
                    occurredAt = clock.nowUtc(),
                    payloadJson = buildJsonObject {
                        put("sensor_type", "GRAVITY")
                        put("reason", problem.name)
                    }.toString()
                )
            )
            savedEvents++
            lastRecordedProblem = problem
        }

        val sample = if (sampleGate.allowed && participantId != null) buildSample(input, participantId, sessionId) else null
        val toSave = buffer.onTick(sample, sampleGate.allowed, input.screenOn, input.nowMs)
        if (toSave.isNotEmpty()) {
            samples.save(toSave)
            savedSamples += toSave.size
        }

        return RecorderStatus(sampleGate, eventGate, buffer.heldCount, savedSamples, savedEvents, problem)
    }

    private fun buildSample(input: TickInput, participantId: String, sessionId: String?): SensorSampleEntity? {
        val raw = input.gravity ?: return null
        val rotation = input.displayRotation
        // 같은 몸 자세면 세로·가로로 들어도 같은 값이 되도록 화면 내용 축으로 돌려 저장한다(회전 값도 함께 남긴다).
        val gravity = rotation?.let { ContentAxes.fromDevice(raw, it) } ?: raw
        val phase = when (input.phase) {
            ExperimentPhase.MEASURING -> CollectionPhase.MEASURING
            ExperimentPhase.INTERVENING -> CollectionPhase.INTERVENING
            else -> return null
        }
        return SensorSampleEntity(
            sampleId = ids.newId(),
            participantId = participantId,
            sessionId = sessionId,
            occurredAt = clock.nowUtc(),
            gravityX = gravity.x,
            gravityY = gravity.y,
            gravityZ = gravity.z,
            illuminanceLux = input.illuminanceLux?.toDouble(),
            collectionPhase = phase,
            bedState = input.bed,
            displayRotation = rotation
        )
    }
}
