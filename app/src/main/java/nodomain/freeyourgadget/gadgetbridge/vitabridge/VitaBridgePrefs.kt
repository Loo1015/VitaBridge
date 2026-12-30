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

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.StringRes
import androidx.annotation.VisibleForTesting
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.util.gson.GsonSerialized
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.SavedTodayPlan
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodayLayoutEngine.TodayCardId
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeTodaySnapshotLoader
import org.slf4j.LoggerFactory
import org.json.JSONObject
import java.io.IOException
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.util.Locale
import java.util.UUID

private fun List<String>.toCardIds(): List<TodayCardId> =
    mapNotNull { runCatching { TodayCardId.valueOf(it) }.getOrNull() }

/** Heart-rate day-view smoothing presets: deadband width in bpm around the local baseline. */
enum class HrDeadbandPreset(
    val bpm: Double,
    val label: String,
    @StringRes val labelRes: Int,
) {
    FINE(1.0, "Fine", R.string.vb_r2_hc_hr_deadband_fine),
    STANDARD(3.0, "Standard", R.string.vb_r2_hc_hr_deadband_standard),
    SMOOTH(5.0, "Smooth", R.string.vb_r2_hc_hr_deadband_smooth);

    fun label(context: Context): String = context.getString(labelRes)
}

/**
 * Stores Webhook secrets and the cloud account session. Cloud secrets require encryption.
 */
