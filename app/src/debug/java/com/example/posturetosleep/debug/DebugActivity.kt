package com.example.posturetosleep.debug

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.example.posturetosleep.sensing.CollectionService
import com.example.posturetosleep.sensing.DeviceInputs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * 센서 수집 상태를 폰에서 눈으로 확인하는 임시 화면(debug 빌드 전용). 사용자용 화면이 아니다.
 *
 * adb로도 조작할 수 있다.
 *   시작: adb shell am start -n com.example.posturetosleep/com.example.posturetosleep.debug.DebugActivity --ez start true
 *   중지: adb shell am start -n com.example.posturetosleep/com.example.posturetosleep.debug.DebugActivity --ez stop true
 */
class DebugActivity : Activity() {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private lateinit var statusView: TextView
    private lateinit var graphView: GraphView

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val padding = (16 * resources.displayMetrics.density).toInt()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(padding, padding, padding, padding)
        }
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply {
            text = "수집 시작"
            setOnClickListener { startCollecting() }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        buttons.addView(Button(this).apply {
            text = "수집 중지"
            setOnClickListener { CollectionService.stop(this@DebugActivity) }
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(buttons)

        graphView = GraphView(this)
        statusView = TextView(this).apply {
            typeface = Typeface.MONOSPACE
            textSize = 13f
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(
            graphView,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, (GRAPH_HEIGHT_DP * resources.displayMetrics.density).toInt())
        )
        content.addView(statusView)
        root.addView(ScrollView(this).apply { addView(content) })
        setContentView(root)

        handleIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_START, false)) startCollecting()
        if (intent.getBooleanExtra(EXTRA_STOP, false)) CollectionService.stop(this)
    }

    private fun startCollecting() {
        // Android 13 이상은 포그라운드 서비스 알림을 보이려면 알림 권한이 필요하다. 거부해도 수집은 시작한다.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        CollectionService.start(this)
    }

    override fun onStart() {
        super.onStart()
        scope.launch {
            while (isActive) {
                statusView.text = render()
                graphView.update(DeviceInputs.history.value, SystemClock.elapsedRealtime())
                delay(500)
            }
        }
    }

    override fun onStop() {
        scope.coroutineContext.cancelChildren()
        super.onStop()
    }

    private fun render(): String {
        val d = DeviceInputs.diagnostics.value
        val g = DeviceInputs.gravity.value
        val s = d.stats
        val elapsedSec = if (d.running) (SystemClock.elapsedRealtime() - d.startedAtMs) / 1000 else 0
        return buildString {
            appendLine("수집: ${if (d.running) "실행 중" else "중지"}  (경과 %d:%02d:%02d)".format(
                elapsedSec / 3600, elapsedSec % 3600 / 60, elapsedSec % 60
            ))
            appendLine()
            appendLine("중력 x/y/z (m/s²)")
            appendLine(if (g == null) "  없음" else "  %.2f / %.2f / %.2f".format(g.x, g.y, g.z))
            appendLine("조도: ${d.illuminanceLux?.let { "%.1f lux".format(it) } ?: "없음"}")
            appendLine("화면: ${if (d.screenOn) "켜짐" else "꺼짐"}")
            appendLine()
            appendLine("침대 판정: ${DeviceInputs.bed.value}")
            appendLine("  윈도우 ${s.windowFill}/10 (판정에는 10개와 30초 유지가 필요)")
            appendLine()
            appendLine("틱 ${s.ticks}  유효 ${s.freshTicks}  끊김 ${s.staleTicks}")
            appendLine("최대 간격 ${s.maxGapMs} ms  (정상은 약 1000)")
            appendLine()
            appendLine("센서: 중력 ${yesNo(d.gravitySensorAvailable)}  조도 ${yesNo(d.lightSensorAvailable)}")
            appendLine("집 안 여부: ${DeviceInputs.home.value}  (지오펜스 미연결)")
            appendLine("서버 단계: ${DeviceInputs.phase.value ?: "없음"}  (미연결)")
        }
    }

    private fun yesNo(value: Boolean) = if (value) "있음" else "없음"

    companion object {
        private const val GRAPH_HEIGHT_DP = 360
        const val EXTRA_START = "start"
        const val EXTRA_STOP = "stop"
    }
}
