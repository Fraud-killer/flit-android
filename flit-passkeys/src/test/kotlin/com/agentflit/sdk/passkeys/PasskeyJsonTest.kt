package com.agentflit.sdk.passkeys

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class PasskeyJsonTest {
    // As FLIT's server writes them.
    private val registration = JSONObject(
        """{"rp":{"id":"shop.example","name":"Shop"},
            "user":{"id":"AQID","name":"ada@shop.example","displayName":"ada@shop.example"},
            "challenge":"q83vEjRWeJA","pubKeyCredParams":[{"type":"public-key","alg":-7}],
            "authenticatorSelection":{"residentKey":"preferred","userVerification":"required"}}""",
    )

    private val session = JSONObject(
        """{"options":{"rpId":"shop.example","challenge":"AAEC","userVerification":"required",
            "allowCredentials":[{"type":"public-key","id":"BAUG"}]},
            "display":{"amount":"5000.00","currency":"NGN"}}""",
    )

    private fun reason(block: () -> Unit): FlitPasskeyException.Reason {
        try {
            block()
        } catch (error: FlitPasskeyException) {
            return error.reason
        }
        fail("expected a FlitPasskeyException")
        throw AssertionError()
    }

    @Test
    fun registrationOptionsGoToTheDeviceAsTheyCame() {
        val request = JSONObject(PasskeyJson.registrationRequest(registration))

        assertEquals("shop.example", request.getJSONObject("rp").getString("id"))
        assertEquals("q83vEjRWeJA", request.getString("challenge"))
        assertEquals("required", request.getJSONObject("authenticatorSelection").getString("userVerification"))
    }

    @Test
    fun registrationOptionsWithoutAChallengeAreRefused() {
        registration.put("challenge", "")

        assertEquals(FlitPasskeyException.Reason.INVALID_OPTIONS, reason { PasskeyJson.registrationRequest(registration) })
    }

    @Test
    fun aStepUpTakesTheOptionsOutOfTheSession() {
        val request = JSONObject(PasskeyJson.assertionRequest(session))

        assertEquals("shop.example", request.getString("rpId"))
        assertFalse("the payout shown to the customer is not a WebAuthn field", request.has("display"))
    }

    @Test
    fun aSessionWithoutOptionsIsRefused() {
        assertEquals(FlitPasskeyException.Reason.INVALID_OPTIONS, reason { PasskeyJson.assertionRequest(JSONObject("{}")) })
    }

    @Test
    fun whatTheDeviceMadeIsPassedOnWhole() {
        // Credential Manager's shape, extras included; FLIT's server reads it as it is.
        val made = """{"id":"AQ","rawId":"AQ","type":"public-key","authenticatorAttachment":"platform",
            "response":{"clientDataJSON":"e30","attestationObject":"oA","transports":["internal","hybrid"],
            "authenticatorData":"AA","publicKey":"AA","publicKeyAlgorithm":-7},"clientExtensionResults":{}}"""

        val credential = PasskeyJson.registrationCredential(made)

        assertEquals("oA", credential.getJSONObject("response").getString("attestationObject"))
        assertEquals(-7, credential.getJSONObject("response").getInt("publicKeyAlgorithm"))
    }

    @Test
    fun anIncompleteOrBrokenAnswerIsAFailure() {
        assertEquals(FlitPasskeyException.Reason.FAILED, reason { PasskeyJson.registrationCredential("""{"rawId":"AQ","response":{}}""") })
        assertEquals(FlitPasskeyException.Reason.FAILED, reason { PasskeyJson.assertionResponse("not json") })
    }

    @Test
    fun aSignedAnswerIsOneDenseString() {
        val signed = """{
            "id": "AQ", "rawId": "AQ", "type": "public-key",
            "response": {"clientDataJSON": "e30", "authenticatorData": "AA", "signature": "BAU", "userHandle": "AQ"},
            "clientExtensionResults": {}
        }"""

        val text = PasskeyJson.assertionResponse(signed)

        assertFalse(text.contains(" ") || text.contains("\n"))
        assertTrue(JSONObject(text).getJSONObject("response").getString("signature") == "BAU")
    }
}
