package com.example.posturetosleep.core

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 06_app_spec.ipynb의 Python 기준 구현이 만든 테스트 벡터와 출력이 같은지 확인한다.
 * - raw_windows.tsv : 원판정(A 규칙)
 * - sequences.tsv   : 시나리오별 호출 순서와 기대 상태 (시간 기준 히스테리시스)
 * 불일치를 모두 모아 한 번에 보고한다.
 */
class GravityBedClassifierTest {

    private data class Row(val key: String, val tMs: Long, val expected: BedState, val samples: List<GravityVector>)

    private fun load(name: String, hasTime: Boolean): List<Row> {
        val text = requireNotNull(javaClass.classLoader!!.getResource(name)) { "$name 없음: 06_app_spec.ipynb 실행 필요" }.readText()
        return text.lineSequence().drop(1).filter { it.isNotBlank() }.map { line ->
            val f = line.split('\t')
            val samples = f.last().split(';').map { s ->
                val (x, y, z) = s.split(',').map(String::toDouble)
                GravityVector(x, y, z)
            }
            if (hasTime) Row(f[0], f[1].toLong(), BedState.valueOf(f[2]), samples)
            else Row(f[0], 0L, BedState.valueOf(f[1]), samples)
        }.toList()
    }

    @Test
    fun rawDecisionMatchesPython() {
        val rows = load("raw_windows.tsv", hasTime = false)
        assertTrue(rows.size > 400)
        val classifier = GravityBedClassifier { 0L }
        val mismatches = rows.mapNotNull { r ->
            val actual = classifier.rawDecision(r.samples)
            if (actual == r.expected) null else "${r.key}: expected ${r.expected}, got $actual"
        }
        assertTrue(mismatches.joinToString("\n"), mismatches.isEmpty())
    }

    @Test
    fun sequencesMatchPython() {
        val byScenario = load("sequences.tsv", hasTime = true).groupBy { it.key }
        assertTrue(byScenario.size >= 10)
        val mismatches = byScenario.flatMap { (scenario, calls) ->
            var clock = 0L
            val classifier = GravityBedClassifier { clock }   // 시나리오마다 새 인스턴스, 가짜 시계
            calls.mapIndexedNotNull { i, c ->
                clock = c.tMs
                val actual = classifier.classify(c.samples)
                if (actual == c.expected) null else "$scenario #$i t=${c.tMs}ms: expected ${c.expected}, got $actual"
            }
        }
        assertTrue(mismatches.joinToString("\n"), mismatches.isEmpty())
    }
}
