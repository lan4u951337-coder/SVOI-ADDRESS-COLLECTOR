package ru.svoitaxi.client

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OrderDeepLinkTest {
    @Test
    fun onlyOrderStatusWithCredentialsIsAccepted() {
        assertEquals(
            "https://svoi-taxi24.ru/order-status?id=A1&token=T1",
            OrderDeepLink.normalize("/order-status?id=A1&token=T1")
        )
        assertEquals(
            "https://svoi-taxi24.ru/order-status.html?id=A1&token=T1",
            OrderDeepLink.normalize("https://www.svoi-taxi24.ru/order-status.html?id=A1&token=T1#old")
        )
        assertNull(OrderDeepLink.normalize("/order-status?id=A1"))
        assertNull(OrderDeepLink.normalize("/order-status?token=T1"))
        assertNull(OrderDeepLink.normalize("https://evil.example/order-status?id=A1&token=T1"))
        assertNull(OrderDeepLink.normalize("//evil.example/order-status?id=A1&token=T1"))
        assertNull(OrderDeepLink.normalize("javascript:alert(1)"))
        assertNull(OrderDeepLink.normalize("/driver?id=A1&token=T1"))
    }
}
