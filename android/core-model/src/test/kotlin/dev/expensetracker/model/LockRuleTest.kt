package dev.expensetracker.model

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LockRuleTest {
    @Test fun `a fresh start is locked however recent the last visit was`() {
        assertTrue(LockRule.mustUnlock(required = true, unlocked = false, awayMillis = null))
        assertTrue(LockRule.mustUnlock(required = true, unlocked = false, awayMillis = 0))
    }

    @Test fun `unlocked stays open for just under a minute away`() {
        for (away in listOf(null, 0L, 59_999L)) assertFalse("$away", LockRule.mustUnlock(true, true, away))
        for (away in listOf(60_000L, Long.MAX_VALUE, -1L)) assertTrue("$away", LockRule.mustUnlock(true, true, away))
    }

    @Test fun `switched off or without a phone lock it never asks`() {
        for (unlocked in listOf(true, false)) for (away in listOf(null, 0L, Long.MAX_VALUE)) {
            assertFalse(LockRule.mustUnlock(false, unlocked, away))
        }
    }
}
