package com.agentflit.sdk

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest

/**
 * Where a capture's frames come from: a JPEG of what the front camera sees
 * now, upright and as the camera sees it (never mirrored). The
 * `flit-liveness` library's `CameraFrameSource` is one. Called off the main
 * thread; may block.
 */
fun interface FrameSource {
    @Throws(Exception::class)
    fun grab(): ByteArray
}

/** What a prompt is shown with. [step] and [of] are null for "done". */
data class PromptContext(val step: Int?, val of: Int?, val display: JSONObject?)

sealed class LivenessException(message: String) : Exception(message) {
    /** The session is not a built-in liveness session. */
    class InvalidSession : LivenessException("A built-in liveness session is required")

    /** FLIT could not be reached, or did not answer in time. */
    class Unreachable(reason: String) : LivenessException(reason)

    /**
     * FLIT refused the capture. [reason] is its code, such as
     * `reference_required`, `no_attempts_remaining` or `challenge_closed`.
     */
    class Refused(val reason: String) : LivenessException(reason)

    /** The frame source could not give a frame. */
    class Camera(reason: String) : LivenessException(reason)
}

/**
 * FLIT's built-in liveness check, run from the app. Beta.
 *
 * FLIT reveals the prompts one at a time: this starts the capture, shows each
 * prompt ([onPrompt]), takes a few frames, and sends them back within the
 * step's window; FLIT then reveals the next. FLIT judges the frames on its
 * own servers and tells your *server* the verdict. The app only learns that
 * the capture finished.
 *
 *     val camera = CameraFrameSource(context, lifecycleOwner, previewView)   // flit-liveness
 *     FlitLiveness.run(context, session, camera, integrity = playIntegrity) { prompt, _ ->
 *         runOnUiThread { show(prompt) }   // center, left, right, up, closer, then done
 *     }
 *
 * With [integrity], and your app named in FLIT's attestation settings, each
 * step's frames carry a Play Integrity token over them. FLIT then records the
 * result as `assurance: attested`: the frames came from your unmodified app
 * on a device Google vouches for.
 *
 * Blocks until the capture ends. Call it off the main thread. [onPrompt] is
 * called on the same thread.
 */
object FlitLiveness {
    const val DEFAULT_API = "https://api.agentflit.com"

    @JvmStatic
    @JvmOverloads
    @Throws(LivenessException::class)
    fun run(
        context: Context,
        session: JSONObject,
        frames: FrameSource,
        integrity: IntegrityTokenProvider? = null,
        api: String = DEFAULT_API,
        timeoutMillis: Int = 10_000,
        onPrompt: (String, PromptContext) -> Unit,
    ) {
        LivenessCapture(HttpTransport(timeoutMillis), frames, integrity, context.packageName).run(session, api, onPrompt)
    }
}

/**
 * The steps of a capture, with everything it touches passed in so it can be
 * tested without a network, a camera or Google Play.
 */
