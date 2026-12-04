package nodomain.freeyourgadget.gadgetbridge.vitabridge

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

class VitaBridgeBackendClientTest {
    @Test
    fun loginUsesEmailAndPreservesPasswordWhitespace() {
        val (client, request) = backend("""{"access_token":"session-token"}""")
        val session = client.authenticate("   test@example.com   ", " password ", register = false)
        assertEquals("session-token", session.token)
        assertEquals("test@example.com", session.account)
        assertEquals("/bridge/api/v1/auth/login", request().url.path)
        assertEquals("POST", request().requestMethod)
        assertEquals("test@example.com", request().json().getString("email"))
        assertEquals(" password ", request().json().getString("password"))
    }

    @Test
    fun registerUsesUsername() {
        val (client, request) = backend("""{"access_token":"session-token"}""", 201)
        client.authenticate("test-user", "password", register = true)
        assertEquals("/bridge/api/v1/auth/register", request().url.path)
        assertEquals("test-user", request().json().getString("username"))
    }

    @Test
    fun pushConfigurationUsesAccountBearerAndReturnsSeparateIngestBearer() {
        val (client, request) = backend(
            """{"webhook_url":"https://server.example/bridge/ingest","bearer_token":"ingest-token"}""",
        )
        val config = client.fetchPushConfig("session-token")
        assertEquals("https://server.example/bridge/ingest", config.url)
        assertEquals("ingest-token", config.token)
        assertEquals("/bridge/api/v1/push/config", request().url.path)
        assertEquals("GET", request().requestMethod)
        assertEquals("Bearer session-token", request().getRequestProperty("Authorization"))
        assertFalse(request().instanceFollowRedirects)
    }

    @Test
    fun rejectsPushConfigThatReusesAccountTokenOrTargetsOtherOrigin() {
        listOf(
            """{"webhook_url":"https://server.example/ingest","bearer_token":"session-token"}""",
            """{"webhook_url":"https://other.example/ingest","bearer_token":"ingest-token"}""",
            """{"webhook_url":"https://server.example:8443/ingest","bearer_token":"ingest-token"}""",
            """{"webhook_url":"http://server.example/ingest","bearer_token":"ingest-token"}""",
        ).forEach { response ->
            val (client) = backend(response)
            assertThrows(IOException::class.java) { client.fetchPushConfig("session-token") }
        }
    }

    @Test
    fun rejectsNonHttpsCredentialEndpointsAndSurfacesHttpStatus() {
        listOf("http://server.example", "https://user@server.example", "https://server.example?x=y").forEach {
            assertThrows(IllegalArgumentException::class.java) { VitaBridgeBackendClient.normalizeServer(it) }
        }
        val (client) = backend("""{"detail":"private server error"}""", status = 401)
        val error = assertThrows(VitaBridgeBackendClient.HttpError::class.java) {
            client.authenticate("test-user", "password", register = false)
        }
        assertEquals(401, error.status)
        assertEquals("Backend HTTP 401", error.message)
    }

    private fun backend(response: String, status: Int = 200): Pair<VitaBridgeBackendClient, () -> FakeConnection> {
        lateinit var request: FakeConnection
        val client = VitaBridgeBackendClient(" https://server.example/bridge/ ") {
            FakeConnection(it, response, status).also { connection -> request = connection }
        }
        return client to { request }
    }

    private class FakeConnection(url: URL, private val response: String, private val status: Int) :
        HttpURLConnection(url) {
        private val output = ByteArrayOutputStream()

        override fun disconnect() = Unit
        override fun usingProxy() = false
        override fun connect() = Unit
        override fun getResponseCode() = status
        override fun getInputStream() = response.byteInputStream()
        override fun getOutputStream() = output
        fun json() = JSONObject(output.toString(Charsets.UTF_8.name()))
    }
}
