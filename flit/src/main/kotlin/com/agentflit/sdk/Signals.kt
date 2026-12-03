package com.agentflit.sdk

import java.security.MessageDigest
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

/**
 * What is sent to FLIT about the device. Coarse values and hashes only: no
 * advertising id, no raw Android id, no contacts, location or names.
 */
internal object Signals {
    fun collect(device: Device, store: KeyStore): JSONObject {
        val signals = JSONObject()
            .put("os", "android")
            .put("os_version", device.osVersion)
            .put("model", device.model)
            .put("manufacturer", device.manufacturer)
            .put("install_id", installId(device, store))
            .put("languages", JSONArray(device.languages.take(10)))
            .put("timezone", device.timeZoneId)
            // Minutes east of UTC: +60 in Lagos.
            .put("utc_offset_minutes", device.utcOffsetMinutes)
            .put("cpu_count", device.cpuCount)
            .put("memory_mb", device.memoryMegabytes)
            .put("user_agent", userAgent(device))
            .put("integrity", JSONObject(device.integrity as Map<*, *>))
        device.screen?.let { signals.put("screen", JSONObject(it as Map<*, *>)) }
        return signals
    }

    /**
     * An identifier for this install, hashed before it leaves the phone.
     *
     * Android's own id is hashed together with the app's package name, so
     * FLIT sees a value that means nothing outside this app. Where Android
     * gives none, a random one is made and kept instead.
     */
    fun installId(device: Device, store: KeyStore): String {
        val seed = device.androidId?.takeIf { it.isNotBlank() }
            ?: store.read(Collector.INSTALL_SEED)
            ?: UUID.randomUUID().toString().also { store.write(Collector.INSTALL_SEED, it) }

        val scoped = "${device.app?.get("id").orEmpty()}|$seed"
        val digest = MessageDigest.getInstance("SHA-256").digest(scoped.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(40)
    }

    /** A line that says what sent this, for FLIT's records. Not a browser's. */
    fun userAgent(device: Device): String {
        val name = device.app?.get("id")?.substringAfterLast('.') ?: "app"
        val version = device.app?.get("version") ?: "0"
        return "$name/$version (Android ${device.osVersion}; ${device.model}) Flit/${Flit.VERSION}"
    }
}