@Suppress("DEPRECATION")
class VitaBridgeSecretStore(
    private val context: Context,
    preferencesOverride: SharedPreferences? = null
) {
    private val appContext: Context = context.applicationContext ?: context
    private val hasPreferencesOverride: Boolean = preferencesOverride != null
    private val overrideV1SessionLock = Any()
    @Volatile
    private var overrideV1SessionBox: CachedV1Session? = null

    private val preferences: SharedPreferences by lazy {
        preferencesOverride ?: cacheFor(appContext).getOrCreateHubPrefs(::createEncryptedPreferences)
    }
    // Cloud credentials must fail closed even on devices using the legacy Webhook fallback.
    private val cloudPreferences: SharedPreferences by lazy {
        preferencesOverride ?: cacheFor(appContext).getOrCreateCloudPrefs { ctx ->
            encryptedPreferences(ctx, CLOUD_FILE_NAME)
        }
    }

    internal fun cloudSession(): VitaBridgeCloudSession? {
        val snapshot = cloudPreferences.all
        val account = snapshot[KEY_CLOUD_ACCOUNT] as? String ?: return null
        val token = snapshot[KEY_CLOUD_TOKEN] as? String ?: return null
        val server = snapshot[KEY_CLOUD_SERVER] as? String ?: return null
        return VitaBridgeCloudSession(server, account, token)
    }

    internal fun saveCloudSession(session: VitaBridgeCloudSession) {
        if (!cloudPreferences.edit()
                .putString(KEY_CLOUD_SERVER, session.server)
                .putString(KEY_CLOUD_ACCOUNT, session.account)
                .putString(KEY_CLOUD_TOKEN, session.token)
                .remove(KEY_CLOUD_PUSH_URL)
                .remove(KEY_CLOUD_PUSH_TOKEN)
                .commit()
        ) throw IOException("Could not save cloud session")
    }

    internal fun clearCloudSession() {
        if (!cloudPreferences.edit()
                .remove(KEY_CLOUD_SERVER)
                .remove(KEY_CLOUD_ACCOUNT)
                .remove(KEY_CLOUD_TOKEN)
                .remove(KEY_CLOUD_PUSH_URL)
                .remove(KEY_CLOUD_PUSH_TOKEN)
                .commit()
        ) throw IOException("Could not clear cloud session")
    }

    internal fun saveCloudPushConfig(config: VitaBridgeCloudPushConfig) {
        if (!cloudPreferences.edit().putString(KEY_CLOUD_PUSH_URL, config.url)
                .putString(KEY_CLOUD_PUSH_TOKEN, config.token).commit()
        ) throw IOException("Could not save cloud push credentials")
    }

    internal fun cloudPushToken(url: String): String? {
        val snapshot = cloudPreferences.all
        return if (snapshot[KEY_CLOUD_PUSH_URL] == url) snapshot[KEY_CLOUD_PUSH_TOKEN] as? String else null
    }

    fun cloudV1Session(): CloudV1Session? {
        getCachedV1SessionBox()?.let { return it.session }
        return synchronized(v1SessionLock()) {
            getCachedV1SessionBox()?.let { return it.session }
            val loaded = readCloudV1SessionFromPrefs()
            setCachedV1SessionBox(CachedV1Session(loaded))
            loaded
        }
    }

    private fun readCloudV1SessionFromPrefs(): CloudV1Session? {
        val snapshot = cloudPreferences.all
        val server = snapshot[KEY_V1_SERVER] as? String ?: return null
        val accountId = snapshot[KEY_V1_ACCOUNT_ID] as? String ?: return null
        val access = snapshot[KEY_V1_ACCESS_TOKEN] as? String ?: return null
        val refresh = snapshot[KEY_V1_REFRESH_TOKEN] as? String ?: return null
        val emailMasked = snapshot[KEY_V1_EMAIL_MASKED] as? String
        val emailFull = snapshot[KEY_V1_EMAIL_FULL] as? String
        val authMode = (snapshot[KEY_V1_AUTH_MODE] as? String)?.takeIf { it.isNotBlank() }
            ?: if (!emailFull.isNullOrBlank() || !emailMasked.isNullOrBlank()) {
                CloudV1Session.AUTH_MODE_EMAIL
            } else {
                CloudV1Session.AUTH_MODE_ANONYMOUS
            }
        return CloudV1Session(
            server = server,
            accountId = accountId,
            accessToken = access,
            refreshToken = refresh,
            mcpToken = snapshot[KEY_V1_MCP_TOKEN] as? String,
            mcpTokenPrefix = snapshot[KEY_V1_MCP_PREFIX] as? String,
            recoveryCode = snapshot[KEY_V1_RECOVERY_CODE] as? String,
            emailMasked = emailMasked,
            emailFull = emailFull,
            authMode = authMode,
            retentionDays = (snapshot[KEY_V1_RETENTION_DAYS] as? Int) ?: 30,
            backfillRetentionDays = (snapshot[KEY_V1_BACKFILL_RETENTION_DAYS] as? Int) ?: 7,
            encryptionEnabled = (snapshot[KEY_V1_ENCRYPTION_ENABLED] as? Boolean) ?: false,
            mcpTokenLabel = (snapshot[KEY_V1_MCP_LABEL] as? String)?.takeIf { it.isNotBlank() },
        )
    }

    private fun v1SessionLock(): Any =
        if (hasPreferencesOverride) overrideV1SessionLock else cacheFor(appContext).v1SessionLock

    private fun getCachedV1SessionBox(): CachedV1Session? =
        if (hasPreferencesOverride) overrideV1SessionBox else cacheFor(appContext).v1SessionBox

    private fun setCachedV1SessionBox(box: CachedV1Session) {
        if (hasPreferencesOverride) {
            overrideV1SessionBox = box
        } else {
            cacheFor(appContext).v1SessionBox = box
        }
    }

    private fun updateCachedV1SessionLocked(transform: (CloudV1Session) -> CloudV1Session) {
        val current = getCachedV1SessionBox()?.session ?: return
        setCachedV1SessionBox(CachedV1Session(transform(current)))
    }

    private fun normalizeV1Session(session: CloudV1Session): CloudV1Session {
        val normalizedAuthMode = session.authMode.takeIf { it.isNotBlank() }
            ?: if (!session.emailFull.isNullOrBlank() || !session.emailMasked.isNullOrBlank()) {
                CloudV1Session.AUTH_MODE_EMAIL
            } else {
                CloudV1Session.AUTH_MODE_ANONYMOUS
            }
        return session.copy(
            authMode = normalizedAuthMode,
            mcpTokenLabel = session.mcpTokenLabel?.takeIf { it.isNotBlank() },
        )
    }

    fun saveCloudV1Session(session: CloudV1Session) = synchronized(v1SessionLock()) {
        val editor = cloudPreferences.edit()
            .putString(KEY_V1_SERVER, session.server)
            .putString(KEY_V1_ACCOUNT_ID, session.accountId)
            .putString(KEY_V1_ACCESS_TOKEN, session.accessToken)
            .putString(KEY_V1_REFRESH_TOKEN, session.refreshToken)
            .putInt(KEY_V1_RETENTION_DAYS, session.retentionDays)
            .putInt(KEY_V1_BACKFILL_RETENTION_DAYS, session.backfillRetentionDays)
            .putBoolean(KEY_V1_ENCRYPTION_ENABLED, session.encryptionEnabled)
        if (session.mcpToken != null) editor.putString(KEY_V1_MCP_TOKEN, session.mcpToken) else editor.remove(KEY_V1_MCP_TOKEN)
        if (session.mcpTokenPrefix != null) editor.putString(KEY_V1_MCP_PREFIX, session.mcpTokenPrefix) else editor.remove(KEY_V1_MCP_PREFIX)
        if (!session.mcpTokenLabel.isNullOrBlank()) editor.putString(KEY_V1_MCP_LABEL, session.mcpTokenLabel) else editor.remove(KEY_V1_MCP_LABEL)
        val initialVault = if (!session.mcpToken.isNullOrBlank() && !session.mcpTokenPrefix.isNullOrBlank()) {
            listOf(
                LocalMcpKeyEntry(
                    id = null,
                    label = session.mcpTokenLabel.orEmpty(),
                    prefix = session.mcpTokenPrefix,
                    token = session.mcpToken,
                ),
            )
        } else {
            emptyList()
        }
        editor.putString(KEY_V1_MCP_KEY_VAULT, encodeLocalMcpKeyVault(initialVault))
        if (session.recoveryCode != null) editor.putString(KEY_V1_RECOVERY_CODE, session.recoveryCode) else editor.remove(KEY_V1_RECOVERY_CODE)
        if (session.emailMasked != null) editor.putString(KEY_V1_EMAIL_MASKED, session.emailMasked) else editor.remove(KEY_V1_EMAIL_MASKED)
        editor.putString(KEY_V1_EMAIL_FULL, session.emailFull)
        editor.putString(KEY_V1_AUTH_MODE, session.authMode)
        if (!editor.commit()) throw IOException("Could not save cloud v1 session")
        setCachedV1SessionBox(CachedV1Session(normalizeV1Session(session)))
    }

    fun updateCloudV1Tokens(accessToken: String, refreshToken: String) = synchronized(v1SessionLock()) {
        if (!cloudPreferences.edit()
                .putString(KEY_V1_ACCESS_TOKEN, accessToken)
                .putString(KEY_V1_REFRESH_TOKEN, refreshToken)
                .commit()
        ) throw IOException("Could not update cloud v1 tokens")
        updateCachedV1SessionLocked { it.copy(accessToken = accessToken, refreshToken = refreshToken) }
    }

    fun listLocalMcpKeys(): List<LocalMcpKeyEntry> {
        val raw = cloudPreferences.getString(KEY_V1_MCP_KEY_VAULT, null)
        val parsed = decodeLocalMcpKeyVault(raw)
        if (parsed.isNotEmpty() || raw != null) return parsed
        val legacyToken = cloudPreferences.getString(KEY_V1_MCP_TOKEN, null)?.takeIf { it.isNotBlank() } ?: return emptyList()
        val legacyPrefix = cloudPreferences.getString(KEY_V1_MCP_PREFIX, null)?.takeIf { it.isNotBlank() } ?: return emptyList()
        val legacyLabel = cloudPreferences.getString(KEY_V1_MCP_LABEL, null).orEmpty()
        return listOf(LocalMcpKeyEntry(id = null, label = legacyLabel, prefix = legacyPrefix, token = legacyToken))
    }

    fun findLocalMcpKey(id: Int?, prefix: String?): LocalMcpKeyEntry? {
        val entries = listLocalMcpKeys()
        if (id != null) {
            entries.firstOrNull { it.id == id }?.let { return it }
        }
        if (!prefix.isNullOrBlank()) {
            entries.firstOrNull { it.prefix == prefix }?.let { return it }
        }
        return null
    }

    fun saveLocalMcpKey(
        id: Int?,
        label: String,
        mcpToken: String,
        mcpTokenPrefix: String,
        makeDefault: Boolean = true,
    ) = synchronized(v1SessionLock()) {
        val cleanLabel = label.trim()
        val updated = listLocalMcpKeys()
            .filterNot { (id != null && it.id == id) || it.prefix == mcpTokenPrefix } +
            LocalMcpKeyEntry(id = id, label = cleanLabel, prefix = mcpTokenPrefix, token = mcpToken)
        val editor = cloudPreferences.edit()
            .putString(KEY_V1_MCP_KEY_VAULT, encodeLocalMcpKeyVault(updated))
        if (makeDefault) {
            editor.putString(KEY_V1_MCP_TOKEN, mcpToken)
            editor.putString(KEY_V1_MCP_PREFIX, mcpTokenPrefix)
            if (cleanLabel.isNotEmpty()) editor.putString(KEY_V1_MCP_LABEL, cleanLabel) else editor.remove(KEY_V1_MCP_LABEL)
        }
        if (!editor.commit()) throw IOException("Could not save local MCP key")
        if (makeDefault) {
            updateCachedV1SessionLocked {
                it.copy(
                    mcpToken = mcpToken,
                    mcpTokenPrefix = mcpTokenPrefix,
                    mcpTokenLabel = cleanLabel.takeIf { labelText -> labelText.isNotEmpty() },
                )
            }
        }
    }

    fun selectLocalMcpKey(entry: LocalMcpKeyEntry, labelOverride: String? = null) = synchronized(v1SessionLock()) {
        val effectiveLabel = labelOverride?.trim()?.takeIf { it.isNotEmpty() } ?: entry.label.trim()
        val updated = listLocalMcpKeys().map { existing ->
            val same = (entry.id != null && existing.id == entry.id) || existing.prefix == entry.prefix
            if (same) existing.copy(id = entry.id ?: existing.id, label = effectiveLabel) else existing
        }
        val editor = cloudPreferences.edit()
            .putString(KEY_V1_MCP_KEY_VAULT, encodeLocalMcpKeyVault(updated))
            .putString(KEY_V1_MCP_TOKEN, entry.token)
            .putString(KEY_V1_MCP_PREFIX, entry.prefix)
        if (effectiveLabel.isNotEmpty()) editor.putString(KEY_V1_MCP_LABEL, effectiveLabel) else editor.remove(KEY_V1_MCP_LABEL)
        if (!editor.commit()) throw IOException("Could not select local MCP key")
        updateCachedV1SessionLocked {
            it.copy(
                mcpToken = entry.token,
                mcpTokenPrefix = entry.prefix,
                mcpTokenLabel = effectiveLabel.takeIf { labelText -> labelText.isNotEmpty() },
            )
        }
    }

    fun syncVaultMetadataFromServer(serverItems: List<CloudMcpTokenItem>) = synchronized(v1SessionLock()) {
        val existing = listLocalMcpKeys()
        val byId = serverItems.associateBy { it.id }
        val byPrefix = serverItems.associateBy { it.tokenPrefix }
        val synced = existing.mapNotNull { entry ->
            val match = entry.id?.let { byId[it] } ?: byPrefix[entry.prefix] ?: return@mapNotNull null
            entry.copy(id = match.id, label = match.label)
        }
        val currentPrefix = cloudPreferences.getString(KEY_V1_MCP_PREFIX, null)
        val currentToken = cloudPreferences.getString(KEY_V1_MCP_TOKEN, null)
        val activeEntry = synced.firstOrNull { it.prefix == currentPrefix }
            ?: if (currentToken.isNullOrBlank()) synced.lastOrNull() else synced.lastOrNull()
        val editor = cloudPreferences.edit()
            .putString(KEY_V1_MCP_KEY_VAULT, encodeLocalMcpKeyVault(synced))
        if (activeEntry != null) {
            editor.putString(KEY_V1_MCP_TOKEN, activeEntry.token)
            editor.putString(KEY_V1_MCP_PREFIX, activeEntry.prefix)
            if (activeEntry.label.isNotBlank()) editor.putString(KEY_V1_MCP_LABEL, activeEntry.label) else editor.remove(KEY_V1_MCP_LABEL)
        } else {
            editor.remove(KEY_V1_MCP_TOKEN)
            editor.remove(KEY_V1_MCP_PREFIX)
            editor.remove(KEY_V1_MCP_LABEL)
        }
        if (editor.commit()) {
            updateCachedV1SessionLocked {
                if (activeEntry != null) {
                    it.copy(
                        mcpToken = activeEntry.token,
                        mcpTokenPrefix = activeEntry.prefix,
                        mcpTokenLabel = activeEntry.label.takeIf { labelText -> labelText.isNotBlank() },
                    )
                } else {
                    it.copy(mcpToken = null, mcpTokenPrefix = null, mcpTokenLabel = null)
                }
            }
        }
    }

    fun removeLocalMcpKey(id: Int?, prefix: String) = synchronized(v1SessionLock()) {
        val remaining = listLocalMcpKeys().filterNot {
            (id != null && it.id == id) || it.prefix == prefix
        }
        val currentPrefix = cloudPreferences.getString(KEY_V1_MCP_PREFIX, null)
        val editor = cloudPreferences.edit()
            .putString(KEY_V1_MCP_KEY_VAULT, encodeLocalMcpKeyVault(remaining))
        val promoted = if (currentPrefix == prefix) remaining.lastOrNull() else null
        if (currentPrefix == prefix) {
            if (promoted != null) {
                editor.putString(KEY_V1_MCP_TOKEN, promoted.token)
                editor.putString(KEY_V1_MCP_PREFIX, promoted.prefix)
                if (promoted.label.isNotBlank()) editor.putString(KEY_V1_MCP_LABEL, promoted.label) else editor.remove(KEY_V1_MCP_LABEL)
            } else {
                editor.remove(KEY_V1_MCP_TOKEN)
                editor.remove(KEY_V1_MCP_PREFIX)
                editor.remove(KEY_V1_MCP_LABEL)
            }
        }
        if (editor.commit() && currentPrefix == prefix) {
            updateCachedV1SessionLocked {
                if (promoted != null) {
                    it.copy(
                        mcpToken = promoted.token,
                        mcpTokenPrefix = promoted.prefix,
                        mcpTokenLabel = promoted.label.takeIf { labelText -> labelText.isNotBlank() },
                    )
                } else {
                    it.copy(mcpToken = null, mcpTokenPrefix = null, mcpTokenLabel = null)
                }
            }
        }
    }

    fun replaceLocalMcpKeyVault(mcpToken: String, mcpTokenPrefix: String, label: String? = null) = synchronized(v1SessionLock()) {
        val cleanLabel = label?.trim().orEmpty()
        val fresh = listOf(LocalMcpKeyEntry(id = null, label = cleanLabel, prefix = mcpTokenPrefix, token = mcpToken))
        val editor = cloudPreferences.edit()
            .putString(KEY_V1_MCP_KEY_VAULT, encodeLocalMcpKeyVault(fresh))
            .putString(KEY_V1_MCP_TOKEN, mcpToken)
            .putString(KEY_V1_MCP_PREFIX, mcpTokenPrefix)
        if (cleanLabel.isNotEmpty()) editor.putString(KEY_V1_MCP_LABEL, cleanLabel) else editor.remove(KEY_V1_MCP_LABEL)
        if (!editor.commit()) throw IOException("Could not replace local MCP key vault")
        updateCachedV1SessionLocked {
            it.copy(
                mcpToken = mcpToken,
                mcpTokenPrefix = mcpTokenPrefix,
                mcpTokenLabel = cleanLabel.takeIf { labelText -> labelText.isNotEmpty() },
            )
        }
    }

    fun updateCloudV1McpToken(mcpToken: String, mcpTokenPrefix: String) {
        saveLocalMcpKey(id = null, label = "", mcpToken = mcpToken, mcpTokenPrefix = mcpTokenPrefix, makeDefault = true)
    }

    fun clearCloudV1McpTokenIfPrefixMatches(revokedPrefix: String, nextActivePrefix: String?) = synchronized(v1SessionLock()) {
        val remaining = listLocalMcpKeys().filterNot { it.prefix == revokedPrefix }
        val currentPrefix = cloudPreferences.getString(KEY_V1_MCP_PREFIX, null)
        if (currentPrefix != revokedPrefix) return@synchronized
        val editor = cloudPreferences.edit()
            .putString(KEY_V1_MCP_KEY_VAULT, encodeLocalMcpKeyVault(remaining))
            .remove(KEY_V1_MCP_TOKEN)
            .remove(KEY_V1_MCP_LABEL)
        if (!nextActivePrefix.isNullOrBlank()) {
            editor.putString(KEY_V1_MCP_PREFIX, nextActivePrefix)
        } else {
            editor.remove(KEY_V1_MCP_PREFIX)
        }
        if (editor.commit()) {
            updateCachedV1SessionLocked {
                it.copy(
                    mcpToken = null,
                    mcpTokenLabel = null,
                    mcpTokenPrefix = nextActivePrefix?.takeIf { p -> p.isNotBlank() },
                )
            }
        }
    }

    fun updateCloudV1ServerPolicy(retentionDays: Int, backfillRetentionDays: Int, encryptionEnabled: Boolean) = synchronized(v1SessionLock()) {
        cloudPreferences.edit()
            .putInt(KEY_V1_RETENTION_DAYS, retentionDays)
            .putInt(KEY_V1_BACKFILL_RETENTION_DAYS, backfillRetentionDays)
            .putBoolean(KEY_V1_ENCRYPTION_ENABLED, encryptionEnabled)
            .apply()
        updateCachedV1SessionLocked {
            it.copy(
                retentionDays = retentionDays,
                backfillRetentionDays = backfillRetentionDays,
                encryptionEnabled = encryptionEnabled,
            )
        }
    }

    fun clearCloudV1Session() = synchronized(v1SessionLock()) {
        if (!cloudPreferences.edit()
                .remove(KEY_V1_SERVER)
                .remove(KEY_V1_ACCOUNT_ID)
                .remove(KEY_V1_ACCESS_TOKEN)
                .remove(KEY_V1_REFRESH_TOKEN)
                .remove(KEY_V1_MCP_TOKEN)
                .remove(KEY_V1_MCP_PREFIX)
                .remove(KEY_V1_MCP_LABEL)
                .remove(KEY_V1_MCP_KEY_VAULT)
                .remove(KEY_V1_RECOVERY_CODE)
                .remove(KEY_V1_EMAIL_MASKED)
                .remove(KEY_V1_EMAIL_FULL)
                .remove(KEY_V1_AUTH_MODE)
                .remove(KEY_V1_RETENTION_DAYS)
                .remove(KEY_V1_BACKFILL_RETENTION_DAYS)
                .remove(KEY_V1_ENCRYPTION_ENABLED)
                .commit()
        ) throw IOException("Could not clear cloud v1 session")
        setCachedV1SessionBox(CachedV1Session(null))
    }

    var bearerToken: String
        get() = preferences.getString(KEY_BEARER_TOKEN, "").orEmpty()
        set(value) {
            preferences.edit { putString(KEY_BEARER_TOKEN, value.trim()) }
        }

    var hmacSecret: String
        get() = preferences.getString(KEY_HMAC_SECRET, "").orEmpty()
        set(value) {
            preferences.edit { putString(KEY_HMAC_SECRET, value.trim()) }
        }

    private fun createEncryptedPreferences(context: Context): SharedPreferences {
        return try {
            encryptedPreferences(context, FILE_NAME)
        } catch (e: Exception) {
            LOG.warn("EncryptedSharedPreferences unavailable, falling back to private prefs", e)
            context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)
        }
    }

    private fun encryptedPreferences(context: Context, fileName: String): SharedPreferences =
        encryptedPrefsFactory?.invoke(context, fileName) ?: EncryptedSharedPreferences.create(
            context,
            fileName,
            MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )

    private class CachedV1Session(@JvmField val session: CloudV1Session?)

    private class AppSecretCache(val appContext: Context) {
        val hubLock = Any()
        @Volatile
        var hubPrefs: SharedPreferences? = null

        val cloudLock = Any()
        @Volatile
        var cloudPrefs: SharedPreferences? = null

        val v1SessionLock = Any()
        @Volatile
        var v1SessionBox: CachedV1Session? = null

        fun getOrCreateHubPrefs(factory: (Context) -> SharedPreferences): SharedPreferences {
            hubPrefs?.let { return it }
            return synchronized(hubLock) {
                hubPrefs ?: factory(appContext).also { hubPrefs = it }
            }
        }

        fun getOrCreateCloudPrefs(factory: (Context) -> SharedPreferences): SharedPreferences {
            cloudPrefs?.let { return it }
            return synchronized(cloudLock) {
                cloudPrefs ?: factory(appContext).also { cloudPrefs = it }
            }
        }
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeSecretStore::class.java)
        private const val FILE_NAME = "vitabridge_hub_secrets"
        private const val CLOUD_FILE_NAME = "vitabridge_cloud_secrets"
        private val cacheLock = Any()
        @Volatile
        private var processCache: AppSecretCache? = null

        @VisibleForTesting
        internal var encryptedPrefsFactory: ((Context, String) -> SharedPreferences)? = null

        @VisibleForTesting
        internal fun clearCacheForTesting() {
            synchronized(cacheLock) {
                processCache = null
            }
        }

        private fun cacheFor(appContext: Context): AppSecretCache {
            val existing = processCache
            if (existing != null && existing.appContext === appContext) {
                return existing
            }
            return synchronized(cacheLock) {
                val current = processCache
                if (current != null && current.appContext === appContext) {
                    current
                } else {
                    AppSecretCache(appContext).also { processCache = it }
                }
            }
        }
        private const val KEY_BEARER_TOKEN = "webhook_bearer_token"
        private const val KEY_HMAC_SECRET = "webhook_hmac_secret"
        private const val KEY_CLOUD_SERVER = "cloud_server"
        private const val KEY_CLOUD_ACCOUNT = "cloud_account"
        private const val KEY_CLOUD_TOKEN = "cloud_token"
        private const val KEY_CLOUD_PUSH_URL = "cloud_push_url"
        private const val KEY_CLOUD_PUSH_TOKEN = "cloud_push_token"
        private const val KEY_V1_SERVER = "v1_server"
        private const val KEY_V1_ACCOUNT_ID = "v1_account_id"
        private const val KEY_V1_ACCESS_TOKEN = "v1_access_token"
        private const val KEY_V1_REFRESH_TOKEN = "v1_refresh_token"
        private const val KEY_V1_MCP_TOKEN = "v1_mcp_token"
        private const val KEY_V1_MCP_PREFIX = "v1_mcp_prefix"
        private const val KEY_V1_MCP_LABEL = "v1_mcp_label"
        private const val KEY_V1_MCP_KEY_VAULT = "v1_mcp_key_vault"
        private const val KEY_V1_RECOVERY_CODE = "v1_recovery_code"
        private const val KEY_V1_EMAIL_MASKED = "v1_email_masked"
        private const val KEY_V1_EMAIL_FULL = "cloud_v1_email_full"
        private const val KEY_V1_AUTH_MODE = "v1_auth_mode"
        private const val KEY_V1_RETENTION_DAYS = "v1_retention_days"
        private const val KEY_V1_BACKFILL_RETENTION_DAYS = "v1_backfill_retention_days"
        private const val KEY_V1_ENCRYPTION_ENABLED = "v1_encryption_enabled"

        internal fun encodeLocalMcpKeyVault(entries: List<LocalMcpKeyEntry>): String {
            val arr = org.json.JSONArray()
            for (entry in entries) {
                val obj = org.json.JSONObject()
                    .put("label", entry.label)
                    .put("prefix", entry.prefix)
                    .put("token", entry.token)
                if (entry.id != null) obj.put("id", entry.id)
                arr.put(obj)
            }
            return arr.toString()
        }

        internal fun decodeLocalMcpKeyVault(raw: String?): List<LocalMcpKeyEntry> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = org.json.JSONArray(raw)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val prefix = obj.optString("prefix", "").trim()
                        val token = obj.optString("token", "").trim()
                        if (prefix.isEmpty() || token.isEmpty()) continue
                        val id = if (obj.has("id") && !obj.isNull("id")) obj.optInt("id") else null
                        val label = obj.optString("label", "").trim()
                        add(LocalMcpKeyEntry(id = id, label = label, prefix = prefix, token = token))
                    }
                }
            }.getOrDefault(emptyList())
        }
    }
}

