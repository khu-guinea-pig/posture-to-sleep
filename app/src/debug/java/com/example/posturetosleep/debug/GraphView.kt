package com.example.posturetosleep.debug

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.GravityBedClassifier
import com.example.posturetosleep.sensing.TickRecord
import kotlin.math.ln

/**
 * 최근 구간의 센서 값과 침대 판정을 한 화면에 그리는 디버그용 그래프(debug 빌드 전용).
 *
 * 위에서부터: 중력 x/y/z와 윈도우 z평균(+침대 규칙의 기준선), 원판정 띠, 확정 상태 띠, 화면 켜짐·꺼짐 띠,
 * 조도(로그 눈금, 트리거 기준 10 lux 선). 틱 간격이 2초를 넘은 지점은 빨간 세로선으로 표시한다.
 */
class GraphView(context: Context) : View(context) {

    private var records: List<TickRecord> = emptyList()
    private var nowMs = 0L

    private val dp = resources.displayMetrics.density
    private fun dp(value: Float) = value * dp

    private val axisPaint = paint(Color.LTGRAY, 1f)
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.DKGRAY
        textSize = dp(10f)
    }
    private val xPaint = paint(Color.rgb(46, 160, 67), 1f)
    private val yPaint = paint(Color.rgb(230, 126, 34), 1f)
    private val zPaint = paint(Color.rgb(52, 120, 246), 1.5f)
    private val zMeanPaint = paint(Color.rgb(20, 40, 160), 3f)
    private val thresholdPaint = paint(Color.RED, 1.5f).apply {
        pathEffect = DashPathEffect(floatArrayOf(dp(6f), dp(4f)), 0f)
    }
    private val luxPaint = paint(Color.rgb(200, 150, 0), 2f)
    private val luxLimitPaint = paint(Color.RED, 1f).apply {
        pathEffect = DashPathEffect(floatArrayOf(dp(4f), dp(4f)), 0f)
    }
    private val gapPaint = paint(Color.RED, 1.5f)
    private val fillPaint = Paint().apply { style = Paint.Style.FILL }

    private fun paint(color: Int, widthDp: Float) = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.STROKE
        strokeWidth = dp(widthDp)
    }

    fun update(records: List<TickRecord>, nowMs: Long) {
        this.records = records
        this.nowMs = nowMs
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        val left = dp(40f)
        val right = width - dp(8f)
        val chartWidth = right - left
        val windowStart = nowMs - WINDOW_MS

        fun x(t: Long) = left + (t - windowStart).toFloat() / WINDOW_MS * chartWidth

        // ---- 범례 ----
        var legendX = left
        val legendBaseline = dp(12f)
        for ((label, color) in listOf(
            "x" to xPaint.color, "y" to yPaint.color, "z" to zPaint.color,
            "z평균(10초)" to zMeanPaint.color, "기준 5.0" to thresholdPaint.color
        )) {
            textPaint.color = color
            canvas.drawText(label, legendX, legendBaseline, textPaint)
            legendX += textPaint.measureText(label) + dp(10f)
        }
        textPaint.color = Color.DKGRAY

        // ---- 중력 차트 (-10 ~ +10 m/s²) ----
        val mainTop = dp(20f)
        val mainBottom = dp(220f)
        fun gy(v: Double) = mainTop + ((10.0 - v) / 20.0 * (mainBottom - mainTop)).toFloat()

        for (v in listOf(-10, -5, 0, 5, 10)) {
            canvas.drawLine(left, gy(v.toDouble()), right, gy(v.toDouble()), axisPaint)
            canvas.drawText("$v", dp(14f), gy(v.toDouble()) + dp(4f), textPaint)
        }
        val thresholdY = gy(GravityBedClassifier.Z_THRESHOLD)
        canvas.drawLine(left, thresholdY, right, thresholdY, thresholdPaint)

        drawLine(canvas, ::x, ::gy, xPaint) { it.gravity?.x }
        drawLine(canvas, ::x, ::gy, yPaint) { it.gravity?.y }
        drawLine(canvas, ::x, ::gy, zPaint) { it.gravity?.z }
        drawLine(canvas, ::x, ::gy, zMeanPaint) { it.zMean }

        for (r in records) {
            if ((r.gapMs ?: 0L) > GAP_MARK_MS && r.atMs >= windowStart) {
                canvas.drawLine(x(r.atMs), mainTop, x(r.atMs), mainBottom, gapPaint)
            }
        }

        // ---- 띠: 원판정 / 확정 상태 / 화면 ----
        val bandHeight = dp(12f)
        val rawTop = dp(226f)
        val bedTop = rawTop + bandHeight + dp(4f)
        val screenTop = bedTop + bandHeight + dp(4f)
        canvas.drawText("원판정", dp(0f), rawTop + bandHeight - dp(2f), textPaint)
        canvas.drawText("확정", dp(0f), bedTop + bandHeight - dp(2f), textPaint)
        canvas.drawText("화면", dp(0f), screenTop + bandHeight - dp(2f), textPaint)

        drawBand(canvas, ::x, rawTop, bandHeight) { r ->
            val z = r.zMean
            when {
                z == null -> UNKNOWN_COLOR
                z < GravityBedClassifier.Z_THRESHOLD -> IN_BED_COLOR
                else -> OUT_OF_BED_COLOR
            }
        }
        drawBand(canvas, ::x, bedTop, bandHeight) { r ->
            when (r.bed) {
                BedState.IN_BED -> IN_BED_COLOR
                BedState.OUT_OF_BED -> OUT_OF_BED_COLOR
                BedState.UNKNOWN -> UNKNOWN_COLOR
            }
        }
        drawBand(canvas, ::x, screenTop, bandHeight) { r ->
            if (r.screenOn) SCREEN_ON_COLOR else SCREEN_OFF_COLOR
        }

        // ---- 조도 차트 (로그 눈금) ----
        val luxTop = screenTop + bandHeight + dp(10f)
        val luxBottom = luxTop + dp(60f)
        fun ly(lux: Float) = luxBottom - (ln(1.0 + lux) / ln(1.0 + LUX_MAX) * (luxBottom - luxTop)).toFloat()

        canvas.drawLine(left, luxBottom, right, luxBottom, axisPaint)
        canvas.drawLine(left, luxTop, right, luxTop, axisPaint)
        canvas.drawText("조도", dp(0f), luxTop + dp(10f), textPaint)
        canvas.drawText("lux", dp(0f), luxTop + dp(22f), textPaint)
        val limitY = ly(LUX_LIMIT)
        canvas.drawLine(left, limitY, right, limitY, luxLimitPaint)
        canvas.drawText("3", dp(26f), limitY + dp(4f), textPaint)
        drawLine(canvas, ::x, { v -> ly(v.toFloat()) }, luxPaint) { it.illuminanceLux?.toDouble() }

        // ---- 시간 눈금 ----
        val labelY = luxBottom + dp(14f)
        canvas.drawText("-${WINDOW_MS / 1000}초", left, labelY, textPaint)
        canvas.drawText("지금", right - dp(24f), labelY, textPaint)
    }

    private fun drawLine(
        canvas: Canvas,
        x: (Long) -> Float,
        y: (Double) -> Float,
        paint: Paint,
        value: (TickRecord) -> Double?
    ) {
        val path = Path()
        var open = false
        for (r in records) {
            val v = value(r)
            if (v == null) {
                open = false // 값이 끊긴 구간은 이어 그리지 않는다
                continue
            }
            val px = x(r.atMs)
            val py = y(v)
            if (open) path.lineTo(px, py) else path.moveTo(px, py)
            open = true
        }
        canvas.drawPath(path, paint)
    }

    private fun drawBand(
        canvas: Canvas,
        x: (Long) -> Float,
        top: Float,
        height: Float,
        color: (TickRecord) -> Int
    ) {
        for ((index, r) in records.withIndex()) {
            val endAt = records.getOrNull(index + 1)?.atMs ?: nowMs
            fillPaint.color = color(r)
            canvas.drawRect(x(r.atMs), top, x(endAt) + 1f, top + height, fillPaint)
        }
    }

    companion object {
        private const val WINDOW_MS = 120_000L
        private const val GAP_MARK_MS = 2_000L
        private const val LUX_MAX = 10_000.0
        private const val LUX_LIMIT = 10f
        private val IN_BED_COLOR = Color.rgb(76, 175, 80)
        private val OUT_OF_BED_COLOR = Color.rgb(158, 158, 158)
        private val UNKNOWN_COLOR = Color.rgb(255, 235, 150)
        private val SCREEN_ON_COLOR = Color.rgb(200, 230, 255)
        private val SCREEN_OFF_COLOR = Color.rgb(60, 60, 80)
    }
}
