package com.agentflit.sdk

import java.net.HttpURLConnection
import java.net.URL

internal interface Transport {
    /** POST [body] as JSON and return the status and the reply's text. */
    fun post(body: String, url: String): Pair<Int, String>
}

internal class HttpTransport(private val timeoutMillis: Int) : Transport {
    override fun post(body: String, url: String): Pair<Int, String> {
        val connection = try {
            URL(url).openConnection() as HttpURLConnection
        } catch (error: Exception) {
            throw FlitException.Unreachable(error.message ?: "Could not open a connection")
        }

        try {
            connection.requestMethod = "POST"
            connection.connectTimeout = timeoutMillis
            connection.readTimeout = timeoutMillis
            connection.doOutput = true
            connection.useCaches = false
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }

            val status = connection.responseCode
            val stream = if (status in 200..299) connection.inputStream else connection.errorStream
            val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
            return status to text
        } catch (error: Exception) {
            throw FlitException.Unreachable(error.message ?: error.javaClass.simpleName)
        } finally {
            connection.disconnect()
        }
    }
}
