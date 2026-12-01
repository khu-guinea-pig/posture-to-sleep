package com.example.posturetosleep.ui.session.dev

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.util.Log
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.example.posturetosleep.core.ContentAxes
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.intervention.PostureAngle
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.intervention.dev.DevPostureSensor
import com.example.posturetosleep.ui.session.InterventionHost
import com.example.posturetosleep.ui.intervention.MaskSettingsStore
import com.example.posturetosleep.ui.intervention.ZoneConfig
import com.example.posturetosleep.ui.intervention.ZoneThresholdSetting
import com.example.posturetosleep.ui.intervention.ZoneWindowSetting
import com.example.posturetosleep.ui.intervention.ZoneWindowStore
import com.example.posturetosleep.ui.session.SafeTicker
import com.example.posturetosleep.ui.session.UiText
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * [개발자 시험 전용] 개입 화면 시험(5단계). 최종 부품([InterventionHost]의 확인 시트·개입 화면)을 가짜 A로 돌려 본다.
 * - 위: "시험 흐름 · 기록·서버 저장 안 함"
 * - 가운데: 가짜 앱 화면 + 개입 층(흑백·모서리 가림은 이 영역 안 미리보기. 가림 방식은 "화면 가림 비교 시험" 설정)
 * - 아래: 시험 도구(가짜 시계, 트리거, 슬라이더/센서, 시험 후보, 화면 끄기, 기록)
 * 실제 AppCore·서버·사용자 데이터·홈과 연결하지 않는다. 기존 InterventionFlowScreen은 그대로 둔다.
 */
