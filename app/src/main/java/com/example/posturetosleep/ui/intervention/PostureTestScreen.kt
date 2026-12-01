package com.example.posturetosleep.ui.intervention

import android.content.Context
import android.graphics.Canvas
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.os.SystemClock
import android.util.AttributeSet
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.PostureCandidate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale

/**
 * B 시험 화면: 가짜 후보·가짜 현재 자세·가짜 세션으로 각도, 채도, 가림 흐름을 확인한다.
 *
 * 실제 시스템 채도와 오버레이 창은 적용하지 않고, 화면 안 미리보기 영역에만 효과를 그린다.
 * 실제 연결 시 이 화면의 가짜 입력 부분만 바꾸고 [InterventionEffectController]는 그대로 쓴다.
 */
class PostureTestScreen(
    private val context: Context,
    private val candidateSource: CandidateSource = FakeCandidateSource(),
    private val controller: InterventionEffectController = InterventionEffectController(),
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    header: String? = null,
    /**
     * 화면을 다시 그릴 때마다 계산 결과를 받는 출력 연결 지점.
     * 나중에 실제 오버레이 창([InterventionOverlayView])을 여기에 연결한다. 기본값은 아무것도 하지 않는다.
     */
    private val effectSink: (EffectState) -> Unit = {}
) {
    /** 붙어 있는 동안만 도는 틱(7단계 누수 수정: 떨어진 뒤 다시 예약되지 않음). */
    private val ticker = com.example.posturetosleep.ui.session.SafeTicker(RENDER_INTERVAL_MS)
    private val loadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val candidateGroup = RadioGroup(context)
    private val candidateById = mutableMapOf<Int, PostureCandidate>()
    private val candidateMessage = text("후보 불러오는 중…")

    private val axisBars = List(3) { SeekBar(context) }
    private val axisLabels = List(3) { text("") }
    private val sensorMissing = CheckBox(context).apply { text = "센서값 없음 (gravity = null)" }

    private val sessionText = text("")
    private val statusText = text("")
    private val resultText = text("").apply { textSize = 16f }

    // root보다 먼저 선언해야 root 초기화 시점에 null이 아니다.
    private val onAxisChanged = object : SeekBar.OnSeekBarChangeListener {
        override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) =
            updateAxisLabels()

        override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
        override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
    }

    private val colorSample = ColorSampleView(context)
    private val obscureView = CornerMaskView(context)
    private val previewPaint = Paint()


    /** null이면 다음 tick에 바로 가짜 센서값을 넣는다. */
    private var lastSensorPushMs: Long? = null

    private fun step() {
        run {
            val now = clock()
            // 가짜 센서: A의 실제 갱신 주기를 모르므로 시험값 주기로 최신 값을 넣는다.
            val last = lastSensorPushMs
            if (last == null || now - last >= FAKE_SENSOR_INTERVAL_MS) {
                lastSensorPushMs = now
                // 11-30 방식: 원시 중력을 이동평균 윈도우에 넣어 목표와의 각도(15°)로 영역을 정한다.
                controller.onGravity(currentFakeGravity(), now)
            }
            render(now)
        }
    }

    val root: View = ScrollView(context).apply {
        // targetSdk 35부터 edge-to-edge가 강제되므로 상태 표시줄·내비게이션 바만큼 띄운다.
        fitsSystemWindows = true
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 48)

            header?.let { addView(text(it).apply { textSize = 14f }) }
            addView(title("B 시험 화면 (가짜 입력)"))

            addView(title("1. 목표 자세 후보"))
            addView(candidateMessage)
            addView(candidateGroup)

            addView(title("2. 현재 자세 (가짜 gravity, m/s²)"))
            axisBars.forEachIndexed { i, bar ->
                bar.min = -AXIS_RANGE_CENTI
                bar.max = AXIS_RANGE_CENTI
                bar.setOnSeekBarChangeListener(onAxisChanged)
                addView(axisLabels[i])
                addView(bar)
            }
            addView(sensorMissing)
            addView(button("현재 자세를 선택한 목표에 맞추기") { matchTarget() })

            addView(title("3. 세션 (가짜 상태 — 실제는 A가 관리)"))
            addView(sessionText)
            addView(statusText)
            addView(button("알림 표시 (IDLE → CONFIRMATION)") {
                moveSession(SessionState.CONFIRMATION, from = setOf(SessionState.IDLE))
            })
            addView(button("수락 (CONFIRMATION → ACTIVE)") {
                moveSession(SessionState.ACTIVE, from = setOf(SessionState.CONFIRMATION))
            })
            addView(button("일시정지 (ACTIVE → PAUSED)") {
                moveSession(SessionState.PAUSED, from = setOf(SessionState.ACTIVE))
            })
            addView(button("재개 (PAUSED → ACTIVE)") {
                moveSession(SessionState.ACTIVE, from = setOf(SessionState.PAUSED))
            })
            addView(button("당일 취소 (ACTIVE → CANCELLED_TODAY)") {
                moveSession(SessionState.CANCELLED_TODAY, from = setOf(SessionState.ACTIVE))
            })
            addView(button("화면 꺼짐 30분 종료 (ACTIVE → CLOSED)") {
                moveSession(SessionState.CLOSED, from = setOf(SessionState.ACTIVE))
            })
            addView(button("시험 초기화 (→ IDLE)") {
                moveSession(SessionState.IDLE, from = SessionState.entries.toSet())
            })

            addView(title("5. 결과"))
            addView(resultText)
            addView(FrameLayout(context).apply {
                addView(colorSample, FrameLayout.LayoutParams(MATCH, PREVIEW_HEIGHT_PX))
                addView(obscureView, FrameLayout.LayoutParams(MATCH, PREVIEW_HEIGHT_PX))
            }, LinearLayout.LayoutParams(MATCH, PREVIEW_HEIGHT_PX))
            addView(text("미리보기 영역에만 흑백(목표 밖)·모서리 가림(목표 안, 실제 개입 기본값)을 적용합니다."))
        })

        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                ticker.start({ v.isAttachedToWindow }) { step() }
            }

            override fun onViewDetachedFromWindow(v: View) {
                ticker.stop()
                loadScope.cancel()
            }
        })
    }

    init {
        colorSample.setLayerType(View.LAYER_TYPE_HARDWARE, previewPaint)
        axisBars[2].progress = AXIS_RANGE_CENTI // 초기값: (0, 0, 9.81) 화면이 위를 향해 누운 자세
        updateAxisLabels()
        candidateGroup.setOnCheckedChangeListener { _, checkedId -> onCandidateChecked(checkedId) }
        loadCandidates()
    }

    private fun loadCandidates() {
        loadScope.launch {
            val result = runCatching { candidateSource.candidates() }
            root.post { showCandidates(result) }
        }
    }

    private fun showCandidates(result: Result<List<PostureCandidate>>) {
        val candidates = result.getOrElse {
            candidateMessage.text = "후보 조회 실패: ${it.javaClass.simpleName}"
            return
        }
        if (candidates.isEmpty()) {
            // [문서] 후보 0개면 기본 자세로 대체하지 않고 개입하지 않는다.
            candidateMessage.text = "후보가 없어 개입할 수 없습니다."
            return
        }
        val defaultId = DefaultCandidateOrder.defaultCandidate(candidates)?.candidateId
        candidateGroup.removeAllViews()
        candidateById.clear()
        var defaultViewId = View.NO_ID
        DefaultCandidateOrder.sorted(candidates).forEachIndexed { index, c ->
            val viewId = View.generateViewId()
            candidateById[viewId] = c
            if (c.candidateId == defaultId) defaultViewId = viewId
            candidateGroup.addView(RadioButton(context).apply {
                id = viewId
                text = describe(index + 1, c, isDefault = c.candidateId == defaultId)
            })
        }
        candidateMessage.text = "선택하지 않으면 US-08 순서의 첫 후보(기본)를 씁니다."
        // 시험 화면에서는 선택 없음 = 기본 후보로 표시한다. 실제 선택 확정은 RPC 성공 후다.
        candidateGroup.check(defaultViewId)
    }

    private fun onCandidateChecked(viewId: Int) {
        val candidate = candidateById[viewId] ?: return
        // 실제 흐름: ExperimentApi.selectCandidate 성공 → AppCommand.CandidateSelected → A가 상태 갱신.
        if (!controller.setTarget(candidate.representativeGravity)) {
            statusText.text = "개입 중에는 목표 자세를 바꿀 수 없습니다. (시험안)"
        }
    }

    private fun moveSession(to: SessionState, from: Set<SessionState>) {
        if (controller.session !in from) {
            statusText.text = "허용되지 않는 전이: ${controller.session} → $to"
            return
        }
        statusText.text = "${controller.session} → $to"
        controller.onSessionChanged(to)
        // 세션이 바뀌면 바로 현재 자세를 다시 판정한다.
        lastSensorPushMs = null
    }

    private fun matchTarget() {
        val target = controller.target ?: return
        listOf(target.x, target.y, target.z).forEachIndexed { i, v ->
            axisBars[i].progress = (v * 100).toInt().coerceIn(-AXIS_RANGE_CENTI, AXIS_RANGE_CENTI)
        }
    }

    private fun currentFakeGravity(): GravityVector? {
        if (sensorMissing.isChecked) return null
        return GravityVector(axisValue(0), axisValue(1), axisValue(2))
    }

    private fun axisValue(i: Int): Double = axisBars[i].progress / 100.0

    private fun render(now: Long) {
        val state = controller.state()
        val locked = InterventionEffectController.isTargetLocked(controller.session)
        for (i in 0 until candidateGroup.childCount) candidateGroup.getChildAt(i).isEnabled = !locked

        sessionText.text = "세션: ${controller.session}" + if (locked) "  (목표 변경 잠김)" else ""
        resultText.text = buildString {
            appendLine("효과 적용: ${if (state.effectsOn) "예" else "아니오"}")
            appendLine("자세 영역: ${state.zone ?: "판단 전"} (${state.status.label}, 최근 윈도우 샘플 ${state.samples}개)")
            appendLine("각도(최근 윈도우 이동평균): ${state.angleDegrees?.let { fmt(it) } ?: "-"}° (${ZoneThresholdSetting.label()})")
            append("효과: ${when { state.grayscale -> "흑백"; state.cornerMask -> "모서리 가림"; else -> "없음" }}")
        }

        previewPaint.colorFilter = ColorMatrixColorFilter(
            ColorMatrix().apply { setSaturation(if (state.grayscale) 0f else 1f) }
        )
        colorSample.setLayerPaint(previewPaint)
        obscureView.settings = if (state.cornerMask) MaskSettings.REAL_INTERVENTION else null
        effectSink(state)
    }

    private fun updateAxisLabels() {
        listOf("X", "Y", "Z").forEachIndexed { i, axis ->
            axisLabels[i].text = "$axis = ${fmt(axisValue(i))}"
        }
    }

    private fun describe(order: Int, c: PostureCandidate, isDefault: Boolean): String {
        val g = c.representativeGravity
        return "후보 $order${if (isDefault) " (기본)" else ""} · 빈도 ${c.frequency} · " +
            "마지막 관측 ${c.lastObservedOn}\n(${fmt(g.x)}, ${fmt(g.y)}, ${fmt(g.z)})"
    }

    private fun text(value: String) = TextView(context).apply {
        text = value
        textSize = 15f
    }

    private fun title(value: String) = text(value).apply {
        textSize = 18f
        setPadding(0, 32, 0, 8)
    }

    private fun button(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label
        isAllCaps = false
        setOnClickListener { onClick() }
    }

    private fun fmt(value: Double) = String.format(Locale.US, "%.2f", value)

    private companion object {
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        const val PREVIEW_HEIGHT_PX = 480
        const val AXIS_RANGE_CENTI = 981
        const val RENDER_INTERVAL_MS = 200L

        /** [시험값] A의 AppState.gravity 실제 갱신 주기를 모르므로 DB 샘플 주기와 같은 1초로 가정. */
        const val FAKE_SENSOR_INTERVAL_MS = 1_000L
    }
}

/** 채도 변화를 눈으로 보기 위한 색 띠. */
class ColorSampleView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint()
    private val colors = intArrayOf(
        Color.rgb(230, 57, 70), Color.rgb(244, 162, 97), Color.rgb(233, 196, 106),
        Color.rgb(42, 157, 143), Color.rgb(69, 123, 157), Color.rgb(155, 93, 229)
    )

    override fun onDraw(canvas: Canvas) {
        val stripe = width.toFloat() / colors.size
        colors.forEachIndexed { i, color ->
            paint.color = color
            canvas.drawRect(i * stripe, 0f, (i + 1) * stripe, height.toFloat(), paint)
        }
    }
}
