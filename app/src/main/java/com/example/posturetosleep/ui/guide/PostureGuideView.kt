package com.example.posturetosleep.ui.guide

import android.content.Context
import android.os.SystemClock
import android.graphics.Color
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.ui.intervention.PostureDeviation
import com.example.posturetosleep.ui.intervention.PostureThresholds
import java.util.Locale
import kotlin.math.abs

/**
 * 3D 자세 안내 화면 한 장: 상단 문구 · 가운데 3D 캐릭터(목표 자세) · 캐릭터 주변 화살표 · 하단 각도 차이와 보조 문구.
 * 불투명한 배경 없이 그린다(흑백 화면 위에 바로 얹는다). 터치는 받지 않는다(오버레이 창이 터치 비수신).
 *
 * @param windowAlpha 이 뷰를 담는 창의 불투명도. 다른 앱 위 창은 터치 통과를 위해 0.8 이하라서, 각 층의
 *   픽셀 불투명도를 이 값으로 나눠 최종 불투명도를 [GuideConfig] 값에 맞춘다(창 불투명도를 넘을 수는 없다).
 */
class PostureGuideView(context: Context, private val windowAlpha: Float = 1f) : FrameLayout(context) {
    private val density = resources.displayMetrics.density
    private val tracker = PostureGuideTracker()
    /** 안내 전체(문구·캐릭터·화살표). 사용자가 보는 방향에 맞춰 통째로 돌린다(가로 보기). */
    private val content = FrameLayout(context)
    private val stage = FrameLayout(context)
    val character = CharacterRenderView(context)
    private val arrows = GuideArrowView(context)
    private val dial = GuideDialView(context)
    /** 안내 뒤 은은한 어두운 그림자(흰 화면에서 묻히지 않게). */
    private val backdrop = BackdropView(context)
    private val title = label(GuideConfig.TITLE, 22f, bold = true)
    private val angles = label("", 17f, bold = true).apply {
        // 12-01: "(전체 / 기준)"이 붙어 길어져도 한 줄로 줄여 맞춘다(아래 보조 문구와 겹치지 않게).
        maxLines = 1
        setAutoSizeTextTypeUniformWithConfiguration(10, 17, 1, android.util.TypedValue.COMPLEX_UNIT_SP)
    }
    private val subtitle = label(GuideConfig.SUBTITLE, 15f, bold = false)

    var config = GuideConfig()
        private set
    var lastFrame: GuideFrame? = null
        private set

    /** 안내 화면 회전(시계 방향, 0/90/180/270). 사용자 기준 위쪽(머리 쪽)이 안내의 위쪽이 되게 한다. */
    var viewRotation = 0
        private set

