package com.agentflit.sdk

import org.json.JSONObject
import java.security.MessageDigest

/**
 * Where an integrity token comes from. FLIT's `flit-play-integrity` library
 * has one that asks Google Play; this library has none of its own, so that
 * an app which does not use attestation depends on nothing of Google's.
 *
 * [token] is called on the thread that called [Flit.collect], which is never
 * the main thread, and may block. It may throw: the collection then goes
 * ahead and says no proof could be made.
 */
fun interface IntegrityTokenProvider {
    /**
     * A Play Integrity token for a standard request whose request hash is
     * [requestHash], exactly as given.
     */
    @Throws(Exception::class)
    fun token(requestHash: String): String
}

internal object Attestation {
    /**
     * What Google is asked to vouch for: the challenge and the install id
     * this collection reports, so the proof cannot be moved to another
     * device's signals. FLIT builds the same string.
     */
    fun requestHash(challenge: String, installId: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest("$challenge|$installId".toByteArray(Charsets.UTF_8))
        return base64Url(digest)
    }

    /** URL-safe base64 with no padding. Written out: java.util.Base64 needs API 26. */
    fun base64Url(bytes: ByteArray): String {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        val out = StringBuilder((bytes.size * 4 + 2) / 3)
        var index = 0
        while (index < bytes.size) {
            val first = bytes[index].toInt() and 0xFF
            val second = if (index + 1 < bytes.size) bytes[index + 1].toInt() and 0xFF else -1
            val third = if (index + 2 < bytes.size) bytes[index + 2].toInt() and 0xFF else -1
            out.append(alphabet[first shr 2])
            out.append(alphabet[((first and 0x03) shl 4) or (if (second >= 0) second shr 4 else 0)])
            if (second >= 0) out.append(alphabet[((second and 0x0F) shl 2) or (if (third >= 0) third shr 6 else 0)])
            if (third >= 0) out.append(alphabet[third and 0x3F])
            index += 3
        }
        return out.toString()
    }

    /**
     * Ask FLIT for a challenge. Null when this application does not check
     * Android attestation, or FLIT could not be asked: collection then goes
     * ahead without a proof.
     */
    fun challenge(key: String, endpoint: String, transport: Transport): String? = try {
        val (status, text) = transport.post(JSONObject().put("key", key).toString(), endpoint.trimEnd('/') + "/challenge")
        val answer = JSONObject(text).optJSONObject("data")
        val checks = answer?.optJSONObject("attestation")?.optBoolean("android", false) == true
        val challenge = if (answer == null || answer.isNull("challenge")) "" else answer.optString("challenge")
        if (status in 200..299 && checks && challenge.isNotEmpty()) challenge else null
    } catch (_: Exception) {
        null
    }

    /**
     * The proof for one collection, as it goes in the request. Never throws:
     * a phone that cannot get a token says so, and FLIT weighs a visit
     * without proof as that.
     */
    fun proof(challenge: String, installId: String, packageName: String?, provider: IntegrityTokenProvider): JSONObject {
        if (packageName.isNullOrEmpty()) return JSONObject().put("unavailable", "no_package")
        val token = try {
            provider.token(requestHash(challenge, installId))
        } catch (error: Throwable) {
            // The name of what went wrong and nothing else: a message can
            // carry anything.
            return JSONObject().put("unavailable", (error.javaClass.simpleName.ifEmpty { "error" }).take(40))
        }
        if (token.isEmpty()) return JSONObject().put("unavailable", "empty_token")
        return JSONObject().put("challenge", challenge).put("token", token).put("package", packageName)
    }
}
