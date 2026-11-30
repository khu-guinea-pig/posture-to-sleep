package com.example.posturetosleep.ui.session

import android.os.Handler
import android.os.Looper

/** 틱 예약 방법. 실제는 [HandlerTickScheduler](메인 스레드), 단위 시험은 가짜로 바꾼다. */
interface TickScheduler {
    fun post(r: Runnable, delayMs: Long)
    fun remove(r: Runnable)
}

class HandlerTickScheduler(private val handler: Handler = Handler(Looper.getMainLooper())) : TickScheduler {
    override fun post(r: Runnable, delayMs: Long) {
        if (delayMs <= 0) handler.post(r) else handler.postDelayed(r, delayMs)
    }
    override fun remove(r: Runnable) = handler.removeCallbacks(r)
}

/**
 * 화면이 붙어 있는 동안만 도는 반복 틱(누수 수정).
 *
 * 배경(실기기 SDK 37 확인): 화면을 떼면서 `removeCallbacks`를 불러도 이미 큐에 있던 틱이 한 번 더 실행됐고, 그 틱이
 * 자기 자신을 다시 예약해 계속 돌았다. Runnable이 화면(→ Activity)을 붙잡고 있어 회전마다 이전 Activity가 남았고,
 * 남은 틱이 보존한 시험 상태(가짜 시계 등)까지 함께 진행시켰다.
 *
 * 규칙:
 * - [start]는 화면이 붙을 때, [stop]은 뗄 때 부른다.
 * - 실행할 때마다 "실행 중이고 화면이 아직 유효한지"([start]의 alive)를 먼저 확인한다. 아니면 실행하지 않고 다시 예약하지 않는다.
 * - [stop]은 실행 중 표시를 끄고, 예약을 지우고, 화면을 가리키는 함수(action·alive)를 놓는다. 큐에 지워지지 않은 메시지가
 *   남아도 그 메시지는 이 객체만 가리키므로 Activity·View·Context를 붙잡지 않는다.
 */
class SafeTicker(
    private val intervalMs: Long,
    private val scheduler: TickScheduler = HandlerTickScheduler()
) {
    private var action: (() -> Unit)? = null
    private var alive: (() -> Boolean)? = null
    var running = false
        private set
    /** 화면을 가리키는 함수를 아직 들고 있는지(시험용). */
    val holdsScreen: Boolean get() = action != null || alive != null

    private val step = Runnable { onStep() }

    /** 틱을 시작한다(이미 돌고 있으면 다시 시작). 첫 틱은 바로 실행된다. */
    fun start(alive: () -> Boolean, action: () -> Unit) {
        stop()
        this.alive = alive
        this.action = action
        running = true
        scheduler.post(step, 0)
    }

    fun stop() {
        running = false
        action = null
        alive = null
        scheduler.remove(step)
    }

    private fun onStep() {
        val a = action
        val ok = alive
        if (!running || a == null || ok == null || !ok()) {
            stop() // 떨어진 화면: 실행도, 다시 예약도 하지 않는다
            return
        }
        a()
        if (running && action != null) scheduler.post(step, intervalMs)
    }
}
