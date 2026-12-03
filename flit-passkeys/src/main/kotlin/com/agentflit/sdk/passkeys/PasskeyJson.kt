package com.agentflit.sdk.passkeys

import org.json.JSONException
import org.json.JSONObject

/**
 * The JSON FLIT sends and takes, checked before it reaches the device and
 * after it comes back. Credential Manager speaks the same WebAuthn JSON as
 * FLIT's server, so nothing is translated, only checked.
 */
internal object PasskeyJson {
    /** The registration options, for CreatePublicKeyCredentialRequest. */
    fun registrationRequest(options: JSONObject): String {
        val rp = options.optJSONObject("rp")
        val user = options.optJSONObject("user")
        when {
            rp == null || rp.optString("id").isEmpty() -> invalid("rp.id")
            options.optString("challenge").isEmpty() -> invalid("challenge")
            user == null || user.optString("id").isEmpty() || user.optString("name").isEmpty() -> invalid("user")
        }
        return options.toString()
    }

    /** The step-up options, out of a challenge's session, for GetPublicKeyCredentialOption. */
    fun assertionRequest(session: JSONObject): String {
        val options = session.optJSONObject("options") ?: invalid("options")
        when {
            options.optString("rpId").isEmpty() -> invalid("rpId")
            options.optString("challenge").isEmpty() -> invalid("challenge")
        }
        return options.toString()
    }

    /** What the device made, for your server's finish call. */
    fun registrationCredential(responseJson: String): JSONObject {
        val credential = parse(responseJson)
        val response = credential.optJSONObject("response")
        if (credential.optString("rawId").isEmpty() || response?.optString("attestationObject").isNullOrEmpty()) {
            failed("The device returned an incomplete passkey")
        }
        return credential
    }

    /** The signed answer, as the one dense string verify takes. */
    fun assertionResponse(responseJson: String): String {
        val credential = parse(responseJson)
        val response = credential.optJSONObject("response")
        if (credential.optString("rawId").isEmpty() || response?.optString("signature").isNullOrEmpty()) {
            failed("The device returned an incomplete signature")
        }
        return credential.toString()
    }

    private fun parse(text: String): JSONObject = try {
        JSONObject(text)
    } catch (error: JSONException) {
        failed("The device returned something that is not JSON")
    }

    private fun invalid(field: String): Nothing =
        throw FlitPasskeyException(FlitPasskeyException.Reason.INVALID_OPTIONS, "Not FLIT's passkey options: $field")

    private fun failed(message: String): Nothing =
        throw FlitPasskeyException(FlitPasskeyException.Reason.FAILED, message)
}
