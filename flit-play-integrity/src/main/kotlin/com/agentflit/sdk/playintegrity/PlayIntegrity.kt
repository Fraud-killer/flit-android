package com.agentflit.sdk.playintegrity

import android.content.Context
import com.agentflit.sdk.IntegrityTokenProvider
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.integrity.IntegrityManagerFactory
import com.google.android.play.core.integrity.StandardIntegrityManager
import com.google.android.play.core.integrity.StandardIntegrityManager.PrepareIntegrityTokenRequest
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenProvider
import com.google.android.play.core.integrity.StandardIntegrityManager.StandardIntegrityTokenRequest
import java.util.concurrent.TimeUnit

/**
 * Integrity tokens from Google Play, for [com.agentflit.sdk.Flit.collect]:
 *
 *     val playIntegrity = PlayIntegrity(context, cloudProjectNumber = 123456789012)
 *     playIntegrity.warmUp()                       // once, early, off the main thread
 *     Flit.collect(context, "flit_pk_...", integrity = playIntegrity)
 *
 * Keep one for the life of the app. It uses Play Integrity's standard
 * requests: Google prepares a token provider once, which takes a few
 * seconds, and each token after that takes a few hundred milliseconds.
 *
 * [cloudProjectNumber] is the number of the Google Cloud project linked to
 * your app in Play Console. The service account whose key you gave FLIT must
 * be in that project.
 */
class PlayIntegrity @JvmOverloads constructor(
    context: Context,
    private val cloudProjectNumber: Long,
    private val prepareTimeoutSeconds: Long = 60,
    private val requestTimeoutSeconds: Long = 10,
) : IntegrityTokenProvider {

    private val manager: StandardIntegrityManager = IntegrityManagerFactory.createStandard(context.applicationContext)
    private val lock = Any()

    @Volatile
    private var prepared: StandardIntegrityTokenProvider? = null

    /**
     * Have Google prepare the token provider now, so that the first
     * collection does not wait for it. Blocks; call it off the main thread.
     * Safe to call more than once. Throws what Play throws.
     */
    @Throws(Exception::class)
    fun warmUp() {
        provider()
    }

    private fun provider(): StandardIntegrityTokenProvider {
        prepared?.let { return it }
        synchronized(lock) {
            prepared?.let { return it }
            val request = PrepareIntegrityTokenRequest.builder().setCloudProjectNumber(cloudProjectNumber).build()
            return Tasks.await(manager.prepareIntegrityToken(request), prepareTimeoutSeconds, TimeUnit.SECONDS)
                .also { prepared = it }
        }
    }

    @Throws(Exception::class)
    override fun token(requestHash: String): String {
        val request = StandardIntegrityTokenRequest.builder().setRequestHash(requestHash).build()
        return try {
            Tasks.await(provider().request(request), requestTimeoutSeconds, TimeUnit.SECONDS).token()
        } catch (error: Exception) {
            // A provider held too long stops working, and so does one whose
            // Play Store data was cleared. Either way the next collection
            // prepares a new one; this one goes ahead without a proof.
            prepared = null
            throw error
        }
    }
}
