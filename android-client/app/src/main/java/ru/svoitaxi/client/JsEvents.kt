package ru.svoitaxi.client

object JsEvents {
    fun fcmToken(token: String): String {
        val q = quote(token)
        return "window.__SVOI_ANDROID_FCM_TOKEN__=$q;" +
            "window.dispatchEvent(new CustomEvent('svoi:fcm-token',{detail:{token:$q}}));"
    }

    fun clientArrived(orderId: String): String {
        val q = quote(orderId)
        return "window.dispatchEvent(new CustomEvent('svoi:client-arrived',{detail:{orderId:$q}}));"
    }

    private fun quote(value: String): String {
        val out = StringBuilder(value.length + 2)
        out.append('"')
        for (ch in value) {
            when (ch) {
                '"' -> out.append("\\\"")
                '\\' -> out.append("\\\\")
                '\b' -> out.append("\\b")
                '\u000c' -> out.append("\\f")
                '\n' -> out.append("\\n")
                '\r' -> out.append("\\r")
                '\t' -> out.append("\\t")
                '<' -> out.append("\\u003c")
                '>' -> out.append("\\u003e")
                '&' -> out.append("\\u0026")
                '\u2028' -> out.append("\\u2028")
                '\u2029' -> out.append("\\u2029")
                else -> {
                    if (ch.code < 0x20) {
                        out.append("\\u")
                        out.append(ch.code.toString(16).padStart(4, '0'))
                    } else {
                        out.append(ch)
                    }
                }
            }
        }
        out.append('"')
        return out.toString()
    }
}
