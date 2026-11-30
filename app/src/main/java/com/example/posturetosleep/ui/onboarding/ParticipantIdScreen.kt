package com.example.posturetosleep.ui.onboarding

import android.content.Context
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette

/**
 * 3. 참여자 ID 입력(레퍼런스 3번, 진행 2 / 5).
 * - 입력 중에는 형식만 검사한다([ParticipantIdRule]). 중복 여부는 등록할 때 서버 응답으로 판단한다(US-05).
 * - [duplicateMessage]가 있으면(등록 결과 409/23505) 위에 빨간 글씨로 보여 주고 다른 ID를 입력하게 한다.
 */
class ParticipantIdScreen(
    context: Context,
    initialId: String?,
    private val step: Pair<Int, Int>?,
    private val duplicateMessage: String?,
    private val onBack: (() -> Unit)?,
    private val onNext: (String) -> Unit
) {
    private val c = context
    private val check = DesignKit.text(c, "✓", 20f, Palette.SUCCESS, bold = true).apply { visibility = View.INVISIBLE }
    private val status = DesignKit.text(c, "", DesignTokens.Type.CAPTION).apply {
        setPadding(0, DesignTokens.dp(c, 10f), 0, 0)
    }
    private val nextButton = DesignKit.primaryButton(c, "다음") { submit() }
    private var touched = false

    private val input = EditText(c).apply {
        setText(initialId.orEmpty())
        hint = "예: P001"
        textSize = DesignTokens.Type.HEADLINE
        setTextColor(Palette.TEXT)
        setHintTextColor(Palette.FAINT)
        background = null
        setPadding(0, DesignTokens.dp(c, 4f), 0, 0)
        isSingleLine = true
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        imeOptions = EditorInfo.IME_ACTION_NEXT
        contentDescription = "참여자 ID"
        setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_NEXT || actionId == EditorInfo.IME_ACTION_DONE) { submit(); true } else false
        }
        addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) { touched = true; render() }
        })
    }

    val root: View

    init {
        val page = DesignKit.page(c).apply {
            addView(DesignKit.topBar(c, onBack, step))
            addView(DesignKit.screenTitle(c, "참여자 ID", "연구 참여를 위한 고유 ID를 입력해 주세요."))
            duplicateMessage?.let {
                addView(DesignKit.text(c, it, DesignTokens.Type.LABEL, Palette.DANGER, bold = true).apply {
                    setPadding(0, 0, 0, DesignTokens.dp(c, 12f))
                })
            }
            addView(DesignKit.card(c).apply {
                addView(DesignKit.text(c, "참여자 ID", DesignTokens.Type.CAPTION, Palette.SUBTEXT))
                addView(LinearLayout(c).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    addView(input, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
                    addView(check)
                })
            }, DesignKit.cardParams(c))
            addView(status)
            addView(View(c), LinearLayout.LayoutParams(1, 0, 1f)) // 버튼을 아래로
            addView(nextButton, DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        }
        root = DesignKit.scrollPage(c, page)
        touched = initialId != null
        render()
    }

    /** 지금 입력 중인 문자열. 화면 회전 때 Bundle에 담는다(7단계). */
    fun currentText(): String = input.text?.toString().orEmpty()

    private fun render() {
        val problem = ParticipantIdRule.problem(input.text.toString())
        check.visibility = if (problem == null) View.VISIBLE else View.INVISIBLE
        when {
            problem == null -> {
                status.text = "✓ 형식이 올바른 ID예요. 이미 사용 중인지는 등록할 때 확인해요."
                status.setTextColor(Palette.SUCCESS)
            }
            touched -> {
                status.text = problem
                status.setTextColor(Palette.DANGER)
            }
            else -> status.text = ""
        }
        DesignKit.setEnabledStyle(nextButton, problem == null)
    }

    private fun submit() {
        val raw = input.text.toString()
        if (!ParticipantIdRule.isValid(raw)) { touched = true; render(); return }
        onNext(ParticipantIdRule.normalize(raw))
    }
}
