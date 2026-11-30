package com.example.posturetosleep.ui.session

import android.content.Context
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.ScrollView
import com.example.posturetosleep.ui.design.BottomSheetView
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LineIconDrawable

/**
 * 화면 9: 개입 시작 확인 바텀시트(A가 CONFIRMATION을 발행했을 때만).
 * - 버튼은 "개입 시작하기"·"나중에 할게요" 둘뿐. 세션이 없으므로 일시정지·오늘 취소는 넣지 않는다(문서 5.2).
 * - 바깥을 눌러도 닫히지 않는다(응답이 필요).
 * - 버튼은 명령 하나만 보낸다([onAccept] → AcceptIntervention, [onDecline] → DeclineIntervention).
 *   세션 ID·ACTIVE는 A가 발행한 상태로만 바뀐다. 재평가 타이머는 A 담당.
 */
class ConfirmSheet(context: Context, private val onAccept: () -> Unit, private val onDecline: () -> Unit) {
    private val c = context
    val view = BottomSheetView(c).apply {
        dismissOnScrimTap = false
        // 내비게이션 바에 버튼이 가리지 않게 아래 여백을 더한다(Android 15+ 화면 끝까지 그림).
        val baseBottom = content.paddingBottom
        setOnApplyWindowInsetsListener { _, insets ->
            val bottom = insets.getInsets(android.view.WindowInsets.Type.systemBars()).bottom
            content.setPadding(content.paddingLeft, content.paddingTop, content.paddingRight, baseBottom + bottom)
            insets
        }
    }
    private var shown: InterventionView.Confirm? = null
    /**
     * 6단계: 시트 내용을 스크롤한다. 화면이 낮거나(가로·작은 화면·개발자 시험 영역) 글자가 커도 버튼과 안내가 잘리지 않게.
     * 시트 높이는 부모를 넘지 않고, 넘치는 내용만 스크롤된다. 바깥을 눌러 닫히지 않는 동작은 그대로.
     */
    private val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val scroll = ScrollView(c).apply {
        isFillViewport = false
        isVerticalScrollBarEnabled = true
        addView(body)
    }

    init {
        view.content.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
    }

    val isShowing: Boolean get() = view.isShowing

    fun show(v: InterventionView.Confirm) {
        if (v != shown) render(v)
        view.show()
    }

    fun hide() {
        shown = null
        view.hide()
    }

    private fun render(v: InterventionView.Confirm) {
        shown = v
        val box = body
        box.removeAllViews()
        scroll.scrollTo(0, 0)
        box.addView(DesignKit.text(c, v.question, DesignTokens.Type.HEADLINE, bold = true).apply {
            setPadding(0, DesignTokens.dp(c, 12f), 0, DesignTokens.dp(c, 6f))
        })
        v.notice?.let { box.addView(DesignKit.text(c, it, DesignTokens.Type.LABEL, Palette.PRIMARY, bold = true)) }
        box.addView(bullet(LineIconDrawable.Icon.BED, "설정한 목표 자세로 유도해요."))
        box.addView(bullet(LineIconDrawable.Icon.CLOCK, v.targetLine ?: "자세에 따라 화면을 흑백으로 바꾸거나 모서리를 살짝 가려요."))
        box.addView(DesignKit.primaryButton(c, v.acceptLabel) { onAccept() }, DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        box.addView(DesignKit.outlineButton(c, v.declineLabel) { onDecline() }, DesignKit.buttonParams(c))
        box.addView(DesignKit.text(c, v.declineNote, DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply {
            gravity = Gravity.CENTER
            setPadding(0, DesignTokens.dp(c, 8f), 0, 0)
        })
    }

    private fun bullet(icon: LineIconDrawable.Icon, text: String) = LinearLayout(c).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, DesignTokens.dp(c, 10f), 0, 0)
        addView(LineIconDrawable.view(c, icon, Palette.SUBTEXT, 22f))
        addView(DesignKit.text(c, text, DesignTokens.Type.LABEL, Palette.TEXT).apply {
            setPadding(DesignTokens.dp(c, 10f), 0, 0, 0)
        }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }
}
