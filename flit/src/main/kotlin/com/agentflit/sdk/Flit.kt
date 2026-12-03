package com.agentflit.sdk

import android.content.Context
import org.json.JSONObject

/**
 * FLIT Android SDK.
 *
 * Collects what the app can say about the device and exchanges it for a
 * short-lived visit token:
 *
 *     val visit = Flit.collect(context, "flit_pk_...")   // off the main thread
 *     // send visit.token to your own server with the login or payout
 *
 * Your server passes it as `visit_token` when it asks FLIT about the event.
 * The collection key identifies your application and is safe to ship in an
 * app; it authorises nothing.
 *
 * A failed collection must never stop a customer. Catch [FlitException] and
 * carry on without a token: FLIT still decides, with less to go on.
 */
object Flit {
    const val VERSION = "0.1.0"
    const val DEFAULT_ENDPOINT = "https://api.agentflit.com/api/v1/collect"

    /**
     * Collect the device's signals and exchange them for a visit token.
     *
     * This makes a network request and blocks until it answers or
     * [timeoutMillis] passes. Call it from a background thread or a
     * coroutine on `Dispatchers.IO`, never from the main thread.
     */
    @JvmStatic
    @JvmOverloads
    @Throws(FlitException::class)
    fun collect(
        context: Context,
        key: String,
        endpoint: String = DEFAULT_ENDPOINT,
        timeoutMillis: Int = 5000,
    ): Visit {
        val app = context.applicationContext
        return Collector(
            transport = HttpTransport(timeoutMillis),
            store = PreferencesStore(app),
            device = AndroidDevice(app),
        ).collect(key, endpoint)
    }
}

/** What a collection returns. */
data class Visit(
    /** Send this to your server. It is good for [expiresIn] seconds. */
    val token: String,
    /** FLIT's name for this device. The SDK keeps it; you do not need to. */
    val deviceKey: String,
    val expiresIn: Int,
)

sealed class FlitException(message: String) : Exception(message) {
    class MissingKey : FlitException("A collection key is required")

    /** FLIT could not be reached, or did not answer in time. */
    class Unreachable(reason: String) : FlitException(reason)

    /** FLIT answered and refused. The message is its reason. */
    class Refused(val status: Int, reason: String) : FlitException(reason)
}

/**
 * The steps of a collection, with everything it touches passed in so it can
 * be tested without a network, storage or a phone.
 */
internal class Collector(
    private val transport: Transport,
    private val store: KeyStore,
    private val device: Device,
) {
    fun collect(key: String, endpoint: String): Visit {
        if (key.isBlank()) throw FlitException.MissingKey()

        val body = JSONObject()
            .put("key", key)
            .put("sdk", JSONObject().put("platform", "android").put("version", Flit.VERSION))
            .put("signals", Signals.collect(device, store))
        device.app?.let { body.put("app", JSONObject(it as Map<*, *>)) }
        store.read(DEVICE_KEY)?.let { body.put("device_key", it) }

        val (status, text) = transport.post(body.toString(), endpoint)

        val reply = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        val answer = reply.optJSONObject("data")
        val token = answer?.optString("visit_token").orEmpty()
        val deviceKey = answer?.optString("device_key").orEmpty()

        if (status !in 200..299 || token.isEmpty() || deviceKey.isEmpty()) {
            val reason = reply.optJSONArray("errors")?.optJSONObject(0)?.optString("text").orEmpty()
            throw FlitException.Refused(status, reason.ifEmpty { "Collection failed" })
        }

        store.write(DEVICE_KEY, deviceKey)

        return Visit(token, deviceKey, answer?.optInt("expires_in") ?: 0)
    }

    companion object {
        const val DEVICE_KEY = "flit.device_key"
        const val INSTALL_SEED = "flit.install_seed"
    }
}
