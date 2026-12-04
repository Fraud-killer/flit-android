package com.agentflit.sdk

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** FLIT's capture endpoint, revealing four steps and remembering what it was sent. */
private class CaptureServer : Transport {
    var sign = true
    var refuseStart: String? = null
    val sent = mutableListOf<JSONObject>()
    val urls = mutableListOf<String>()

    override fun post(body: String, url: String): Pair<Int, String> {
        val request = JSONObject(body)
        sent += request
        urls += url
        val starting = request.optString("action") == "start"
        if (starting && refuseStart != null) {
            val error = JSONObject().put("text", "No").put("context", JSONObject().put("reason", refuseStart))
            return 400 to JSONObject().put("data", JSONObject.NULL).put("errors", JSONArray().put(error)).toString()
        }
        val next = if (starting) 0 else request.getInt("step") + 1
        val data = if (next == 4) JSONObject().put("done", true) else JSONObject()
            .put("step", next).put("prompt", listOf("center", "left", "up", "right")[next]).put("of", 4)
            .put("frames", JSONArray().put(2).put(6)).put("respond_within_ms", 6000)
            .also { if (sign) it.put("sign", true).put("nonce", "nonce-$next") }
        return 200 to JSONObject().put("data", data).toString()
    }

    val steps get() = sent.filter { !it.has("action") }
}

class LivenessTest {
    private val session = JSONObject()
        .put("capture_token", "ch_1.secret").put("capture_path", "/api/v1/liveness/capture")
        .put("display", JSONObject().put("amount", "5000.00"))
    private val hashes = mutableListOf<String>()
    private val play = IntegrityTokenProvider { hash -> hashes += hash; "token-for-$hash" }

    private fun capture(server: CaptureServer, integrity: IntegrityTokenProvider? = play, packageName: String? = "com.example.bank"): LivenessCapture {
        var clock = 0L
        var grabs = 0
        return LivenessCapture(
            server, { grabs++; "jpeg $grabs".toByteArray() }, integrity, packageName,
            sleep = { clock += it }, now = { clock },
        )
    }

    private fun run(capture: LivenessCapture): List<String> {
        val shown = mutableListOf<String>()
        capture.run(session, "https://api.example.test/", { prompt, _ -> shown += prompt })
        return shown
    }

    @Test
    fun itStartsAsAnAndroidPhoneAndAnswersEachPromptAsRevealed() {
        val server = CaptureServer()

        val shown = run(capture(server))

        assertEquals(listOf("center", "left", "up", "right", "done"), shown)
        assertEquals("https://api.example.test/api/v1/liveness/capture", server.urls[0])
        assertEquals("android", server.sent[0].getString("platform"))
        val first = server.steps[0].getJSONArray("frames")
        assertEquals(3, first.length())
        assertEquals(listOf(900, 1120, 1340), (0 until 3).map { first.getJSONObject(it).getInt("t") })
        // Standard base64, which FLIT decodes strictly.
        assertEquals("anBlZyAx", first.getJSONObject(0).getString("image"))
    }

    @Test
    fun eachStepCarriesATokenOverItsOwnFrames() {
        val server = CaptureServer()

        run(capture(server))

        val step = server.steps[1]
        val frames = step.getJSONArray("frames")
        val taken = (0 until frames.length()).map {
            val frame = frames.getJSONObject(it)
            frame.getInt("t") to "jpeg ${4 + it}".toByteArray()
        }
        val expected = Attestation.base64Url(LivenessCapture.digest("nonce-1", 1, taken))
        assertEquals(expected, hashes[1])
        assertEquals("token-for-$expected", step.getJSONObject("proof").getString("token"))
        assertEquals("com.example.bank", step.getJSONObject("proof").getString("package"))
    }

    @Test
    fun theDigestIsTheOneFlitBuilds() {
        // The same vector as FLIT's server test.
        val frames = listOf(900 to "jpeg bytes".toByteArray(), 1120 to "jpeg bytes".toByteArray())
        val hex = LivenessCapture.digest("n0nce", 2, frames).joinToString("") { "%02x".format(it.toInt() and 0xFF) }
        assertEquals("f3207717919b27b4cb079ff96a6ba130e10fb0894244f69dea065ff90ff2c977", hex)
    }

    @Test
    fun aPhoneThatCannotGetATokenSaysSo() {
        val server = CaptureServer()

        run(capture(server, integrity = { throw IllegalStateException("no Play") }))

        assertEquals("IllegalStateException", server.steps[0].getJSONObject("proof").getString("unavailable"))
    }

    @Test
    fun withoutAProviderTheStepSaysNoneWasAsked() {
        val server = CaptureServer()

        run(capture(server, integrity = null))

        assertEquals("not_asked", server.steps[0].getJSONObject("proof").getString("unavailable"))
    }

    @Test
    fun nothingIsSignedWhenFlitDoesNotAsk() {
        val server = CaptureServer().apply { sign = false }

        run(capture(server))

        assertTrue(server.steps.none { it.has("proof") })
        assertTrue(hashes.isEmpty())
    }

    @Test
    fun aRefusalCarriesFlitsReason() {
        val server = CaptureServer().apply { refuseStart = "reference_required" }

        try {
            run(capture(server))
            fail("expected a refusal")
        } catch (refused: LivenessException.Refused) {
            assertEquals("reference_required", refused.reason)
        }
    }

    @Test
    fun aSessionThatIsNotBuiltInIsRefusedBeforeAnythingIsSent() {
        val server = CaptureServer()

        try {
            capture(server).run(JSONObject().put("url", "https://vendor.example"), "https://api.example.test", { _, _ -> })
            fail("expected a refusal")
        } catch (_: LivenessException.InvalidSession) {
        }
        assertFalse(server.sent.isNotEmpty())
    }

    @Test
    fun standardBase64PadsLikeEveryoneElse() {
        assertEquals("", Base64.standard(ByteArray(0)))
        assertEquals("YQ==", Base64.standard("a".toByteArray()))
        assertEquals("YWI=", Base64.standard("ab".toByteArray()))
        assertEquals("YWJj", Base64.standard("abc".toByteArray()))
        assertEquals("+/8=", Base64.standard(byteArrayOf(0xFB.toByte(), 0xFF.toByte())))
    }
}