    init {
        clipChildren = false
        content.clipChildren = false
        stage.clipChildren = false // 화살표가 캐릭터 영역 밖으로 나가도 잘리지 않게
        stage.addView(dial, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))   // 침대 위 기준선(캐릭터 뒤)
        stage.addView(character, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        stage.addView(arrows, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        content.addView(backdrop, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        content.addView(stage)
        content.addView(title)
        content.addView(angles)
        content.addView(subtitle)
        addView(content)
        arrows.alphaCompensation = 1f / windowAlpha
        dial.alphaCompensation = 1f / windowAlpha
        // 12-01: 시험용 "임시 모델 · A. 일반 남성" 표시는 참여자·시험 화면 모두에서 뺐다.
        // 투영이 바뀌면(배치 확정·모델 로드) 방향선·화살표를 즉시 다시 계산한다. 배치가 끝난 뒤에 계산되도록 다음 차례에.
        character.onProjectionChanged = { post { refreshProjected() } }
        applyConfig(config)
    }

    /** 지금 보이는 반복(또는 정지 화면)의 방향선·화살표를 현재 투영으로 다시 그린다. */
    private fun refreshProjected() {
        val f = (if (config.animate) cycleFrame else lastFrame) ?: return
        if (config.showDial) dial.show(character.rollDial(f.currentPose, f.targetPose))
        if (config.animate) {
            placeArrow(f)
        } else {
            val arrow = if (!config.showSideArrow) null
                else PostureGuideMath.bodyDirection(f.axis, f.direction)?.let { character.bodyArrow(it) }
            arrows.show(arrow, bendSign = if (f.direction >= 0) 1f else -1f, sideOffsetDp = 0f)
        }
    }

    fun setCharacter(model: CharacterModel) = character.setModel(model)

    fun applyConfig(c: GuideConfig) {
        config = c
        tracker.config = c
        character.alpha = (c.characterAlpha / windowAlpha).coerceIn(0f, 1f)
        character.setZoom(c.characterScale)
        arrows.config = c
        backdrop.strength = (c.backdropAlpha / windowAlpha).coerceIn(0f, 1f)
        if (!c.showDial) dial.show(null)
        val labels = if (c.showTitle) VISIBLE else GONE
        title.visibility = labels
        subtitle.visibility = labels
    }

    /**
     * 최신 자세를 반영한다.
     * @param current 현재 자세(내용 기준 중력, 회전 벡터가 있으면 몸 기준 가상 중력). null이면 각도·화살표를 비운다.
     * @param target 목표 자세(같은 좌표).
     */
    fun update(
        current: GravityVector?,
        target: GravityVector,
        nowMs: Long,
        thresholds: PostureThresholds = PostureThresholds(),
        limitDegrees: Double? = null
    ) {
        val frame = tracker.update(current, target, nowMs, thresholds) ?: return
        lastFrame = frame
        // 12-01: 글자는 애니메이션용 보정 전 값(판정과 같은 값)으로 쓴다. 좌우 = 전체 각도와 맞는 옆 기울기,
        // 괄호 안 = 목표 안/밖을 정하는 전체 각도와 지금 기준.
        val d = current?.let { PostureDeviation.compute(it, target, thresholds) }
        angles.text = if (d == null) "-" else String.format(
            Locale.KOREA, "좌우 %.0f° · 위아래 %.0f°", d.sideDegrees, abs(d.pitchDiffDegrees)
        ) + (limitDegrees?.let { String.format(Locale.KOREA, " (전체 %.0f° / 기준 %.0f°)", d.totalDegrees, it) } ?: "")
        if (config.animate) {
            ensureAnimating()
        } else {
            // 애니메이션 끔: 캐릭터는 목표 자세에 멈추고, 화살표는 몸 가운데에서 자체 주기로 움직인다.
            stopAnimating()
            arrows.clearCycle()
            character.setPose(frame.targetPose)
            if (config.showDial) dial.show(character.rollDial(frame.currentPose, frame.targetPose))
            val arrow = if (!config.showSideArrow) null
                else PostureGuideMath.bodyDirection(frame.axis, frame.direction)?.let { character.bodyArrow(it) }
            arrows.show(arrow, bendSign = if (frame.direction >= 0) 1f else -1f, sideOffsetDp = 0f)
        }
    }

    // ---- 자세 변화 애니메이션(A 방식) ----
    // 한 반복 = 움직임(animMoveMs) + 멈춤(animHoldMs). 반복이 시작될 때 그 순간의 현재 자세를 출발점으로 고정해
    // 도중에 센서 흔들림으로 떨리지 않게 한다. 사용자가 자세를 고쳐 갈수록 다음 반복의 움직임 폭이 줄어든다.
    private var animating = false
    private var cycleStartMs = -1L
    private var fromPose: CharacterPose? = null
    private var toPose: CharacterPose? = null
    private var arrowPending = false
    private var lastPoseMs = 0L
    private val animTick = object : Runnable {
        override fun run() {
            if (!animating) return
            stepAnimation()
            postOnAnimation(this)
        }
    }

    private fun ensureAnimating() {
        if (animating || !isAttachedToWindow) return
        animating = true
        cycleStartMs = -1L
        postOnAnimation(animTick)
    }

    private fun stopAnimating() {
        animating = false
        removeCallbacks(animTick)
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        // 갑자기 뜨지 않도록 서서히 나타난다(11-28 피드백). 3D 엔진 준비 시간도 이 사이에 가려진다.
        alpha = 0f
        animate().alpha(1f).setDuration(config.fadeInMs).start()
        if (config.animate && lastFrame != null) ensureAnimating()
    }

    /** 서서히 사라진 뒤 [then]을 부른다(창에서 떼기 등). 다시 보여야 하면 [cancelFadeOut]. */
    fun fadeOut(then: () -> Unit) {
        animate().cancel()
        animate().alpha(0f).setDuration(config.fadeOutMs).withEndAction(then).start()
    }

    fun cancelFadeOut() {
        animate().cancel()
        animate().alpha(1f).setDuration(config.fadeInMs / 2).start()
    }

    override fun onDetachedFromWindow() {
        stopAnimating()
        super.onDetachedFromWindow()
    }

    private fun stepAnimation() {
        val f = lastFrame ?: return
        val now = SystemClock.uptimeMillis()
        val cycle = config.animMoveMs + config.animHoldMs
        if (cycleStartMs < 0 || now - cycleStartMs >= cycle) startCycle(f, now)
        if (arrowPending) placeArrow(f) // 모델을 아직 불러오는 중이면 다음 프레임에 다시
        if (now - lastPoseMs < FRAME_MS) return // 3D는 초당 30장까지만(배터리·발열)
        lastPoseMs = now
        val to = toPose ?: return
        val from = fromPose
        val t = PostureGuideMath.easeInOut((now - cycleStartMs).toDouble() / config.animMoveMs)
        character.setPose(if (from == null) to else PostureGuideMath.interpolatePose(from, to, t))
    }

    /** 지금 반복을 시작할 때의 안내 내용(방향선·화살표를 다시 그릴 때 같은 기준을 쓰려고). */
    private var cycleFrame: GuideFrame? = null

    private fun startCycle(f: GuideFrame, now: Long) {
        cycleStartMs = now
        cycleFrame = f
        toPose = f.targetPose
        // 교정할 방향이 있을 때만 현재 → 목표로 움직인다. 충분히 가까우면 목표 자세에 멈춰 있다.
        fromPose = if (PostureGuideMath.bodyDirection(f.axis, f.direction) != null) f.currentPose else null
        arrows.syncCycle(now, config.animMoveMs, config.animHoldMs)
        placeArrow(f)
        if (config.showDial) dial.show(character.rollDial(f.currentPose, f.targetPose))
    }

    /** 화살표: 캐릭터 옆에서, 사용자가 휴대폰을 움직일 쪽(몸 기준 왼쪽·오른쪽·머리 쪽·발 쪽)을 가리킨다. */
    private fun placeArrow(f: GuideFrame) {
        val dir = PostureGuideMath.bodyDirection(f.axis, f.direction)
        if (dir == null || !config.showSideArrow) {
            arrows.show(null, 1f, 0f)
            arrowPending = false
            return
        }
        val arrow = character.sideArrow(dir, fromPose ?: f.targetPose)
        arrowPending = arrow == null
        arrows.show(arrow, bendSign = if (f.direction >= 0) 1f else -1f, sideOffsetDp = 0f)
    }

    fun setExtraRotation(xDeg: Double, yDeg: Double, zDeg: Double) = character.setExtraRotation(xDeg, yDeg, zDeg)

    fun resetTracking() = tracker.reset()

    /**
     * 사용자가 보는 방향을 반영한다.
     * @param viewRotationDegrees 안내 화면을 시계 방향으로 돌릴 각도(0/90/180/270). 자동 회전이 꺼진 채 휴대폰을
     *   가로로 들면 ±90이 되어 문구·캐릭터·화살표가 사용자 눈에 바로 보이게 돈다. 화면이 실제로 가로로 돌아가 있으면 0.
     * @param phoneSpinDegrees 캐릭터 손의 휴대폰을 세로(0)·가로(±90)로 보여 준다. 판정에는 영향이 없다.
     */
    fun setOrientation(viewRotationDegrees: Int, phoneSpinDegrees: Int) {
        character.setPhoneSpin(phoneSpinDegrees)
        val r = viewRotationDegrees.mod(360)
        if (r == viewRotation) return
        viewRotation = r
        if (width > 0) post { layoutContent(width, height) }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        post { layoutContent(w, h) } // 레이아웃 도중에 배치를 바꾸지 않도록 다음 차례에
    }

    /** 돌린 뒤 화면을 꽉 채우도록 안내 영역의 가로·세로를 바꿔 가운데에 놓는다. */
    private fun layoutContent(w: Int, h: Int) {
        val sideways = viewRotation % 180 != 0
        val cw = if (sideways) h else w
        val ch = if (sideways) w else h
        content.layoutParams = LayoutParams(cw, ch, Gravity.CENTER)
        content.rotation = viewRotation.toFloat()
        layoutFor(cw, ch)
    }

    private fun layoutFor(w: Int, h: Int) {
        if (w > h) {
            // 가로: 문구는 위, 캐릭터는 가운데를 넓게, 각도와 보조 문구는 아래.
            place(title, top = (h * 0.06f).toInt())
            stage.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, (h * 0.6f).toInt()).apply {
                topMargin = (h * 0.18f).toInt()
            }
            place(angles, top = (h * 0.78f).toInt())
            place(subtitle, top = (h * 0.78f).toInt() + (28 * density).toInt())
        } else {
            // 세로: 문구 바로 아래에 캐릭터, 그 아래 각도와 보조 문구를 한 덩어리로 붙여 화면 가운데쯤에 둔다.
            // (11-28 사용자 피드백: 애니메이션이 아래로 치우치고 문구와 간격이 넓었음)
            // 캐릭터 영역 위쪽 약 1/4은 카메라 여백이라 비어 있다. 멘트를 그 여백 안(영역 위 8%)에 놓아
            // 애니메이션에 가깝게 붙인다(11-28 피드백: 멘트가 애니메이션에서 떨어져 보임).
            val stageTop = (h * 0.15f).toInt()
            val stageH = (h * 0.42f).toInt()
            // 실기기 확인(S24): 캐릭터가 보이는 부분은 영역의 약 34%~87%. 멘트와 각도를 그 위아래에 같은 간격으로 붙인다.
            // 11-28: 목표 방향선(가슴 방향, 바로 누우면 위로 그어짐)과 겹쳐 멘트를 영역 위 끝 쪽으로 올림.
            val titleTop = stageTop + (stageH * 0.04f).toInt()
            place(title, top = titleTop)
            stage.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, stageH).apply { topMargin = stageTop }
            val anglesTop = stageTop + (stageH * 0.88f).toInt()
            place(angles, top = anglesTop)
            place(subtitle, top = anglesTop + (30 * density).toInt())
        }
    }