class DevInterventionScreen(
    private val context: Context,
    private val settingsStore: BedtimeSettingsStore,
    /** 7단계 3차: 회전 동안 보존되는 시험 상태(가짜 시계·가짜 A·driver·화면 설정·기록). View 없음. */
    private val state: DevInterventionState,
    private val onBack: () -> Unit
) {
    private val c = context
    /** 붙어 있는 동안만 도는 틱. 떨어진 화면의 틱이 보존 상태(가짜 시계 등)를 함께 진행시키지 않게 한다. */
    private val ticker = SafeTicker(TICK_MS)
    private val clock get() = state.clock
    private val logView = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.SUBTEXT)
    private var shownLogVersion = -1
    private val core get() = state.core
    private val candidates get() = state.candidates
    private val stage = FrameLayout(c)
    // 보존된 driver를 넘긴다(새로 만들지 않음) -> 회전 뒤 명령을 다시 보내지 않는다.
    private val maskStore = MaskSettingsStore(c)
    private val host = InterventionHost(c, state.core, state.candidates, settingsStore, filterTarget = stage,
        clock = state.clock, autoTick = false, driver = state.driver, mask = { maskStore.load() },
        // 12-01: 가상 자동 회전으로 판정할 때 안내 화면도 (가상 − 실제 화면 회전)만큼 돌린다(판정과 같은 중력에서 나온 방향).
        guideQuarterTurns = { if (state.virtualRotation) sensor.virtual.rotation - sensor.lastSystemRotation else 0 })
    // 센서는 Context를 잡으므로 보존하지 않는다. 보존된 판정기(목표·머리 방향)로 새로 만들고, 켜져 있었으면 붙을 때 다시 켠다.
    // 12-01: 실제 개입과 같은 입력(중력 센서, 1초마다 새 값, 회전 행렬 없음, 기기 기본 화면 회전)
    private val sensor = DevPostureSensor(c, state.driver.presenter.judge, likeRealIntervention = true,
        useVirtualRotation = { state.virtualRotation })
    /** [12-01 시험] 가상 자동 회전으로 판정(개발자 시험에서만. 실제 개입은 시스템 화면 회전). */
    private val virtualSwitch = CheckBox(c).apply { text = "가상 자동 회전으로 판정(시험: 화면 회전 대신 중력으로 방향 계산)" }
    private var realtime: Boolean
        get() = state.realtime
        set(v) { state.realtime = v }
    private val status = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT)
    private val sliderLabel = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT)
    private val slider = SeekBar(c).apply { max = 600; progress = state.sliderProgress }
    private val sensorSwitch = CheckBox(c).apply {
        text = if (sensor.available) "실제 센서 쓰기(끄면 슬라이더)" else "실제 센서 없음(슬라이더만)"
        isEnabled = sensor.available
    }
    /** [개발자 모드] 판단 윈도우 길이 2~10초(기본 3초). 실제 개입에도 같은 값이 쓰인다(디버그 빌드). */
    private val windowLabel = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT, bold = true)
    private val windowSlider = SeekBar(c).apply {
        max = ((ZoneWindowSetting.MAX_MS - ZoneWindowSetting.MIN_MS) / 1_000L).toInt()
        progress = (((ZoneWindowSetting.overrideMs ?: ZoneConfig.DEFAULT_WINDOW_MS) - ZoneWindowSetting.MIN_MS) / 1_000L).toInt()
        setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (!fromUser) return
                val ms = ZoneWindowSetting.MIN_MS + p * 1_000L
                ZoneWindowStore.save(c, ms)
                note("판단 윈도우 ${ms / 1000}초로 변경(다시 모은 뒤 판단)")
            }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })
    }
    /** [개발자 모드] 목표 밖 기준 15°/20°와 히스테리시스(12-01). 실제 개입에도 같은 값이 쓰인다(디버그 빌드). */
    private val thresholdLabel = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT, bold = true)
    /** 12-01: 자세 기록 상태·자동 회전 설정. */
    private val recorderLabel = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT, bold = true)
    private val tools = ScrollView(c)
    private lateinit var toolsButton: TextView

    val root: View

    init {
        host.extraAngle = { if (sensor.running) null else slider.progress / 10.0 }
        host.screenCollapsed = state.screenCollapsed
        sensorSwitch.isChecked = state.sensorOn && sensor.available // 리스너를 달기 전에(여기서 센서를 켜지 않음)
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, progress: Int, fromUser: Boolean) { state.sliderProgress = progress }
            override fun onStartTrackingTouch(s: SeekBar) = Unit
            override fun onStopTrackingTouch(s: SeekBar) = Unit
        })
        stage.addView(sampleApp(), FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        stage.addView(host.layer, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        tools.addView(toolPanel())
        sensorSwitch.setOnCheckedChangeListener { _, on ->
            if (on) {
                if (!sensor.start()) sensorSwitch.isChecked = false else { state.sensorOn = true; note("센서 켬") }
            } else { sensor.stop(); core.posture = null; state.sensorOn = false; note("센서 끔: 슬라이더") }
        }
        root = object : LinearLayout(c) {
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                requestApplyInsets()
                if (state.sensorOn && !sensor.running) sensor.start() // 켜져 있던 경우에만, 한 번
                ticker.start({ isAttachedToWindow }) { step() } // 가짜 시계는 틱에서만 진행 -> 분리된 동안에는 멈춤
            }
            override fun onDetachedFromWindow() {
                ticker.stop()
                sensor.stop() // 이전 화면의 리스너 해제(보존 상태의 sensorOn은 그대로)
                super.onDetachedFromWindow()
            }
        }.apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Palette.BACKGROUND)
            addView(header())
            addView(stage, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
            addView(tools, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, DesignTokens.dp(c, 300f)))
            tools.visibility = if (state.toolsOpen) View.VISIBLE else View.GONE
            setOnApplyWindowInsetsListener { v, insets ->
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                WindowInsets.CONSUMED // 안쪽 화면이 다시 여백을 두지 않게
            }
        }
    }

    private fun step() {
        run {
            // 12-01: 실시간이면 실제로 흐른 시간만큼 앞당긴다(틱이 늦어져도 실제 시계와 같이 간다, 실제 개입과 같게).
            val nowReal = SystemClock.elapsedRealtime()
            val elapsed = lastStepRealMs?.let { (nowReal - it).coerceIn(0L, MAX_STEP_MS) } ?: TICK_MS
            lastStepRealMs = nowReal
            if (realtime) clock.advance(elapsed)
            core.posture = if (sensor.running) sensor.input() else null
            core.evaluate(settingsStore.load())
            host.tick()
            recordRow(nowReal)
            updateStatus()
            renderLog()
        }
    }

    /** 12-01: 자세 기록 중이면 새 센서값마다 한 줄(실제 개입과 같은 입력·판정 값). */
    private fun recordRow(nowReal: Long) {
        val rec = state.recorder
        if (!rec.recording) return
        val input = core.posture
        if (rec.record(input) { recordRowOf(input, nowReal) }) recorderLabel.text = recorderText()
    }

    private fun recordRowOf(input: com.example.posturetosleep.ui.intervention.PostureInput?, nowReal: Long): PostureRecordRow {
        val p = host.driver.presenter
        val raw = input?.gravity
        val system = if (input != null) sensor.lastSystemRotation else null
        val virtual = if (input != null) sensor.virtual.rotation else null
        val content = raw?.let { ContentAxes.fromDevice(it, system ?: 0) }
        val vContent = raw?.let { ContentAxes.fromDevice(it, virtual ?: 0) }
        val target = p.controller.target
        val e = host.driver.lastFrame?.effect
        val j = host.driver.lastJudgement
        // 기준·윈도우는 지금 적용되는 개발자 설정 값(세션 전에는 tracker에 아직 반영되지 않으므로 설정에서 읽는다).
        val (outside, back) = ZoneThresholdSetting.thresholds()
        return PostureRecordRow(
            wall = ZonedDateTime.now(SleepWindows.ZONE), elapsedMs = nowReal, scenario = state.recorder.scenario,
            session = core.session.name, autoRotate = autoRotate(), displayRotation = system,
            virtualRotation = virtual, virtualMode = state.virtualRotation, virtualContent = vContent,
            virtualInstantDegrees = if (vContent != null && target != null) PostureAngle.degreesBetween(vContent, target) else null,
            raw = raw, content = content, target = target,
            instantDegrees = if (content != null && target != null) PostureAngle.degreesBetween(content, target) else null,
            meanDegrees = e?.angleDegrees, sideDegrees = j?.result?.sideDegrees, pitchDegrees = j?.result?.pitchDiffDegrees,
            zone = e?.takeIf { it.effectsOn }?.zone?.name ?: "-", status = e?.status?.name ?: "-", samples = e?.samples ?: 0,
            outsideDegrees = outside, returnDegrees = back, windowMs = ZoneWindowSetting.overrideMs ?: ZoneConfig.DEFAULT_WINDOW_MS
        )
    }

    /** 자동 회전 설정(1 = 켬). 읽지 못하면 null. */
    private fun autoRotate(): Int? =
        runCatching { Settings.System.getInt(c.contentResolver, Settings.System.ACCELEROMETER_ROTATION) }.getOrNull()

    private fun toggleRecording() {
        val rec = state.recorder
        if (rec.recording) {
            rec.stop()
            note("자세 기록 끝: ${rec.file?.name} (${rec.rows}줄)")
        } else {
            val f = rec.start(java.io.File(c.filesDir, "posture_logs"), ZonedDateTime.now(SleepWindows.ZONE))
            note("자세 기록 시작: ${f.name}" + if (!sensor.running) " · 실제 센서를 켜야 줄이 쌓여요" else "")
        }
        recorderLabel.text = recorderText()
    }

    private fun setScenario(s: PostureScenario) {
        state.recorder.scenario = s
        note("구간 표시: ${s.label}")
        recorderLabel.text = recorderText()
    }

    private fun recorderText(): String {
        val rec = state.recorder
        val rotate = when (autoRotate()) { 1 -> "켬"; 0 -> "꺼짐(휴대폰을 돌리면 자세가 바뀐 것으로 계산돼요)"; else -> "알 수 없음" }
        return "자세 기록: " + (if (rec.recording) "기록 중 ${rec.file?.name} · ${rec.rows}줄" else "꺼짐") +
            " · 지금 구간: ${rec.scenario.label}\n자동 회전: $rotate · 화면 회전 ${sensor.lastSystemRotation * 90}° / 가상 ${sensor.virtual.rotation * 90}°" +
            if (state.virtualRotation) " (가상으로 판정 중)" else ""
    }

    private fun header() = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setBackgroundColor(Palette.SURFACE)
        val p = DesignTokens.dp(c, 8f)
        setPadding(p, p, p, p)
        addView(DesignKit.text(c, "‹", 28f).apply {
            setPadding(DesignTokens.dp(c, 12f), 0, DesignTokens.dp(c, 12f), 0)
            isClickable = true
            contentDescription = "뒤로"
            setOnClickListener { onBack() }
        })
        addView(DesignKit.text(c, UiText.TEST_BANNER, DesignTokens.Type.CAPTION, Palette.WARNING, bold = true),
            LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        toolsButton = DesignKit.text(c, if (state.toolsOpen) "도구 닫기" else "도구 열기", DesignTokens.Type.CAPTION,
            Palette.PRIMARY, bold = true).apply {
            setPadding(p, p, p, p)
            isClickable = true
            setOnClickListener {
                state.toolsOpen = !state.toolsOpen
                tools.visibility = if (state.toolsOpen) View.VISIBLE else View.GONE
                text = if (state.toolsOpen) "도구 닫기" else "도구 열기"
            }
        }
        addView(toolsButton)
    }

    /** 흑백·가림 미리보기를 볼 가짜 앱 화면(색이 있는 카드). */
    private fun sampleApp(): View {
        val page = DesignKit.page(c).apply {
            addView(DesignKit.screenTitle(c, "가짜 앱 화면", "흑백·모서리 가림 미리보기를 보는 영역이에요."))
            for ((name, color) in listOf("빨강" to 0xFFE84048.toInt(), "초록" to 0xFF22A55B.toInt(), "파랑" to 0xFF2570F5.toInt(), "노랑" to 0xFFF5B800.toInt())) {
                addView(DesignKit.text(c, name, DesignTokens.Type.HEADLINE, Palette.ON_PRIMARY, bold = true).apply {
                    val p = DesignTokens.dp(c, 18f)
                    setPadding(p, p, p, p)
                    background = DesignKit.roundRect(c, color, DesignTokens.Radius.CARD)
                }, DesignKit.cardParams(c))
            }
        }
        return ScrollView(c).apply { setBackgroundColor(Palette.BACKGROUND); addView(page) }
    }

    private fun toolPanel() = LinearLayout(c).apply {
        orientation = LinearLayout.VERTICAL
        val p = DesignTokens.dp(c, 12f)
        setPadding(p, p, p, p)
        setBackgroundColor(Palette.SURFACE)
        addView(status)
        addView(row("트리거 조건 켜기/끄기" to { core.triggerOk = !core.triggerOk; note("가짜 A 트리거 조건: ${core.triggerOk}") },
            "다음 날(IDLE)" to { core.resetDay(); note("가짜 A: 새 날, IDLE") }))
        addView(row("+1분" to { clock.advance(60_000) }, "+5분" to { clock.advance(300_000) },
            "+10분" to { clock.advance(600_000) }, "+30분" to { clock.advance(1_800_000) }))
        addView(row("실시간 켜기/끄기" to { realtime = !realtime; note(if (realtime) "시계 실시간" else "시계 멈춤") },
            "시계 처음으로" to { clock.reset(DevInterventionState.startTime(settingsStore.load())); core.resetDay(); note("시계·상태 초기화") }))
        addView(sliderLabel)
        addView(slider)
        addView(sensorSwitch)
        addView(windowLabel)
        addView(windowSlider)
        addView(recorderLabel.apply { text = recorderText() })
        addView(virtualSwitch.apply {
            isChecked = state.virtualRotation
            setOnCheckedChangeListener { _, on ->
                state.virtualRotation = on
                note(if (on) "가상 자동 회전으로 판정(시험)" else "시스템 화면 회전으로 판정(실제 개입과 같음)")
            }
        })
        addView(row("자세 기록 시작/끝" to { toggleRecording() }, "구간 표시 없음" to { setScenario(PostureScenario.NONE) }))
        addView(row("목표 유지" to { setScenario(PostureScenario.HOLD) }, "작은 움직임" to { setScenario(PostureScenario.SMALL) }))
        addView(row("의도적 이탈" to { setScenario(PostureScenario.DEPART) }, "휴대폰 회전" to { setScenario(PostureScenario.ROTATE) }))
        addView(thresholdLabel)
        addView(row(*ZoneThresholdSetting.CHOICES.map { deg ->
            "기준 ${deg.toInt()}°" to { setThreshold(deg, ZoneThresholdSetting.hysteresis) }
        }.toTypedArray()))
        addView(row("히스테리시스 켜기/끄기 (돌아올 때 −${ZoneThresholdSetting.HYSTERESIS_GAP_DEGREES.toInt()}°)" to {
            setThreshold(ZoneThresholdSetting.outsideDegrees, !ZoneThresholdSetting.hysteresis)
        }))
        addView(DesignKit.text(c, "시험 후보(IDLE에서만 목표로 들어가요)", DesignTokens.Type.CAPTION, Palette.SUBTEXT, bold = true))
        for (pair in DevInterventionCandidates.CANDIDATES.chunked(2)) {
            addView(row(*pair.map { (label, cand) -> label to { chooseCandidate(label, cand.candidateId) } }.toTypedArray()))
        }
        addView(row("지금 자세를 목표로(센서)" to { captureTarget() }))
        addView(row("화면 끄기/켜기" to { core.setScreen(!core.screenOn()) }))
        addView(row("개입 화면 내리기/올리기" to {
            host.screenCollapsed = !host.screenCollapsed
            state.screenCollapsed = host.screenCollapsed
            note(if (host.screenCollapsed) "개입 화면 내림(아래 앱 화면 보기)" else "개입 화면 올림")
        }))
        addView(DesignKit.text(c, "기록 (A가 남길 이벤트 · 시험, 저장 안 함)", DesignTokens.Type.CAPTION, Palette.SUBTEXT, bold = true).apply {
            setPadding(0, p, 0, 0)
        })
        addView(logView)
    }

    /** [개발자 모드] 목표 밖 기준(15°가 기본이면 저장하지 않음)과 히스테리시스를 바꾼다. 다음 판단부터 적용된다. */
    private fun setThreshold(outsideDegrees: Double?, hysteresis: Boolean) {
        val out = outsideDegrees?.takeIf { it != ZoneConfig.DEFAULT_OUTSIDE_DEGREES }
        ZoneWindowStore.saveThresholds(c, out, hysteresis)
        note("판단 기준 변경: ${ZoneThresholdSetting.label()}")
    }

    private fun chooseCandidate(label: String, id: String) {
        if (core.session != SessionState.IDLE) { note("목표는 IDLE에서만 바꿀 수 있어요(시작 확인부터 잠김)"); return }
        candidates.selectNow(id)
        state.driver.manualTarget = false
        state.driver.candidates = candidates.loadNow()
        note("시험 후보 목표: $label")
    }

    private fun captureTarget() {
        if (core.session != SessionState.IDLE) { note("목표는 IDLE에서만 바꿀 수 있어요"); return }
        val input = sensor.input() ?: run { note("센서값이 없어요(센서를 먼저 켜세요)"); return }
        val p = host.driver.presenter
        if (p.captureDevTarget(input) && p.controller.setTarget(p.judge.target)) {
            state.driver.manualTarget = true
            note("지금 자세를 시험 목표로 저장(DEV_SENSOR_CAPTURE)")
        } else note("목표를 저장하지 못했어요")
    }

    /** [개발자 시험] 영역·판단 상태가 바뀔 때 logcat에 남긴다(실기기 시간 측정용, 기록·서버 저장 없음). */
    private var loggedZone: String? = null

    private fun updateStatus() {
        recorderLabel.text = recorderText()
        windowLabel.text = "판단 윈도우: ${(ZoneWindowSetting.overrideMs ?: ZoneConfig.DEFAULT_WINDOW_MS) / 1000}초 (2~10초, 기본 3초)"
        thresholdLabel.text = "판단 기준: ${ZoneThresholdSetting.label()}" +
            if (ZoneThresholdSetting.isOverridden) " (시험 설정)" else " (기본)"
        val e = host.driver.lastFrame?.effect
        val zoneKey = e?.takeIf { it.effectsOn }?.let { "${it.zone} ${it.status}" }
        val j = host.driver.lastJudgement
        if (zoneKey != loggedZone) {
            loggedZone = zoneKey
            Log.i("DevZone", "zone=${e?.zone} status=${e?.status} angle=${e?.angleDegrees?.let { f(it) }} samples=${e?.samples}" +
                " rule=[${ZoneThresholdSetting.label()}] guide=${j?.method} side=${j?.result?.sideDegrees?.let { f(it) }}" +
                " pitch=${j?.result?.pitchDiffDegrees?.let { f(it) }}")
        }
        sliderLabel.text = if (sensor.running) "최근 윈도우 이동평균 각도(센서): ${e?.angleDegrees?.let { f(it) } ?: "-"}° · ${ZoneThresholdSetting.label()}"
        else "슬라이더 ${f(slider.progress / 10.0)}° (이동평균 ${e?.angleDegrees?.let { f(it) } ?: "-"}°) · 처음 윈도우 수집 후 1초마다 판단"
        status.text = buildString {
            appendLine("시험 시각: ${clock.wall().format(DT)}  화면: ${if (core.screenOn()) "켜짐" else "꺼짐"}")
            appendLine("세션: ${core.session}${core.sessionId?.let { " ($it)" } ?: " (세션 없음)"}")
            appendLine("자세 영역: ${e?.takeIf { it.effectsOn }?.let { "${it.zone ?: "판단 전"} · ${it.status.label}" +
                " · 최근 윈도우 샘플 ${it.samples}개" + (it.spreadDegrees?.let { s -> " · 흩어짐 ${f(s)}°" } ?: "") } ?: "-"}")
            appendLine("가림 방식(시험 설정): ${maskStore.load().style.label}")
            val judge = host.driver.presenter.judge
            // 6단계: 이전 진단 화면에만 있던 판정 상세를 함께 보여 준다.
            appendLine("목표 출처: ${judge.source ?: "없음"}${judge.candidateId?.let { " ($it)" } ?: ""}")
            appendLine(j?.let { "3D 안내 판정: ${it.method.label} · 좌우(옆 기울기) ${f(it.result.sideDegrees)}° · " +
                "위아래 ${f(it.result.pitchDiffDegrees)}° · 전체 ${f(it.result.totalDegrees)}°" } ?: "3D 안내 판정: ${if (sensor.running) "센서값 없음·목표 없음·일시정지" else "슬라이더(각도만)"}")
            append("화면 꺼짐 누적: ${core.screenOffMinutes()?.let { "${f(it)}분 / 30분" } ?: "-"}")
        }
    }

    /** 기록은 보존 상태에 쌓는다(회전 뒤에도 남음). */
    private fun note(line: String) {
        state.record(line)
        renderLog()
    }

    private fun renderLog() {
        if (shownLogVersion == state.logVersion) return
        shownLogVersion = state.logVersion
        logView.text = state.logLines.joinToString("\n")
    }

    private fun row(vararg items: Pair<String, () -> Unit>) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        for ((label, action) in items) {
            addView(DesignKit.outlineButton(c, label) { action() }.apply {
                textSize = DesignTokens.Type.CAPTION
                minHeight = DesignTokens.dp(c, 40f)
            }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                val m = DesignTokens.dp(c, 3f)
                setMargins(m, m, m, m)
            })
        }
    }

    private fun f(v: Double) = String.format(Locale.US, "%.1f", v)

    /** 직전 틱의 실제 시각(실시간 진행용). 화면이 다시 붙으면 처음부터 잰다. */
    private var lastStepRealMs: Long? = null

    private companion object {
        const val TICK_MS = 200L
        /** 화면이 오래 떨어졌다 붙어도 한 번에 앞당기는 최대 시간(회전 중 멈춤은 기존 동작대로). */
        const val MAX_STEP_MS = 2_000L
        val DT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d(E) HH:mm:ss", Locale.KOREAN)
    }
}
