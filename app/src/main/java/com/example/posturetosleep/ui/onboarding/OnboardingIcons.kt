package com.example.posturetosleep.ui.onboarding

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette

/**
 * 온보딩 화면의 선 아이콘(레퍼런스의 파란 선 아이콘). 이미지 파일 없이 Canvas로 그린다.
 * 24×24 격자 기준 좌표를 View 크기에 맞춰 늘린다.
 */
class LineIconView(context: Context, private val icon: Icon, private val color: Int = Palette.PRIMARY) : View(context) {
    enum class Icon { CALENDAR, LOCATION, HOME, BELL, LAYERS, CONTRAST, MOTION, BATTERY }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()
    private val rect = RectF()

    init {
        val size = DesignTokens.dp(context, 28f)
        minimumWidth = size
        minimumHeight = size
        contentDescription = null
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = DesignTokens.dp(context, 28f)
        setMeasuredDimension(resolveSize(size, widthMeasureSpec), resolveSize(size, heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val s = minOf(width, height) / 24f
        canvas.save()
        canvas.translate((width - 24f * s) / 2f, (height - 24f * s) / 2f)
        canvas.scale(s, s)
        paint.color = color
        paint.strokeWidth = 1.8f
        paint.style = Paint.Style.STROKE
        path.reset()
        when (icon) {
            Icon.CALENDAR -> {
                rect.set(3f, 5f, 21f, 20f); canvas.drawRoundRect(rect, 2.5f, 2.5f, paint)
                canvas.drawLine(3f, 10f, 21f, 10f, paint)
                canvas.drawLine(8f, 3f, 8f, 7f, paint); canvas.drawLine(16f, 3f, 16f, 7f, paint)
            }
            Icon.LOCATION -> {
                path.moveTo(12f, 21f)
                path.cubicTo(6f, 14.5f, 5f, 12f, 5f, 9.5f)
                path.cubicTo(5f, 5.5f, 8.2f, 3f, 12f, 3f)
                path.cubicTo(15.8f, 3f, 19f, 5.5f, 19f, 9.5f)
                path.cubicTo(19f, 12f, 18f, 14.5f, 12f, 21f)
                canvas.drawPath(path, paint)
                canvas.drawCircle(12f, 9.5f, 2.6f, paint)
            }
            Icon.HOME -> {
                path.moveTo(4f, 11f); path.lineTo(12f, 4f); path.lineTo(20f, 11f)
                path.moveTo(6f, 9.5f); path.lineTo(6f, 20f); path.lineTo(18f, 20f); path.lineTo(18f, 9.5f)
                path.moveTo(10f, 20f); path.lineTo(10f, 14f); path.lineTo(14f, 14f); path.lineTo(14f, 20f)
                canvas.drawPath(path, paint)
            }
            Icon.BELL -> {
                path.moveTo(6f, 17f); path.lineTo(6f, 11f)
                path.cubicTo(6f, 7.5f, 8.7f, 5f, 12f, 5f)
                path.cubicTo(15.3f, 5f, 18f, 7.5f, 18f, 11f)
                path.lineTo(18f, 17f); path.lineTo(20f, 18.5f); path.lineTo(4f, 18.5f); path.close()
                canvas.drawPath(path, paint)
                canvas.drawLine(10.5f, 21f, 13.5f, 21f, paint)
            }
            Icon.LAYERS -> {
                rect.set(4f, 4f, 16f, 16f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                path.moveTo(8f, 20f); path.lineTo(20f, 20f); path.lineTo(20f, 8f)
                canvas.drawPath(path, paint)
            }
            Icon.CONTRAST -> {
                canvas.drawCircle(12f, 12f, 8.5f, paint)
                paint.style = Paint.Style.FILL
                rect.set(3.5f, 3.5f, 20.5f, 20.5f)
                canvas.drawArc(rect, -90f, 180f, true, paint)
            }
            Icon.MOTION -> {
                rect.set(8f, 4f, 16f, 20f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                rect.set(1f, 7f, 7f, 17f); canvas.drawArc(rect, 130f, 100f, false, paint)
                rect.set(17f, 7f, 23f, 17f); canvas.drawArc(rect, -50f, 100f, false, paint)
            }
            Icon.BATTERY -> {
                rect.set(3f, 7f, 19f, 17f); canvas.drawRoundRect(rect, 2f, 2f, paint)
                canvas.drawLine(21f, 10.5f, 21f, 13.5f, paint)
                path.moveTo(12f, 9f); path.lineTo(9f, 12.5f); path.lineTo(13f, 12.5f); path.lineTo(10f, 15f)
                canvas.drawPath(path, paint)
            }
        }
        canvas.restore()
    }
}

/** 스플래시 그림: 초승달·별·구름(레퍼런스 1번). */
class SplashMoonView(context: Context) : View(context) {
    private val moon = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cut = Paint(Paint.ANTI_ALIAS_FLAG)
    private val cloud = Paint(Paint.ANTI_ALIAS_FLAG)
    private val star = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    init {
        contentDescription = null
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = DesignTokens.dp(context, 180f)
        setMeasuredDimension(resolveSize(w, widthMeasureSpec), resolveSize((w * 0.72f).toInt(), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h * 0.32f
        val cx = w * 0.46f
        val cy = h * 0.40f
        moon.shader = LinearGradient(cx - r, cy - r, cx + r, cy + r, Palette.PRIMARY, Palette.ACCENT, Shader.TileMode.CLAMP)
        canvas.drawCircle(cx, cy, r, moon)
        cut.color = Palette.BACKGROUND
        canvas.drawCircle(cx + r * 0.55f, cy - r * 0.35f, r * 0.85f, cut)
        // 별(네 갈래)
        star.color = Palette.PRIMARY
        val sx = cx + r * 1.15f
        val sy = cy - r * 0.75f
        val a = r * 0.28f
        path.reset()
        path.moveTo(sx, sy - a); path.quadTo(sx, sy, sx + a, sy); path.quadTo(sx, sy, sx, sy + a)
        path.quadTo(sx, sy, sx - a, sy); path.quadTo(sx, sy, sx, sy - a); path.close()
        canvas.drawPath(path, star)
        // 구름(원 세 개 + 아래를 둥근 막대로 이어 한 덩어리로)
        cloud.color = Palette.SURFACE
        val by = h * 0.80f
        path.reset()
        path.addCircle(w * 0.30f, by, h * 0.13f, Path.Direction.CW)
        path.addCircle(w * 0.46f, by - h * 0.07f, h * 0.17f, Path.Direction.CW)
        path.addCircle(w * 0.62f, by, h * 0.12f, Path.Direction.CW)
        path.addRoundRect(w * 0.30f - h * 0.02f, by - h * 0.02f, w * 0.62f + h * 0.02f, by + h * 0.12f, h * 0.06f, h * 0.06f, Path.Direction.CW)
        path.op(Path(), Path.Op.UNION)
        cloud.setShadowLayer(DesignTokens.dpF(context, 6f), 0f, DesignTokens.dpF(context, 2f), Palette.DIVIDER)
        canvas.drawPath(path, cloud)
    }
}

/** 스플래시 아래 물결 바탕. */
class WaveBackgroundView(context: Context) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val colors = intArrayOf(
            android.graphics.Color.argb(40, 37, 112, 245),
            android.graphics.Color.argb(60, 37, 112, 245),
            android.graphics.Color.argb(80, 37, 112, 245)
        )
        for ((i, c) in colors.withIndex()) {
            paint.color = c
            val top = h * (0.25f + i * 0.22f)
            path.reset()
            path.moveTo(0f, top)
            path.cubicTo(w * 0.3f, top - h * 0.18f, w * 0.6f, top + h * 0.18f, w, top - h * 0.05f)
            path.lineTo(w, h); path.lineTo(0f, h); path.close()
            canvas.drawPath(path, paint)
        }
    }
}
