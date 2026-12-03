package com.agentflit.sdk

import android.content.Context

/**
 * Somewhere to keep two small strings. Reading and writing can fail and
 * that is never fatal: without a stored key FLIT still recognises the
 * device from its signals.
 */
internal interface KeyStore {
    fun read(name: String): String?
    fun write(name: String, value: String): Boolean
}

/** The app's own private preferences. Removed when the app is uninstalled. */
internal class PreferencesStore(context: Context) : KeyStore {
    private val preferences = context.getSharedPreferences("com.agentflit.sdk", Context.MODE_PRIVATE)

    override fun read(name: String): String? = try {
        preferences.getString(name, null)
    } catch (_: Exception) {
        null
    }

    override fun write(name: String, value: String): Boolean = try {
        preferences.edit().putString(name, value).apply()
        true
    } catch (_: Exception) {
        false
    }
}
