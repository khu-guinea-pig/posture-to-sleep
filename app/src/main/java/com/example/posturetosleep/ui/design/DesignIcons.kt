package com.example.posturetosleep.ui.design

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.widget.ImageView
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import kotlin.math.cos
import kotlin.math.sin

/**
 * 탭·목록용 선 아이콘(레퍼런스 하단 탭 홈·기록·설정, 홈 목록의 침대·체크, 기록의 설정·개발자 모드).
 * 이미지 파일 없이 24×24 격자에 그린다. Drawable이라 [TabBarView.setIcon]에 그대로 넣을 수 있고 색은 tint로 바뀐다.
 */
class LineIconDrawable(private val icon: Icon, private val sizePx: Int, color: Int = Palette.SUBTEXT) : Drawable() {
    enum class Icon { HOME, RECORDS, SETTINGS, BED, CHECK_CIRCLE, CODE, SHIELD, INFO, CLOCK }

    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 1.8f
        this.color = color
    }
    private val path = Path()
    private val rect = RectF()

    override fun getIntrinsicWidth() = sizePx
    override fun getIntrinsicHeight() = sizePx

    override fun setTintList(tint: ColorStateList?) {
        tint?.let { paint.color = it.getColorForState(state, it.defaultColor) }
        invalidateSelf()
    }

    override fun draw(canvas: Canvas) {
        val b = bounds
        val s = minOf(b.width(), b.height()) / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - 24f * s) / 2f, b.top + (b.height() - 24f * s) / 2f)
        canvas.scale(s, s)
        path.reset()
        when (icon) {
            Icon.HOME -> {
                path.moveTo(4f, 11f); path.lineTo(12f, 4f); path.lineTo(20f, 11f)
                path.moveTo(6f, 9.5f); path.lineTo(6f, 20f); path.lineTo(18f, 20f); path.lineTo(18f, 9.5f)
                canvas.drawPath(path, paint)
            }
            Icon.RECORDS -> {
                canvas.drawLine(6f, 20f, 6f, 13f, paint)
                canvas.drawLine(12f, 20f, 12f, 5f, paint)
                canvas.drawLine(18f, 20f, 18f, 10f, paint)
            }
            Icon.SETTINGS -> {
                canvas.drawCircle(12f, 12f, 3f, paint)
                canvas.drawCircle(12f, 12f, 7f, paint)
                for (i in 0 until 8) {
                    val a = Math.toRadians(i * 45.0)
                    canvas.drawLine(12f + 7f * cos(a).toFloat(), 12f + 7f * sin(a).toFloat(),
                        12f + 9.5f * cos(a).toFloat(), 12f + 9.5f * sin(a).toFloat(), paint)
                }
            }
            Icon.BED -> {
                path.moveTo(3f, 7f); path.lineTo(3f, 19f)
                path.moveTo(3f, 15f); path.lineTo(21f, 15f); path.lineTo(21f, 19f)
                path.moveTo(3f, 11.5f); path.lineTo(21f, 11.5f); path.lineTo(21f, 15f)
                canvas.drawPath(path, paint)
                canvas.drawCircle(7f, 9f, 1.6f, paint)
            }
            Icon.CHECK_CIRCLE -> {
                canvas.drawCircle(12f, 12f, 8.5f, paint)
                path.moveTo(8f, 12.2f); path.lineTo(11f, 15f); path.lineTo(16.2f, 9.2f)
                canvas.drawPath(path, paint)
            }
            Icon.CODE -> {
                path.moveTo(8f, 7f); path.lineTo(3.5f, 12f); path.lineTo(8f, 17f)
                path.moveTo(16f, 7f); path.lineTo(20.5f, 12f); path.lineTo(16f, 17f)
                path.moveTo(13.5f, 5f); path.lineTo(10.5f, 19f)
                canvas.drawPath(path, paint)
            }
            Icon.SHIELD -> {
                path.moveTo(12f, 3.5f); path.lineTo(19f, 6.5f); path.lineTo(19f, 11.5f)
                path.cubicTo(19f, 15.5f, 16f, 19f, 12f, 20.5f)
                path.cubicTo(8f, 19f, 5f, 15.5f, 5f, 11.5f); path.lineTo(5f, 6.5f); path.close()
                canvas.drawPath(path, paint)
            }
            Icon.INFO -> {
                canvas.drawCircle(12f, 12f, 8.5f, paint)
                canvas.drawLine(12f, 11f, 12f, 16.5f, paint)
                canvas.drawPoint(12f, 7.8f, paint)
            }
            Icon.CLOCK -> {
                canvas.drawCircle(12f, 12f, 8.5f, paint)
                path.moveTo(12f, 7.5f); path.lineTo(12f, 12f); path.lineTo(15f, 14f)
                canvas.drawPath(path, paint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) { paint.alpha = alpha; invalidateSelf() }
    override fun setColorFilter(colorFilter: ColorFilter?) { paint.colorFilter = colorFilter; invalidateSelf() }
    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        fun create(context: Context, icon: Icon, sizeDp: Float = 24f, color: Int = Palette.SUBTEXT) =
            LineIconDrawable(icon, DesignTokens.dp(context, sizeDp), color)

        /** 목록 줄 왼쪽에 넣을 아이콘 View. */
        fun view(context: Context, icon: Icon, color: Int = Palette.PRIMARY, sizeDp: Float = 26f) = ImageView(context).apply {
            setImageDrawable(create(context, icon, sizeDp, color))
            importantForAccessibility = ImageView.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
    }
}
