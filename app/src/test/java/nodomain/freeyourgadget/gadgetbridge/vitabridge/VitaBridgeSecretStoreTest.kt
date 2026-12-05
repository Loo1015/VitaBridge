package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.app.Application
import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24], application = Application::class)
class VitaBridgeSecretStoreTest {
    @Test
    fun changingWebhookDestinationClearsItsCursorButKeepsSafState() {
        val context = RuntimeEnvironment.getApplication()
        val prefs = VitaBridgePrefs(context.getSharedPreferences("test-outlets", Context.MODE_PRIVATE))
        prefs.webhookUrl = "https://manual.example/ingest"
        prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, "manual-cursor")
        prefs.setChangesToken(VitaBridgePrefs.SINK_SAF, "file-cursor")

        prefs.enableCloudWebhook("https://server.example/ingest")
        assertTrue(prefs.isCloudWebhook)
        assertTrue(prefs.webhookEnabled)
        assertNull(prefs.getChangesToken(VitaBridgePrefs.SINK_WEBHOOK))
        assertEquals("file-cursor", prefs.getChangesToken(VitaBridgePrefs.SINK_SAF))

        prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, "cloud-cursor")
        prefs.enableCloudWebhook("https://server.example/ingest")
        assertEquals("cloud-cursor", prefs.getChangesToken(VitaBridgePrefs.SINK_WEBHOOK))

        prefs.clearCloudWebhook()
        assertFalse(prefs.isCloudWebhook)
        assertFalse(prefs.webhookEnabled)
        assertEquals("", prefs.webhookUrl)
        assertNull(prefs.getChangesToken(VitaBridgePrefs.SINK_WEBHOOK))
    }

    @Test
    fun cloudPushCredentialsAreScopedToExactUrlAndClearedWithSession() {
        val context = RuntimeEnvironment.getApplication()
        val store = VitaBridgeSecretStore(context, context.getSharedPreferences("test-secrets", Context.MODE_PRIVATE))
        val url = "https://server.example/ingest"
        store.bearerToken = "manual-webhook-token"
        store.saveCloudSession(VitaBridgeCloudSession("https://server.example", "user", "session-token"))
        store.saveCloudPushConfig(VitaBridgeCloudPushConfig(url, "ingest-token"))

        assertEquals("session-token", store.cloudSession()?.token)
        assertEquals("ingest-token", store.cloudPushToken(url))
        assertNull(store.cloudPushToken("https://server.example/other"))
        assertEquals("manual-webhook-token", store.bearerToken)

        store.clearCloudSession()
        assertNull(store.cloudSession())
        assertNull(store.cloudPushToken(url))
        assertEquals("manual-webhook-token", store.bearerToken)
    }
}
