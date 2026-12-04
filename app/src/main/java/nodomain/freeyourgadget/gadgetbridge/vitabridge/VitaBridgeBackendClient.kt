/*  Copyright (C) 2026 VitaBridge contributors

    This file is part of VitaBridge / Gadgetbridge.

    Gadgetbridge is free software: you can redistribute it and/or modify
    it under the terms of the GNU Affero General Public License as published
    by the Free Software Foundation, either version 3 of the License, or
    (at your option) any later version.

    Gadgetbridge is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU Affero General Public License for more details.

    You should have received a copy of the GNU Affero General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>. */
package nodomain.freeyourgadget.gadgetbridge.vitabridge

import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URI
import java.net.URL

internal class VitaBridgeCloudSession(val server: String, val account: String, val token: String)

internal class VitaBridgeCloudPushConfig(val url: String, val token: String)

/**
 * Mobile REST contract under /api/v1, relative to the configured HTTPS server base URL.
 * POST auth/login and auth/register accept {"email"|"username": "...", "password": "..."}
 * and return {"access_token": "..."}. Registration returns a session directly.
 * GET push/config accepts the account bearer and returns {"webhook_url": "...", "bearer_token": "..."}.
 * The ingest-only bearer is scoped to a same-origin Webhook endpoint.
 */
internal class VitaBridgeBackendClient(
    baseUrl: String,
    private val connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection },
) {
    private val server = normalizeServer(baseUrl)

    fun authenticate(identity: String, password: String, register: Boolean): VitaBridgeCloudSession {
        val account = identity.trim()
        require(account.isNotEmpty() && password.isNotBlank())
        val identityField = if ('@' in account) "email" else "username"
        val body = JSONObject().put(identityField, account).put("password", password)
        val path = if (register) "auth/register" else "auth/login"
        val result = request(path, body = body)
        return VitaBridgeCloudSession(server, account, result.requiredToken("access_token"))
    }

    fun fetchPushConfig(token: String): VitaBridgeCloudPushConfig {
        val result = request("push/config", token = token)
        val endpoint = try {
            secureUri(result.requiredString("webhook_url"))
        } catch (_: IllegalArgumentException) {
            throw IOException("Invalid Webhook endpoint")
        }
        val origin = URI(server)
        if (!endpoint.host.equals(origin.host, ignoreCase = true) ||
            (endpoint.port.takeUnless { it == -1 } ?: 443) != (origin.port.takeUnless { it == -1 } ?: 443)
        ) {
            throw IOException("Webhook endpoint must use the configured server origin")
        }
        val pushToken = result.requiredToken("bearer_token")
        if (pushToken == token) throw IOException("An ingest-only bearer token is required")
        return VitaBridgeCloudPushConfig(endpoint.toASCIIString(), pushToken)
    }

    private fun request(path: String, body: JSONObject? = null, token: String? = null): JSONObject {
        val connection = connect(URI("$server/api/v1/$path").toURL())
        try {
            connection.instanceFollowRedirects = false
            connection.connectTimeout = 10_000
            connection.readTimeout = 15_000
            connection.setRequestProperty("Accept", "application/json")
            token?.let { connection.setRequestProperty("Authorization", "Bearer $it") }
            if (body != null) {
                connection.requestMethod = "POST"
                connection.doOutput = true
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8")
                val bytes = body.toString().toByteArray(Charsets.UTF_8)
                connection.setFixedLengthStreamingMode(bytes.size)
                connection.outputStream.use { it.write(bytes) }
            }
            val status = connection.responseCode
            if (status !in 200..299) throw HttpError(status)
            val response = connection.inputStream.bufferedReader(Charsets.UTF_8).use { reader ->
                val responseBuffer = CharArray(8193)
                var length = 0
                while (length < responseBuffer.size) {
                    val count = reader.read(responseBuffer, length, responseBuffer.size - length)
                    if (count == -1) break
                    length += count
                }
                if (length == responseBuffer.size) throw IOException("Backend response exceeds 8192 characters")
                String(responseBuffer, 0, length)
            }
            return JSONObject(response)
        } finally {
            connection.disconnect()
        }
    }

    private fun JSONObject.requiredString(key: String): String =
        (opt(key) as? String)?.takeIf { it.isNotBlank() }
            ?: throw IOException("Missing backend response field: $key")

    private fun JSONObject.requiredToken(key: String): String = requiredString(key).also {
        if (it.any { char -> char !in '!'..'~' }) throw IOException("Invalid bearer token")
    }

    class HttpError(val status: Int) : IOException("Backend HTTP $status")

    companion object {
        fun normalizeServer(value: String): String = secureUri(value)
            .toASCIIString().trimEnd('/')

        // The account feature sends passwords and tokens, so self-hosting also requires HTTPS.
        private fun secureUri(value: String): URI {
            val uri = runCatching { URI(value.trim()) }.getOrNull()
            require(uri != null && uri.scheme.equals("https", ignoreCase = true) &&
                uri.host != null && uri.rawUserInfo == null && uri.rawFragment == null &&
                uri.port in -1..65535 && uri.port != 0 && uri.rawQuery == null)
            return uri
        }
    }
}
