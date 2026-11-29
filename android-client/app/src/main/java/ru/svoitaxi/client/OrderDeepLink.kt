package ru.svoitaxi.client

import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

object OrderDeepLink {
    private val allowedPaths = setOf("/order-status", "/order-status.html")

    fun normalize(raw: String?): String? {
        val value = raw?.trim().orEmpty()
        if (value.isEmpty()) return null

        val parsed = try {
            URI(value)
        } catch (_: Throwable) {
            return null
        }

        val resolved = if (parsed.isAbsolute) {
            if (!AllowedUrlPolicy.isInternal(value)) return null
            parsed
        } else {
            if (!value.startsWith("/") || value.startsWith("//")) return null
            try {
                URI(AllowedUrlPolicy.HOME_URL).resolve(parsed)
            } catch (_: Throwable) {
                return null
            }
        }

        val path = resolved.path ?: return null
        if (path !in allowedPaths) return null
        val rawQuery = resolved.rawQuery ?: return null

        var id = ""
        var token = ""
        for (part in rawQuery.split('&')) {
            if (part.isBlank()) continue
            val cut = part.indexOf('=')
            val rawKey = if (cut >= 0) part.substring(0, cut) else part
            val rawValue = if (cut >= 0) part.substring(cut + 1) else ""
            val key = decode(rawKey) ?: return null
            val item = decode(rawValue) ?: return null
            when (key) {
                "id" -> if (id.isEmpty()) id = item.trim()
                "token" -> if (token.isEmpty()) token = item.trim()
            }
        }
        if (id.isEmpty() || token.isEmpty()) return null

        return "https://svoi-taxi24.ru$path?$rawQuery"
    }

    private fun decode(value: String): String? = try {
        URLDecoder.decode(value, StandardCharsets.UTF_8)
    } catch (_: Throwable) {
        null
    }
}
