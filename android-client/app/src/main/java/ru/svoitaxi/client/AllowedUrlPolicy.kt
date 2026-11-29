package ru.svoitaxi.client

import java.net.URI

object AllowedUrlPolicy {
    const val HOME_URL = "https://svoi-taxi24.ru/"
    private val hosts = setOf("svoi-taxi24.ru", "www.svoi-taxi24.ru")

    fun isInternal(url: String): Boolean = try {
        val uri = URI(url)
        uri.scheme?.lowercase() == "https" &&
            uri.host?.lowercase() in hosts &&
            uri.userInfo == null &&
            (uri.port == -1 || uri.port == 443)
    } catch (_: Throwable) {
        false
    }

    fun normalizedInternal(url: String): String? = if (isInternal(url)) url else null
}