data class LocalMcpKeyEntry(
    val id: Int? = null,
    val label: String = "",
    val prefix: String,
    val token: String,
)

/**
 * SharedPreferences wrapper for VitaBridge Webhook + SAF sync settings and per-sink cursors.
 */
class VitaBridgePrefs @JvmOverloads constructor(
    private val prefs: SharedPreferences,
    private val appContext: Context? = null,
) {
    constructor(context: Context) : this(
        PreferenceManager.getDefaultSharedPreferences(context),
        VitaBridgeTodaySnapshotLoader.localizedAppContext(context),
    )

    var webhookEnabled: Boolean
        get() = prefs.getBoolean(PREF_WEBHOOK_ENABLED, false)
        set(value) = prefs.edit { putBoolean(PREF_WEBHOOK_ENABLED, value) }

    var webhookUrl: String
        get() = prefs.getString(PREF_WEBHOOK_URL, "").orEmpty().trim()
        set(value) = prefs.edit { putString(PREF_WEBHOOK_URL, value.trim()) }

    var cloudServer: String
        get() = prefs.getString(KEY_CLOUD_SERVER_PREF, "").orEmpty().trim().ifEmpty { DEFAULT_CLOUD_SERVER }
        set(value) {
            val cleaned = value.trim()
            prefs.edit {
                if (cleaned.isEmpty() || cleaned == DEFAULT_CLOUD_SERVER) {
                    remove(KEY_CLOUD_SERVER_PREF)
                } else {
                    putString(KEY_CLOUD_SERVER_PREF, cleaned)
                }
            }
        }

    val isCloudServerCustomized: Boolean
        get() = prefs.getString(KEY_CLOUD_SERVER_PREF, "").orEmpty().trim()
            .let { it.isNotEmpty() && it != DEFAULT_CLOUD_SERVER }

    var cloudEnabled: Boolean
        get() = prefs.getBoolean(PREF_CLOUD_ENABLED, false)
        set(value) = prefs.edit { putBoolean(PREF_CLOUD_ENABLED, value) }

    var cloudIntervalMinutes: Int
        get() = prefs.getString(PREF_CLOUD_INTERVAL_MINUTES, "30")?.toIntOrNull()?.coerceAtLeast(15) ?: 30
        set(value) = prefs.edit { putString(PREF_CLOUD_INTERVAL_MINUTES, value.coerceAtLeast(15).toString()) }

    /** Privacy-first opt-in: disabled by default; when false, strips personal free-text `notes` while keeping structured `strength_exercises`. */
    var cloudSyncWorkoutNotes: Boolean
        get() = prefs.getBoolean(PREF_CLOUD_SYNC_WORKOUT_NOTES, false)
        set(value) = prefs.edit { putBoolean(PREF_CLOUD_SYNC_WORKOUT_NOTES, value) }

    /** Privacy-first opt-in: disabled by default; when true, uploads simplified GPS `route_points` (<=300 pts) on `exercise_session`. */
    var cloudSyncWorkoutRoutes: Boolean
        get() = prefs.getBoolean(PREF_CLOUD_SYNC_WORKOUT_ROUTES, false)
        set(value) = prefs.edit { putBoolean(PREF_CLOUD_SYNC_WORKOUT_ROUTES, value) }

    /** Enabled by default: when GPS route upload is on, trims the first & last 200 m to conceal start/end locations. */
    var cloudHideRouteEndpoints: Boolean
        get() = prefs.getBoolean(PREF_CLOUD_HIDE_ROUTE_ENDPOINTS, true)
        set(value) = prefs.edit { putBoolean(PREF_CLOUD_HIDE_ROUTE_ENDPOINTS, value) }

    // Use a revision instead of a boolean so an in-flight sync cannot clear a newer edit.
    internal val cloudBodyCalibrationResyncRevision: String?
        get() = prefs.getString(KEY_CLOUD_BODY_CALIBRATION_RESYNC, null)

    internal fun markCloudBodyCalibrationResync() = synchronized(calibrationLock) {
        prefs.edit(commit = true) { putString(KEY_CLOUD_BODY_CALIBRATION_RESYNC, UUID.randomUUID().toString()) }
    }

    internal fun finishCloudBodyCalibrationResync(revision: String?, outcome: DeliveryOutcome) {
        if (revision == null || (outcome !is DeliveryOutcome.Success && outcome !is DeliveryOutcome.Skipped)) return
        synchronized(calibrationLock) {
            if (cloudBodyCalibrationResyncRevision == revision) {
                prefs.edit { remove(KEY_CLOUD_BODY_CALIBRATION_RESYNC) }
            }
        }
    }

    internal fun recentCloudBackfillDates(session: CloudV1Session, now: Instant): Set<LocalDate> {
        val uploads = cloudBackfillUploads(session)
        val cutoff = now.minus(Duration.ofDays(session.backfillRetentionDays.toLong())).toEpochMilli()
        return uploads.keys().asSequence()
            .filter { uploads.optLong(it) >= cutoff }
            .map(LocalDate::parse)
            .toSet()
    }

    internal fun recordCloudBackfillDates(session: CloudV1Session, dates: Set<String>, now: Instant) {
        if (dates.isEmpty()) return
        val uploads = cloudBackfillUploads(session)
        val cutoff = now.minus(Duration.ofDays(session.backfillRetentionDays.toLong())).toEpochMilli()
        val keys = uploads.keys()
        while (keys.hasNext()) {
            if (uploads.optLong(keys.next()) < cutoff) keys.remove()
        }
        dates.forEach { uploads.put(it, now.toEpochMilli()) }
        val state = JSONObject()
            .put("server", session.server)
            .put("account", session.accountId)
            .put("dates", uploads)
        prefs.edit { putString(KEY_CLOUD_BF_DATES, state.toString()) }
    }

    private fun cloudBackfillUploads(session: CloudV1Session): JSONObject {
        val state = prefs.getString(KEY_CLOUD_BF_DATES, null)
            ?.let { runCatching { JSONObject(it) }.getOrNull() }
        return if (state != null && state.optString("server") == session.server && state.optString("account") == session.accountId) {
            state.optJSONObject("dates") ?: JSONObject()
        } else {
            JSONObject()
        }
    }

    internal fun clearCloudHistorySyncState() {
        setChangesToken(SINK_CLOUD, null)
        clearSyncStatus(SINK_CLOUD)
        clearCloudBackfillCheckpoint()
        prefs.edit { remove(KEY_CLOUD_BF_DATES) }
    }

    var cloudBackfillResumeRange: String
        get() = prefs.getString(KEY_CLOUD_BF_RANGE, "").orEmpty()
        set(value) = prefs.edit {
            if (value.isBlank()) remove(KEY_CLOUD_BF_RANGE) else putString(KEY_CLOUD_BF_RANGE, value)
        }

    var cloudBackfillResumeCursorDate: String
        get() = prefs.getString(KEY_CLOUD_BF_CURSOR_DATE, "").orEmpty()
        set(value) = prefs.edit {
            if (value.isBlank()) remove(KEY_CLOUD_BF_CURSOR_DATE) else putString(KEY_CLOUD_BF_CURSOR_DATE, value)
        }

    var cloudBackfillResumeUploaded: Int
        get() = prefs.getInt(KEY_CLOUD_BF_UPLOADED, 0).coerceAtLeast(0)
        set(value) = prefs.edit { putInt(KEY_CLOUD_BF_UPLOADED, value.coerceAtLeast(0)) }

    var cloudBackfillResumeTotal: Int
        get() = prefs.getInt(KEY_CLOUD_BF_TOTAL, 0).coerceAtLeast(0)
        set(value) = prefs.edit { putInt(KEY_CLOUD_BF_TOTAL, value.coerceAtLeast(0)) }

    var cloudBackfillResumeEarliestDate: String
        get() = prefs.getString(KEY_CLOUD_BF_EARLIEST_DATE, "").orEmpty()
        set(value) = prefs.edit {
            if (value.isBlank()) remove(KEY_CLOUD_BF_EARLIEST_DATE) else putString(KEY_CLOUD_BF_EARLIEST_DATE, value)
        }

    fun clearCloudBackfillCheckpoint() {
        prefs.edit {
            remove(KEY_CLOUD_BF_RANGE)
            remove(KEY_CLOUD_BF_CURSOR_DATE)
            remove(KEY_CLOUD_BF_UPLOADED)
            remove(KEY_CLOUD_BF_TOTAL)
            remove(KEY_CLOUD_BF_EARLIEST_DATE)
        }
    }

    fun clearCloudSinkState() {
        prefs.edit {
            putBoolean(PREF_CLOUD_ENABLED, false)
            remove("$KEY_CHANGES_TOKEN_PREFIX$SINK_CLOUD")
        }
        clearCloudBackfillCheckpoint()
    }

    internal val isCloudWebhook: Boolean
        get() = prefs.getBoolean(KEY_CLOUD_WEBHOOK, false)

    internal fun enableCloudWebhook(url: String) {
        val destinationChanged = webhookUrl != url || !isCloudWebhook
        prefs.edit {
            putBoolean(KEY_CLOUD_WEBHOOK, true)
            putString(PREF_WEBHOOK_URL, url)
            putBoolean(PREF_WEBHOOK_ENABLED, true)
            if (destinationChanged) remove("$KEY_CHANGES_TOKEN_PREFIX$SINK_WEBHOOK")
        }
    }

    internal fun clearCloudWebhook() {
        if (!isCloudWebhook) return
        prefs.edit {
            remove(KEY_CLOUD_WEBHOOK)
            remove(PREF_WEBHOOK_URL)
            putBoolean(PREF_WEBHOOK_ENABLED, false)
            remove("$KEY_CHANGES_TOKEN_PREFIX$SINK_WEBHOOK")
        }
    }

    var webhookIntervalMinutes: Int
        get() = prefs.getString(PREF_WEBHOOK_INTERVAL_MINUTES, "60")?.toIntOrNull()?.coerceAtLeast(15) ?: 60
        set(value) = prefs.edit { putString(PREF_WEBHOOK_INTERVAL_MINUTES, value.coerceAtLeast(15).toString()) }

    var webhookPayloadMode: String
        get() = when (prefs.getString(PREF_WEBHOOK_PAYLOAD_MODE, WEBHOOK_MODE_RAW)) {
            WEBHOOK_MODE_SUMMARY -> WEBHOOK_MODE_SUMMARY
            else -> WEBHOOK_MODE_RAW
        }
        set(value) = prefs.edit {
            putString(
                PREF_WEBHOOK_PAYLOAD_MODE,
                if (value == WEBHOOK_MODE_SUMMARY) WEBHOOK_MODE_SUMMARY else WEBHOOK_MODE_RAW,
            )
        }

    var webhookExcludedRecordTypes: Set<String>
        get() = prefs.getStringSet(PREF_WEBHOOK_EXCLUDED_TYPES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit { putStringSet(PREF_WEBHOOK_EXCLUDED_TYPES, value.toSet()) }

    var safEnabled: Boolean
        get() = prefs.getBoolean(PREF_SAF_ENABLED, false)
        set(value) = prefs.edit { putBoolean(PREF_SAF_ENABLED, value) }

    var safTreeUri: String
        get() = prefs.getString(PREF_SAF_TREE_URI, "").orEmpty().trim()
        set(value) = prefs.edit { putString(PREF_SAF_TREE_URI, value.trim()) }

    var safIntervalMinutes: Int
        get() = prefs.getString(PREF_SAF_INTERVAL_MINUTES, "180")?.toIntOrNull()?.coerceAtLeast(15) ?: 180
        set(value) = prefs.edit { putString(PREF_SAF_INTERVAL_MINUTES, value.coerceAtLeast(15).toString()) }

    /**
     * Max lines retained in single-document JSONL mode.
     * 0 means unlimited (append forever, never evict older lines).
     */
    var safMaxLines: Int
        get() = prefs.getString(PREF_SAF_MAX_LINES, "2000")?.toIntOrNull()?.coerceAtLeast(0) ?: 2000
        set(value) = prefs.edit { putString(PREF_SAF_MAX_LINES, value.coerceAtLeast(0).toString()) }

    var eventScaleWeighedEnabled: Boolean
        get() = prefs.getBoolean(PREF_EVENT_SCALE_WEIGHED, true)
        set(value) = prefs.edit { putBoolean(PREF_EVENT_SCALE_WEIGHED, value) }

    var eventMorningWakeupEnabled: Boolean
        get() = prefs.getBoolean(PREF_EVENT_MORNING_WAKEUP, true)
        set(value) = prefs.edit { putBoolean(PREF_EVENT_MORNING_WAKEUP, value) }

    var eventDeviceSyncedEnabled: Boolean
        get() = prefs.getBoolean(PREF_EVENT_DEVICE_SYNCED, false)
        set(value) = prefs.edit { putBoolean(PREF_EVENT_DEVICE_SYNCED, value) }

    /** Earliest minute-of-day (00:00-23:59) allowed for the anti-false-trigger morning wakeup event. Default 06:00. */
    var morningWakeupStartMinute: Int
        get() = prefs.getInt(PREF_MORNING_WAKEUP_START_MIN, 6 * 60).coerceIn(0, 1439)
        set(value) = prefs.edit { putInt(PREF_MORNING_WAKEUP_START_MIN, value.coerceIn(0, 1439)) }

    /** Latest minute-of-day (00:00-23:59) allowed for the anti-false-trigger morning wakeup event. Default 11:30. */
    var morningWakeupEndMinute: Int
        get() = prefs.getInt(PREF_MORNING_WAKEUP_END_MIN, 11 * 60 + 30).coerceIn(0, 1439)
        set(value) = prefs.edit { putInt(PREF_MORNING_WAKEUP_END_MIN, value.coerceIn(0, 1439)) }

    var initialLookbackDays: Int
        get() = prefs.getString(PREF_INITIAL_LOOKBACK_DAYS, "7")?.toIntOrNull()?.coerceIn(1, 30) ?: 7
        set(value) = prefs.edit { putString(PREF_INITIAL_LOOKBACK_DAYS, value.coerceIn(1, 30).toString()) }

    /** Heart-rate day-view smoothing; unknown or legacy values fall back to [HrDeadbandPreset.STANDARD]. */
    var hrDeadbandPreset: HrDeadbandPreset
        get() = runCatching { prefs.getString(KEY_HR_DEADBAND_PRESET, null)?.let(HrDeadbandPreset::valueOf) }
            .getOrNull() ?: HrDeadbandPreset.STANDARD
        set(value) = prefs.edit { putString(KEY_HR_DEADBAND_PRESET, value.name) }

    internal val lastMorningWakeupDate: String
        get() = prefs.getString(KEY_LAST_MORNING_WAKEUP_DATE, "").orEmpty()

    internal val pendingMorningWakeup: PendingMorningWakeup?
        get() {
            val snapshot = prefs.getString(KEY_PENDING_MORNING_WAKEUP, null) ?: return null
            val json = com.google.gson.JsonParser.parseString(snapshot).asJsonObject
            return PendingMorningWakeup(
                date = json.get("date").asString,
                envelopeJson = json.get("envelope").asString,
                sinks = json.getAsJsonArray("sinks").map { it.asString }.toSet()
            )
        }

    internal fun saveMorningWakeup(snapshot: PendingMorningWakeup) {
        val saved = prefs.edit().apply {
            if (snapshot.sinks.isEmpty()) {
                putString(KEY_LAST_MORNING_WAKEUP_DATE, snapshot.date)
                remove(KEY_PENDING_MORNING_WAKEUP)
            } else {
                putString(KEY_PENDING_MORNING_WAKEUP, VitaBridgeJson.gson.toJson(mapOf(
                    "date" to snapshot.date,
                    "envelope" to snapshot.envelopeJson,
                    "sinks" to snapshot.sinks
                )))
            }
        }.commit()
        check(saved) { "Could not persist morning wakeup delivery state" }
    }

    internal data class PendingMorningWakeup(
        val date: String,
        val envelopeJson: String,
        val sinks: Set<String>
    )

    fun getChangesToken(sinkId: String): String? =
        prefs.getString("$KEY_CHANGES_TOKEN_PREFIX$sinkId", null)?.takeIf { it.isNotBlank() }

    fun setChangesToken(sinkId: String, token: String?) {
        prefs.edit {
            if (token.isNullOrBlank()) {
                remove("$KEY_CHANGES_TOKEN_PREFIX$sinkId")
            } else {
                putString("$KEY_CHANGES_TOKEN_PREFIX$sinkId", token)
            }
        }
    }

    fun getLastSyncTimeMillis(sinkId: String): Long =
        prefs.getLong("$KEY_LAST_SYNC_MS_PREFIX$sinkId", 0L)

    fun getLastSuccessTimeMillis(sinkId: String): Long =
        prefs.getLong("$KEY_LAST_SUCCESS_MS_PREFIX$sinkId", 0L)

    fun getLastSyncStatus(sinkId: String): String =
        prefs.getString("$KEY_LAST_SYNC_STATUS_PREFIX$sinkId", "").orEmpty()

    fun recordSyncStatus(sinkId: String, timestampMillis: Long, status: String) {
        prefs.edit {
            putLong("$KEY_LAST_SYNC_MS_PREFIX$sinkId", timestampMillis)
            putString("$KEY_LAST_SYNC_STATUS_PREFIX$sinkId", status)
        }
    }

    fun recordSyncSuccess(sinkId: String, timestampMillis: Long) {
        prefs.edit {
            putLong("$KEY_LAST_SUCCESS_MS_PREFIX$sinkId", timestampMillis)
        }
    }

    fun clearSyncStatus(sinkId: String) {
        prefs.edit {
            remove("$KEY_LAST_SYNC_MS_PREFIX$sinkId")
            remove("$KEY_LAST_SUCCESS_MS_PREFIX$sinkId")
            remove("$KEY_LAST_SYNC_STATUS_PREFIX$sinkId")
        }
    }

    fun hasAnyActiveSink(): Boolean =
        (cloudEnabled && cloudServer.isNotBlank()) ||
            (webhookEnabled && webhookUrl.isNotBlank()) ||
            (safEnabled && safTreeUri.isNotBlank())

    var autoCheckUpdatesEnabled: Boolean
        get() = prefs.getBoolean(PREF_UPDATE_AUTO_CHECK, true)
        set(value) = prefs.edit { putBoolean(PREF_UPDATE_AUTO_CHECK, value) }

    fun includePrereleaseUpdates(defaultValue: Boolean): Boolean =
        if (prefs.contains(PREF_UPDATE_INCLUDE_PRERELEASE)) {
            prefs.getBoolean(PREF_UPDATE_INCLUDE_PRERELEASE, defaultValue)
        } else {
            defaultValue
        }

    fun setIncludePrereleaseUpdates(value: Boolean) {
        prefs.edit { putBoolean(PREF_UPDATE_INCLUDE_PRERELEASE, value) }
    }

    var lastUpdateCheckMs: Long
        get() = prefs.getLong(KEY_UPDATE_LAST_CHECK_MS, 0L)
        set(value) = prefs.edit { putLong(KEY_UPDATE_LAST_CHECK_MS, value) }

    var updateCheckEtag: String?
        get() = prefs.getString(KEY_UPDATE_ETAG, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_UPDATE_ETAG) else putString(KEY_UPDATE_ETAG, value)
        }

    var cachedUpdateReleasesJson: String?
        get() = prefs.getString(KEY_UPDATE_CACHED_JSON, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_UPDATE_CACHED_JSON) else putString(KEY_UPDATE_CACHED_JSON, value)
        }

    var skippedUpdateTag: String?
        get() = prefs.getString(KEY_UPDATE_SKIPPED_TAG, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_UPDATE_SKIPPED_TAG) else putString(KEY_UPDATE_SKIPPED_TAG, value)
        }

    var availableUpdateTag: String?
        get() = prefs.getString(KEY_UPDATE_AVAILABLE_TAG, null)?.takeIf { it.isNotBlank() }
        set(value) = prefs.edit {
            if (value.isNullOrBlank()) remove(KEY_UPDATE_AVAILABLE_TAG) else putString(KEY_UPDATE_AVAILABLE_TAG, value)
        }

    /**
     * Device addresses hidden (collapsed) from the My Devices card on the devices tab.
     * Hidden devices keep connecting and syncing in the background; only the list UI folds them.
     */
    var hiddenDeviceAddresses: Set<String>
        get() = prefs.getStringSet(PREF_HIDDEN_DEVICE_ADDRESSES, emptySet())?.toSet() ?: emptySet()
        set(value) = prefs.edit { putStringSet(PREF_HIDDEN_DEVICE_ADDRESSES, value.toSet()) }

    /**
     * Today tab selection: "gym" / "walker" / "recovery" / "plan:<id>".
     * Empty means not initialized yet and must be resolved from device/workout history.
     */
    var todayPreset: String
        get() = prefs.getString(PREF_TODAY_PRESET, "").orEmpty()
        set(value) = prefs.edit { putString(PREF_TODAY_PRESET, value) }

    /** Legacy ordered, enabled Today card ids (comma-separated), read during migration. */
    var todayCardOrder: List<String>
        get() = prefs.getString(PREF_TODAY_CARD_ORDER, null)
            ?.split(',')
            ?.map { it.trim() }
            ?.filter { it.isNotEmpty() }
            ?: emptyList()
        set(value) = prefs.edit { putString(PREF_TODAY_CARD_ORDER, value.joinToString(",")) }

    private val todaySavedPlansJson: String?
        get() = prefs.getString(PREF_TODAY_SAVED_PLANS, null)

    fun readTodayLayout(): Pair<String, List<SavedTodayPlan>> {
        val selection = todayPreset
        val plans = runCatching {
            VitaBridgeJson.gson.fromJson(todaySavedPlansJson, Array<StoredTodayPlan>::class.java)
                .orEmpty().filterNotNull().mapNotNull { it.toPlan() }
        }.getOrDefault(emptyList())
        val migrated = VitaBridgeTodayLayoutEngine.migrateLegacyCustom(
            selection,
            todayCardOrder.toCardIds(),
            plans,
            appContext,
        )
        if (migrated.first != selection || migrated.second != plans) {
            saveTodayLayout(migrated.first, migrated.second, clearLegacy = true)
        }
        return migrated
    }

    fun saveTodayLayout(selection: String, plans: List<SavedTodayPlan>, clearLegacy: Boolean = false) {
        val json = VitaBridgeJson.gson.toJson(plans.map { plan ->
            StoredTodayPlan(plan.id, plan.name, plan.order.map(TodayCardId::name), plan.enabled.map(TodayCardId::name))
        })
        prefs.edit {
            putString(PREF_TODAY_PRESET, selection)
            putString(PREF_TODAY_SAVED_PLANS, json)
            if (clearLegacy) remove(PREF_TODAY_CARD_ORDER)
        }
    }

    @GsonSerialized
    private data class StoredTodayPlan(
        val id: String?,
        val name: String?,
        val order: List<String>?,
        val enabled: List<String>?,
    ) {
        fun toPlan(): SavedTodayPlan? {
            if (id.isNullOrBlank() || name.isNullOrBlank()) return null
            return SavedTodayPlan(id, name, order.orEmpty().toCardIds(), enabled.orEmpty().toCardIds().toSet())
        }
    }

    /** One-time "switch home view" hint has been dismissed by the user. */
    var todayPresetHintDismissed: Boolean
        get() = prefs.getBoolean(PREF_TODAY_PRESET_HINT_DISMISSED, false)
        set(value) = prefs.edit { putBoolean(PREF_TODAY_PRESET_HINT_DISMISSED, value) }

    /** User dismissed the lightweight post-pairing notification/keep-alive opt-in banner on Devices tab. */
    var devicesKeepAliveBannerDismissed: Boolean
        get() = prefs.getBoolean(PREF_DEVICES_KEEPALIVE_BANNER_DISMISSED, false)
        set(value) = prefs.edit { putBoolean(PREF_DEVICES_KEEPALIVE_BANNER_DISMISSED, value) }

    fun isDeviceHidden(address: String?): Boolean =
        !address.isNullOrBlank() && hiddenDeviceAddresses.contains(address)

    fun lastDeviceSyncMs(address: String?): Long =
        deviceSyncKey(address)?.let { prefs.getLong(it, 0L) } ?: 0L

    internal fun recordDeviceSync(address: String, timestampMs: Long) {
        val key = deviceSyncKey(address) ?: return
        prefs.edit { putLong(key, timestampMs) }
    }

    private fun deviceSyncKey(address: String?): String? =
        address?.trim()?.uppercase(Locale.US)?.takeIf { it.isNotEmpty() }
            ?.let { "${KEY_LAST_DEVICE_SYNC}_$it" }

    fun hideDevice(address: String?) {
        if (address.isNullOrBlank()) return
        hiddenDeviceAddresses = hiddenDeviceAddresses + address
    }

    fun unhideDevice(address: String?) {
        if (address.isNullOrBlank()) return
        hiddenDeviceAddresses = hiddenDeviceAddresses - address
    }

    var workoutInboxTreeUri: String?
        get() = prefs.getString(PREF_WORKOUT_INBOX_TREE_URI, null)?.trim()?.takeIf { it.isNotEmpty() }
        set(value) = prefs.edit {
            val cleaned = value?.trim()?.takeIf { it.isNotEmpty() }
            if (cleaned == null) remove(PREF_WORKOUT_INBOX_TREE_URI) else putString(PREF_WORKOUT_INBOX_TREE_URI, cleaned)
        }

    var workoutInboxDisplayName: String?
        get() = prefs.getString(PREF_WORKOUT_INBOX_DISPLAY_NAME, null)?.trim()?.takeIf { it.isNotEmpty() }
        set(value) = prefs.edit {
            val cleaned = value?.trim()?.takeIf { it.isNotEmpty() }
            if (cleaned == null) remove(PREF_WORKOUT_INBOX_DISPLAY_NAME) else putString(PREF_WORKOUT_INBOX_DISPLAY_NAME, cleaned)
        }

    var workoutInboxLastScanMs: Long
        get() = prefs.getLong(PREF_WORKOUT_INBOX_LAST_SCAN_MS, 0L)
        set(value) = prefs.edit { putLong(PREF_WORKOUT_INBOX_LAST_SCAN_MS, value.coerceAtLeast(0L)) }

    var workoutInboxSeenFingerprints: Set<String>
        get() = prefs.getStringSet(PREF_WORKOUT_INBOX_SEEN_FINGERPRINTS, emptySet())?.toSet() ?: emptySet()
        set(value) {
            val capped = if (value.size > MAX_INBOX_SEEN_FINGERPRINTS) {
                value.toList().takeLast(MAX_INBOX_SEEN_FINGERPRINTS).toSet()
            } else {
                value.toSet()
            }
            prefs.edit { putStringSet(PREF_WORKOUT_INBOX_SEEN_FINGERPRINTS, capped) }
        }

    fun clearWorkoutInbox() {
        prefs.edit {
            remove(PREF_WORKOUT_INBOX_TREE_URI)
            remove(PREF_WORKOUT_INBOX_DISPLAY_NAME)
            remove(PREF_WORKOUT_INBOX_LAST_SCAN_MS)
            remove(PREF_WORKOUT_INBOX_SEEN_FINGERPRINTS)
        }
    }

    companion object {
        const val SINK_CLOUD = "cloud"
        const val SINK_WEBHOOK = "webhook"
        const val SINK_SAF = "saf"

        const val PREF_CLOUD_ENABLED = "vitabridge_cloud_enabled"
        const val PREF_CLOUD_INTERVAL_MINUTES = "vitabridge_cloud_interval_minutes"
        const val DEFAULT_CLOUD_SERVER = "https://api.vitabridge.org"
        const val CLOUD_INITIAL_LOOKBACK_DAYS = 30
        private const val KEY_CLOUD_SERVER_PREF = "vb_cloud_server"
        const val PREF_CLOUD_SYNC_WORKOUT_NOTES = "vitabridge_cloud_sync_workout_notes"
        const val PREF_CLOUD_SYNC_WORKOUT_ROUTES = "vitabridge_cloud_sync_workout_routes"
        const val PREF_CLOUD_HIDE_ROUTE_ENDPOINTS = "vitabridge_cloud_hide_route_endpoints"
        private const val KEY_CLOUD_BF_RANGE = "vitabridge_cloud_bf_range"
        private const val KEY_CLOUD_BF_CURSOR_DATE = "vitabridge_cloud_bf_cursor_date"
        private const val KEY_CLOUD_BF_UPLOADED = "vitabridge_cloud_bf_uploaded"
        private const val KEY_CLOUD_BF_TOTAL = "vitabridge_cloud_bf_total"
        private const val KEY_CLOUD_BF_EARLIEST_DATE = "vitabridge_cloud_bf_earliest_date"
        private const val KEY_CLOUD_BF_DATES = "vitabridge_cloud_bf_dates"
        private const val KEY_CLOUD_BODY_CALIBRATION_RESYNC = "vitabridge_cloud_body_calibration_resync"
        private val calibrationLock = Any()

        const val PREF_WEBHOOK_ENABLED = "vitabridge_webhook_enabled"
        const val PREF_WEBHOOK_URL = "vitabridge_webhook_url"
        private const val KEY_CLOUD_WEBHOOK = "vitabridge_cloud_webhook"
        const val PREF_WEBHOOK_INTERVAL_MINUTES = "vitabridge_webhook_interval_minutes"
        const val PREF_WEBHOOK_PAYLOAD_MODE = "vitabridge_webhook_payload_mode"
        const val WEBHOOK_MODE_RAW = "raw"
        const val WEBHOOK_MODE_SUMMARY = "summary"
        const val PREF_WEBHOOK_EXCLUDED_TYPES = "vitabridge_webhook_excluded_types"
        val WEBHOOK_FILTERABLE_RECORD_TYPES: List<String> = listOf(
            "active_calories_burned",
            "total_calories_burned",
            "steps",
            "distance",
            "heart_rate",
            "speed",
            "elevation_gained",
            "hydration",
        )
        const val PREF_WEBHOOK_BEARER_TOKEN = "vitabridge_webhook_bearer_token_ui"
        const val PREF_WEBHOOK_HMAC_SECRET = "vitabridge_webhook_hmac_secret_ui"

        const val PREF_SAF_ENABLED = "vitabridge_saf_enabled"
        const val PREF_SAF_TREE_URI = "vitabridge_saf_tree_uri"
        const val PREF_SAF_INTERVAL_MINUTES = "vitabridge_saf_interval_minutes"
        const val PREF_SAF_MAX_LINES = "vitabridge_saf_max_lines"
        const val PREF_PICK_SAF_DIR = "vitabridge_saf_pick_dir"

        const val PREF_EVENT_SCALE_WEIGHED = "vitabridge_event_scale_weighed"
        const val PREF_EVENT_MORNING_WAKEUP = "vitabridge_event_morning_wakeup"
        const val PREF_EVENT_DEVICE_SYNCED = "vitabridge_event_device_synced"
        const val PREF_INITIAL_LOOKBACK_DAYS = "vitabridge_initial_lookback_days"
        const val PREF_MORNING_WAKEUP_START_MIN = "vitabridge_morning_wakeup_start_min"
        const val PREF_MORNING_WAKEUP_END_MIN = "vitabridge_morning_wakeup_end_min"

        const val PREF_STATUS_SUMMARY = "vitabridge_status_summary"
        const val PREF_HIDDEN_DEVICE_ADDRESSES = "vitabridge_hidden_device_addresses"
        const val PREF_TODAY_PRESET = "vitabridge_today_preset"
        const val PREF_TODAY_CARD_ORDER = "vitabridge_today_card_order"
        const val PREF_TODAY_SAVED_PLANS = "vitabridge_today_saved_plans"
        const val PREF_TODAY_PRESET_HINT_DISMISSED = "vitabridge_today_preset_hint_dismissed"
        const val PREF_DEVICES_KEEPALIVE_BANNER_DISMISSED = "vitabridge_devices_keepalive_banner_dismissed"
        const val PREF_GRANT_HC_READ = "vitabridge_grant_hc_read"
        const val PREF_TEST_WEBHOOK = "vitabridge_test_webhook"
        const val PREF_SYNC_NOW = "vitabridge_sync_now"
        const val PREF_PICK_SAF_FILE = "vitabridge_saf_pick_file"

        const val KEY_HR_DEADBAND_PRESET = "vitabridge_hr_deadband_preset"

        const val PREF_WORKOUT_INBOX_TREE_URI = "vitabridge_workout_inbox_tree_uri"
        const val PREF_WORKOUT_INBOX_DISPLAY_NAME = "vitabridge_workout_inbox_display_name"
        const val PREF_WORKOUT_INBOX_LAST_SCAN_MS = "vitabridge_workout_inbox_last_scan_ms"
        const val PREF_WORKOUT_INBOX_SEEN_FINGERPRINTS = "vitabridge_workout_inbox_seen_fps"
        const val MAX_INBOX_SEEN_FINGERPRINTS = 1000

        private const val KEY_LAST_MORNING_WAKEUP_DATE = "vitabridge_last_morning_wakeup_date"
        private const val KEY_LAST_DEVICE_SYNC = "vitabridge_last_device_sync_ms"
        private const val KEY_PENDING_MORNING_WAKEUP = "vitabridge_pending_morning_wakeup"
        private const val KEY_CHANGES_TOKEN_PREFIX = "vitabridge_hc_token_"
        private const val KEY_LAST_SYNC_MS_PREFIX = "vitabridge_last_sync_ms_"
        private const val KEY_LAST_SUCCESS_MS_PREFIX = "vitabridge_last_success_ms_"
        private const val KEY_LAST_SYNC_STATUS_PREFIX = "vitabridge_last_sync_status_"

        const val PREF_UPDATE_AUTO_CHECK = "vitabridge_update_auto_check"
        const val PREF_UPDATE_INCLUDE_PRERELEASE = "vitabridge_update_include_prerelease"
        private const val KEY_UPDATE_LAST_CHECK_MS = "vitabridge_update_last_check_ms"
        private const val KEY_UPDATE_ETAG = "vitabridge_update_etag"
        private const val KEY_UPDATE_CACHED_JSON = "vitabridge_update_cached_json"
        private const val KEY_UPDATE_SKIPPED_TAG = "vitabridge_update_skipped_tag"
        private const val KEY_UPDATE_AVAILABLE_TAG = "vitabridge_update_available_tag"
    }
}

/** Reads the configured HR smoothing preset from default shared preferences (default STANDARD). */
fun getHrDeadbandPreset(context: Context): HrDeadbandPreset = VitaBridgePrefs(context).hrDeadbandPreset

/** Persists the configured HR smoothing preset to default shared preferences. */
fun setHrDeadbandPreset(context: Context, preset: HrDeadbandPreset) {
    VitaBridgePrefs(context).hrDeadbandPreset = preset
}
