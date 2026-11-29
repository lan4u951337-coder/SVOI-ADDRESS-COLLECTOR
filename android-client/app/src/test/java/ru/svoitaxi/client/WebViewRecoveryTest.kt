package ru.svoitaxi.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WebViewRecoveryTest {
    @Test fun automaticRetryIsBoundedUntilReset() {
        val recovery = WebViewRecovery()
        assertTrue(recovery.takeAutomaticRetry())
        assertFalse(recovery.takeAutomaticRetry())
        assertFalse(recovery.takeAutomaticRetry())
        recovery.reset()
        assertTrue(recovery.takeAutomaticRetry())
        assertFalse(recovery.takeAutomaticRetry())
    }

    @Test fun shortPausesDoNotTriggerProbe() {
        assertFalse(WebViewRecovery.shouldProbe(-1))
        assertFalse(WebViewRecovery.shouldProbe(0))
        assertFalse(WebViewRecovery.shouldProbe(59_999))
        assertTrue(WebViewRecovery.shouldProbe(60_000))
        assertTrue(WebViewRecovery.shouldProbe(4 * 60 * 60 * 1000L))
    }
}
