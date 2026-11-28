package com.example.posturetosleep.ui.guide

import android.content.Context
import android.util.Log
import android.view.Choreographer
import android.view.Surface
import android.view.TextureView
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Filament
import com.google.android.filament.IndirectLight
import com.google.android.filament.LightManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.SwapChain
import com.google.android.filament.View
import com.google.android.filament.Viewport
import com.google.android.filament.android.UiHelper
import com.google.android.filament.gltfio.AssetLoader
import com.google.android.filament.gltfio.FilamentAsset
import com.google.android.filament.gltfio.Gltfio
import com.google.android.filament.gltfio.ResourceLoader
import com.google.android.filament.gltfio.UbershaderProvider
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** 화살표를 그릴 화면 위치와 방향(이 뷰의 픽셀 좌표). */
data class ScreenArrow(val x: Float, val y: Float, val dirX: Float, val dirY: Float)

/**
 * 목표 방향선(이 뷰의 픽셀 좌표). 몸통 중심에서 가슴이 향하는 방향으로 그은 선.
 * [targetEnd] = 목표 자세의 가슴 방향 끝(실선), [currentEnd] = 지금 가슴 방향 끝(점선), [arc] = 둘 사이 호.
 */
data class RollDial(
    val center: Pair<Float, Float>,
    val targetEnd: Pair<Float, Float>,
    val currentEnd: Pair<Float, Float>?,
    val arc: List<Pair<Float, Float>>
)

/**
 * Filament로 안내 캐릭터 하나를 투명 배경에 그린다. 계산은 하지 않고, 받은 [CharacterPose]대로 관절을 돌린다.
 *
 * - [TextureView]를 쓴다. SurfaceView는 별도 화면 층이라 오버레이 창 불투명도(터치 통과 한도)가 적용된다는 보장이 없다.
 *   TextureView는 창 안에 합성되므로 창 불투명도를 그대로 따른다. 하드웨어 가속 창이어야 그려진다.
 * - 자세가 바뀔 때만 다시 그린다(화살표 애니메이션은 2D 층이 따로 맡는다). 배터리·발열을 줄이기 위해서다.
 * - 창에 붙을 때 엔진을 만들고, 떨어질 때 엔진·모델을 모두 해제한다.
 */
class CharacterRenderView(context: Context) : TextureView(context) {
    private var engine: Engine? = null
    private var renderer: Renderer? = null
    private var scene: Scene? = null
    private var fView: View? = null
    private var camera: Camera? = null
    private var cameraEntity = 0
    private var sun = 0
    private var indirect: IndirectLight? = null
    private var swapChain: SwapChain? = null
    private var uiHelper: UiHelper? = null
    private var materials: UbershaderProvider? = null
    private var assetLoader: AssetLoader? = null
    private var resourceLoader: ResourceLoader? = null
    private var asset: FilamentAsset? = null

    private var model: CharacterModel = CharacterModel.MAN
    private var loadedModel: CharacterModel? = null
    /** 지금 불러온 모델이 임시 모델인지. */
    var isPlaceholder = true
        private set
    var onModelLoaded: ((CharacterModel, Boolean) -> Unit)? = null

    private var pose = CharacterPose.SUPINE
    private var extra = Quat.IDENTITY
    private var zoom = 1f

    // 모델 기준값(불러올 때 계산)
    private var center = Vec3(0.0, 0.0, 0.0)
    private var radius = 1.0
    private var halfExtentX = 0.5
    private var pitchJoints: List<Joint> = emptyList()
    private var phoneEntity = 0
    private var headEntity = 0
    private var characterInstance = 0
    private var characterRestT = FloatArray(3)
    private var sideLift = 0.0
    private var phoneJoint: Joint? = null
    private var upperJoint: Joint? = null
    private var phoneSpinDeg = 0

    private class Joint(val instance: Int, val restLocal: FloatArray, val restWorldRot: DoubleArray)

