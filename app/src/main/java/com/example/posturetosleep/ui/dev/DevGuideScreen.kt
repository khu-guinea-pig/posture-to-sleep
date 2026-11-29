package com.example.posturetosleep.ui.dev

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.ui.candidate.CandidateListModel
import com.example.posturetosleep.ui.candidate.CandidateLoad
import com.example.posturetosleep.ui.candidate.DevTestCandidates
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.guide.GuideInput
import com.example.posturetosleep.ui.guide.GuideOrientationTracker
import com.example.posturetosleep.ui.guide.PostureGuideView
import com.example.posturetosleep.ui.guide.render
import com.example.posturetosleep.ui.intervention.Judgement
import com.example.posturetosleep.ui.intervention.PostureJudge
import com.example.posturetosleep.ui.intervention.TargetSource
import com.example.posturetosleep.ui.intervention.dev.DevPostureSensor
import com.example.posturetosleep.ui.session.UiText
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * [개발자 시험 전용] 3D 자세 안내 단독 시험(6단계).
 * - 판정은 기존 [PostureJudge] 그대로, 3D는 [PostureGuideView] 하나에 [GuideInput.from](판정의 current/target)으로 넘긴다.
 * - 목표: 시험 후보([DevTestCandidates], 기존 FakeCandidateSource 읽기 전용) 또는 "지금 자세를 목표로"(센서 캡처).
 * - 표시: 판정값·좌우·위아래·판정 방식·목표 출처·머리 방향.
 * 시험 결과는 이 화면 안에만 있다(홈·AppState·서버·실제 후보 선택에 저장하지 않음).
 */
/**
 * [개발자 시험 전용] 3D 안내 시험의 상태 묶음(7단계 3차). 화면 회전 동안 `RetainedUiState.devState`로 넘긴다.
 * **View·Activity·Context·Handler·Runnable·SensorEventListener·Filament 객체를 넣지 않는다.**
 * 판정기(목표·출처·후보 ID·머리 방향), 시험 후보 저장소, 센서 켬 표시, 기록만 둔다. 시험 경로에서 빠지면 버려진다.
 */
class DevGuideState {
    val judge = PostureJudge()
    val candidates = DevTestCandidates()
    var sensorOn = false
    val lines = ArrayDeque<String>()
    var logVersion = 0
        private set

    fun record(line: String) {
        lines.addFirst(line)
        while (lines.size > 20) lines.removeLast()
        logVersion++
    }
}

