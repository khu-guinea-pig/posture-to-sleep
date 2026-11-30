package com.example.posturetosleep.ui.onboarding

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class HomeAddressRulesTest {
    @Test
    fun queryIsTrimmedAndCollapsed() {
        assertEquals("서울 동대문구 경희대로 26", HomeAddressRules.normalizeQuery("  서울  동대문구\n경희대로 26 "))
        assertNull(HomeAddressRules.normalizeQuery("   "))
        assertNull(HomeAddressRules.normalizeQuery("가".repeat(HomeAddressRules.MAX_QUERY_LENGTH + 1)))
    }

    @Test
    fun labelPrefersFullAddressLineThenParts() {
        assertEquals("대한민국 서울특별시 동대문구 경희대로 26", HomeAddressRules.label("대한민국 서울특별시 동대문구 경희대로 26", listOf("x")))
        assertEquals("서울특별시 동대문구 경희대로", HomeAddressRules.label(" ", listOf("서울특별시", null, "동대문구", "경희대로", "경희대로")))
        assertNull(HomeAddressRules.label(null, listOf(null, " ")))
    }

    @Test
    fun candidatesDropInvalidAndDuplicatesAndKeepAtMostFive() {
        val raw = listOf(
            Triple("A", 37.59, 127.05),
            Triple("A", 37.60, 127.06),           // 같은 이름
            Triple(null, 37.0, 127.0),             // 이름 없음
            Triple("B", Double.NaN, 127.0),        // 좌표 이상
            Triple("C", 91.0, 127.0),              // 위도 범위 밖
            Triple("D", 37.1, 127.1), Triple("E", 37.2, 127.2), Triple("F", 37.3, 127.3),
            Triple("G", 37.4, 127.4), Triple("H", 37.5, 127.5)
        )
        val result = HomeAddressRules.candidates(raw)
        assertEquals(listOf("A", "D", "E", "F", "G"), result.map { it.label })
        assertEquals(37.59, result[0].latitude, 0.0)
    }
}