    private fun place(v: View, top: Int) {
        v.layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
            topMargin = top
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
        }
    }

    private fun label(text: String, sp: Float, bold: Boolean) = TextView(context).apply {
        this.text = text
        textSize = sp
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        if (bold) typeface = Typeface.DEFAULT_BOLD
        // 밝고 복잡한 화면(네이버 등)에서도 읽히도록 글자 둘레에 진한 검은 번짐(11-28 피드백으로 강화)
        setShadowLayer(7f * density, 0f, 0f, Color.argb(200, 0, 0, 0))
        alpha = (1f / windowAlpha).coerceAtMost(1f)
    }
    // 바닥 그림자(2D 타원)는 침대가 3D 모델에 들어가면서 뺐다.

    /**
     * 안내 뒤 은은한 어두운 그림자. 문구~각도 덩어리를 덮는 큰 타원으로, 가운데가 가장 진하고 가장자리로 갈수록 0.
     * 사각형 팝업처럼 보이지 않게 경계가 없다.
     */
    private class BackdropView(context: Context) : View(context) {
        private val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        var strength = 0.45f
            set(value) { field = value; shaderFor = -1; invalidate() }
        private var shaderFor = -1

        override fun onDraw(canvas: android.graphics.Canvas) {
            if (width == 0 || height == 0 || strength <= 0f) return
            // 세로 배치의 안내 덩어리(멘트~보조 문구 ≈ 화면 15%~62%) 가운데에 맞춘다.
            val cx = width / 2f
            val cy = height * if (width > height) 0.5f else 0.39f
            val r = maxOf(width, height) * if (width > height) 0.5f else 0.4f
            val key = width * 31 + height
            if (shaderFor != key) {
                val a = (strength * 255).toInt()
                paint.shader = android.graphics.RadialGradient(
                    cx, cy, r,
                    // 안내 덩어리(멘트~보조 문구)가 들어가는 안쪽 65%까지는 거의 같은 진하기로 두고 바깥에서만 흐려진다.
                    intArrayOf(Color.argb(a, 0, 0, 0), Color.argb((a * 0.75f).toInt(), 0, 0, 0), Color.argb(0, 0, 0, 0)),
                    floatArrayOf(0f, 0.6f, 1f),
                    android.graphics.Shader.TileMode.CLAMP
                )
                shaderFor = key
            }
            canvas.save()
            // 세로 화면에서는 위아래로 길쭉한 타원(문구~각도를 덮음)
            if (height > width) canvas.scale(width / (r * 2f) * 1.25f, 1f, cx, cy)
            canvas.drawCircle(cx, cy, r, paint)
            canvas.restore()
        }
    }

    private companion object {
        /** 애니메이션 중 3D를 다시 그리는 최소 간격(약 30fps). */
        const val FRAME_MS = 33L
    }
}
