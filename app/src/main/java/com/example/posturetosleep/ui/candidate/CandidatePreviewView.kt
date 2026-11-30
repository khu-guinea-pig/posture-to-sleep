package com.example.posturetosleep.ui.candidate

import android.content.Context
import android.view.Gravity
import android.widget.FrameLayout
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.ui.design.DesignKit
import com.example.posturetosleep.ui.design.DesignTokens
import com.example.posturetosleep.ui.design.DesignTokens.Palette
import com.example.posturetosleep.ui.guide.CharacterModel
import com.example.posturetosleep.ui.guide.CharacterRenderView
import com.example.posturetosleep.ui.guide.PostureGuideMath

/**
 * 후보의 **목표 자세 하나만** 보여 주는 3D 미리보기(레퍼런스 8번, 4단계).
 *
 * 개입 안내([com.example.posturetosleep.ui.guide.PostureGuideView])는 제목·각도·그림자·방향선·화살표가 붙어 있어
 * 쓰지 않고, 그 안의 [CharacterRenderView]만 쓴다. ui/guide 파일은 바꾸지 않는다.
 * - 현재 자세·화살표·애니메이션 없음. 대표 중력 → [PostureGuideMath.poseOf]로 한 번 정해 멈춰 둔다(개입 안내와 같은 변환).
 * - Filament 엔진은 화면에 붙을 때 만들고 뗄 때 해제된다([CharacterRenderView] 자체 동작).
 */
class CandidatePreviewView(context: Context, target: GravityVector) : FrameLayout(context) {
    private val character = CharacterRenderView(context)
    private val modelNote = DesignKit.text(context, "", DesignTokens.Type.CAPTION, Palette.SUBTEXT)

    init {
        background = DesignKit.roundRect(context, Palette.SURFACE, DesignTokens.Radius.CARD)
        clipToOutline = true
        addView(character, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        val pad = DesignTokens.dp(context, 12f)
        addView(modelNote, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END).apply {
            setMargins(pad, pad, pad, pad)
        })
        character.setModel(CharacterModel.MAN)
        PostureGuideMath.poseOf(target)?.let { character.setPose(it) }
        // 정식 모델 파일이 없어 임시 모델로 그렸다면 그 사실을 작게 알린다(개입 안내와 같은 기준).
        character.onModelLoaded = { m, placeholder -> modelNote.text = if (placeholder) "임시 모델 · ${m.label}" else "" }
    }
}
