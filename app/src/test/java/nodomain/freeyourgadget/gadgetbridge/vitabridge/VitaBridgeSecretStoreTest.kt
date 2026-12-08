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

    @Test
    fun localMcpKeyVaultPersistsMultipleKeysAndPromotesRemainingOnRevoke() {
        val context = RuntimeEnvironment.getApplication()
        val store = VitaBridgeSecretStore(context, context.getSharedPreferences("test-vault", Context.MODE_PRIVATE))
        store.saveCloudV1Session(
            CloudV1Session(
                server = "https://api.vitabridge.org",
                accountId = "acc_1",
                accessToken = "acc_tok",
                refreshToken = "ref_tok",
                mcpToken = "vb_initial_secret",
                mcpTokenPrefix = "vb_init",
                mcpTokenLabel = "Default",
            ),
        )

        store.saveLocalMcpKey(id = 2, label = "Mac OpenClaw", mcpToken = "vb_mac_secret", mcpTokenPrefix = "vb_mac")
        store.saveLocalMcpKey(id = 3, label = "Claude Code", mcpToken = "vb_cc_secret", mcpTokenPrefix = "vb_cc")

        assertEquals(3, store.listLocalMcpKeys().size)
        assertEquals("vb_cc_secret", store.cloudV1Session()?.mcpToken)
        assertEquals("Claude Code", store.cloudV1Session()?.mcpTokenLabel)

        // Switching back to Mac OpenClaw updates active default without losing others.
        val mac = store.findLocalMcpKey(id = 2, prefix = "vb_mac")!!
        store.selectLocalMcpKey(mac)
        assertEquals("vb_mac_secret", store.cloudV1Session()?.mcpToken)
        assertEquals("Mac OpenClaw", store.cloudV1Session()?.mcpTokenLabel)

        // Revoking active Mac OpenClaw promotes remaining cached key (Claude Code).
        store.removeLocalMcpKey(id = 2, prefix = "vb_mac")
        assertNull(store.findLocalMcpKey(id = 2, prefix = "vb_mac"))
        assertEquals("vb_cc_secret", store.cloudV1Session()?.mcpToken)
        assertEquals("Claude Code", store.cloudV1Session()?.mcpTokenLabel)

        // Syncing from server backfills initial key id/label and prunes keys revoked elsewhere.
        store.syncVaultMetadataFromServer(
            listOf(
                CloudMcpTokenItem(id = 1, label = "Phone Default", tokenPrefix = "vb_init", createdAt = "2026-12-08", lastUsedAt = null),
            ),
        )
        assertEquals(1, store.listLocalMcpKeys().size)
        assertEquals("vb_initial_secret", store.cloudV1Session()?.mcpToken)
        assertEquals("Phone Default", store.cloudV1Session()?.mcpTokenLabel)

        // Revoking last cached key clears both token and prefix honestly (no stale prefix).
        store.removeLocalMcpKey(id = 1, prefix = "vb_init")
        assertTrue(store.listLocalMcpKeys().isEmpty())
        assertNull(store.cloudV1Session()?.mcpToken)
        assertNull(store.cloudV1Session()?.mcpTokenPrefix)
        assertNull(store.cloudV1Session()?.mcpTokenLabel)
    }

    @Test
    fun replaceLocalMcpKeyVaultWipesPreviousKeysOnRotateAll() {
        val context = RuntimeEnvironment.getApplication()
        val store = VitaBridgeSecretStore(context, context.getSharedPreferences("test-vault-rotate", Context.MODE_PRIVATE))
        store.saveCloudV1Session(
            CloudV1Session(
                server = "https://api.vitabridge.org",
                accountId = "acc_2",
                accessToken = "acc_tok",
                refreshToken = "ref_tok",
                mcpToken = "vb_old_1",
                mcpTokenPrefix = "vb_old1",
            ),
        )
        store.saveLocalMcpKey(id = 2, label = "Agent 2", mcpToken = "vb_old_2", mcpTokenPrefix = "vb_old2")
        assertEquals(2, store.listLocalMcpKeys().size)

        store.replaceLocalMcpKeyVault(mcpToken = "vb_rotated_new", mcpTokenPrefix = "vb_rot")
        assertEquals(1, store.listLocalMcpKeys().size)
        assertEquals("vb_rotated_new", store.cloudV1Session()?.mcpToken)
        assertEquals("vb_rot", store.cloudV1Session()?.mcpTokenPrefix)
        assertNull(store.findLocalMcpKey(id = 2, prefix = "vb_old2"))
    }
}
