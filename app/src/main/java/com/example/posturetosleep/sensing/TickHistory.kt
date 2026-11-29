package com.example.posturetosleep.sensing

import com.example.posturetosleep.core.BedState
import com.example.posturetosleep.core.GravityVector

/** 1초 틱 하나의 기록. 디버그 그래프가 최근 구간을 그리는 데 쓴다. */
data class TickRecord(
    val atMs: Long,
    /** 이번 틱에 쓴 중력 값. 센서 값이 오래돼서 쓰지 못했으면 null. */
    val gravity: GravityVector?,
    /** 윈도우 z평균. 윈도우가 덜 찼으면 null. */
    val zMean: Double?,
    /** 히스테리시스(30초 유지)까지 거친 확정 침대 상태. */
    val bed: BedState,
    val illuminanceLux: Float?,
    val screenOn: Boolean,
    val gapMs: Long?
)

/** 최근 틱 기록을 정해진 개수까지만 보관한다. */
class TickHistory(private val capacity: Int = 150) {
    private val items = ArrayDeque<TickRecord>()

    fun add(record: TickRecord) {
        items.addLast(record)
        while (items.size > capacity) items.removeFirst()
    }

    fun snapshot(): List<TickRecord> = items.toList()

    fun clear() = items.clear()
}
