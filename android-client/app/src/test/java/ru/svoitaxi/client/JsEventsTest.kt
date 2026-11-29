package ru.svoitaxi.client

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JsEventsTest {
    @Test
    fun tokenEventEscapesExecutableCharacters() {
        val js = JsEvents.fcmToken("abc'\"\\\n</script>\u2028xyz")
        assertTrue(js.contains("svoi:fcm-token"))
        assertTrue(js.contains("window.__SVOI_ANDROID_FCM_TOKEN__"))
        assertFalse(js.contains("\"abc'\""))
        assertFalse(js.contains("</script>"))
        assertFalse(js.contains("\u2028xyz"))
    }

    @Test
    fun arrivalEventCarriesOnlyQuotedOrderId() {
        val js = JsEvents.clientArrived("A1\";alert(1);//")
        assertTrue(js.contains("svoi:client-arrived"))
        assertFalse(js.contains("orderId:\"A1\";alert(1);//\""))
    }
}
