package com.example.posturetosleep.ui.design

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.view.View
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import kotlin.math.min

/**
 * 진행 표시 부품. 값만 받아 그리며 상태를 갖지 않는다.
 * - [StepIndicatorView]: 온보딩 단계(레퍼런스: 참여자 ID 화면 위 "2 / 5" 막대)
 * - [LinearProgressView]: 선형 진행(1단계 화면 채도, 2단계 화면 가림 0~100%, 홈의 "3일차 / 7일")
 * - [RingProgressView]: 원형 진행(1단계 "30초 유지 00:22", 기록의 주간 준수율)
 */

/** 단계 막대. 지난·현재 단계는 주 색, 남은 단계는 바탕색. */
class StepIndicatorView(context: Context) : View(context) {
    private var current = 1
    private var total = 1
    private val gapPx = DesignTokens.dpF(context, 4f)
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    var activeColor = Palette.PRIMARY
    var inactiveColor = Palette.TRACK

    fun setStep(current: Int, total: Int) {
        this.total = total.coerceAtLeast(1)
        this.current = current.coerceIn(0, this.total)
        contentDescription = "${this.current} / ${this.total} 단계"
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val segment = (width - gapPx * (total - 1)) / total
        val r = height / 2f
        for (i in 0 until total) {
            val left = i * (segment + gapPx)
            rect.set(left, 0f, left + segment, height.toFloat())
            paint.color = if (i < current) activeColor else inactiveColor
            canvas.drawRoundRect(rect, r, r, paint)
        }
    }
}

/** 선형 진행 막대(둥근 끝). [progress]는 0~1. */
class LinearProgressView(context: Context) : View(context) {
    var progress: Float = 0f
        set(value) {
            field = value.coerceIn(0f, 1f)
            contentDescription = "${(field * 100).toInt()}%"
            invalidate()
        }
    var trackColor = Palette.TRACK
    var fillColor = Palette.PRIMARY
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val r = height / 2f
        paint.color = trackColor
        rect.set(0f, 0f, width.toFloat(), height.toFloat())
        canvas.drawRoundRect(rect, r, r, paint)
        if (progress <= 0f) return
        paint.color = fillColor
        rect.set(0f, 0f, (width * progress).coerceAtLeast(height.toFloat()), height.toFloat())
        canvas.drawRoundRect(rect, r, r, paint)
    }
}

/**
 * 원형 진행. 12시 방향에서 시계 방향으로 [progress](0~1)만큼 채운다. 가운데에 [label](작게)과 [value](크게).
 */
class RingProgressView(context: Context) : View(context) {
    var progress: Float = 0f
        set(value) { field = value.coerceIn(0f, 1f); invalidate() }
    var label: String = ""
        set(value) { field = value; updateDescription(); invalidate() }
    var value: String = ""
        set(v) { field = v; updateDescription(); invalidate() }

    var trackColor = Palette.TRACK
    var fillColor = Palette.PRIMARY
    var valueColor = Palette.TEXT
    var labelColor = Palette.SUBTEXT
    var strokeDp = 10f

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val oval = RectF()

    private fun updateDescription() {
        contentDescription = listOf(label, value).filter { it.isNotBlank() }.joinToString(" ")
    }

    override fun onDraw(canvas: Canvas) {
        if (width == 0 || height == 0) return
        val stroke = DesignTokens.dpF(context, strokeDp)
        val size = min(width, height) - stroke
        val cx = width / 2f
        val cy = height / 2f
        oval.set(cx - size / 2, cy - size / 2, cx + size / 2, cy + size / 2)
        ring.strokeWidth = stroke
        ring.color = trackColor
        canvas.drawArc(oval, 0f, 360f, false, ring)
        if (progress > 0f) {
            ring.color = fillColor
            canvas.drawArc(oval, -90f, 360f * progress, false, ring)
        }
        // 가운데 글자: 값(크게, 굵게) + 위에 라벨(작게)
        textPaint.typeface = Typeface.DEFAULT_BOLD
        textPaint.color = valueColor
        textPaint.textSize = size * 0.24f
        val valueY = cy + textPaint.textSize * (if (label.isBlank()) 0.35f else 0.55f)
        canvas.drawText(value, cx, valueY, textPaint)
        if (label.isNotBlank()) {
            textPaint.typeface = Typeface.DEFAULT
            textPaint.color = labelColor
            textPaint.textSize = size * 0.1f
            canvas.drawText(label, cx, valueY - size * 0.26f, textPaint)
        }
    }
}