    private var dirty = true
    private var frameQueued = false
    private val frameCallback = Choreographer.FrameCallback { t -> frameQueued = false; draw(t) }

    init {
        isOpaque = false
    }

    fun setModel(m: CharacterModel) {
        model = m
        if (engine != null && loadedModel != m) loadModel()
    }

    fun setPose(p: CharacterPose) {
        if (p == pose) return
        pose = p
        applyPose()
    }

    /** 시험용: 캐릭터 전체를 X → Y → Z 순서로 더 돌린다. */
    fun setExtraRotation(xDeg: Double, yDeg: Double, zDeg: Double) {
        extra = Quat.euler(xDeg, yDeg, zDeg)
        applyPose()
    }

    /** 크기 배율. 카메라 거리로 조절하므로 화살표 위치 계산과 어긋나지 않는다. */
    fun setZoom(scale: Float) {
        zoom = scale.coerceIn(0.3f, 3f)
        updateCamera()
        requestRender()
        onProjectionChanged?.invoke()
    }

    /**
     * 화면 투영이 바뀌었을 때(뷰 크기 변경, 모델 불러오기 완료, 확대 배율 변경) 부른다. 방향선·화살표처럼
     * 투영으로 계산해 고정해 둔 2D 표시를 즉시 다시 계산하게 한다.
     * (11-28: 안내가 처음 뜰 때 배치 전 크기로 계산한 방향선이 한 반복 동안 어긋나 보이던 문제)
     */
    var onProjectionChanged: (() -> Unit)? = null

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        updateCamera()
        onProjectionChanged?.invoke()
    }

    // ---- 화살표 위치 ----

    /**
     * 몸 가운데(몸통 위)를 중심으로 [bodyDir](몸 기준 방향, [PostureGuideMath.bodyDirection])을 가리키는 화살표.
     * 기준점은 몸통 중심에서 가슴 쪽으로 조금 띄운 곳이라 몸을 덮지 않고, 얼굴 위 휴대폰과도 떨어져 있다.
     * 방향은 캐릭터(목표 자세)의 몸 회전을 함께 적용하므로 화면에서도 캐릭터 몸 기준이다.
     */
    fun bodyArrow(bodyDir: Vec3): ScreenArrow? {
        val q = extra * pose.bodyRotation
        val mid = bodyMiddle() ?: return null
        // 몸이 어떻게 구르든 몸통 중심의 "위쪽(하늘)"에 띄운다. 가슴 쪽으로 띄우면 엎드렸을 때 침대 속으로 들어간다.
        val anchor = mid + extra.rotate(Vec3.Y) * (radius * BODY_ARROW_LIFT)
        return screenArrow(anchor, q.rotate(bodyDir))
    }

    /**
     * 캐릭터 **옆**에 두는 화살표(자세 변화 애니메이션용). [refPose]의 몸 회전 기준으로 방향을 정하므로,
     * 한 반복 동안 출발 자세를 넣어 두면 몸이 움직여도 화살표가 돌지 않는다.
     * - 좌우(몸 좌표 ±Z): 몸이 돌아가는 쪽 옆구리 바깥에서 그쪽으로
     * - 머리 쪽·발 쪽(±X): 몸 오른편 옆에서 몸 축을 따라
     */
    fun sideArrow(bodyDir: Vec3, refPose: CharacterPose): ScreenArrow? {
        val q = extra * refPose.bodyRotation
        val mid = bodyMiddle() ?: return null
        val lateral = abs(bodyDir.z) > 0.5
        val side = if (lateral) bodyDir.normalized() else Vec3.Z
        val anchor = mid + q.rotate(side * (radius * SIDE_ARROW_OUT)) + extra.rotate(Vec3.Y) * (radius * SIDE_ARROW_UP)
        return screenArrow(anchor, q.rotate(bodyDir))
    }

    /**
     * 목표 방향선: 몸통 중심에서 가슴 방향(몸 축을 중심으로 몸이 구른 각도)으로 선을 긋는다.
     * 침대(월드)를 기준으로 고정된 방향이라, 몸이 움직여도 "어디까지 돌면 되는지"를 보여 준다.
     * 예: 목표가 왼쪽 90°면 실선이 사람의 왼쪽 수평 방향, 지금 45°만 돌았다면 점선이 45° 지점에 있고 그 사이가 호로 남는다.
     */
    fun rollDial(current: CharacterPose?, target: CharacterPose): RollDial? {
        val mid = bodyMiddle() ?: return null
        val len = radius * DIAL_LENGTH
        fun end(rollDeg: Double, scale: Double = 1.0) =
            mid + extra.rotate(Quat.axisAngle(Vec3.X, rollDeg).rotate(Vec3.Y)) * (len * scale)
        val c = project(mid) ?: return null
        val t = project(end(target.bodyRollDegrees)) ?: return null
        val cur = current?.let { project(end(it.bodyRollDegrees)) }
        val arc = if (current == null) emptyList() else {
            val from = current.bodyRollDegrees
            val sweep = PostureGuideMath.wrapDegrees(target.bodyRollDegrees - from)
            val steps = (abs(sweep) / 4).toInt().coerceIn(2, 60)
            (0..steps).mapNotNull { i -> project(end(from + sweep * i / steps, ARC_SCALE)) }
        }
        return RollDial(c, t, cur, arc)
    }

    /** 몸통 중심(월드). Character 노드(몸통을 지나는 몸 축)가 있으면 그 위치, 없으면 모델 중심. */
    private fun bodyMiddle(): Vec3? {
        val e = engine ?: return null
        if (characterInstance == 0) return center
        val w = e.transformManager.getWorldTransform(characterInstance, FloatArray(16))
        return Vec3(w[12].toDouble(), w[13].toDouble(), w[14].toDouble())
    }

    /** 손에 든 휴대폰의 화면 안 회전(0 = 세로, ±90 = 가로). [PostureGuideMath.phoneSpin]. 표시만 바뀐다. */
    fun setPhoneSpin(degrees: Int) {
        if (degrees == phoneSpinDeg) return
        phoneSpinDeg = degrees
        applyPose()
    }

    private fun screenArrow(anchor: Vec3, motion: Vec3): ScreenArrow? {
        val a = project(anchor) ?: return null
        val b = project(anchor + motion.normalized() * (radius * 0.05)) ?: return null
        val dx = b.first - a.first
        val dy = b.second - a.second
        val len = sqrt(dx * dx + dy * dy)
        if (len < 1e-3f) return null
        return ScreenArrow(a.first, a.second, dx / len, dy / len)
    }

    // ---- 카메라 ----

    private fun eye(): Vec3 {
        val dist = radius / sin(Math.toRadians(FOV_DEG / 2)) / zoom
        return center + VIEW_DIR.normalized() * dist
    }

    private fun updateCamera() {
        val cam = camera ?: return
        val w = max(width, 1)
        val h = max(height, 1)
        cam.setProjection(FOV_DEG, w.toDouble() / h, 0.05, 50.0, Camera.Fov.VERTICAL)
        val e = eye()
        cam.lookAt(e.x, e.y, e.z, center.x, center.y, center.z, 0.0, 1.0, 0.0)
    }

    /** Filament 카메라와 같은 투영으로 3D 점을 이 뷰의 픽셀 좌표로 바꾼다. */
    private fun project(p: Vec3): Pair<Float, Float>? {
        if (width == 0 || height == 0) return null
        val e = eye()
        val f = (center - e).normalized()
        val r = (f cross Vec3.Y).normalized()
        val u = r cross f
        val d = p - e
        val z = d dot f
        if (z <= 0.01) return null
        val t = tan(Math.toRadians(FOV_DEG / 2))
        val aspect = width.toDouble() / height
        val nx = (d dot r) / (z * t * aspect)
        val ny = (d dot u) / (z * t)
        return ((nx + 1) / 2 * width).toFloat() to ((1 - ny) / 2 * height).toFloat()
    }

    // ---- Filament 생명 주기 ----

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (engine == null) setup()
    }

    override fun onDetachedFromWindow() {
        teardown()
        super.onDetachedFromWindow()
    }

    private fun setup() {
        ensureNativeLibs()
        val e = Engine.create()
        engine = e
        renderer = e.createRenderer().also {
            it.clearOptions = it.clearOptions.apply {
                clear = true
                clearColor = doubleArrayOf(0.0, 0.0, 0.0, 0.0)
            }
        }
        val s = e.createScene()
        scene = s
        cameraEntity = EntityManager.get().create()
        camera = e.createCamera(cameraEntity).apply { setExposure(16f, 1f / 125f, 100f) }
        fView = e.createView().apply {
            scene = s
            camera = this@CharacterRenderView.camera
            blendMode = View.BlendMode.TRANSLUCENT
        }
        sun = EntityManager.get().create()
        LightManager.Builder(LightManager.Type.DIRECTIONAL)
            .color(1f, 0.98f, 0.95f)
            .intensity(70_000f)
            .direction(0.35f, -1f, -0.55f)
            .castShadows(false)
            .build(e, sun)
        s.addEntity(sun)
        // 1차 구면 조화 함수(상수) 주변광: 그림자 쪽도 너무 어둡지 않은 매트한 느낌.
        indirect = IndirectLight.Builder()
            .irradiance(1, floatArrayOf(1f, 1f, 1f))
            .intensity(32_000f)
            .build(e)
            .also { s.indirectLight = it }
        materials = UbershaderProvider(e)
        assetLoader = AssetLoader(e, materials!!, EntityManager.get())
        resourceLoader = ResourceLoader(e)

        uiHelper = UiHelper(UiHelper.ContextErrorPolicy.DONT_CHECK).apply {
            isOpaque = false
            renderCallback = object : UiHelper.RendererCallback {
                override fun onNativeWindowChanged(surface: Surface) {
                    val eng = engine ?: return
                    swapChain?.let { eng.destroySwapChain(it) }
                    swapChain = eng.createSwapChain(surface, swapChainFlags)
                    requestRender()
                }

                override fun onDetachedFromSurface() {
                    val eng = engine ?: return
                    swapChain?.let { eng.destroySwapChain(it); eng.flushAndWait() }
                    swapChain = null
                }

                override fun onResized(width: Int, height: Int) {
                    fView?.viewport = Viewport(0, 0, width, height)
                    updateCamera()
                    requestRender()
                }
            }
            attachTo(this@CharacterRenderView)
        }
        loadModel()
    }

    private fun loadModel() {
        val e = engine ?: return
        val loader = assetLoader ?: return
        removeAsset()
        val (path, placeholder) = model.resolve(context.assets)
        val bytes = runCatching { context.assets.open(path).use { it.readBytes() } }.getOrElse {
            Log.w(TAG, "model load failed: $path", it)
            return
        }
        val buffer = ByteBuffer.allocateDirect(bytes.size).order(ByteOrder.nativeOrder()).put(bytes)
        buffer.flip()
        val a = loader.createAsset(buffer) ?: run { Log.w(TAG, "invalid glb: $path"); return }
        resourceLoader?.loadResources(a)
        a.releaseSourceData()
        scene?.addEntities(a.entities)
        asset = a
        loadedModel = model
        isPlaceholder = placeholder

        val box = a.boundingBox
        center = Vec3(box.center[0].toDouble(), box.center[1].toDouble(), box.center[2].toDouble())
        val h = box.halfExtent
        radius = max(0.1, sqrt((h[0] * h[0] + h[1] * h[1] + h[2] * h[2]).toDouble()))
        halfExtentX = h[0].toDouble()

        // 기본 자세(루트 = 단위 행렬)의 관절 값을 기록한다.
        val tm = e.transformManager
        tm.setTransform(tm.getInstance(a.root), IDENTITY4)
        pitchJoints = CharacterRig.PITCH_JOINT_CANDIDATES
            .map { names -> names.map { a.getFirstEntityByName(it) } }
            .firstOrNull { ids -> ids.isNotEmpty() && ids.all { it != 0 } }
            ?.map { id ->
                val inst = tm.getInstance(id)
                Joint(inst, tm.getTransform(inst, FloatArray(16)), rotationOf(tm.getWorldTransform(inst, FloatArray(16))))
            } ?: emptyList()
        if (pitchJoints.isEmpty()) Log.w(TAG, "no pitch joints in $path")
        val charEntity = a.getFirstEntityByName(CharacterRig.CHARACTER_NODE)
        characterInstance = if (charEntity != 0) tm.getInstance(charEntity) else 0
        characterRestT = if (characterInstance != 0) tm.getTransform(characterInstance, FloatArray(16)).copyOfRange(12, 15) else FloatArray(3)
        val liftEntity = a.getFirstEntityByName(CharacterRig.SIDE_LIFT_NODE)
        sideLift = if (liftEntity != 0) tm.getTransform(tm.getInstance(liftEntity), FloatArray(16))[13].toDouble() else 0.0
        phoneEntity = a.getFirstEntityByName(CharacterRig.PHONE_NODE)
        val upperEntity = a.getFirstEntityByName(CharacterRig.UPPER_NODE)
        upperJoint = if (upperEntity != 0) tm.getInstance(upperEntity).let { inst ->
            Joint(inst, tm.getTransform(inst, FloatArray(16)), rotationOf(tm.getWorldTransform(inst, FloatArray(16))))
        } else null
        phoneJoint = if (phoneEntity != 0) tm.getInstance(phoneEntity).let { inst ->
            Joint(inst, tm.getTransform(inst, FloatArray(16)), rotationOf(tm.getWorldTransform(inst, FloatArray(16))))
        } else null
        headEntity = CharacterRig.HEAD_NODES.map { a.getFirstEntityByName(it) }.firstOrNull { it != 0 } ?: 0
        updateCamera()
        applyPose()
        onModelLoaded?.invoke(model, placeholder)
        onProjectionChanged?.invoke()
    }

    private fun applyPose() {
        val e = engine ?: return
        val a = asset ?: return
        val tm = e.transformManager
        if (characterInstance != 0) {
            // 장면 전체(침대 포함)는 시험용 추가 회전만, 몸은 Character 노드(몸통을 지나는 머리–발 축)에서 굴린다.
            // 옆으로 누우면 어깨 폭만큼 침대에 묻히므로 |sin φ| × SideLift만큼 올린다.
            tm.setTransform(tm.getInstance(a.root), aboutPoint(extra.toMat3(), center))
            val lift = abs(sin(Math.toRadians(pose.bodyRollDegrees))) * sideLift
            val local = embed(pose.bodyRotation.toMat3())
            local[12] = characterRestT[0]; local[13] = characterRestT[1] + lift.toFloat(); local[14] = characterRestT[2]
            tm.setTransform(characterInstance, local)
        } else {
            // Character 노드가 없는 모델(최종 GLB 등): 모델 중심을 지나는 몸 축을 중심으로 전체를 굴린다.
            tm.setTransform(tm.getInstance(a.root), aboutPoint((extra * pose.bodyRotation).toMat3(), center))
        }
        // 상체(Upper 노드가 있으면): 휴대폰이 수직을 넘으면 넘은 만큼 상체를 세운다(고개를 든 자세, 11-29).
        upperJoint?.let { j ->
            val m = pose.upperRotation.toMat3()
            tm.setTransform(j.instance, mul4(j.restLocal, embed(mul3(transpose3(j.restWorldRot), mul3(m, j.restWorldRot)))))
        }
        // 팔: 휴대폰 기울기 회전(상체를 세웠으면 나머지만) × 연출 회전(엎드리면 팔을 머리 앞으로). 관절의 자기 좌표로 옮겨서 곱한다.
        val off = PostureGuideMath.armOffset(pose)
        val armQ = if (upperJoint != null) pose.armRotationWithUpper else pose.phoneRotation
        val r = (armQ * off).toMat3()
        for (j in pitchJoints) {
            val local = mul3(transpose3(j.restWorldRot), mul3(r, j.restWorldRot))
            tm.setTransform(j.instance, mul4(j.restLocal, embed(local)))
        }
        // 휴대폰: 연출 회전을 되돌려 방향을 측정값 그대로 두고, 가로·세로(화면 안 회전)를 적용한다. 휴대폰 중심에서 돈다.
        phoneJoint?.let { j ->
            val m = (off.conjugate() * PostureGuideMath.phoneSpin(phoneSpinDeg.toDouble())).toMat3()
            val local = mul3(transpose3(j.restWorldRot), mul3(m, j.restWorldRot))
            tm.setTransform(j.instance, mul4(j.restLocal, embed(local)))
        }
        runCatching { a.instance.animator.updateBoneMatrices() } // 스키닝 모델용(임시 모델은 영향 없음)
        requestRender()
    }

    private fun requestRender() {
        dirty = true
        if (!frameQueued && engine != null) {
            frameQueued = true
            Choreographer.getInstance().postFrameCallback(frameCallback)
        }
    }

    private fun draw(frameTimeNanos: Long) {
        val r = renderer ?: return
        val sc = swapChain ?: return
        val v = fView ?: return
        if (!dirty) return
        if (uiHelper?.isReadyToRender == true && r.beginFrame(sc, frameTimeNanos)) {
            r.render(v)
            r.endFrame()
            dirty = false
        } else {
            requestRender() // 이번 프레임을 건너뛰었으면 다음 프레임에 다시 그린다.
        }
    }

    private fun removeAsset() {
        val a = asset ?: return
        scene?.removeEntities(a.entities)
        assetLoader?.destroyAsset(a)
        asset = null
        loadedModel = null
        pitchJoints = emptyList()
        phoneEntity = 0
        headEntity = 0
        characterInstance = 0
        sideLift = 0.0
        phoneJoint = null
        upperJoint = null
    }

    private fun teardown() {
        Choreographer.getInstance().removeFrameCallback(frameCallback)
        frameQueued = false
        val e = engine ?: return
        uiHelper?.detach()
        uiHelper = null
        swapChain?.let { e.destroySwapChain(it) }
        swapChain = null
        removeAsset()
        resourceLoader?.destroy()
        assetLoader?.destroy()
        materials?.let { it.destroyMaterials(); it.destroy() }
        indirect?.let { e.destroyIndirectLight(it) }
        e.destroyEntity(sun)
        EntityManager.get().destroy(sun)
        renderer?.let { e.destroyRenderer(it) }
        fView?.let { e.destroyView(it) }
        scene?.let { e.destroyScene(it) }
        e.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
        e.destroy()
        engine = null
        renderer = null; scene = null; fView = null; camera = null; indirect = null
        resourceLoader = null; assetLoader = null; materials = null
    }

    companion object {
        private const val TAG = "CharacterRender"
        private const val FOV_DEG = 30.0
        /**
         * [시험안] 기본 시점(모델 중심에서 카메라 쪽 방향, 몸 좌표): 머리 쪽(−X)에서 발 쪽을 바라본다.
         * 머리가 보는 사람에게 가깝고 발은 멀어진다. 위(+Y)에서 내려다보고 사람의 오른쪽(+Z)으로 살짝 비껴서
         * 얼굴 위로 든 팔과 휴대폰이 머리에 가리지 않게 한다. 화면 오른쪽 ≈ 누운 사람의 오른쪽.
         * 표시 구도만 바꾸며 자세 계산·판정에는 영향이 없다.
         */
        private val VIEW_DIR = Vec3(-1.0, 0.5, 0.6) // script/render_guide_preview.py의 VIEW_DIR_NEW와 같게
        /** 화살표 중심: 몸통 중심에서 위쪽(하늘)으로 (모델 크기 × 이 값)만큼 띄운다. */
        private const val BODY_ARROW_LIFT = 0.25
        /** 옆 화살표: 몸통 중심에서 옆으로 (모델 크기 × 이 값). 몸 바로 옆에 붙인다(11-28 피드백: 떠 보임). */
        private const val SIDE_ARROW_OUT = 0.38
        /** 옆 화살표: 몸 높이 그대로(띄우지 않음). */
        private const val SIDE_ARROW_UP = 0.0
        /** 목표 방향선 길이(모델 크기 × 이 값). */
        private const val DIAL_LENGTH = 0.55 // 11-28: 위쪽 멘트와 겹쳐 조금 줄임
        /** 현재 → 목표 사이 호의 반지름(선 길이 × 이 값). */
        private const val ARC_SCALE = 0.72
        private val IDENTITY4 = floatArrayOf(1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 0f, 1f)
        @Volatile private var nativeReady = false

        private fun ensureNativeLibs() {
            if (nativeReady) return
            Filament.init()
            Gltfio.init()
            nativeReady = true
        }

        /** 열 우선 4×4에서 정규화한 3×3 회전(열 우선). */
        private fun rotationOf(m: FloatArray): DoubleArray {
            val out = DoubleArray(9)
            for (c in 0 until 3) {
                val x = m[c * 4].toDouble(); val y = m[c * 4 + 1].toDouble(); val z = m[c * 4 + 2].toDouble()
                val l = sqrt(x * x + y * y + z * z).takeIf { it > 0 } ?: 1.0
                out[c * 3] = x / l; out[c * 3 + 1] = y / l; out[c * 3 + 2] = z / l
            }
            return out
        }

        private fun mul3(a: DoubleArray, b: DoubleArray): DoubleArray {
            val o = DoubleArray(9)
            for (c in 0 until 3) for (r in 0 until 3) {
                var s = 0.0
                for (k in 0 until 3) s += a[k * 3 + r] * b[c * 3 + k]
                o[c * 3 + r] = s
            }
            return o
        }

        private fun transpose3(a: DoubleArray) = DoubleArray(9) { i -> a[(i % 3) * 3 + i / 3] }

        private fun embed(m: DoubleArray): FloatArray {
            val o = IDENTITY4.copyOf()
            for (c in 0 until 3) for (r in 0 until 3) o[c * 4 + r] = m[c * 3 + r].toFloat()
            return o
        }

        private fun mul4(a: FloatArray, b: FloatArray): FloatArray {
            val o = FloatArray(16)
            for (c in 0 until 4) for (r in 0 until 4) {
                var s = 0f
                for (k in 0 until 4) s += a[k * 4 + r] * b[c * 4 + k]
                o[c * 4 + r] = s
            }
            return o
        }

        /** 점 [p]를 중심으로 회전: T(p) · R · T(−p). */
        private fun aboutPoint(r: DoubleArray, p: Vec3): FloatArray {
            val m = embed(r)
            val rp = Vec3(
                r[0] * p.x + r[3] * p.y + r[6] * p.z,
                r[1] * p.x + r[4] * p.y + r[7] * p.z,
                r[2] * p.x + r[5] * p.y + r[8] * p.z
            )
            m[12] = (p.x - rp.x).toFloat(); m[13] = (p.y - rp.y).toFloat(); m[14] = (p.z - rp.z).toFloat()
            return m
        }
    }
}
