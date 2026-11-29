package ru.svoitaxi.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AllowedUrlPolicyTest {
    @Test
    fun acceptsOnlyFirstPartyHttps() {
        assertTrue(AllowedUrlPolicy.isInternal("https://svoi-taxi24.ru/"))
        assertTrue(AllowedUrlPolicy.isInternal("https://svoi-taxi24.ru/order-status?id=A&token=B"))
        assertTrue(AllowedUrlPolicy.isInternal("https://www.svoi-taxi24.ru/"))
        assertFalse(AllowedUrlPolicy.isInternal("http://svoi-taxi24.ru/"))
        assertFalse(AllowedUrlPolicy.isInternal("https://evil.example/order-status?id=A&token=B"))
        assertFalse(AllowedUrlPolicy.isInternal("file:///sdcard/x.html"))
        assertFalse(AllowedUrlPolicy.isInternal("javascript:alert(1)"))
    }
}
