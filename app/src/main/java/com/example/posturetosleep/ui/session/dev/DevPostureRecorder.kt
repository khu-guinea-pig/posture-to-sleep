package com.example.posturetosleep.ui.session.dev

import com.example.posturetosleep.core.GravityVector
import java.io.BufferedWriter
import java.io.File
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/** [개발자 시험 전용] 기록 중 지금 하고 있는 동작(사람이 버튼으로 표시). 허용 각도 분석에서 구간을 나눈다. */
enum class PostureScenario(val label: String) {
    NONE("표시 없음"),
    HOLD("목표 유지"),
    SMALL("작은 움직임"),
    DEPART("의도적 이탈"),
    ROTATE("휴대폰 회전")
}

/**
 * [개발자 시험 전용] 자세 기록 한 줄(1초마다 새 센서값이 들어올 때). 순수 데이터.
 * 원시 중력·화면 회전·자동 회전 설정을 함께 남겨, 컴퓨터에서 15/20/25/30°·히스테리시스를 다시 돌려 비교할 수 있게 한다.
 */
data class PostureRecordRow(
    val wall: ZonedDateTime,
    val elapsedMs: Long,
    val scenario: PostureScenario,
    val session: String,
    /** Settings.System.ACCELEROMETER_ROTATION(1 = 자동 회전 켬, 0 = 끔, 읽지 못하면 null). */
    val autoRotate: Int?,
    /** 시스템 화면 회전(실제 개입·A 저장이 쓰는 값). */
    val displayRotation: Int?,
    /** [12-01 시험] 중력으로 고른 가상 회전과 그것으로 돌린 내용 축 중력·목표와의 각도. */
    val virtualRotation: Int? = null,
    val virtualMode: Boolean = false,
    val virtualContent: GravityVector? = null,
    val virtualInstantDegrees: Double? = null,
    /** 기기 축 원시 중력(A의 `AppState.gravity`와 같은 값). */
    val raw: GravityVector?,
    /** 화면 내용 축 중력(main 판정 입력). */
    val content: GravityVector?,
    val target: GravityVector?,
    /** 이번 값 하나와 목표 사이 각도(°). */
    val instantDegrees: Double?,
    /** 판정에 쓴 최근 윈도우 이동평균 각도(°, 마지막 판단). */
    val meanDegrees: Double?,
    /** 3D 안내 표시(이동평균 기준) 좌우(옆 기울기)·위아래(°). */
    val sideDegrees: Double?,
    val pitchDegrees: Double?,
    val zone: String,
    val status: String,
    val samples: Int,
    val outsideDegrees: Double,
    val returnDegrees: Double,
    val windowMs: Long
) {
    fun csv(): String = listOf(
        wall.format(TIME), elapsedMs.toString(), scenario.name, session, autoRotate?.toString().orEmpty(),
        displayRotation?.toString().orEmpty(),
        n(raw?.x), n(raw?.y), n(raw?.z), n(content?.x), n(content?.y), n(content?.z),
        n(target?.x), n(target?.y), n(target?.z),
        n(instantDegrees), n(meanDegrees), n(sideDegrees), n(pitchDegrees),
        zone, status, samples.toString(), n(outsideDegrees), n(returnDegrees), windowMs.toString(),
        virtualRotation?.toString().orEmpty(), if (virtualMode) "1" else "0",
        n(virtualContent?.x), n(virtualContent?.y), n(virtualContent?.z), n(virtualInstantDegrees)
    ).joinToString(",")

    companion object {
        const val HEADER = "time,elapsed_ms,scenario,session,auto_rotate,display_rotation," +
            "raw_x,raw_y,raw_z,content_x,content_y,content_z,target_x,target_y,target_z," +
            "instant_deg,mean_deg,side_deg,pitch_deg,zone,status,samples,outside_deg,return_deg,window_ms," +
            "virtual_rotation,virtual_mode,vcontent_x,vcontent_y,vcontent_z,v_instant_deg"
        private val TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS", Locale.US)
        private fun n(v: Double?) = v?.let { String.format(Locale.US, "%.4f", it) }.orEmpty()
    }
}

/**
 * [개발자 시험 전용] 자세 기록기. 개입 흐름 시험에서 켜면 새 센서값마다(1초) CSV 한 줄을 앱 안 저장소에 쓴다
 * (`files/posture_logs/`, 서버·A 기록과 무관). 꺼내기: `adb shell run-as com.example.posturetosleep cat files/posture_logs/<파일>`.
 * 화면 회전 동안 보존되도록 [DevInterventionState]에 둔다(Context를 잡지 않는다). 줄마다 바로 저장해 중간에 끊겨도 남는다.
 */
class DevPostureRecorder {
    var scenario = PostureScenario.NONE
    var file: File? = null
        private set
    var rows = 0
        private set
    private var writer: BufferedWriter? = null
    private var lastKey: Any? = null

    val recording: Boolean get() = writer != null

    /** [dir] 아래 새 파일로 기록을 시작한다. 이미 기록 중이면 그 파일을 그대로 돌려준다. */
    fun start(dir: File, now: ZonedDateTime): File {
        file?.takeIf { recording }?.let { return it }
        dir.mkdirs()
        val f = File(dir, "posture_${now.format(FILE)}.csv")
        writer = f.bufferedWriter().also { it.write(PostureRecordRow.HEADER); it.newLine(); it.flush() }
        file = f
        rows = 0
        lastKey = null
        return f
    }

    fun stop() {
        runCatching { writer?.close() }
        writer = null
    }

    /**
     * 새 센서값일 때만 한 줄 쓴다([sampleKey]가 바뀌었을 때, 실제 개입처럼 1초마다).
     * @return 썼으면 true
     */
    fun record(sampleKey: Any?, row: () -> PostureRecordRow): Boolean {
        val w = writer ?: return false
        if (sampleKey == null || sampleKey === lastKey) return false
        lastKey = sampleKey
        w.write(row().csv())
        w.newLine()
        w.flush()
        rows++
        return true
    }

    private companion object {
        val FILE: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)
    }
}
