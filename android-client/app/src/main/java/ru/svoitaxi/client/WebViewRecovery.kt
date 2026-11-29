package ru.svoitaxi.client

/** One bounded automatic recovery per failed load/resume episode. */
internal class WebViewRecovery {
    private var retried = false

    fun takeAutomaticRetry(): Boolean {
        if (retried) return false
        retried = true
        return true
    }

    fun reset() {
        retried = false
    }

    companion object {
        const val RESUME_PROBE_AFTER_MS = 60_000L
        fun shouldProbe(backgroundMs: Long): Boolean =
            backgroundMs >= RESUME_PROBE_AFTER_MS
    }
}
