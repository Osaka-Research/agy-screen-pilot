package com.agy.screenpilot

import android.content.Context

object Prefs {
    private const val NAME = "agy_screen_pilot"
    private const val KEY_URL = "bridge_url"
    private const val KEY_MODEL = "model"

    const val DEFAULT_URL = "http://127.0.0.1:4789"
    const val DEFAULT_MODEL = "gemini-4-hydrogen-medium"

    val MODELS = listOf(
        "gemini-4-hydrogen-medium",
        "gemini-3.8-flash-medium",
        "gemini-4-carbon-medium",
        "gemini-4-neon-medium"
    )

    fun bridgeUrl(context: Context): String {
        val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_URL, DEFAULT_URL)?.trim().orEmpty().ifEmpty { DEFAULT_URL }
    }

    fun setBridgeUrl(context: Context, url: String) {
        val cleaned = url.trim().trimEnd('/').ifEmpty { DEFAULT_URL }
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_URL, cleaned).apply()
    }

    fun model(context: Context): String {
        val prefs = context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
        return prefs.getString(KEY_MODEL, DEFAULT_MODEL)?.trim().orEmpty().ifEmpty { DEFAULT_MODEL }
    }

    fun setModel(context: Context, model: String) {
        context.getSharedPreferences(NAME, Context.MODE_PRIVATE)
            .edit().putString(KEY_MODEL, model.trim().ifEmpty { DEFAULT_MODEL }).apply()
    }
}
