package com.example.posturetosleep.ui.candidate

import android.content.Context
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.Toast
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.launch

/**
 * 3D 자세 미리보기(레퍼런스 8번, 4단계). 목표 자세 하나만 보여 준다([CandidatePreviewView]).
 * - 7단계: 경로에는 후보 ID만 있다. 화면을 만들 때 [repository]에서 다시 조회해 그 ID의 후보를 그린다
 *   (회전 뒤에도 같은 후보). 찾지 못하면(연결 전·목록 변경) 안내만 보여 준다.
 * - 각도는 대표 중력으로 계산한 "좌우 · 위아래" 휴대폰 기울기만(상체·무릎 각도는 추정하지 않음, 4단계 결정 1).
 * - "이 자세로 설정하기" → [CandidateRepository.select]. [SelectResult.Saved]일 때만 확정으로 안내하고 돌아간다.
 *   연결 전·실패면 선택을 바꾸지 않고 이유를 보여 준다. 저장하는 동안 버튼을 막는다.
 */
class CandidatePreviewScreen(
    context: Context,
    private val candidateId: String,
    private val repository: CandidateRepository,
    private val onDone: () -> Unit
) {
    private val c = context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loadJob: Job? = null
    private val body = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    private val status = DesignKit.text(c, "", DesignTokens.Type.LABEL, Palette.DANGER, bold = true).apply {
        setPadding(0, DesignTokens.dp(c, 12f), 0, 0)
        visibility = View.GONE
    }
    private val setButton = DesignKit.primaryButton(c, "이 자세로 설정하기") { save() }
    private var item: CandidateItem? = null
    val root: View

    init {
        val page = DesignKit.page(c).apply {
            addView(DesignKit.topBar(c, onBack = onDone))
            addView(DesignKit.screenTitle(c, "3D 자세 미리보기"))
            if (repository.isTest) addView(CandidateListScreen.testBanner(c), DesignKit.cardParams(c))
            addView(body)
            addView(status)
            addView(View(c), LinearLayout.LayoutParams(1, 0, 1f))
            addView(setButton, DesignKit.buttonParams(c, DesignTokens.Space.SECTION))
        }
        setButton.visibility = View.GONE
        body.addView(DesignKit.text(c, "불러오는 중…", DesignTokens.Type.LABEL, Palette.SUBTEXT))
        root = DesignKit.scrollPage(c, page)
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) { if (item == null) load() }
            override fun onViewDetachedFromWindow(v: View) { scope.coroutineContext.cancelChildren() } // 조회·저장 취소
        })
    }

    private fun load() {
        loadJob?.cancel()
        loadJob = scope.launch {
            val load = try { repository.load() } catch (e: Exception) { CandidateLoad.Failed(e.javaClass.simpleName) }
            val found = (load as? CandidateLoad.Loaded)
                ?.let { CandidateListModel.items(it.candidates, it.selectedCandidateId) }
                ?.firstOrNull { it.id == candidateId }
            root.post { if (!root.isAttachedToWindow) return@post; if (found != null) show(found) else showMissing() }
        }
    }

    private fun showMissing() {
        body.removeAllViews()
        body.addView(DesignKit.card(c).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            addView(DesignKit.text(c, "후보를 찾을 수 없어요", DesignTokens.Type.BODY, bold = true).apply { gravity = Gravity.CENTER })
            addView(DesignKit.text(c, "후보 목록으로 돌아가 다시 골라 주세요.", DesignTokens.Type.LABEL, Palette.SUBTEXT).apply {
                gravity = Gravity.CENTER
                setPadding(0, DesignTokens.dp(c, 6f), 0, 0)
            })
        }, DesignKit.cardParams(c))
        setButton.visibility = View.GONE
    }

    private fun show(item: CandidateItem) {
        this.item = item
        body.removeAllViews()
        body.addView(CandidatePreviewView(c, item.candidate.representativeGravity),
            LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, DesignTokens.dp(c, 260f)).apply {
                bottomMargin = DesignTokens.dp(c, DesignTokens.Space.CARD_GAP)
            })
        body.addView(DesignKit.text(c, item.label, DesignTokens.Type.HEADLINE, bold = true))
        body.addView(DesignKit.text(c, currentText(item), DesignTokens.Type.LABEL, Palette.SUBTEXT).apply {
            setPadding(0, DesignTokens.dp(c, 4f), 0, DesignTokens.dp(c, 12f))
        })
        body.addView(DesignKit.card(c).apply {
            addView(DesignKit.text(c, "주요 각도", DesignTokens.Type.LABEL, Palette.SUBTEXT, bold = true))
            addView(DesignKit.text(c, CandidateListModel.tiltText(item.tilt), DesignTokens.Type.BODY, bold = true).apply {
                setPadding(0, DesignTokens.dp(c, 6f), 0, DesignTokens.dp(c, 8f))
            })
            addView(DesignKit.text(c, CandidateListModel.TILT_NOTE, DesignTokens.Type.CAPTION, Palette.SUBTEXT))
        }, DesignKit.cardParams(c))
        setButton.visibility = View.VISIBLE
    }

    private fun currentText(item: CandidateItem): String {
        val base = item.frequencyText
        return when {
            !item.isCurrent -> base
            item.isAutomatic -> "$base · 지금 자동으로 쓰는 자세예요"
            else -> "$base · 지금 목표 자세예요"
        }
    }

    private fun save() {
        val target = item ?: return
        DesignKit.setEnabledStyle(setButton, false)
        setButton.text = "저장하는 중…"
        status.visibility = View.GONE
        scope.launch {
            val result = try { repository.select(target.id) } catch (e: Exception) { SelectResult.Failed(e.javaClass.simpleName) }
            root.post { if (root.isAttachedToWindow) onResult(result) }
        }
    }

    private fun onResult(result: SelectResult) {
        when (result) {
            SelectResult.Saved -> {
                val msg = if (repository.isTest) "시험 선택이에요. 서버에 저장하지 않았어요." else "목표 자세로 설정했어요."
                Toast.makeText(c, msg, Toast.LENGTH_SHORT).show()
                onDone()
                return
            }
            SelectResult.NotConnected -> showError("서버 연결 전이라 저장하지 않았어요. 선택은 바뀌지 않았어요.")
            is SelectResult.Failed -> showError("저장하지 못했어요. 선택은 바뀌지 않았어요. 다시 시도해 주세요. (${result.message})")
        }
        setButton.text = "이 자세로 설정하기"
        DesignKit.setEnabledStyle(setButton, true)
    }

    private fun showError(message: String) {
        status.text = message
        status.visibility = View.VISIBLE
    }
}