class DevGuideScreen(
    private val context: Context,
    /** 7단계 3차: 회전 동안 보존되는 시험 상태. */
    private val state: DevGuideState,
    private val onBack: () -> Unit
) {
    private val c = context
    private val handler = Handler(Looper.getMainLooper())
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val judge get() = state.judge
    // 센서는 Context를 잡으므로 보존하지 않는다. 보존된 판정기로 새로 만들고, 켜져 있었으면 붙을 때 한 번 다시 켠다.
    private val sensor = DevPostureSensor(c, state.judge)
    private val candidates get() = state.candidates
    private var shownLogVersion = -1
    private val orientation = GuideOrientationTracker()
    private val guideBox = FrameLayout(c).apply {
        background = DesignKit.roundRect(c, Palette.NIGHT, DesignTokens.Radius.CARD)
        clipToOutline = true
    }
    private var guide: PostureGuideView? = null
    private var lastJudgement: Judgement? = null
    private val status = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.TEXT)
    private val log = DesignKit.text(c, "", DesignTokens.Type.CAPTION, Palette.SUBTEXT)
    private val candidateRows = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val sensorSwitch = CheckBox(c).apply {
        text = if (sensor.available) "실제 센서 쓰기" else "실제 센서 없음(이 기기에 회전 벡터 센서 없음)"
        isEnabled = sensor.available
    }

    val root: View

    init {
        val page = DesignKit.page(c).apply {
            addView(DesignKit.topBar(c, onBack = onBack))
            addView(DesignKit.screenTitle(c, "3D 자세 안내 시험"))
            addView(DesignKit.text(c, UiText.TEST_BANNER, DesignTokens.Type.CAPTION, Palette.WARNING, bold = true).apply {
                val p = DesignTokens.dp(c, 12f)
                setPadding(p, p, p, p)
                gravity = Gravity.CENTER
                background = DesignKit.roundRect(c, Palette.SURFACE, DesignTokens.Radius.BADGE).apply {
                    setStroke(DesignTokens.dp(c, 1.2f), Palette.WARNING)
                }
            }, DesignKit.cardParams(c))
            addView(guideBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, DesignTokens.dp(c, 320f)).apply {
                bottomMargin = DesignTokens.dp(c, 12f)
            })
            addView(DesignKit.card(c).apply { addView(status) }, DesignKit.cardParams(c))
            addView(sensorSwitch)
            addView(DesignKit.outlineButton(c, "지금 자세를 목표로 (센서 캡처)") { capture() }, DesignKit.buttonParams(c))
            addView(DesignKit.outlineButton(c, "머리 방향 다시 고정 (지금 자세)") { anchor() }, DesignKit.buttonParams(c))
            addView(DesignKit.sectionTitle(c, "시험 후보 (${CandidateListModel.TEST_BANNER})"))
            addView(candidateRows)
            addView(DesignKit.sectionTitle(c, "기록 (이 화면 안에만)"))
            addView(log)
        }
        sensorSwitch.isChecked = state.sensorOn && sensor.available // 리스너를 달기 전에(여기서 센서를 켜지 않음)
        sensorSwitch.setOnCheckedChangeListener { _, on ->
            if (on) {
                if (!sensor.start()) sensorSwitch.isChecked = false else { state.sensorOn = true; note("센서 켬") }
            } else { sensor.stop(); state.sensorOn = false; note("센서 끔") }
        }
        root = object : FrameLayout(c) {
            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                attachGuide() // 3D는 보존하지 않고 새로 만든다
                if (state.sensorOn && !sensor.running) sensor.start() // 켜져 있던 경우에만, 한 번
                handler.post(ticker)
            }
            override fun onDetachedFromWindow() {
                handler.removeCallbacks(ticker)
                scope.coroutineContext.cancelChildren()
                sensor.stop() // 이전 화면의 리스너 해제(보존 상태의 sensorOn은 그대로)
                detachGuide() // 떼면 Filament 엔진·모델 해제
                super.onDetachedFromWindow()
            }
        }.apply { addView(DesignKit.scrollPage(c, page)) }
        renderLog()
        loadCandidates()
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun tick() {
        val input = if (sensor.running) sensor.input() else null
        val j = input?.let { judge.judge(it) }
        lastJudgement = j
        orientation.update(input?.rotationMatrix, judge.head, input?.displayRotation ?: 0)
        val target = judge.target
        val g = guide
        if (g != null && target != null) {
            val guideInput = if (j != null) GuideInput.from(j, orientation = orientation) else GuideInput(current = null, target = target)
            g.render(guideInput, SystemClock.elapsedRealtime())
        }
        status.text = buildString {
            appendLine("목표 출처: ${sourceLabel(judge.source)}${judge.candidateId?.let { " ($it)" } ?: ""}")
            appendLine("목표 벡터: ${target?.let { "(${f(it.x)}, ${f(it.y)}, ${f(it.z)})" } ?: "없음"}")
            appendLine("머리 방향: ${if (judge.head != null) "고정됨" else "없음(중력 방식)"} · 센서: ${if (sensor.running) "켜짐" else "꺼짐"}")
            if (j != null) {
                appendLine("판정값: ${f(j.result.equivalentDegrees)} (20 = 경계)")
                appendLine("좌우: ${f(j.result.rollDiffDegrees)}° · 위아래: ${f(j.result.pitchDiffDegrees)}°")
                append("판정 방식: ${j.method.label}")
            } else append(when {
                target == null -> "판정: 목표를 먼저 정하세요(시험 후보 또는 센서 캡처)"
                !sensor.running -> "판정: 센서를 켜면 현재 자세를 판정해요(지금은 목표 자세만 그림)"
                else -> "판정: 센서값 없음"
            })
        }
    }

    private fun loadCandidates() {
        scope.launch {
            val load = candidates.load()
            root.post { if (root.isAttachedToWindow) showCandidates(load) } // 분리된 화면에는 반영하지 않음
        }
    }

    private fun showCandidates(load: CandidateLoad) {
        candidateRows.removeAllViews()
        val loaded = load as? CandidateLoad.Loaded ?: return
        for (item in CandidateListModel.items(loaded.candidates, loaded.selectedCandidateId)) {
            candidateRows.addView(DesignKit.outlineButton(c,
                "${item.label} · ${CandidateListModel.tiltText(item.tilt)}") { choose(item.label, item.candidate) },
                DesignKit.buttonParams(c, 6f))
        }
    }

    private fun choose(label: String, candidate: PostureCandidate) {
        judge.setCandidateTarget(candidate)
        scope.launch { candidates.select(candidate.candidateId) } // 이 시험 객체 안에만 남는다
        val anchored = sensor.input()?.let { judge.anchorHead(it) } == true
        note("시험 후보 목표: $label" + if (anchored) " · 머리 방향 고정" else "")
    }

    private fun capture() {
        val input = sensor.input() ?: run { note("센서값이 없어요(센서를 먼저 켜세요)"); return }
        note(if (judge.captureCurrentAsTarget(input)) "지금 자세를 시험 목표로 저장(머리 방향 고정)" else "저장하지 못했어요")
    }

    private fun anchor() {
        val input = sensor.input() ?: run { note("센서값이 없어요"); return }
        note(if (judge.anchorHead(input)) "머리 방향 고정" else "회전 행렬이 없어 고정하지 못했어요")
    }

    private fun attachGuide() {
        if (guide != null) return
        guide = PostureGuideView(c).also {
            guideBox.addView(it, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT))
        }
    }

    private fun detachGuide() {
        val g = guide ?: return
        guide = null
        guideBox.removeView(g) // 떼면 Filament 엔진·모델이 해제된다
        orientation.reset()
    }

    /** 기록은 보존 상태에 쌓는다(회전 뒤에도 남음). */
    private fun note(line: String) {
        state.record(line)
        renderLog()
    }

    private fun renderLog() {
        if (shownLogVersion == state.logVersion) return
        shownLogVersion = state.logVersion
        log.text = state.lines.joinToString("\n")
    }

    private fun sourceLabel(s: TargetSource?) = when (s) {
        TargetSource.CANDIDATE -> "시험 후보(CANDIDATE 경로)"
        TargetSource.DEV_SENSOR_CAPTURE -> "센서 캡처(DEV_SENSOR_CAPTURE)"
        null -> "없음"
    }

    private fun f(v: Double) = String.format(Locale.US, "%.1f", v)

    private companion object {
        const val TICK_MS = 100L
    }
}
