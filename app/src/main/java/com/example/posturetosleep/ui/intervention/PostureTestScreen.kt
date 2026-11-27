package com.example.posturetosleep.ui.intervention

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Bitmap
import android.graphics.Paint
import android.graphics.Rect
import android.hardware.input.InputManager
import android.os.Handler
import android.os.Looper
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
import kotlin.math.min

/**
 * B 시험 화면: 가짜 후보·가짜 현재 자세·가짜 세션으로 각도, 채도, 가림 흐름을 확인한다.
 *
 * 실제 시스템 채도와 오버레이 창은 적용하지 않고, 화면 안 미리보기 영역에만 효과를 그린다.
 * 실제 연결 시 이 화면의 가짜 입력 부분만 바꾸고 [InterventionEffectController]는 그대로 쓴다.
 */
class PostureTestScreen(
    private val context: Context,
    private val candidateSource: CandidateSource = FakeCandidateSource(),
    private val controller: InterventionEffectController =
        InterventionEffectController(obscureFullDurationMs = DEMO_OBSCURE_FULL_DURATION_MS),
    private val clock: () -> Long = SystemClock::elapsedRealtime,
    header: String? = null,
    /**
     * 화면을 다시 그릴 때마다 계산 결과를 받는 출력 연결 지점.
     * 나중에 실제 오버레이 창([InterventionOverlayView])을 여기에 연결한다. 기본값은 아무것도 하지 않는다.
     */
    private val effectSink: (EffectState) -> Unit = {}
) {
    private val handler = Handler(Looper.getMainLooper())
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
    private val washView = GrayWashView(context)
    private val obscureView = CornerObscureView(context)
    /** [시험안] 회색 막 색. 버튼으로 바꿔 비교한다. */
    private var washConfig = GrayWashConfig()

    /** [시험값] 터치 통과를 위한 가림 창 alpha 상한: 0.50과 기기 한도 중 작은 값. */
    private val obscureAlphaCap: Float = min(
        OBSCURE_ALPHA_LIMIT,
        context.getSystemService(InputManager::class.java)?.maximumObscuringOpacityForTouch
            ?: OBSCURE_ALPHA_LIMIT
    )

    /** null이면 다음 tick에 바로 가짜 센서값을 넣는다. */
    private var lastSensorPushMs: Long? = null

    private val ticker = object : Runnable {
        override fun run() {
            val now = clock()
            // 가짜 센서: A의 실제 갱신 주기를 모르므로 시험값 주기로 최신 값을 넣는다.
            val last = lastSensorPushMs
            if (last == null || now - last >= FAKE_SENSOR_INTERVAL_MS) {
                lastSensorPushMs = now
                // [시험값] 좌우 15°·위아래 30° 판정. 가짜 입력에는 회전 정보가 없어 휴대폰 좌표를 그대로 쓴다.
                val g = currentFakeGravity()
                val goal = controller.target
                controller.onDeviation(
                    if (g != null && goal != null) PostureDeviation.compute(g, goal)?.equivalentDegrees else null
                )
            }
            render(now)
            handler.postDelayed(this, RENDER_INTERVAL_MS)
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

            addView(title("4. 30초 유지 완료 신호 (테스트용 — 실제는 A)"))
            addView(button("유지 완료 신호 보내기") {
                val started = controller.onHoldCompleted(clock())
                statusText.text =
                    if (started) "가림 시작 (GUIDING → OBSCURING)" else "무시됨: ACTIVE·GUIDING이 아님"
            })

            addView(title("5. 결과"))
            addView(resultText)
            addView(button("회색 막 색 바꾸기 (어두운 ↔ 중간)") {
                val next = if (washConfig.tone == GrayTone.DARK) GrayTone.MID else GrayTone.DARK
                washConfig = washConfig.copy(tone = next)
                statusText.text = "회색 막: ${if (next == GrayTone.DARK) "어두운 회색" else "중간 회색"}"
            })
            addView(FrameLayout(context).apply {
                addView(colorSample, FrameLayout.LayoutParams(MATCH, PREVIEW_HEIGHT_PX))
                addView(washView, FrameLayout.LayoutParams(MATCH, PREVIEW_HEIGHT_PX))
                addView(obscureView, FrameLayout.LayoutParams(MATCH, PREVIEW_HEIGHT_PX))
            }, LinearLayout.LayoutParams(MATCH, PREVIEW_HEIGHT_PX))
            addView(text("미리보기 영역에만 회색 막·가림을 적용합니다. 회색 막 최대 " +
                String.format(Locale.US, "%.1f", washConfig.maxAlpha) + ", 가림 alpha 상한: " +
                String.format(Locale.US, "%.2f", obscureAlphaCap)))
        })

        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                handler.post(ticker)
            }

            override fun onViewDetachedFromWindow(v: View) {
                handler.removeCallbacks(ticker)
                loadScope.cancel()
            }
        })
    }

    init {
        obscureView.alphaCap = obscureAlphaCap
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
        val state = controller.stateAt(now)
        val locked = InterventionEffectController.isTargetLocked(controller.session)
        for (i in 0 until candidateGroup.childCount) candidateGroup.getChildAt(i).isEnabled = !locked

        sessionText.text = "세션: ${controller.session}" + if (locked) "  (목표 변경 잠김)" else ""
        resultText.text = buildString {
            appendLine("효과 적용: ${if (state.effectsOn) "예" else "아니오"}")
            appendLine("단계: ${state.stage}")
            appendLine("판정값: ${state.angleDegrees?.let { fmt(it) } ?: "-"} (20 = 경계: 좌우 15° 또는 위아래 30°)")
            appendLine("회색 막 불투명도: ${fmt(GrayWash.alphaFor(state.saturation, washConfig) * 100)}%")
            append("가림 진행률: ${fmt(state.obscureProgress * 100)}%")
        }

        washView.set(washConfig.tone, GrayWash.alphaFor(state.saturation, washConfig).toFloat())
        obscureView.progress = state.obscureProgress.toFloat()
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

        /** [시험값] 화면에서 빨리 확인하기 위한 가림 완료 시간. 실제 속도는 팀 미정. */
        const val DEMO_OBSCURE_FULL_DURATION_MS = 60_000L

        /** [시험값] 가림 alpha 상한 후보. */
        const val OBSCURE_ALPHA_LIMIT = 0.5f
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

/**
 * 네 모서리 원 가림. 기하 계산은 [CornerMaskGeometry]를 따른다.
 *
 * 경계 근처를 부드럽게 잇는 계산은 사분면별 방사형 그라데이션으로 표현할 수 없으므로, 화면의
 * 1/[DOWNSCALE] 해상도로 불투명도 지도를 계산한 뒤 이중선형 필터로 확대해 그린다. 지도는 진행률이나
 * 크기가 바뀔 때만 다시 계산한다. 가림 값은 부드럽게 변하므로 확대해도 계단이 생기지 않는다.
 *
 * 실제 오버레이 창에서는 [alphaCap] = 1로 불투명하게 그리고, 최대 불투명도는 창의
 * `LayoutParams.alpha`(0.50과 기기 터치 통과 한도 중 작은 값)로 제한한다.
 */
class CornerObscureView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply { isDither = true }
    private val destination = Rect()
    private var maskBitmap: Bitmap? = null
    private var maskPixels = IntArray(0)
    private var renderedProgress = -1f
    private var coverageTable: CornerMaskGeometry.CoverageTable? = null

    /** 미리보기에서 쓰는 전체 불투명도 상한(0~1). 원 안쪽의 가장 어두운 값이 이 값이 된다. */
    var alphaCap: Float = 0.5f
        set(value) {
            field = value.coerceIn(0f, 1f)
            invalidate()
        }

    /**
     * 가림 진행률(0~1) = 화면에서 가려진 면적 비율(평균 불투명도 기준).
     * 시간에 비례해 이 값을 올리면 가려지는 면적도 시간에 비례해 늘어난다.
     */
    var progress: Float = 0f
        set(value) {
            val clamped = value.coerceIn(0f, 1f)
            if (clamped == field) return
            field = clamped
            invalidate()
        }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        maskBitmap = null
        coverageTable = null
        renderedProgress = -1f
    }

    override fun onDraw(canvas: Canvas) {
        // 진행률 0이면 아무것도 그리지 않는다.
        if (progress <= 0f || width == 0 || height == 0) return
        val bitmap = maskBitmap ?: createMaskBitmap().also { maskBitmap = it }
        if (progress != renderedProgress) {
            fillMask(bitmap)
            renderedProgress = progress
        }
        // Paint alpha가 비트맵의 알파에 곱해진다.
        paint.alpha = (alphaCap * 255 + 0.5f).toInt()
        destination.set(0, 0, width, height)
        canvas.drawBitmap(bitmap, null, destination, paint)
    }

    private fun createMaskBitmap(): Bitmap {
        val w = (width + DOWNSCALE - 1) / DOWNSCALE
        val h = (height + DOWNSCALE - 1) / DOWNSCALE
        maskPixels = IntArray(w * h)
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
    }

    private fun fillMask(bitmap: Bitmap) {
        val bw = bitmap.width
        val bh = bitmap.height
        // 화면 크기마다 한 번 면적→원 크기 변환표를 만든다.
        val table = coverageTable?.takeIf { it.width == width && it.height == height }
            ?: CornerMaskGeometry.CoverageTable(width, height).also { coverageTable = it }
        val circle = CornerMaskGeometry.circle(table.shapeFor(progress), width, height)
        val sx = width / bw.toFloat()
        val sy = height / bh.toFloat()
        for (j in 0 until bh) {
            val y = (j + 0.5f) * sy
            for (i in 0 until bw) {
                val a = CornerMaskGeometry.maskAlpha((i + 0.5f) * sx, y, circle, width, height)
                maskPixels[j * bw + i] = (a * 255f + 0.5f).toInt() shl 24 // 검정 + 알파
            }
        }
        bitmap.setPixels(maskPixels, 0, bw, 0, 0, bw, bh)
    }

    private companion object {
        /** [시험값] 불투명도 지도의 축소 배율. */
        const val DOWNSCALE = 6
    }
}
