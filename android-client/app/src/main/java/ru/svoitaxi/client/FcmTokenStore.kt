package ru.svoitaxi.client

import android.content.Context
import android.content.SharedPreferences

object FcmTokenStore {
    private const val PREFS = "svoi_android"
    private const val KEY_TOKEN = "fcm_token"
    private const val MAX_TOKEN_LENGTH = 4096

    private fun prefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun save(context: Context, token: String) {
        val clean = token.trim().take(MAX_TOKEN_LENGTH)
        if (clean.isEmpty()) return
        prefs(context).edit().putString(KEY_TOKEN, clean).apply()
    }

    fun read(context: Context): String =
        prefs(context).getString(KEY_TOKEN, "")?.trim().orEmpty().take(MAX_TOKEN_LENGTH)

    fun get(context: Context): String = read(context)
}
