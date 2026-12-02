package com.example.posturetosleep.ui.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RuntimeHoldersTest {
    @Test
    fun `runs while the collection service holds it even after the screen closes`() {
        val h = RuntimeHolders()
        h.screenAttached()
        h.holdByService(true)
        h.screenDetached() // 뒤로 가기 두 번·최근 앱에서 밀어서 닫기
        assertTrue(h.shouldRun)
    }

    @Test
    fun `runs while a screen is attached without the service`() {
        val h = RuntimeHolders()
        h.screenAttached()
        assertTrue(h.shouldRun)
        h.screenDetached()
        assertFalse(h.shouldRun)
    }

    @Test
    fun `stops only when the service ends and no screen is attached`() {
        val h = RuntimeHolders()
        h.holdByService(true)
        h.screenAttached()
        h.holdByService(false)
        assertTrue(h.shouldRun)
        h.screenDetached()
        assertFalse(h.shouldRun)
    }

    @Test
    fun `rotation overlap keeps running and extra detach never goes negative`() {
        val h = RuntimeHolders()
        h.screenAttached() // 새 화면이 먼저 붙고
        h.screenAttached()
        h.screenDetached() // 이전 화면이 떨어진다
        assertTrue(h.shouldRun)
        h.screenDetached()
        h.screenDetached()
        assertFalse(h.shouldRun)
        h.screenAttached()
        assertTrue(h.shouldRun)
    }
}
