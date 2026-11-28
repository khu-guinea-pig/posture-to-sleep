package com.example.posturetosleep.ui.intervention

import android.content.Context
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.widget.Button
import android.widget.CheckBox
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import com.example.posturetosleep.core.AppCommand
import com.example.posturetosleep.core.ExperimentPhase
import com.example.posturetosleep.core.GravityVector
import com.example.posturetosleep.core.SessionState
import com.example.posturetosleep.data.PostureCandidate
import com.example.posturetosleep.ui.intervention.dev.DevPostureSensor
import com.example.posturetosleep.ui.settings.BedtimeSettings
import com.example.posturetosleep.ui.settings.BedtimeSettingsStore
import com.example.posturetosleep.ui.settings.SleepWindow
import com.example.posturetosleep.ui.settings.SleepWindows
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * B 개입 흐름 시험 화면(가짜 입력). A가 아직 없으므로 [FakeCore]가 A 역할(트리거·세션·30분 종료·기록)을
 * 흉내 낸다. 시각은 가짜 시계(벽시계 + 단조 증가 시계)를 버튼으로 앞당겨 자정 직전·목표 이후를 시험한다.
 */
class InterventionFlowScreen(
    private val context: Context,
    private val settingsStore: BedtimeSettingsStore,
    private val onBack: () -> Unit
) {
    private val handler = Handler(Looper.getMainLooper())
    private val clock = FakeClock(ZonedDateTime.of(2026, 11, 30, 23, 35, 0, 0, SleepWindows.ZONE)) // 월요일
    private val core = FakeCore()
    private val presenter = InterventionPresenter(
        controller = InterventionEffectController(),
        dispatch = { core.handle(it) }
    )

    private val status = text("").apply { textSize = 15f }
    private val guidanceBanner = text("").apply {
        textSize = 17f
        setTextColor(Color.WHITE)
        setBackgroundColor(Color.rgb(46, 64, 87))
        setPadding(24, 16, 24, 16)
        visibility = View.GONE
    }
    private val confirmCard = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(Color.rgb(236, 240, 246))
        setPadding(24, 16, 24, 16)
        visibility = View.GONE
    }
    private val confirmQuestion = text("").apply { textSize = 18f }
    private val confirmNotice = text("")
    private var shownContent: ConfirmationContent? = null
    private val log = text("").apply { textSize = 13f }
    private val logLines = ArrayDeque<String>()
    private val triggerOk = CheckBox(context).apply { text = "A: 집·조도·침대·사용 5분 조건 충족(가짜)"; isChecked = true }
    private val phaseIntervening = CheckBox(context).apply { text = "A: 마지막으로 확인한 실험 단계 = INTERVENING"; isChecked = true }
    private val screenToggle = Button(context)
    private val angleLabel = text("")
    private val angleBar = SeekBar(context).apply { max = 600; progress = 50 }
    private val colorSample = ColorSampleView(context)
    /** 테두리·가림 미리보기. 실제 앱에서는 같은 뷰를 다른 앱 위의 창으로 띄운다(Manifest 통합 후). */
    private val overlayPreview = InterventionOverlayView(context, windowAlpha = 1f)
    private val renderer = InterventionRenderer(SystemGrayscaleOutput(context), overlayPreview)
    /**
     * [개발자 모드 전용] 실제 센서. presenter와 같은 판정기([PostureJudge])를 쓴다.
     * 센서 모드에서는 실제 판정 흐름([InterventionPresenter.onPosture])으로 판정한다.
     */
    private val devSensor = DevPostureSensor(context, presenter.judge)
    private val sensorSwitch = CheckBox(context).apply {
        text = "실제 센서 쓰기 (개발자 시험 전용, 끄면 슬라이더)"
        isEnabled = devSensor.available
        if (!devSensor.available) text = "실제 센서 쓰기 (이 기기에 회전 벡터 센서 없음)"
    }
    private val previewPaint = Paint()
    private val offCover = text("화면 꺼짐").apply {
        setBackgroundColor(Color.BLACK); setTextColor(Color.GRAY); textSize = 20f; visibility = View.GONE
        gravity = android.view.Gravity.CENTER
    }
    private var realtime = false

    val root: View = ScrollView(context).apply {
        fitsSystemWindows = true
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 32, 32, 48)
            addView(button("← 뒤로") { stop(); onBack() })
            addView(title("개입 흐름 시험 (가짜 A 입력)"))
            addView(status)
            addView(guidanceBanner)

            addView(title("시각 (가짜 시계, 월 23:35에서 시작)"))
            addView(row(
                "+1분" to { clock.advance(60_000) }, "+5분" to { clock.advance(300_000) },
                "+10분" to { clock.advance(600_000) }, "+30분" to { clock.advance(1_800_000) }
            ))
            addView(row(
                "실시간 켜기/끄기" to { realtime = !realtime; note(if (realtime) "실시간 진행" else "시계 멈춤") },
                "처음으로(월 23:35)" to { clock.reset(); core.resetDay(); note("시계·상태 초기화") }
            ))

            addView(title("트리거와 시작 확인 (A가 발행)"))
            addView(triggerOk)
            addView(phaseIntervening)
            addView(confirmCard.apply {
                addView(confirmQuestion)
                addView(confirmNotice)
                addView(row(
                    InterventionMessages.ACCEPT_LABEL to { respond(true) },
                    InterventionMessages.DECLINE_LABEL to { respond(false) }
                ))
            })

            addView(title("1단계: 자세 (판정값 20 = 경계, 경고 15°·흑백 20°)"))
            addView(angleLabel)
            addView(angleBar)
            addView(sensorSwitch)
            addView(button("지금 자세를 목표로 (세로로, 위쪽을 머리 쪽으로 들고)") {
                note(if (devSensor.captureTarget()) "센서: 지금 자세를 목표로 고정 (시험 목표 DEV_SENSOR_CAPTURE)" else "센서: 값이 없어 고정하지 못함(실제 센서를 먼저 켜세요)")
            })
            addView(text("개발자용 후보 예시 (실제 흐름처럼 후보의 대표 중력을 목표로, CANDIDATE). " +
                "실제 센서를 켠 채 고르고 수락하면 수락 순간 머리 방향을 고정합니다. " +
                "목표는 IDLE에서만 바꿀 수 있습니다(시작 확인부터 잠김): 'A: 조건 충족' 체크를 끄고 '다음 날로'를 누른 뒤 고르고, 다시 체크하세요."))
            for (pair in DEV_CANDIDATES.chunked(2)) {
                addView(row(*pair.map { (label, candidate) -> label to { chooseCandidate(label, candidate) } }.toTypedArray()))
            }
            addView(button("A: 30초 유지 완료 신호") {
                val started = presenter.onHoldCompleted(clock.mono, clock.wall)
                note(if (started) "2단계 시작" else "무시됨(ACTIVE·1단계가 아니거나 목표 시각 없음)")
            })

            addView(title("화면·제어"))
            addView(screenToggle)
            addView(row(
                "일시정지" to { presenter.pause() }, "재개" to { presenter.resume() }, "당일 취소" to { presenter.cancelToday() }
            ))
            addView(button("다음 날로(상태 IDLE)") { core.resetDay(); note("A: 새 날, IDLE") })

            addView(title("미리보기 (흑백·테두리·가림)"))
            addView(FrameLayout(context).apply {
                addView(colorSample, FrameLayout.LayoutParams(MATCH, PREVIEW_PX))
                addView(overlayPreview, FrameLayout.LayoutParams(MATCH, PREVIEW_PX))
                addView(offCover, FrameLayout.LayoutParams(MATCH, PREVIEW_PX))
            }, LinearLayout.LayoutParams(MATCH, PREVIEW_PX))
            addView(title("기록 (A가 남길 이벤트·B 명령)"))
            addView(log)
        })
        addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) {
                if (sensorSwitch.isChecked) devSensor.start()
                handler.post(ticker)
            }
            override fun onViewDetachedFromWindow(v: View) { stop() }
        })
    }

    init {
        colorSample.setLayerType(View.LAYER_TYPE_HARDWARE, previewPaint)
        // 슬라이더가 판정값을 바로 넣으므로 목표 자세는 아무 값이면 된다. 없으면 컨트롤러가 효과를 켜지 않는다.
        // 실제 흐름에서는 선택한 후보의 대표 중력값을 넣는다(A·C 데이터).
        presenter.controller.setTarget(FLOW_TEST_TARGET)
        sensorSwitch.setOnCheckedChangeListener { _, on ->
            if (on) {
                val started = devSensor.start()
                note(if (started) "센서 켬: '지금 자세를 목표로'를 눌러 기준을 잡으세요" else "센서를 켜지 못함")
                if (!started) sensorSwitch.isChecked = false
            } else {
                devSensor.stop()
                note("센서 끔: 슬라이더 사용")
            }
        }
        screenToggle.isAllCaps = false
        screenToggle.setOnClickListener { setScreen(!presenter.screenOn) }
        setScreen(true)
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (realtime) clock.advance(TICK_MS)
            tick()
            handler.postDelayed(this, TICK_MS)
        }
    }

    private fun stop() {
        handler.removeCallbacks(ticker)
        devSensor.stop()
        renderer.release()
    }

    private fun setScreen(on: Boolean) {
        presenter.onScreen(on, clock.mono)
        core.onScreen(on)
        screenToggle.text = if (on) "화면 끄기 (디스플레이 OFF)" else "화면 켜기"
        note(if (on) "SCREEN_TURNED_ON" else "SCREEN_TURNED_OFF")
    }

    private fun chooseCandidate(label: String, candidate: PostureCandidate) {
        note(if (presenter.setCandidateTarget(candidate)) {
            val g = candidate.representativeGravity
            "후보 목표: $label (${f(g.x)}, ${f(g.y)}, ${f(g.z)}) · CANDIDATE" +
                if (BodyFrame.preferContentFrame(g)) " · 세워 봄 판정" else ""
        } else "후보를 바꾸지 못함(진행 중에는 목표 잠금)")
    }

    private fun respond(accepted: Boolean) {
        val content = shownContent ?: return
        presenter.respond(content, accepted)
    }

    private fun tick() {
        val settings = settingsStore.load()
        core.evaluate(settings)
        presenter.onSession(core.session, core.sessionId, core.sessionTarget, clock.mono, clock.wall)
        // 단계 판정 지연(0.5초)은 가짜 시계가 아닌 실제 시간으로 잰다. 가짜 시계를 멈춰도 단계가 바뀌게 하려는 것.
        val now = SystemClock.elapsedRealtime()
        if (devSensor.running) {
            // 실제 판정 흐름: PostureJudge(높은 베개·머리 방향 3D) → presenter.onDeviation
            val input = devSensor.input()
            val j = when {
                input == null -> null
                presenter.screenOn -> presenter.onPosture(input, now)
                else -> presenter.judge.judge(input) // 화면 꺼짐: 표시만, 효과에는 넣지 않음(기존과 같음)
            }
            angleLabel.text = when {
                j != null -> "판정값: ${f(j.result.equivalentDegrees)} (센서: 좌우 ${f(j.result.rollDiffDegrees)}°, " +
                    "위아래 ${f(j.result.pitchDiffDegrees)}°)\n방식: ${j.method.label} · 목표: ${sourceLabel(j.source)}"
                core.session == SessionState.PAUSED -> "판정값: - (일시정지: 판정 중단)"
                !devSensor.hasTarget -> "판정값: - (센서: 목표를 아직 잡지 않음)"
                else -> "판정값: - (센서값 없음)"
            }
        } else {
            val judge = angleBar.progress / 10.0
            angleLabel.text = "판정값: ${f(judge)} (현재 자세 차이, 가짜)"
            if (presenter.screenOn) presenter.onDeviation(judge, now)
        }
        val frame = presenter.frame(clock.mono)
        frame.guidance?.let {
            guidanceBanner.text = it
            guidanceBanner.visibility = View.VISIBLE
            note("안내 표시: $it")
        }
        if (frame.restoredAfterScreenOn) note("화면 켜짐: 꺼지기 직전 상태로 첫 화면 복원 " +
            "(단계 ${frame.effect.stage}, 채도 ${pct(frame.effect.saturation)}, 가림 ${pct(frame.effect.obscureProgress)})")
        render(settings, frame)
    }

    private fun render(settings: BedtimeSettings, frame: InterventionFrame) {
        val e = frame.effect
        val window = SleepWindows.current(settings, clock.wall)
        confirmCard.visibility = if (core.session == SessionState.CONFIRMATION) View.VISIBLE else View.GONE
        shownContent = core.confirmation
        shownContent?.let { c ->
            confirmQuestion.text = c.question
            confirmNotice.text = c.notice ?: ""
            confirmNotice.visibility = if (c.notice != null) View.VISIBLE else View.GONE
        }
        if (core.session != SessionState.ACTIVE) guidanceBanner.visibility = View.GONE
        status.text = buildString {
            appendLine("지금(KST): ${clock.wall.format(DT)}   화면: ${if (presenter.screenOn) "켜짐" else "꺼짐"}")
            appendLine(if (!settings.isComplete) "취침·기상 시각이 설정되지 않았습니다(설정 화면에서 입력)."
            else window?.let { "현재 취침 구간: 목표 ${it.target.format(DT)} · 판단 시작 ${it.triggerStart.format(DT)} · 기상 ${it.wake.format(DT)}" }
                ?: "취침 구간 밖(트리거 평가 안 함)")
            appendLine("세션: ${core.session}${core.sessionId?.let { " ($it)" } ?: ""}" +
                (core.retryAt?.let { "   재평가 가능: ${it.format(DT)} (A)" } ?: ""))
            appendLine("이번 세션 목표: ${presenter.sessionTarget?.format(DT) ?: "-"}")
            appendLine("단계: ${e.stage}   자세 알림: ${levelLabel(e.level)}   가림: ${pct(e.obscureProgress)}")
            appendLine("흑백 권한: ${if (renderer.grayscaleAvailable) "있음 (휴대폰 전체 흑백 적용)" else "없음 (Manifest 통합 전, 미리보기에만 표시)"}")
            val pj = presenter.judge
            appendLine("판정 목표: ${pj.source?.let { sourceLabel(it) } ?: "없음"}" +
                (pj.candidateId?.let { " ($it)" } ?: "") +
                "   머리 방향: ${if (pj.head != null) "고정됨" else "없음(중력 방식)"}")
            append("화면 꺼짐 누적(A, ACTIVE 중): ${core.screenOffMinutes(clock.mono)?.let { "${f(it)}분 / 30분" } ?: "-"}")
        }
        previewPaint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(renderer.targetSaturation(e).toFloat()) })
        colorSample.setLayerPaint(previewPaint)
        renderer.render(e)
        offCover.visibility = if (presenter.screenOn) View.GONE else View.VISIBLE
    }

    private fun note(line: String) {
        logLines.addFirst("${clock.wall.format(HM)}  $line")
        while (logLines.size > 40) logLines.removeLast()
        log.text = logLines.joinToString("\n")
    }

    /**
     * A 역할 흉내(시험 전용). 실제 A 구현의 규칙을 요약해 B 흐름을 확인하는 용도다.
     * - 트리거: 단계 INTERVENING + 조건 충족 + 취침 구간 안 + 거절 후 10분 경과 → CONFIRMATION
     * - 수락: 새 세션 ID, ACTIVE, 이번 구간의 목표 시각을 세션 목표로
     * - 거절: 세션 없이 IDLE, 10분 뒤 다시 평가(A 담당; B는 타이머를 만들지 않음)
     * - ACTIVE 중 화면이 30분 연속 꺼지면 CLOSED (일시정지 중에는 멈춤, 재개 시 0부터)
     */
    private inner class FakeCore {
        var session = SessionState.IDLE
        var sessionId: String? = null
        var sessionTarget: ZonedDateTime? = null
        var confirmation: ConfirmationContent? = null
        var retryAt: ZonedDateTime? = null
        private var window: SleepWindow? = null
        private var screenOn = true
        private var offSinceMono: Long? = null
        private var counter = 0

        fun evaluate(settings: BedtimeSettings) {
            val now = clock.wall
            if (session == SessionState.IDLE && phaseIntervening.isChecked && triggerOk.isChecked) {
                val w = SleepWindows.current(settings, now)
                val retry = retryAt
                if (w != null && (retry == null || !now.isBefore(retry))) {
                    window = w
                    confirmation = ConfirmationContent.build(w, now)
                    session = SessionState.CONFIRMATION
                    note("A: CONFIRMATION_SHOWN" + (confirmation?.notice?.let { " · 본문: $it" } ?: ""))
                }
            }
            val since = offSinceMono
            if (session == SessionState.ACTIVE && since != null && clock.mono - since >= SCREEN_OFF_CLOSE_MS) {
                session = SessionState.CLOSED
                note("A: SESSION_ENDED(SCREEN_OFF_30_MIN) → CLOSED")
            }
        }

        fun onScreen(on: Boolean) {
            screenOn = on
            offSinceMono = if (!on && session == SessionState.ACTIVE) clock.mono else null
        }

        fun screenOffMinutes(nowMono: Long): Double? = offSinceMono?.let { (nowMono - it) / 60_000.0 }

        fun handle(command: AppCommand) {
            note("B → A: ${command.javaClass.simpleName}" + if (command is AppCommand.StageChanged) "(${command.from} → ${command.to})" else "")
            when (command) {
                AppCommand.AcceptIntervention -> if (session == SessionState.CONFIRMATION) {
                    sessionId = "s${++counter}"
                    sessionTarget = window?.target
                    session = SessionState.ACTIVE
                    retryAt = null
                    note("A: SESSION_STARTED, CONFIRMATION_RESPONDED(ACCEPT), INTERVENTION_STARTED → ACTIVE")
                }
                AppCommand.DeclineIntervention -> if (session == SessionState.CONFIRMATION) {
                    session = SessionState.IDLE
                    retryAt = clock.wall.plusMinutes(10)
                    note("A: CONFIRMATION_RESPONDED(DECLINE), 세션 없음, 10분 뒤 재평가")
                }
                AppCommand.Pause -> if (session == SessionState.ACTIVE) {
                    session = SessionState.PAUSED
                    offSinceMono = null
                    note("A: INTERVENTION_PAUSED (수집·효과·30초/30분 판정 중단)")
                }
                AppCommand.Resume -> if (session == SessionState.PAUSED) {
                    session = SessionState.ACTIVE
                    offSinceMono = if (!screenOn) clock.mono else null
                    note("A: INTERVENTION_RESUMED (같은 세션, 타이머·가림 0부터)")
                }
                AppCommand.CancelToday -> if (session == SessionState.ACTIVE || session == SessionState.PAUSED) {
                    session = SessionState.CANCELLED_TODAY
                    note("A: INTERVENTION_CANCELLED_TODAY, SESSION_ENDED(CANCELLED_TODAY)")
                }
                AppCommand.TargetPostureHeld -> note("A: TARGET_POSTURE_HELD(held_duration_ms=30000)")
                is AppCommand.StageChanged -> note("A: INTERVENTION_STAGE_CHANGED(${command.from} → ${command.to})")
                is AppCommand.CandidateSelected -> Unit
            }
        }

        fun resetDay() {
            session = SessionState.IDLE
            sessionId = null
            sessionTarget = null
            confirmation = null
            retryAt = null
            offSinceMono = null
        }
    }

    /** 가짜 시계: 벽시계(KST)와 단조 증가 시계를 함께 앞당긴다. */
    private class FakeClock(private val start: ZonedDateTime) {
        var mono = 0L
            private set
        val wall: ZonedDateTime get() = start.plusNanos(mono * 1_000_000)
        fun advance(ms: Long) { mono += ms }
        fun reset() { mono = 0L }
    }

    private fun row(vararg items: Pair<String, () -> Unit>) = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        for ((label, action) in items) addView(button(label, action), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
    }

    private fun title(value: String) = TextView(context).apply { text = value; textSize = 18f; setPadding(0, 28, 0, 8) }
    private fun text(value: String) = TextView(context).apply { text = value; textSize = 15f; setPadding(0, 8, 0, 8) }
    private fun button(label: String, onClick: () -> Unit) = Button(context).apply {
        text = label; isAllCaps = false; setOnClickListener { onClick() }
    }
    private fun f(v: Double) = String.format(Locale.US, "%.1f", v)
    private fun pct(v: Double) = String.format(Locale.US, "%.0f%%", v * 100)
    private fun sourceLabel(source: TargetSource) = when (source) {
        TargetSource.CANDIDATE -> "후보(CANDIDATE)"
        TargetSource.DEV_SENSOR_CAPTURE -> "센서 저장 시험 목표(DEV_SENSOR_CAPTURE)"
    }
    private fun levelLabel(level: AlertLevel) = when (level) {
        AlertLevel.NONE -> "없음"
        AlertLevel.WARNING -> "경고(테두리)"
        AlertLevel.GRAYSCALE -> "흑백"
    }

    private companion object {
        const val MATCH = LinearLayout.LayoutParams.MATCH_PARENT
        /** 슬라이더 시험용 목표 자세(화면이 위를 향해 누운 자세). 값 자체는 판정에 쓰이지 않는다. */
        val FLOW_TEST_TARGET = GravityVector(0.0, 0.0, 9.81)

        /**
         * [개발자 모드 전용] 이 화면에서만 쓰는 후보 예시. 실제 센서 좌표(바로 누워 휴대폰을 얼굴 위로 들면 z ≈ −9.81)에 맞춘 값이다.
         * 기존 [FakeCandidateSource](자세·효과 시험 화면)의 값과 의미는 바꾸지 않는다. 서버·실제 데이터와 무관하다.
         */
        val DEV_CANDIDATES: List<Pair<String, PostureCandidate>> = listOf(
            "바로 누움" to devCandidate("d1", GravityVector(0.0, 0.0, -9.81)),
            "휴대폰 30° 세움" to devCandidate("d2", GravityVector(0.0, 4.905, -8.496)),
            "오른쪽 옆으로 누움" to devCandidate("d3", GravityVector(-9.81, 0.0, 0.0)),
            // 11-29 실험 로그 목표(높은 베개, 휴대폰 약 75°). 세워 봄 판정 대상.
            "높은 베개 (75°)" to devCandidate("d4", GravityVector(-0.5222, 9.5068, -2.3633))
        )

        private fun devCandidate(suffix: String, gravity: GravityVector) = PostureCandidate(
            candidateId = "dev-example-$suffix",
            participantId = "dev",
            representativeGravity = gravity,
            frequency = 0,
            lastObservedOn = "dev",
            analysisVersion = "dev-example"
        )
        const val PREVIEW_PX = 360
        const val TICK_MS = 200L
        /** [문서] ACTIVE 중 화면 30분 연속 꺼짐 → CLOSED (A 담당, 여기서는 흉내). */
        const val SCREEN_OFF_CLOSE_MS = 30 * 60_000L
        val DT: DateTimeFormatter = DateTimeFormatter.ofPattern("M/d(E) HH:mm:ss", Locale.KOREAN)
        val HM: DateTimeFormatter = DateTimeFormatter.ofPattern("HH:mm:ss", Locale.KOREAN)
    }
}
