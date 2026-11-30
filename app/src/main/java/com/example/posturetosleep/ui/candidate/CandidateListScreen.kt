package com.example.posturetosleep.ui.candidate

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignKit.BadgeKind
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.design.LineIconDrawable
import com.example.posturetosleep.ui.nav.AppRoute
import com.example.posturetosleep.ui.nav.RouteNavigator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/**
 * 자세 후보 목록(레퍼런스 7번, 4단계).
 * - 일반 경로: 홈 "목표 자세" → [ExperimentCandidateRepository](서버 설정이 없으면 [NotConnectedCandidates] → "후보 연결 전", 가짜 후보 없음).
 * - 개발자 시험 경로(디버그 빌드, 설정 → 개발자 → 후보 화면 시험): [DevTestCandidates], 상단에 "시험 후보 · 서버 저장 안 함".
 * - 카드를 누르면 "보고 있는 후보"로 표시만 바뀐다(선택 확정 아님). 확정은 미리보기의 "이 자세로 설정하기"가
 *   [CandidateRepository.select]에 성공했을 때뿐이다. 확정된(또는 자동 선택) 후보에는 "현재 목표" 배지를 단다.
 * - 화면에 다시 붙을 때마다(미리보기에서 돌아올 때 등) 다시 불러온다.
 */
class CandidateListScreen(
    context: Context,
    private val repository: CandidateRepository,
    private val navigator: RouteNavigator,
    /** 7단계: 회전 전에 보고 있던 후보 ID(없으면 현재 목표 후보). */
    initialFocus: String? = null
) {
    private val c = context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loadJob: Job? = null
    private val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val previewButton = DesignKit.outlineButton(c, "3D 자세 미리보기") { openPreview() }
    private var items: List<CandidateItem> = emptyList()
    private var focusedId: String? = initialFocus

    /** 지금 보고 있는 후보 ID(저장용). 선택 확정과 무관하다. */
    val focusedCandidateId: String? get() = focusedId

    val root: View

    init {
        val page = DesignKit.page(c).apply {
            addView(DesignKit.topBar(c, onBack = { navigator.back() }))
            addView(DesignKit.screenTitle(c, "자세 후보", "나에게 편안한 자세를 선택해 주세요."))
            if (repository.isTest) addView(testBanner(c), DesignKit.cardParams(c))
            addView(body)
            addView(View(c), LinearLayout.LayoutParams(1, 0, 1f))
            addView(previewButton, DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        }
        previewButton.visibility = View.GONE
        root = DesignKit.scrollPage(c, page)
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = load()
            override fun onViewDetachedFromWindow(v: View) { scope.coroutineContext.cancelChildren() } // 7단계 3차: 범위 정리
        })
    }

    private fun load() {
        loadJob?.cancel()
        showMessage(CandidateScreenState.Message("불러오는 중…", ""), loading = true)
        loadJob = scope.launch {
            val load = try { repository.load() } catch (e: Exception) { CandidateLoad.Failed(e.javaClass.simpleName) }
            val state = CandidateListModel.state(load)
            root.post { if (root.isAttachedToWindow) show(state) } // 취소·분리된 화면에는 반영하지 않음
        }
    }

    private fun show(state: CandidateScreenState) = when (state) {
        is CandidateScreenState.Message -> showMessage(state, loading = false)
        is CandidateScreenState.Items -> {
            items = state.items
            if (items.none { it.id == focusedId }) focusedId = (items.firstOrNull { it.isCurrent } ?: items.first()).id
            renderItems()
        }
    }

    private fun showMessage(m: CandidateScreenState.Message, loading: Boolean) {
        items = emptyList()
        previewButton.visibility = View.GONE
        body.removeAllViews()
        body.addView(DesignKit.card(c).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            val v = DesignTokens.dp(c, 18f)
            setPadding(paddingLeft, v, paddingRight, v)
            if (!loading) addView(LineIconDrawable.view(c, LineIconDrawable.Icon.BED, Palette.FAINT, 32f))
            addView(DesignKit.text(c, m.title, DesignTokens.Type.BODY, bold = true).apply {
                gravity = Gravity.CENTER
                setPadding(0, DesignTokens.dp(c, 10f), 0, 0)
            })
            if (m.body.isNotEmpty()) addView(DesignKit.text(c, m.body, DesignTokens.Type.LABEL, Palette.SUBTEXT).apply {
                gravity = Gravity.CENTER
                setPadding(0, DesignTokens.dp(c, 6f), 0, 0)
            })
            if (m.canRetry) addView(DesignKit.outlineButton(c, "다시 시도") { load() }, DesignKit.buttonParams(c))
        }, DesignKit.cardParams(c))
    }

    private fun renderItems() {
        body.removeAllViews()
        for (item in items) {
            val focused = item.id == focusedId
            body.addView(DesignKit.card(c, if (focused) DesignKit.CardStyle.SELECTED else DesignKit.CardStyle.LIGHT).apply {
                addView(DesignKit.listRow(c, item.label,
                    "${item.frequencyText}\n${CandidateListModel.tiltText(item.tilt)}",
                    leading = LineIconDrawable.view(c, LineIconDrawable.Icon.BED, if (focused) Palette.PRIMARY else Palette.SUBTEXT),
                    trailing = currentBadge(item)))
                isClickable = true
                contentDescription = "${item.label} 보기"
                setOnClickListener { focusedId = item.id; renderItems() }
            }, DesignKit.cardParams(c))
        }
        previewButton.visibility = View.VISIBLE
    }

    private fun currentBadge(item: CandidateItem): View? = when {
        !item.isCurrent -> null
        item.isAutomatic -> DesignKit.statusBadge(c, "자동 선택", BadgeKind.NEUTRAL)
        else -> DesignKit.statusBadge(c, "현재 목표", BadgeKind.OK)
    }

    private fun openPreview() {
        val item = items.firstOrNull { it.id == focusedId } ?: return
        // 7단계: 미리보기는 경로로 연다(경로에 후보 ID만). 시험 저장소면 시험 경로를 써서 실제 후보 경로와 섞지 않는다.
        navigator.go(if (repository.isTest) AppRoute.DevCandidatePreview(item.id) else AppRoute.CandidatePreview(item.id))
    }

    companion object {
        /** 개발자 시험 후보 표시(일반 사용자 경로에는 나오지 않는다). */
        fun testBanner(c: Context): TextView = DesignKit.text(c, CandidateListModel.TEST_BANNER,
            DesignTokens.Type.CAPTION, Palette.WARNING, bold = true).apply {
            val p = DesignTokens.dp(c, 12f)
            setPadding(p, p, p, p)
            gravity = Gravity.CENTER
            background = DesignKit.roundRect(c, Palette.SURFACE, DesignTokens.Radius.BADGE).apply {
                setStroke(DesignTokens.dp(c, 1.2f), Palette.WARNING)
            }
        }
    }
}
