package com.example.posturetosleep.sensing

import com.example.posturetosleep.core.AppInputs
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.HomeState
import com.example.posturetosleep.location.HomeDiagnostics
import com.example.posturetosleep.recording.RecorderStatus
import com.example.posturetosleep.recording.SessionInfo
import com.example.posturetosleep.trigger.TriggerStatus
import kotlinx.coroutines.flow.MutableStateFlow

/** 수집 상태를 보여 주기 위한 진단 값. 디버그 화면과 로그에서 쓴다. */
data class CollectionDiagnostics(
    val running: Boolean = false,
    val startedAtMs: Long = 0L,
    val stats: SamplingStats = SamplingStats(),
    val illuminanceLux: Float? = null,
    val screenOn: Boolean = true,
    val gravitySensorAvailable: Boolean = false,
    val lightSensorAvailable: Boolean = false
)

/**
 * 기기 센서에서 채우는 [AppInputs]. 수집 서비스가 값을 갱신하고, AppCore와 디버그 화면이 읽는다.
 *
 * 중력, 침대 판정, 집 안 여부(지오펜스), 트리거 조건이 서비스에서 채워진다. 서버 단계는 아직 연결되지 않아
 * 로컬 캐시 값만 들어온다.
 */
object DeviceInputs : AppInputs {
    override val home = MutableStateFlow(HomeState.UNKNOWN)
    override val bed = MutableStateFlow(BedState.UNKNOWN)
    override val gravity = MutableStateFlow<GravityVector?>(null)
    override val phase = MutableStateFlow<ExperimentPhase?>(null)
    override val triggerSatisfied = MutableStateFlow(false)

    /** debug 전용: 트리거 충족을 강제로 켜고(true)/끄는(false) 값. null이면 정상 판정을 쓴다. 정식 앱에서는 항상 null이다. */
    val triggerOverride = MutableStateFlow<Boolean?>(null)

    val diagnostics =MutableStateFlow(CollectionDiagnostics())

    /** 진행 중인 세션. 수집 서비스가 AppCore의 상태를 흘려 넣는다. 서비스가 돌지 않으면 null이다. */
    val session = MutableStateFlow<SessionInfo?>(null)

    /** 샘플·이벤트 저장 상태(저장 조건을 만족하는지, 몇 개 저장했는지). 디버그 화면이 읽는다. */
    val recorderStatus = MutableStateFlow(RecorderStatus())

    /** 트리거 판정의 상세(누적 시간, 지금 깨진 조건). `triggerSatisfied`는 여기서 나온다. 디버그 화면이 읽는다. */
    val triggerStatus = MutableStateFlow(TriggerStatus())

    /** 지오펜스 상태. 집 좌표는 담지 않는다. */
    val homeDiagnostics = MutableStateFlow(HomeDiagnostics())

    /** 최근 틱 기록. 디버그 그래프가 읽는다. */
    val history = MutableStateFlow<List<TickRecord>>(emptyList())

    /** 수집이 멈췄을 때 센서에서 오는 값을 비운다. */
    fun clearSensed() {
        bed.value = BedState.UNKNOWN
        gravity.value = null
        triggerSatisfied.value = false
        triggerStatus.value = TriggerStatus()
    }
}