internal class LivenessCapture(
    private val transport: Transport,
    private val frames: FrameSource,
    private val integrity: IntegrityTokenProvider?,
    private val packageName: String?,
    private val framesPerStep: Int = 3,
    /** Time to read a prompt and move before frames are taken. */
    private val settleMillis: Long = 900,
    private val intervalMillis: Long = 220,
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    fun run(session: JSONObject, api: String, onPrompt: (String, PromptContext) -> Unit) {
        val token = session.optString("capture_token")
        val path = session.optString("capture_path")
        if (token.isEmpty() || !path.startsWith("/")) throw LivenessException.InvalidSession()
        val url = api.trimEnd('/') + path
        val display = session.optJSONObject("display")

        var step = post(JSONObject().put("token", token).put("action", "start").put("platform", "android"), url)

        while (!step.optBoolean("done", false)) {
            if (!step.has("step") || !step.has("prompt")) throw LivenessException.Refused("invalid_reply")
            val number = step.getInt("step")
            onPrompt(step.getString("prompt"), PromptContext(number, step.optInt("of"), display))

            val bounds = step.optJSONArray("frames")
            val low = bounds?.optInt(0, 2) ?: 2
            val high = bounds?.optInt(1, 6) ?: 6
            val count = framesPerStep.coerceIn(low, high)
            val revealed = now()
            sleep(settleMillis)

            val taken = mutableListOf<Pair<Int, ByteArray>>()
            for (index in 0 until count) {
                val jpeg = try {
                    frames.grab()
                } catch (error: Exception) {
                    throw LivenessException.Camera(error.javaClass.simpleName)
                }
                taken += (now() - revealed).toInt() to jpeg
                if (index < count - 1) sleep(intervalMillis)
            }

            val sent = JSONArray()
            taken.forEach { (t, jpeg) -> sent.put(JSONObject().put("t", t).put("image", Base64.standard(jpeg))) }
            val body = JSONObject().put("token", token).put("step", number).put("frames", sent)

            if (step.optBoolean("sign", false) && step.optString("nonce").isNotEmpty()) {
                body.put("proof", proof(digest(step.getString("nonce"), number, taken)))
            }

            step = post(body, url)
        }

        onPrompt("done", PromptContext(null, null, display))
    }

    private fun proof(digest: ByteArray): JSONObject {
        val provider = integrity ?: return JSONObject().put("unavailable", "not_asked")
        if (packageName.isNullOrEmpty()) return JSONObject().put("unavailable", "no_package")
        val token = try {
            provider.token(Base64.url(digest))
        } catch (error: Throwable) {
            // The name of what went wrong and nothing else: a message can carry anything.
            return JSONObject().put("unavailable", error.javaClass.simpleName.ifEmpty { "error" }.take(40))
        }
        if (token.isEmpty()) return JSONObject().put("unavailable", "empty_token")
        return JSONObject().put("token", token).put("package", packageName)
    }

    private fun post(body: JSONObject, url: String): JSONObject {
        val (status, text) = try {
            transport.post(body.toString(), url)
        } catch (error: FlitException) {
            throw LivenessException.Unreachable(error.message ?: "unreachable")
        }
        val reply = try { JSONObject(text) } catch (_: Exception) { JSONObject() }
        if (status !in 200..299) {
            val reason = reply.optJSONArray("errors")?.optJSONObject(0)?.optJSONObject("context")?.optString("reason").orEmpty()
            throw LivenessException.Refused(reason.ifEmpty { "HTTP $status" })
        }
        return reply.optJSONObject("data") ?: JSONObject()
    }

    companion object {
        /**
         * What a step's proof is over. FLIT builds the same bytes:
         * `liveness|<nonce>|<step>|<t>:<sha256 hex of the JPEG>,...`, hashed.
         */
        fun digest(nonce: String, step: Int, frames: List<Pair<Int, ByteArray>>): ByteArray {
            val parts = frames.joinToString(",") { (t, jpeg) -> "$t:" + hex(sha256(jpeg)) }
            return sha256("liveness|$nonce|$step|$parts".toByteArray(Charsets.UTF_8))
        }

        private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes)

        private fun hex(bytes: ByteArray) = bytes.joinToString("") { "%02x".format(it.toInt() and 0xFF) }
    }
}

/** Base64 written out: java.util.Base64 needs API 26, and android.util.Base64 is absent off a device. */
internal object Base64 {
    private const val STANDARD = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"

    fun standard(bytes: ByteArray): String = encode(bytes, STANDARD, pad = true)

    /** URL-safe, unpadded: what Play Integrity takes as a request hash. */
    fun url(bytes: ByteArray): String = Attestation.base64Url(bytes)

    private fun encode(bytes: ByteArray, alphabet: String, pad: Boolean): String {
        val out = StringBuilder((bytes.size + 2) / 3 * 4)
        var index = 0
        while (index < bytes.size) {
            val first = bytes[index].toInt() and 0xFF
            val second = if (index + 1 < bytes.size) bytes[index + 1].toInt() and 0xFF else -1
            val third = if (index + 2 < bytes.size) bytes[index + 2].toInt() and 0xFF else -1
            out.append(alphabet[first shr 2])
            out.append(alphabet[((first and 0x03) shl 4) or (if (second >= 0) second shr 4 else 0)])
            if (second >= 0) out.append(alphabet[((second and 0x0F) shl 2) or (if (third >= 0) third shr 6 else 0)])
            else if (pad) out.append('=')
            if (third >= 0) out.append(alphabet[third and 0x3F])
            else if (pad) out.append('=')
            index += 3
        }
        return out.toString()
    }
}
