package nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps

import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppConfig
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppFilter
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppFilterMode
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppOverrides
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppPrivacyOverride
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppReplacement
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppSendState
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppToggleOverride
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationDefaultAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationAppListLogicTest {
    private val defaultsSend = NotificationAppListItem.Defaults(
        defaultAction = NotificationDefaultAction.SEND,
        mediaIgnoresList = false,
        callsIgnoreList = true,
    )

    private val defaultsWhitelist = defaultsSend.copy(defaultAction = NotificationDefaultAction.DO_NOT_SEND)

    @Test
    fun toggleSendStateCollapsesToDefaultWithoutRedundantOverrides() {
        val base = NotificationAppConfig("com.example.chat")

        val blockedInSendMode = toggleSendState(base, NotificationDefaultAction.SEND, enable = false)
        assertEquals(NotificationAppSendState.NEVER, blockedInSendMode.sendState)
        assertTrue(blockedInSendMode.isConfigured)

        val reEnabledInSendMode = toggleSendState(blockedInSendMode, NotificationDefaultAction.SEND, enable = true)
        assertEquals(NotificationAppSendState.DEFAULT, reEnabledInSendMode.sendState)
        assertFalse(reEnabledInSendMode.isConfigured)

        val allowedInWhitelistMode = toggleSendState(base, NotificationDefaultAction.DO_NOT_SEND, enable = true)
        assertEquals(NotificationAppSendState.ALWAYS, allowedInWhitelistMode.sendState)
        assertTrue(allowedInWhitelistMode.isConfigured)

        val disabledInWhitelistMode = toggleSendState(allowedInWhitelistMode, NotificationDefaultAction.DO_NOT_SEND, enable = false)
        assertEquals(NotificationAppSendState.DEFAULT, disabledInWhitelistMode.sendState)
        assertFalse(disabledInWhitelistMode.isConfigured)
    }

    @Test
    fun resetSendStateOnlyPreservesOtherCustomizations() {
        val richConfig = NotificationAppConfig(
            packageName = "com.example.mail",
            sendState = NotificationAppSendState.NEVER,
            pebbleState = NotificationAppSendState.ALWAYS,
            filter = NotificationAppFilter(
                mode = NotificationAppFilterMode.BLOCK_IF_CONTAINS,
                entries = listOf("promo"),
            ),
            replacements = listOf(NotificationAppReplacement("foo", "bar")),
            overrides = NotificationAppOverrides(
                privacy = NotificationAppPrivacyOverride.BODY_ONLY,
                whenScreenOn = NotificationAppToggleOverride.ON,
            ),
            forwardLocalOnly = true,
        )

        val reset = resetSendStateOnly(richConfig)
        assertEquals(NotificationAppSendState.DEFAULT, reset.sendState)
        assertEquals(richConfig.pebbleState, reset.pebbleState)
        assertEquals(richConfig.filter, reset.filter)
        assertEquals(richConfig.replacements, reset.replacements)
        assertEquals(richConfig.overrides, reset.overrides)
        assertEquals(richConfig.forwardLocalOnly, reset.forwardLocalOnly)
        assertTrue(reset.isConfigured)

        val sendOnly = NotificationAppConfig("com.example.simple", sendState = NotificationAppSendState.ALWAYS)
        assertFalse(resetSendStateOnly(sendOnly).isConfigured)
    }

    @Test
    fun matchesFilterEvaluatesEffectiveStateAndCustomization() {
        val unconfigured: NotificationAppConfig? = null
        val blocked = NotificationAppConfig("com.example.blocked", sendState = NotificationAppSendState.NEVER)
        val allowed = NotificationAppConfig("com.example.allowed", sendState = NotificationAppSendState.ALWAYS)
        val filterOnly = NotificationAppConfig("com.example.filtered", forwardLocalOnly = true)

        assertTrue(matchesFilter(unconfigured, NotificationDefaultAction.SEND, NotificationAppListFilter.ALL))
        assertTrue(matchesFilter(unconfigured, NotificationDefaultAction.SEND, NotificationAppListFilter.ALLOWED))
        assertFalse(matchesFilter(unconfigured, NotificationDefaultAction.SEND, NotificationAppListFilter.BLOCKED))
        assertFalse(matchesFilter(unconfigured, NotificationDefaultAction.SEND, NotificationAppListFilter.CUSTOMIZED))

        assertFalse(matchesFilter(unconfigured, NotificationDefaultAction.DO_NOT_SEND, NotificationAppListFilter.ALLOWED))
        assertTrue(matchesFilter(unconfigured, NotificationDefaultAction.DO_NOT_SEND, NotificationAppListFilter.BLOCKED))

        assertTrue(matchesFilter(blocked, NotificationDefaultAction.SEND, NotificationAppListFilter.BLOCKED))
        assertTrue(matchesFilter(blocked, NotificationDefaultAction.SEND, NotificationAppListFilter.CUSTOMIZED))
        assertTrue(matchesFilter(allowed, NotificationDefaultAction.DO_NOT_SEND, NotificationAppListFilter.ALLOWED))
        assertTrue(matchesFilter(filterOnly, NotificationDefaultAction.SEND, NotificationAppListFilter.ALLOWED))
        assertTrue(matchesFilter(filterOnly, NotificationDefaultAction.SEND, NotificationAppListFilter.CUSTOMIZED))
    }

    @Test
    fun countAllowedAppsExcludesAllAppsAndDeduplicates() {
        val apps = listOf(
            InstalledApp("com.example.chat", "Chat", system = false),
            InstalledApp("com.example.mail", "Mail", system = false),
            InstalledApp("com.android.system", "System", system = true),
        )
        val configs = mapOf(
            NotificationAppConfig.ALL_APPS to NotificationAppConfig(
                NotificationAppConfig.ALL_APPS,
                sendState = NotificationAppSendState.ALWAYS,
            ),
            "com.example.mail" to NotificationAppConfig("com.example.mail", sendState = NotificationAppSendState.NEVER),
            "com.example.uninstalled" to NotificationAppConfig(
                "com.example.uninstalled",
                sendState = NotificationAppSendState.ALWAYS,
            ),
            "com.android.system" to NotificationAppConfig("com.android.system", sendState = NotificationAppSendState.ALWAYS),
        )

        // Allowed: chat (default SEND), uninstalled (ALWAYS), system (ALWAYS) => 3; mail is NEVER, ALL_APPS excluded
        assertEquals(3, countAllowedApps(apps, configs, showSystemApps = false, NotificationDefaultAction.SEND))

        // Whitelist mode: uninstalled (ALWAYS), system (ALWAYS) => 2; chat is DEFAULT, mail is NEVER
        assertEquals(2, countAllowedApps(apps, configs, showSystemApps = false, NotificationDefaultAction.DO_NOT_SEND))

        // Show system apps in SEND mode with no system override still counts visible system app
        val plainConfigs = mapOf(
            NotificationAppConfig.ALL_APPS to NotificationAppConfig(NotificationAppConfig.ALL_APPS),
            "com.example.mail" to NotificationAppConfig("com.example.mail", sendState = NotificationAppSendState.NEVER),
        )
        assertEquals(1, countAllowedApps(apps, plainConfigs, showSystemApps = false, NotificationDefaultAction.SEND))
        assertEquals(2, countAllowedApps(apps, plainConfigs, showSystemApps = true, NotificationDefaultAction.SEND))
    }

    @Test
    fun sessionStableGroupingPreventsSectionJumpMidSession() {
        val apps = listOf(
            InstalledApp("com.example.alpha", "Alpha", system = false),
            InstalledApp("com.example.beta", "Beta", system = false),
        )
        val initialConfigs = mapOf(
            "com.example.alpha" to NotificationAppConfig("com.example.alpha", sendState = NotificationAppSendState.NEVER),
        )
        val configuredSnapshot = computeConfiguredSnapshot(initialConfigs)
        val visibleSnapshot = computeVisibleSnapshot(
            apps,
            initialConfigs,
            showSystemApps = false,
            NotificationDefaultAction.SEND,
            NotificationAppListFilter.ALL,
        )

        // Mutate both: alpha becomes default (deleted from configs), beta becomes blocked (added to configs)
        val updatedConfigs = mapOf(
            "com.example.beta" to NotificationAppConfig("com.example.beta", sendState = NotificationAppSendState.NEVER),
        )

        val items = buildNotificationAppListItems(
            apps = apps,
            configs = updatedConfigs,
            query = "",
            showSystemApps = false,
            filter = NotificationAppListFilter.ALL,
            defaults = defaultsSend,
            configuredSnapshot = configuredSnapshot,
            visibleSnapshot = visibleSnapshot,
        )

        val configuredSectionIndex = items.indexOf(NotificationAppListItem.Section(R.string.notification_apps_configured))
        val otherSectionIndex = items.indexOf(NotificationAppListItem.Section(R.string.notification_apps_other_apps))
        val alphaIndex = items.indexOfFirst { it is NotificationAppListItem.App && it.packageName == "com.example.alpha" }
        val betaIndex = items.indexOfFirst { it is NotificationAppListItem.App && it.packageName == "com.example.beta" }

        assertTrue(alphaIndex in (configuredSectionIndex + 1) until otherSectionIndex)
        assertTrue(betaIndex > otherSectionIndex)

        val alpha = items[alphaIndex] as NotificationAppListItem.App
        val beta = items[betaIndex] as NotificationAppListItem.App
        assertTrue(alpha.effectiveEnabled)
        assertFalse(beta.effectiveEnabled)
    }

    @Test
    fun sessionStableFilterKeepsToggledRowInPlaceUntilSnapshotRefresh() {
        val apps = listOf(
            InstalledApp("com.example.alpha", "Alpha", system = false),
            InstalledApp("com.example.beta", "Beta", system = false),
        )
        val initialConfigs = mapOf(
            "com.example.alpha" to NotificationAppConfig("com.example.alpha", sendState = NotificationAppSendState.ALWAYS),
        )
        val configuredSnapshot = computeConfiguredSnapshot(initialConfigs)
        val visibleSnapshot = computeVisibleSnapshot(
            apps,
            initialConfigs,
            showSystemApps = false,
            NotificationDefaultAction.DO_NOT_SEND,
            NotificationAppListFilter.ALLOWED,
        )

        // Toggle alpha OFF in whitelist mode (now effectiveEnabled = false)
        val itemsDuringSession = buildNotificationAppListItems(
            apps = apps,
            configs = emptyMap(),
            query = "",
            showSystemApps = false,
            filter = NotificationAppListFilter.ALLOWED,
            defaults = defaultsWhitelist,
            configuredSnapshot = configuredSnapshot,
            visibleSnapshot = visibleSnapshot,
        )

        val appRows = itemsDuringSession.filterIsInstance<NotificationAppListItem.App>()
        assertEquals(listOf("com.example.alpha"), appRows.map { it.packageName })
        assertFalse(appRows.single().effectiveEnabled)

        // After refreshing snapshots, alpha drops out of ALLOWED
        val refreshedItems = buildNotificationAppListItems(
            apps = apps,
            configs = emptyMap(),
            query = "",
            showSystemApps = false,
            filter = NotificationAppListFilter.ALLOWED,
            defaults = defaultsWhitelist,
            configuredSnapshot = computeConfiguredSnapshot(emptyMap()),
            visibleSnapshot = computeVisibleSnapshot(
                apps,
                emptyMap(),
                showSystemApps = false,
                NotificationDefaultAction.DO_NOT_SEND,
                NotificationAppListFilter.ALLOWED,
            ),
        )
        assertTrue(refreshedItems.filterIsInstance<NotificationAppListItem.App>().isEmpty())
    }

    @Test
    fun uninstalledUnconfiguredAppDropsOutSafelyAndSpecialRowsExcludedFromVisiblePackages() {
        val apps = listOf(InstalledApp("com.example.alpha", "Alpha", system = false))
        val initialConfigs = mapOf(
            NotificationAppConfig.ALL_APPS to NotificationAppConfig(NotificationAppConfig.ALL_APPS),
            "com.example.gone" to NotificationAppConfig("com.example.gone", sendState = NotificationAppSendState.ALWAYS),
        )
        val configuredSnapshot = computeConfiguredSnapshot(initialConfigs)
        val visibleSnapshot = computeVisibleSnapshot(
            apps,
            initialConfigs,
            showSystemApps = false,
            NotificationDefaultAction.SEND,
            NotificationAppListFilter.ALL,
        )

        // Uninstalled app config was deleted
        val items = buildNotificationAppListItems(
            apps = apps,
            configs = mapOf(NotificationAppConfig.ALL_APPS to NotificationAppConfig(NotificationAppConfig.ALL_APPS)),
            query = "",
            showSystemApps = false,
            filter = NotificationAppListFilter.ALL,
            defaults = defaultsSend,
            configuredSnapshot = configuredSnapshot,
            visibleSnapshot = visibleSnapshot,
            selectionMode = true,
            selectedPackages = setOf("com.example.alpha", NotificationAppConfig.ALL_APPS, "com.example.gone"),
        )

        assertTrue(items.any { it is NotificationAppListItem.Defaults })
        assertTrue(items.any { it is NotificationAppListItem.AllApps })
        assertEquals(setOf("com.example.alpha"), visibleAppPackages(items))

        val alpha = items.filterIsInstance<NotificationAppListItem.App>().single()
        assertTrue(alpha.selectionMode)
        assertTrue(alpha.selected)
    }
}
