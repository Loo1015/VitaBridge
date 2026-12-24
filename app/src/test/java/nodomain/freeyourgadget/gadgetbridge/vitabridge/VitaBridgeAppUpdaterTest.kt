package nodomain.freeyourgadget.gadgetbridge.vitabridge

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class VitaBridgeAppUpdaterTest {

    @Test
    fun semverOrderingHandlesPrereleaseAndNumericSegments() {
        val ordered = listOf(
            "0.1.0-alpha.1",
            "0.1.0-beta.1",
            "v0.1.0-beta.2",
            "0.1.0-beta.10",
            "0.1.0-rc.1",
            "0.1.0",
            "0.1.1+261",
            "0.2.0-beta.1",
            "1.0.0",
        ).map { VitaBridgeAppUpdater.AppVersion.parse(it)!! }

        for (i in 0 until ordered.lastIndex) {
            assertTrue(
                "Expected ${ordered[i]} < ${ordered[i + 1]}",
                ordered[i] < ordered[i + 1],
            )
        }
        assertTrue(VitaBridgeAppUpdater.AppVersion.parse("0.1.0-beta.2")!!.isPrerelease)
        assertFalse(VitaBridgeAppUpdater.AppVersion.parse("0.1.0")!!.isPrerelease)
    }

    @Test
    fun parseLatestUpdateRespectsChannelDraftsAndTrustedAssets() {
        val sampleJson = """
            [
              {
                "tag_name": "v0.1.0-beta.4",
                "name": "VitaBridge v0.1.0-beta.4",
                "draft": true,
                "prerelease": true,
                "html_url": "https://github.com/Loo1015/VitaBridge/releases/tag/v0.1.0-beta.4",
                "body": "Draft build",
                "assets": []
              },
              {
                "tag_name": "v0.1.0-beta.3",
                "name": "VitaBridge v0.1.0-beta.3",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/Loo1015/VitaBridge/releases/tag/v0.1.0-beta.3",
                "body": "## Highlights\n- English note\n\n## 简体中文\n- 中文更新亮点\n---\nSHA-256: abc",
                "assets": [
                  {
                    "name": "VitaBridge-v0.1.0-beta.3-debug.apk",
                    "size": 1000,
                    "browser_download_url": "https://github.com/Loo1015/VitaBridge/releases/download/v0.1.0-beta.3/VitaBridge-v0.1.0-beta.3-debug.apk"
                  },
                  {
                    "name": "VitaBridge-v0.1.0-beta.3-release.apk",
                    "size": 26462081,
                    "browser_download_url": "https://github.com/Loo1015/VitaBridge/releases/download/v0.1.0-beta.3/VitaBridge-v0.1.0-beta.3-release.apk"
                  },
                  {
                    "name": "VitaBridge-v0.1.0-beta.3-release.apk.sha256",
                    "size": 108,
                    "browser_download_url": "https://github.com/Loo1015/VitaBridge/releases/download/v0.1.0-beta.3/VitaBridge-v0.1.0-beta.3-release.apk.sha256"
                  }
                ]
              },
              {
                "tag_name": "v0.1.0-beta.2",
                "name": "VitaBridge v0.1.0-beta.2",
                "draft": false,
                "prerelease": true,
                "html_url": "https://github.com/Loo1015/VitaBridge/releases/tag/v0.1.0-beta.2",
                "body": "Current",
                "assets": []
              }
            ]
        """.trimIndent()

        // Beta channel picks beta.3 (skips draft beta.4), prefers release apk + matching sha256, extracts Chinese notes.
        val betaUpdate = VitaBridgeAppUpdater.parseLatestUpdate(
            releasesJson = sampleJson,
            currentVersionName = "0.1.0-beta.2",
            includePrerelease = true,
            preferChineseNotes = true,
        )
        assertNotNull(betaUpdate)
        assertEquals("v0.1.0-beta.3", betaUpdate!!.tagName)
        assertEquals("VitaBridge-v0.1.0-beta.3-release.apk", betaUpdate.apkName)
        assertEquals(26462081L, betaUpdate.apkSizeBytes)
        assertTrue(betaUpdate.sha256Url!!.endsWith("VitaBridge-v0.1.0-beta.3-release.apk.sha256"))
        assertTrue(betaUpdate.notes.contains("中文更新亮点"))
        assertFalse(betaUpdate.notes.contains("English note"))

        // Stable channel skips beta.3.
        val stableUpdate = VitaBridgeAppUpdater.parseLatestUpdate(
            releasesJson = sampleJson,
            currentVersionName = "0.1.0-beta.2",
            includePrerelease = false,
            preferChineseNotes = false,
        )
        assertNull(stableUpdate)

        // Already on beta.3 -> up to date.
        val upToDate = VitaBridgeAppUpdater.parseLatestUpdate(
            releasesJson = sampleJson,
            currentVersionName = "0.1.0-beta.3",
            includePrerelease = true,
            preferChineseNotes = false,
        )
        assertNull(upToDate)
    }

    @Test
    fun trustedUrlAllowlistRejectsInsecureOrThirdPartyHosts() {
        assertTrue(VitaBridgeAppUpdater.isTrustedUrl("https://github.com/Loo1015/VitaBridge/releases/download/v0.1.0/app.apk"))
        assertTrue(VitaBridgeAppUpdater.isTrustedUrl("https://objects.githubusercontent.com/github-production-release-asset/123"))
        assertTrue(VitaBridgeAppUpdater.isTrustedUrl("https://release-assets.githubusercontent.com/a/b"))
        assertTrue(VitaBridgeAppUpdater.isTrustedUrl("https://api.vitabridge.org/v1/app/download/v0.2.3/VitaBridge-v0.2.3-release.apk"))
        assertTrue(VitaBridgeAppUpdater.isTrustedUrl("https://dl.vitabridge.org/v0.2.3/VitaBridge-v0.2.3-release.apk"))
        assertFalse(VitaBridgeAppUpdater.isTrustedUrl("https://api.vitabridge.org.evil.example/v1/app/download/x"))
        assertFalse(VitaBridgeAppUpdater.isTrustedUrl("https://dl.vitabridge.org.evil.example/x"))
        assertFalse(VitaBridgeAppUpdater.isTrustedUrl("http://github.com/Loo1015/VitaBridge/app.apk"))
        assertFalse(VitaBridgeAppUpdater.isTrustedUrl("https://github.com.evil.example/app.apk"))
        assertFalse(VitaBridgeAppUpdater.isTrustedUrl("https://evil.example/app.apk"))
        assertFalse(VitaBridgeAppUpdater.isTrustedUrl(""))
    }

    @Test
    fun trackedApkUrlUsesOfficialEndpointWithAppChannelAndRejectsUntrustedReleases() {
        val trusted = VitaBridgeAppUpdater.UpdateRelease(
            tagName = "v0.2.3",
            version = VitaBridgeAppUpdater.AppVersion.parse("0.2.3")!!,
            title = "VitaBridge v0.2.3",
            notes = "",
            htmlUrl = "https://github.com/Loo1015/VitaBridge/releases/tag/v0.2.3",
            apkUrl = "https://github.com/Loo1015/VitaBridge/releases/download/v0.2.3/VitaBridge-v0.2.3-release.apk",
            apkName = "VitaBridge-v0.2.3-release.apk",
            apkSizeBytes = 1000L,
            sha256Url = null,
            isPrerelease = false,
            publishedAt = null,
        )
        assertEquals(
            "https://api.vitabridge.org/v1/app/download/v0.2.3/VitaBridge-v0.2.3-release.apk?channel=app&from=0.2.2",
            VitaBridgeAppUpdater.trackedApkUrl(trusted, currentVersionName = "0.2.2"),
        )
        assertNull(
            VitaBridgeAppUpdater.trackedApkUrl(
                trusted.copy(apkUrl = "https://evil.example/VitaBridge-v0.2.3-release.apk"),
                currentVersionName = "0.2.2",
            ),
        )
        assertNull(
            VitaBridgeAppUpdater.trackedApkUrl(
                trusted.copy(apkName = "VitaBridge-v0.2.3-debug.apk"),
                currentVersionName = "0.2.2",
            ),
        )
    }

    @Test
    fun sha256ParserAndFileHashWorkEndToEnd() {
        val sampleLine = "2fd0db706b67b06ee5c52253fa141019490d1afa8ad56c5b01dde225616f0d70  VitaBridge-v0.1.0-beta.2-release.apk\n"
        assertEquals(
            "2fd0db706b67b06ee5c52253fa141019490d1afa8ad56c5b01dde225616f0d70",
            VitaBridgeAppUpdater.parseExpectedSha256(sampleLine),
        )
        assertNull(VitaBridgeAppUpdater.parseExpectedSha256("not-a-hash"))

        val tmp = File.createTempFile("vb-sha-test-", ".bin")
        try {
            tmp.writeBytes("vitabridge-update".toByteArray())
            val digest = VitaBridgeAppUpdater.computeSha256(tmp)
            assertEquals(64, digest.length)
            assertEquals(digest, VitaBridgeAppUpdater.parseExpectedSha256(digest))
        } finally {
            tmp.delete()
        }
    }

    @Test
    fun parseLatestUpdateFromAtomSynthesizesTrustedReleaseAssets() {
        val atomXml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <feed xmlns="http://www.w3.org/2005/Atom">
              <entry>
                <id>tag:github.com,2008:Repository/1475442854/v0.1.0-beta.3</id>
                <updated>2026-12-09T03:00:00Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/Loo1015/VitaBridge/releases/tag/v0.1.0-beta.3"/>
                <title>VitaBridge v0.1.0-beta.3</title>
                <content type="html">&lt;h2&gt;Highlights&lt;/h2&gt;&lt;p&gt;EN notes&lt;/p&gt;&lt;h2&gt;简体中文&lt;/h2&gt;&lt;p&gt;新增体脂秤支持&lt;/p&gt;</content>
              </entry>
              <entry>
                <id>tag:github.com,2008:Repository/1475442854/v0.1.0-beta.2</id>
                <updated>2026-12-08T08:00:00Z</updated>
                <link rel="alternate" type="text/html" href="https://github.com/Loo1015/VitaBridge/releases/tag/v0.1.0-beta.2"/>
                <title>VitaBridge v0.1.0-beta.2</title>
                <content type="html">&lt;p&gt;Current&lt;/p&gt;</content>
              </entry>
            </feed>
        """.trimIndent()

        val found = VitaBridgeAppUpdater.parseLatestUpdateFromAtom(
            atomXml = atomXml,
            currentVersionName = "0.1.0-beta.2",
            includePrerelease = true,
            preferChineseNotes = true,
        )
        assertNotNull(found)
        assertEquals("v0.1.0-beta.3", found!!.tagName)
        assertEquals(
            "https://github.com/Loo1015/VitaBridge/releases/download/v0.1.0-beta.3/VitaBridge-v0.1.0-beta.3-release.apk",
            found.apkUrl,
        )
        assertEquals(
            "https://github.com/Loo1015/VitaBridge/releases/download/v0.1.0-beta.3/VitaBridge-v0.1.0-beta.3-release.apk.sha256",
            found.sha256Url,
        )
        assertTrue(found.notes.contains("新增体脂秤支持"))

        // Stable channel skips beta.3
        assertNull(
            VitaBridgeAppUpdater.parseLatestUpdateFromAtom(
                atomXml = atomXml,
                currentVersionName = "0.1.0-beta.2",
                includePrerelease = false,
            ),
        )
    }

    @Test
    fun shouldRunAutoCheckHandlesFirstRunIntervalDisableAndClockRollback() {
        val dayMs = VitaBridgeAppUpdater.AUTO_CHECK_INTERVAL_MS
        val base = 1_700_000_000_000L

        // First run (lastCheckMs == 0) is allowed when enabled.
        assertTrue(VitaBridgeAppUpdater.shouldRunAutoCheck(autoEnabled = true, lastCheckMs = 0L, nowMs = base))
        // Within 24h is skipped.
        assertFalse(VitaBridgeAppUpdater.shouldRunAutoCheck(autoEnabled = true, lastCheckMs = base, nowMs = base + dayMs - 1L))
        // Exactly 24h elapsed is allowed.
        assertTrue(VitaBridgeAppUpdater.shouldRunAutoCheck(autoEnabled = true, lastCheckMs = base, nowMs = base + dayMs))
        // Disabled switch always skips, even on first run, after 24h, or on clock rollback.
        assertFalse(VitaBridgeAppUpdater.shouldRunAutoCheck(autoEnabled = false, lastCheckMs = 0L, nowMs = base))
        assertFalse(VitaBridgeAppUpdater.shouldRunAutoCheck(autoEnabled = false, lastCheckMs = base, nowMs = base + dayMs))
        assertFalse(VitaBridgeAppUpdater.shouldRunAutoCheck(autoEnabled = false, lastCheckMs = base, nowMs = base - 60_000L))
        // System clock rollback (now < last) triggers a fresh check.
        assertTrue(VitaBridgeAppUpdater.shouldRunAutoCheck(autoEnabled = true, lastCheckMs = base, nowMs = base - 1L))
    }

    @Test
    fun hasCachedNewerUpdateRespectsPrereleaseChannelSetting() {
        val prefs = VitaBridgePrefs(InMemorySharedPreferences())
        prefs.availableUpdateTag = "v0.2.0-beta.1"

        // Beta build user explicitly opts out of prerelease updates -> cached beta tag is filtered out.
        prefs.setIncludePrereleaseUpdates(false)
        assertNull(VitaBridgeAppUpdater.hasCachedNewerUpdate(prefs, currentVersionName = "0.1.0-beta.4"))

        // Opting back into prerelease updates exposes the cached beta tag.
        prefs.setIncludePrereleaseUpdates(true)
        assertEquals("v0.2.0-beta.1", VitaBridgeAppUpdater.hasCachedNewerUpdate(prefs, currentVersionName = "0.1.0-beta.4"))

        // Stable build user without explicit preference defaults to stable-only -> beta tag filtered.
        val stablePrefs = VitaBridgePrefs(InMemorySharedPreferences())
        stablePrefs.availableUpdateTag = "v0.2.0-beta.1"
        assertNull(VitaBridgeAppUpdater.hasCachedNewerUpdate(stablePrefs, currentVersionName = "0.1.0"))

        // Stable cached tag still passes when prerelease channel is disabled.
        prefs.setIncludePrereleaseUpdates(false)
        prefs.availableUpdateTag = "v0.2.0"
        assertEquals("v0.2.0", VitaBridgeAppUpdater.hasCachedNewerUpdate(prefs, currentVersionName = "0.1.0-beta.4"))
        assertEquals("v0.2.0", VitaBridgeAppUpdater.hasCachedNewerUpdate(prefs, currentVersionName = "0.1.0"))

        // Same or older cached version returns null.
        prefs.availableUpdateTag = "v0.1.0"
        assertNull(VitaBridgeAppUpdater.hasCachedNewerUpdate(prefs, currentVersionName = "0.1.0"))
    }

    @Test
    fun cachedApkVerificationReusesValidFileAndRejectsTamperedOrStaleCache() {
        val tempRoot = File.createTempFile("vb-cache-test-", "").apply {
            delete()
            mkdirs()
        }
        try {
            val zipBytes = byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "vitabridge-apk-payload".toByteArray()
            val apkFile = File(tempRoot, "VitaBridge-v0.2.5-release.apk").apply { writeBytes(zipBytes) }
            val sha = VitaBridgeAppUpdater.computeSha256(apkFile)
            VitaBridgeAppUpdater.writeVerifiedSidecar(apkFile, "v0.2.5", sha)

            val release = VitaBridgeAppUpdater.UpdateRelease(
                tagName = "v0.2.5",
                version = VitaBridgeAppUpdater.AppVersion.parse("0.2.5")!!,
                title = "VitaBridge v0.2.5",
                notes = "",
                htmlUrl = "https://github.com/Loo1015/VitaBridge/releases/tag/v0.2.5",
                apkUrl = "https://github.com/Loo1015/VitaBridge/releases/download/v0.2.5/VitaBridge-v0.2.5-release.apk",
                apkName = "VitaBridge-v0.2.5-release.apk",
                apkSizeBytes = zipBytes.size.toLong(),
                sha256Url = "https://github.com/Loo1015/VitaBridge/releases/download/v0.2.5/VitaBridge-v0.2.5-release.apk.sha256",
                isPrerelease = false,
                publishedAt = null,
            )

            // Matches sidecar + size + ZIP magic.
            assertTrue(VitaBridgeAppUpdater.isCachedApkVerified(apkFile, release, remoteExpectedSha256 = null))
            // Matches explicit remote SHA.
            assertTrue(VitaBridgeAppUpdater.isCachedApkVerified(apkFile, release, remoteExpectedSha256 = sha))
            // Rejects mismatched remote SHA (e.g. re-published release).
            assertFalse(VitaBridgeAppUpdater.isCachedApkVerified(apkFile, release, remoteExpectedSha256 = "0".repeat(64)))
            // Rejects wrong tag in sidecar.
            assertFalse(VitaBridgeAppUpdater.isCachedApkVerified(apkFile, release.copy(tagName = "v0.2.6"), remoteExpectedSha256 = null))
            // Rejects size mismatch.
            assertFalse(VitaBridgeAppUpdater.isCachedApkVerified(apkFile, release.copy(apkSizeBytes = zipBytes.size + 10L), remoteExpectedSha256 = null))

            // Tampering bytes invalidates cache verification.
            apkFile.writeBytes(byteArrayOf(0x50, 0x4B, 0x03, 0x04) + "corrupted!-apk-payload".toByteArray())
            assertFalse(VitaBridgeAppUpdater.isCachedApkVerified(apkFile, release, remoteExpectedSha256 = null))

            // Missing sidecar invalidates offline reuse.
            apkFile.writeBytes(zipBytes)
            VitaBridgeAppUpdater.verifiedSidecarFile(apkFile).delete()
            assertFalse(VitaBridgeAppUpdater.isCachedApkVerified(apkFile, release, remoteExpectedSha256 = null))
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private class InMemorySharedPreferences : SharedPreferences {
        private val data = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? = (data[key] as? String) ?: defValue
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun getInt(key: String?, defValue: Int): Int = (data[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (data[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (data[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (data[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = data.containsKey(key)
        override fun edit(): SharedPreferences.Editor = EditorImpl()
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit

        private inner class EditorImpl : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?): SharedPreferences.Editor = apply {
                if (key != null) {
                    if (value == null) removals.add(key) else pending[key] = value
                }
            }
            override fun putStringSet(key: String?, values: MutableSet<String>?): SharedPreferences.Editor = apply {
                if (key != null) {
                    if (values == null) removals.add(key) else pending[key] = values.toSet()
                }
            }
            override fun putInt(key: String?, value: Int): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putLong(key: String?, value: Long): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putFloat(key: String?, value: Float): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun putBoolean(key: String?, value: Boolean): SharedPreferences.Editor = apply { if (key != null) pending[key] = value }
            override fun remove(key: String?): SharedPreferences.Editor = apply {
                if (key != null) {
                    pending.remove(key)
                    removals.add(key)
                }
            }
            override fun clear(): SharedPreferences.Editor = apply {
                clearAll = true
                pending.clear()
                removals.clear()
            }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clearAll) data.clear()
                removals.forEach { data.remove(it) }
                data.putAll(pending)
            }
        }
    }
}
