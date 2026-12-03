// Passkeys on Android: add one for a customer, and answer a passkey step-up.
//
// FLIT's server builds the options and checks the result. This runs the
// device's half with Credential Manager: the phone asks for a fingerprint,
// face or screen lock, and the private key never leaves it.
//
//     // Adding one: `options` from your server (POST .../passkeys/registrations)
//     val credential = FlitPasskeys.register(activity, options)
//     // send `credential` to your server, which finishes the registration
//
//     // A step-up: `session` from the decision's challenge
//     val response = FlitPasskeys.assert(activity, session)
//     // send `response` to your server, which verifies the challenge
//
// List the app in your policy's passkey `origins` as
// android:apk-key-hash:<base64url SHA-256 of its signing certificate>, and
// serve /.well-known/assetlinks.json on your rp_id with the
// delegate_permission/common.get_login_creds relation for the app.

package com.agentflit.sdk.passkeys

import android.content.Context
import androidx.credentials.CreatePublicKeyCredentialRequest
import androidx.credentials.CreatePublicKeyCredentialResponse
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.GetPublicKeyCredentialOption
import androidx.credentials.PublicKeyCredential
import androidx.credentials.exceptions.CreateCredentialCancellationException
import androidx.credentials.exceptions.CreateCredentialException
import androidx.credentials.exceptions.GetCredentialCancellationException
import androidx.credentials.exceptions.GetCredentialException
import androidx.credentials.exceptions.NoCredentialException
import org.json.JSONObject

/** Why a passkey prompt did not produce an answer. */
class FlitPasskeyException(val reason: Reason, message: String) : Exception(message) {
    enum class Reason {
        /** The options are not what FLIT sends. */
        INVALID_OPTIONS,

        /** The customer dismissed the prompt. Offer another way. */
        CANCELLED,

        /** No passkey for this app on the device: it was made elsewhere, or deleted. */
        NO_PASSKEY,

        /** The device could not run it. */
        FAILED,
    }
}

object FlitPasskeys {
    /**
     * Add a passkey. `context` must be an Activity: the prompt is shown over it.
     * Returns the credential for your server to send to
     * POST .../passkeys/registrations/{registration_id} as `credential`.
     */
    suspend fun register(context: Context, options: JSONObject): JSONObject {
        val request = CreatePublicKeyCredentialRequest(PasskeyJson.registrationRequest(options))
        val result = try {
            CredentialManager.create(context).createCredential(context, request)
        } catch (cancelled: CreateCredentialCancellationException) {
            throw FlitPasskeyException(FlitPasskeyException.Reason.CANCELLED, "The passkey was not added")
        } catch (failure: CreateCredentialException) {
            throw FlitPasskeyException(FlitPasskeyException.Reason.FAILED, failure.message ?: failure.type)
        }
        val made = result as? CreatePublicKeyCredentialResponse
            ?: throw FlitPasskeyException(FlitPasskeyException.Reason.FAILED, "The device returned no passkey")
        return PasskeyJson.registrationCredential(made.registrationResponseJson)
    }

    /**
     * Answer a passkey step-up with the challenge's `session`. Returns the
     * string for your server to send as `response` when it verifies the
     * challenge. The app never learns whether it passed.
     */
    suspend fun assert(context: Context, session: JSONObject): String {
        val option = GetPublicKeyCredentialOption(PasskeyJson.assertionRequest(session))
        val result = try {
            CredentialManager.create(context).getCredential(context, GetCredentialRequest(listOf(option)))
        } catch (cancelled: GetCredentialCancellationException) {
            throw FlitPasskeyException(FlitPasskeyException.Reason.CANCELLED, "The passkey was not used")
        } catch (none: NoCredentialException) {
            throw FlitPasskeyException(FlitPasskeyException.Reason.NO_PASSKEY, "No passkey for this account on this device")
        } catch (failure: GetCredentialException) {
            throw FlitPasskeyException(FlitPasskeyException.Reason.FAILED, failure.message ?: failure.type)
        }
        val signed = result.credential as? PublicKeyCredential
            ?: throw FlitPasskeyException(FlitPasskeyException.Reason.FAILED, "The device returned no signature")
        return PasskeyJson.assertionResponse(signed.authenticationResponseJson)
    }
}
