package com.example.posturetosleep.ui.design

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.DesignTokens.dp

/**
 * 공통 화면 부품(일반 Android View). 레퍼런스의 카드·버튼·목록 줄·상태 배지·안내 상자·상단 바를 만든다.
 * 상태나 데이터를 갖지 않는다. 화면 조립은 각 화면이 한다.
 */
object DesignKit {
    private const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
    private const val WRAP = LinearLayout.LayoutParams.WRAP_CONTENT

    enum class CardStyle { LIGHT, SELECTED, NIGHT }
    enum class BadgeKind { OK, NEEDED, NEUTRAL }

    // ── 글자 ──────────────────────────────────────────────

    fun text(
        context: Context,
        value: CharSequence,
        sizeSp: Float = DesignTokens.Type.BODY,
        color: Int = Palette.TEXT,
        bold: Boolean = false
    ) = TextView(context).apply {
        text = value
        textSize = sizeSp
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        includeFontPadding = true
    }

    /** 화면 제목 + 설명(레퍼런스: "참여자 ID" / "연구 참여를 위한 고유 ID를 입력해 주세요."). */
    fun screenTitle(context: Context, title: String, subtitle: String? = null, onNight: Boolean = false) =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(context, 8f), 0, dp(context, DesignTokens.Space.SECTION))
            addView(text(context, title, DesignTokens.Type.TITLE, if (onNight) Palette.ON_NIGHT else Palette.TEXT, bold = true))
            subtitle?.let {
                addView(text(context, it, DesignTokens.Type.LABEL, if (onNight) Palette.ON_NIGHT_SUB else Palette.SUBTEXT).apply {
                    setPadding(0, dp(context, 6f), 0, 0)
                })
            }
        }

    fun sectionTitle(context: Context, title: String, onNight: Boolean = false) =
        text(context, title, DesignTokens.Type.LABEL, if (onNight) Palette.ON_NIGHT_SUB else Palette.SUBTEXT, bold = true).apply {
            setPadding(0, dp(context, DesignTokens.Space.SECTION), 0, dp(context, DesignTokens.Space.INLINE))
        }

    // ── 화면 틀 ────────────────────────────────────────────

    /** 세로로 쌓는 화면 본문(좌우 여백 포함). */
    fun page(context: Context) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val side = dp(context, DesignTokens.Space.PAGE)
        setPadding(side, 0, side, dp(context, DesignTokens.Space.SECTION))
    }

    /**
     * 스크롤되는 화면. [background]는 바탕색(밤 화면은 [Palette.NIGHT]).
     * 상태 바·내비게이션 바 높이만큼 안쪽 여백을 둔다(Android 15+는 앱이 화면 끝까지 그려서, 이게 없으면
     * 맨 아래 버튼이 내비게이션 바에 가린다 — 2단계 실기기 확인). 화면에서 `fitsSystemWindows`는 따로 켜지 않는다.
     */
    fun scrollPage(context: Context, content: View, background: Int = Palette.BACKGROUND) = ScrollView(context).apply {
        setBackgroundColor(background)
        isFillViewport = true
        addView(content)
        setOnApplyWindowInsetsListener { v, insets ->
            val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars() or android.view.WindowInsets.Type.displayCutout())
            v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            insets
        }
        // 화면을 갈아 끼우는 틀(온보딩 등) 안에 나중에 붙으면 여백 정보를 받지 못하므로, 붙을 때 다시 요청한다.
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = v.requestApplyInsets()
            override fun onViewDetachedFromWindow(v: View) = Unit
        })
    }

    // ── 버튼 ──────────────────────────────────────────────

    /** 주 버튼(파랑, 가로 꽉 참). 비활성은 [setEnabledStyle]로. */
    fun primaryButton(context: Context, label: String, onClick: () -> Unit) =
        buttonBase(context, label, Palette.PRIMARY, Palette.PRIMARY_PRESSED, Palette.ON_PRIMARY, null, onClick)

    /** 테두리 버튼(레퍼런스: "3D 자세 미리보기", "오늘은 시작하지 않기"). */
    fun outlineButton(context: Context, label: String, color: Int = Palette.PRIMARY, onClick: () -> Unit) =
        buttonBase(context, label, Palette.SURFACE, Palette.PRIMARY_SOFT, color, color, onClick)

    /** 위험 동작 테두리 버튼(레퍼런스: "오늘 개입 취소"). */
    fun dangerButton(context: Context, label: String, onClick: () -> Unit) =
        outlineButton(context, label, Palette.DANGER, onClick)

    /** 밤 화면용 버튼(레퍼런스: 개입 화면의 "일시정지"). */
    fun nightButton(context: Context, label: String, onClick: () -> Unit) =
        buttonBase(context, label, Palette.NIGHT_SURFACE, Palette.NIGHT, Palette.ON_NIGHT, null, onClick)

    /** 버튼 활성·비활성 모양을 바꾼다(비활성은 회색, 누를 수 없음). */
    fun setEnabledStyle(button: TextView, enabled: Boolean, fill: Int = Palette.PRIMARY, textColor: Int = Palette.ON_PRIMARY) {
        button.isEnabled = enabled
        val shape = roundRect(button.context, if (enabled) fill else Palette.DISABLED, DesignTokens.Radius.BUTTON)
        button.background = RippleDrawable(ColorStateList.valueOf(Palette.PRIMARY_PRESSED), shape, null)
        button.setTextColor(if (enabled) textColor else Palette.ON_DISABLED)
    }

    private fun buttonBase(
        context: Context, label: String, fill: Int, pressed: Int, textColor: Int, stroke: Int?, onClick: () -> Unit
    ) = TextView(context).apply {
        text = label
        textSize = DesignTokens.Type.BODY
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(textColor)
        minHeight = dp(context, DesignTokens.Size.BUTTON_HEIGHT)
        val shape = roundRect(context, fill, DesignTokens.Radius.BUTTON).apply {
            stroke?.let { setStroke(dp(context, 1.2f), it) }
        }
        background = RippleDrawable(ColorStateList.valueOf(pressed), shape, null)
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    /** 버튼을 세로로 쌓을 때의 배치(가로 꽉 참, 위 여백). */
    fun buttonParams(context: Context, topMarginDp: Float = DesignTokens.Space.CARD_GAP) =
        LinearLayout.LayoutParams(MATCH, WRAP).apply { topMargin = dp(context, topMarginDp) }

    // ── 카드·목록 ──────────────────────────────────────────

    fun card(context: Context, style: CardStyle = CardStyle.LIGHT) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        val pad = dp(context, DesignTokens.Space.CARD_PADDING)
        setPadding(pad, pad, pad, pad)
        background = when (style) {
            CardStyle.LIGHT -> roundRect(context, Palette.SURFACE, DesignTokens.Radius.CARD)
            CardStyle.SELECTED -> roundRect(context, Palette.SURFACE_SELECTED, DesignTokens.Radius.CARD).apply {
                setStroke(dp(context, 1.5f), Palette.PRIMARY)
            }
            CardStyle.NIGHT -> roundRect(context, Palette.NIGHT, DesignTokens.Radius.CARD)
        }
    }

    fun cardParams(context: Context) =
        LinearLayout.LayoutParams(MATCH, WRAP).apply { bottomMargin = dp(context, DesignTokens.Space.CARD_GAP) }

    /**
     * 목록 한 줄(레퍼런스: 권한 줄, 홈의 "목표 자세 ›", 기록의 "설정 ›").
     * @param leading 왼쪽 아이콘 등(선택). @param trailing 오른쪽 배지·버튼 등(선택).
     * @param onClick 있으면 누를 수 있고 오른쪽에 › 를 붙인다(단, [trailing]이 있으면 › 생략).
     */
    fun listRow(
        context: Context,
        title: String,
        subtitle: String? = null,
        leading: View? = null,
        trailing: View? = null,
        onClick: (() -> Unit)? = null
    ) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, DesignTokens.Size.TOUCH_MIN)
        val v = dp(context, DesignTokens.Space.ROW_VERTICAL)
        setPadding(0, v, 0, v)
        leading?.let {
            addView(it, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginEnd = dp(context, 12f) })
        }
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(context, title, DesignTokens.Type.BODY, bold = true))
            subtitle?.let { addView(text(context, it, DesignTokens.Type.CAPTION, Palette.SUBTEXT).apply { setPadding(0, dp(context, 2f), 0, 0) }) }
        }, LinearLayout.LayoutParams(0, WRAP, 1f))
        when {
            trailing != null -> addView(trailing, LinearLayout.LayoutParams(WRAP, WRAP).apply { marginStart = dp(context, 8f) })
            onClick != null -> addView(text(context, "›", DesignTokens.Type.HEADLINE, Palette.FAINT))
        }
        onClick?.let { action ->
            isClickable = true
            background = RippleDrawable(ColorStateList.valueOf(Palette.DIVIDER), null, roundRect(context, Palette.SURFACE, 8f))
            setOnClickListener { action() }
        }
    }

    fun divider(context: Context) = View(context).apply {
        setBackgroundColor(Palette.DIVIDER)
        layoutParams = LinearLayout.LayoutParams(MATCH, dp(context, 1f))
    }

    // ── 배지·안내 ──────────────────────────────────────────

    /** 상태 배지(레퍼런스: "✓ 사용함", "○ 허용 필요"). */
    fun statusBadge(context: Context, label: String, kind: BadgeKind) = text(
        context,
        when (kind) {
            BadgeKind.OK -> "✓ $label"
            BadgeKind.NEEDED -> "○ $label"
            BadgeKind.NEUTRAL -> label
        },
        DesignTokens.Type.CAPTION,
        when (kind) {
            BadgeKind.OK -> Palette.SUCCESS
            BadgeKind.NEEDED -> Palette.SUBTEXT
            BadgeKind.NEUTRAL -> Palette.SUBTEXT
        },
        bold = kind == BadgeKind.OK
    )

    /** 안내 상자(레퍼런스: "ⓘ 연구 참여를 위해 동의가 필요해요."). */
    fun infoNote(context: Context, message: String, onNight: Boolean = false) = text(
        context, "ⓘ  $message", DesignTokens.Type.CAPTION, if (onNight) Palette.ON_NIGHT_SUB else Palette.PRIMARY
    ).apply {
        val pad = dp(context, 14f)
        setPadding(pad, pad, pad, pad)
        background = roundRect(context, if (onNight) Palette.NIGHT_SURFACE else Palette.PRIMARY_SOFT, DesignTokens.Radius.BADGE)
    }

    // ── 상단 바 ────────────────────────────────────────────

    /**
     * 상단 바: 왼쪽 뒤로(‹), 가운데 진행 표시(선택: 예 2 / 5), 오른쪽 부품(선택: 예 홈의 설정 아이콘).
     * [onBack]이 null이면 뒤로 버튼을 숨긴다(자리는 유지해 가운데 정렬이 흔들리지 않게).
     */
    fun topBar(
        context: Context,
        onBack: (() -> Unit)?,
        step: Pair<Int, Int>? = null,
        trailing: View? = null,
        onNight: Boolean = false
    ) = FrameLayout(context).apply {
        minimumHeight = dp(context, DesignTokens.Size.TOP_BAR_HEIGHT)
        val color = if (onNight) Palette.ON_NIGHT else Palette.TEXT
        addView(text(context, "‹", 30f, color).apply {
            gravity = Gravity.CENTER
            visibility = if (onBack != null) View.VISIBLE else View.INVISIBLE
            contentDescription = "뒤로"
            isClickable = onBack != null
            setOnClickListener { onBack?.invoke() }
        }, FrameLayout.LayoutParams(dp(context, DesignTokens.Size.TOUCH_MIN), dp(context, DesignTokens.Size.TOUCH_MIN), Gravity.START or Gravity.CENTER_VERTICAL))
        step?.let { (current, total) ->
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(text(context, "$current / $total", DesignTokens.Type.CAPTION, if (onNight) Palette.ON_NIGHT_SUB else Palette.SUBTEXT).apply {
                    gravity = Gravity.CENTER
                })
                addView(StepIndicatorView(context).apply { setStep(current, total) },
                    LinearLayout.LayoutParams(dp(context, 120f), dp(context, 6f)).apply { topMargin = dp(context, 6f) })
            }, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.CENTER))
        }
        trailing?.let {
            addView(it, FrameLayout.LayoutParams(WRAP, WRAP, Gravity.END or Gravity.CENTER_VERTICAL))
        }
    }

    // ── 도형 ──────────────────────────────────────────────

    fun roundRect(context: Context, color: Int, radiusDp: Float) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = DesignTokens.dpF(context, radiusDp)
    }
}
