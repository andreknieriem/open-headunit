package com.andrerinas.openheadunit.main.settings

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ScreenOffGrantRemovalPolicyTest {

    @Test
    fun `a grant that is already gone refreshes the row at once`() {
        assertFalse(ScreenOffGrantRemovalPolicy.shouldCheckAgain(stillGranted = false, elapsedMs = 0))
        assertFalse(ScreenOffGrantRemovalPolicy.shouldCheckAgain(stillGranted = false, elapsedMs = 500))
    }

    @Test
    fun `a grant still held right after the removal is checked again`() {
        assertTrue(ScreenOffGrantRemovalPolicy.shouldCheckAgain(stillGranted = true, elapsedMs = 0))
        assertTrue(ScreenOffGrantRemovalPolicy.shouldCheckAgain(stillGranted = true, elapsedMs = ScreenOffGrantRemovalPolicy.SETTLE_BUDGET_MS - 1))
    }

    @Test
    fun `the row is refreshed anyway once the wait is used up`() {
        assertFalse(ScreenOffGrantRemovalPolicy.shouldCheckAgain(stillGranted = true, elapsedMs = ScreenOffGrantRemovalPolicy.SETTLE_BUDGET_MS))
        assertFalse(ScreenOffGrantRemovalPolicy.shouldCheckAgain(stillGranted = true, elapsedMs = 60_000))
    }

    @Test
    fun `the wait is short and holds several checks`() {
        assertTrue(ScreenOffGrantRemovalPolicy.SETTLE_BUDGET_MS <= 2_000)
        assertTrue(ScreenOffGrantRemovalPolicy.RECHECK_MS * 5 <= ScreenOffGrantRemovalPolicy.SETTLE_BUDGET_MS)
    }
}
