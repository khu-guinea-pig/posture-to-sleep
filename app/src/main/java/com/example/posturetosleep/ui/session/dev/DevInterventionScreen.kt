package com.example.posturetosleep.ui.session.dev

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.intervention.dev.DevPostureSensor
import com.example.posturetosleep.ui.session.InterventionHost
import com.example.posturetosleep.ui.session.UiText
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * [개발자 시험 전용] 개입 화면 시험(5단계). 최종 부품([InterventionHost]의 확인 시트·개입 화면)을 가짜 A로 돌려 본다.
 * - 위: "시험 흐름 · 기록·서버 저장 안 함"
 * - 가운데: 가짜 앱 화면 + 개입 층(흑백·테두리·가림은 이 영역 안 미리보기)
 * - 아래: 시험 도구(가짜 시계, 트리거, 슬라이더/센서, 시험 후보, 30초 유지, 화면 끄기, 기록)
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
    private val handler = Handler(Looper.getMainLooper())
    private val clock get() = state.clock
    private val logView = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.SUBTEXT)
    private var shownLogVersion = -1
    private val core get() = state.core
    private val candidates get() = state.candidates
    private val stage = FrameLayout(c)
    // 보존된 driver를 넘긴다(새로 만들지 않음) -> 회전 뒤 명령을 다시 보내지 않는다.
    private val host = InterventionHost(c, state.core, state.candidates, settingsStore, filterTarget = stage,
        clock = state.clock, autoTick = false, driver = state.driver)
    // 센서는 Context를 잡으므로 보존하지 않는다. 보존된 판정기(목표·머리 방향)로 새로 만들고, 켜져 있었으면 붙을 때 다시 켠다.
    private val sensor = DevPostureSensor(c, state.driver.presenter.judge)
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
    private val tools = ScrollView(c)
    private lateinit var toolsButton: TextView

    val root: View

    init {
        host.extraDeviation = { if (sensor.running) null else slider.progress / 10.0 }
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
                handler.post(ticker) // 가짜 시계는 틱에서만 진행 -> 분리된 동안에는 멈춤
            }
            override fun onDetachedFromWindow() {
                handler.removeCallbacks(ticker)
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

    private val ticker = object : Runnable {
        override fun run() {
            if (realtime) clock.advance(TICK_MS)
            core.posture = if (sensor.running) sensor.input() else null
            val deviation = if (sensor.running) host.driver.lastJudgement?.result?.equivalentDegrees else slider.progress / 10.0
            core.evaluate(settingsStore.load(), deviation)
            host.tick()
            updateStatus(deviation)
            renderLog()
            handler.postDelayed(this, TICK_MS)
        }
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
            addView(DesignKit.screenTitle(c, "가짜 앱 화면", "흑백·테두리·가림 미리보기를 보는 영역이에요."))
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
        addView(DesignKit.text(c, "시험 후보(IDLE에서만 목표로 들어가요)", DesignTokens.Type.CAPTION, Palette.SUBTEXT, bold = true))
        for (pair in DevInterventionCandidates.CANDIDATES.chunked(2)) {
            addView(row(*pair.map { (label, cand) -> label to { chooseCandidate(label, cand.candidateId) } }.toTypedArray()))
        }
        addView(row("지금 자세를 목표로(센서)" to { captureTarget() }))
        addView(row("30초 유지 즉시 완료" to { core.completeHoldNow() },
            "화면 끄기/켜기" to { core.setScreen(!core.screenOn()) }))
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

    private fun updateStatus(deviation: Double?) {
        val e = host.driver.lastFrame?.effect
        val j = host.driver.lastJudgement
        sliderLabel.text = if (sensor.running) "판정값: ${deviation?.let { f(it) } ?: "-"} (센서" +
            (j?.let { " · ${it.method.label}" } ?: "") + ")"
        else "판정값(슬라이더): ${f(slider.progress / 10.0)} · 20 = 경계, 15 이하 유지 시 가짜 A가 30초를 쌓아요"
        status.text = buildString {
            appendLine("시험 시각: ${clock.wall().format(DT)}  화면: ${if (core.screenOn()) "켜짐" else "꺼짐"}")
            appendLine("세션: ${core.session}${core.sessionId?.let { " ($it)" } ?: " (세션 없음)"}")
            appendLine("단계: ${e?.stage ?: "-"} · 알림: ${e?.level ?: "-"} · 가림 ${e?.let { pct(it.obscureProgress) } ?: "-"}")
            val judge = host.driver.presenter.judge
            appendLine("가짜 A 유지: ${f(core.holdSeconds())}초 / 30초")
            // 6단계: 이전 진단 화면에만 있던 판정 상세를 함께 보여 준다.
            appendLine("목표 출처: ${judge.source ?: "없음"}${judge.candidateId?.let { " ($it)" } ?: ""} · 머리 방향: " +
                if (judge.head != null) "고정됨" else "없음(중력 방식)")
            appendLine(j?.let { "판정: ${it.method.label} · 판정값 ${f(it.result.equivalentDegrees)} · 좌우 ${f(it.result.rollDiffDegrees)}° · " +
                "위아래 ${f(it.result.pitchDiffDegrees)}°" } ?: "판정: ${if (sensor.running) "센서값 없음·목표 없음·일시정지" else "슬라이더(판정값만)"}")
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
    private fun pct(v: Double) = String.format(Locale.US, "%.0f%%", v * 100)

    private companion object {
        const val TICK_MS = 200L
        val DT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d(E) HH:mm:ss", Locale.KOREAN)
    }
}
