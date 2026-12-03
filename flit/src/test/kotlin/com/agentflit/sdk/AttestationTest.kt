package com.agentflit.sdk

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** FLIT, answering the two addresses the SDK calls. */
private class Server : Transport {
    var challenge: String? = "challenge-1"
    var checksAndroid = true
    var challengeStatus = 200
    var outcome: String? = "verified"
    val collected = mutableListOf<JSONObject>()
    var asked = 0

    override fun post(body: String, url: String): Pair<Int, String> {
        if (url.endsWith("/challenge")) {
            asked++
            val data = JSONObject()
                .put("challenge", challenge ?: JSONObject.NULL)
                .put("expires_in", 300)
                .put("attestation", JSONObject().put("ios", false).put("android", checksAndroid))
            return challengeStatus to JSONObject().put("data", data).toString()
        }
        val sent = JSONObject(body)
        collected += sent
        val data = JSONObject().put("visit_token", "vt_1").put("device_key", "flit_dk_1").put("expires_in", 1800)
        if (sent.has("attestation") && outcome != null) data.put("attestation", JSONObject().put("status", outcome))
        return 200 to JSONObject().put("data", data).toString()
    }

    val proof: JSONObject? get() = collected.last().optJSONObject("attestation")
}

class AttestationTest {
    private val endpoint = "https://api.example.test/api/v1/collect"
    private val hashes = mutableListOf<String>()
    private val play = IntegrityTokenProvider { hash -> hashes += hash; "token-for-$hash" }

    private fun collector(server: Server, integrity: IntegrityTokenProvider?, device: FakeDevice = FakeDevice()) =
        Collector(server, MemoryStore(), device, integrity)

    @Test
    fun withoutAProviderNothingAboutAttestationIsSent() {
        val server = Server()

        val visit = collector(server, null).collect("flit_pk_test", endpoint)

        assertEquals(0, server.asked)
        assertFalse(server.collected[0].has("attestation"))
        assertNull(visit.attestation)
    }

    @Test
    fun theTokenIsAskedForOverTheChallengeAndTheInstallId() {
        val server = Server()

        val visit = collector(server, play).collect("flit_pk_test", endpoint)

        val installId = server.collected[0].getJSONObject("signals").getString("install_id")
        assertEquals(listOf(Attestation.requestHash("challenge-1", installId)), hashes)
        val proof = server.proof!!
        assertEquals("challenge-1", proof.getString("challenge"))
        assertEquals("token-for-${hashes[0]}", proof.getString("token"))
        assertEquals("com.example.bank", proof.getString("package"))
        assertEquals("verified", visit.attestation)
    }

    @Test
    fun theHashIsTheOneFlitComputes() {
        // The same value from FLIT's own code, for these inputs.
        assertEquals("FgDWmP1VhfLzbKcZsF_60JnTE5nGP9ogCXU8SBzi3p4", Attestation.requestHash("challenge-1", "install-abc"))
    }

    @Test
    fun base64IsUrlSafeAndUnpadded() {
        assertEquals("", Attestation.base64Url(ByteArray(0)))
        assertEquals("Zg", Attestation.base64Url("f".toByteArray()))
        assertEquals("Zm8", Attestation.base64Url("fo".toByteArray()))
        assertEquals("Zm9v", Attestation.base64Url("foo".toByteArray()))
        assertEquals("Zm9vYg", Attestation.base64Url("foob".toByteArray()))
        assertEquals("-__-", Attestation.base64Url(byteArrayOf(0xfb.toByte(), 0xff.toByte(), 0xfe.toByte())))
    }

    @Test
    fun aProviderThatFailsIsReportedByNameAndCollectionGoesOn() {
        val server = Server()
        val failing = IntegrityTokenProvider { throw IllegalStateException("Play Store not found: user@example.com") }

        val visit = collector(server, failing).collect("flit_pk_test", endpoint)

        assertEquals("vt_1", visit.token)
        assertEquals("IllegalStateException", server.proof!!.getString("unavailable"))
        assertFalse("a message can carry anything, so it is not sent", server.proof.toString().contains("example.com"))
        assertFalse(server.proof!!.has("token"))
    }

    @Test
    fun anEmptyTokenIsNotSentAsAProof() {
        val server = Server()

        collector(server, IntegrityTokenProvider { "" }).collect("flit_pk_test", endpoint)

        assertEquals("empty_token", server.proof!!.getString("unavailable"))
    }

    @Test
    fun anApplicationThatDoesNotCheckIsSentNoProofAndGoogleIsNotAsked() {
        val server = Server().apply { checksAndroid = false; challenge = null }

        collector(server, play).collect("flit_pk_test", endpoint)

        assertFalse(server.collected[0].has("attestation"))
        assertTrue(hashes.isEmpty())
    }

    @Test
    fun aChallengeThatCannotBeFetchedDoesNotStopCollection() {
        val server = Server().apply { challengeStatus = 503 }

        val visit = collector(server, play).collect("flit_pk_test", endpoint)

        assertEquals("vt_1", visit.token)
        assertFalse(server.collected[0].has("attestation"))
    }

    @Test
    fun aFreshChallengeIsFetchedForEveryCollection() {
        val server = Server()
        val collector = collector(server, play)

        collector.collect("flit_pk_test", endpoint)
        collector.collect("flit_pk_test", endpoint)

        assertEquals(2, server.asked)
        assertEquals(2, hashes.size)
    }

    @Test
    fun whatFlitMadeOfTheProofIsReported() {
        val server = Server().apply { outcome = "failed" }

        assertEquals("failed", collector(server, play).collect("flit_pk_test", endpoint).attestation)
    }
}
