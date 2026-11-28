package com.example.posturetosleep.ui.design

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignTokens.Palette

/**
 * 바텀시트(레퍼런스: "오늘 개입을 시작할까요?"). 화면 위에 겹쳐 놓는 FrameLayout이다.
 * 뒤를 어둡게 하고 아래에서 올라온다. 내용은 [content]에 넣는다.
 *
 * 무엇을 보여 줄지·언제 띄울지는 부르는 쪽이 정한다(개입 확인은 A가 CONFIRMATION을 발행할 때).
 * [dismissOnScrimTap]이 false면 바깥을 눌러도 닫히지 않는다(응답이 필요한 확인에 쓴다).
 */
class BottomSheetView(context: Context) : FrameLayout(context) {
    var dismissOnScrimTap: Boolean = true
    var onDismiss: (() -> Unit)? = null

    val content: LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val side = DesignTokens.dp(context, DesignTokens.Space.PAGE)
        setPadding(side, DesignTokens.dp(context, 10f), side, DesignTokens.dp(context, DesignTokens.Space.SECTION))
    }

    private val sheet = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        background = DesignKit.roundRect(context, Palette.SURFACE, DesignTokens.Radius.SHEET)
        isClickable = true // 시트 안을 눌러도 바깥(어둡게 한 곳) 클릭으로 처리되지 않게
        addView(View(context).apply {
            background = DesignKit.roundRect(context, Palette.DIVIDER, 3f)
        }, LinearLayout.LayoutParams(DesignTokens.dp(context, 40f), DesignTokens.dp(context, 5f)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = DesignTokens.dp(context, 10f)
        })
        addView(content)
    }

    init {
        setBackgroundColor(Palette.SCRIM)
        visibility = GONE
        isClickable = true
        setOnClickListener { if (dismissOnScrimTap) hide() }
        addView(sheet, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.BOTTOM))
    }

    val isShowing: Boolean get() = visibility == VISIBLE

    fun show() {
        if (isShowing) return
        visibility = VISIBLE
        alpha = 0f
        animate().alpha(1f).setDuration(ANIM_MS).start()
        sheet.post {
            sheet.translationY = sheet.height.toFloat()
            sheet.animate().translationY(0f).setDuration(ANIM_MS).start()
        }
    }

    fun hide() {
        if (!isShowing) return
        sheet.animate().translationY(sheet.height.toFloat()).setDuration(ANIM_MS).start()
        animate().alpha(0f).setDuration(ANIM_MS).withEndAction {
            visibility = GONE
            onDismiss?.invoke()
        }.start()
    }

    private companion object {
        const val ANIM_MS = 220L
    }
}
