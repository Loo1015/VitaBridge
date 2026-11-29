package nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps

import androidx.annotation.StringRes
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppConfig
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppRules
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppSendState
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationDefaultAction
import java.text.Collator

/**
 * Top filter tabs for [NotificationAppListActivity].
 */
enum class NotificationAppListFilter {
    ALL,
    ALLOWED,
    BLOCKED,
    CUSTOMIZED,
}

/**
 * An app from the package manager.
 */
data class InstalledApp(
    val packageName: String,
    val label: String,
    val system: Boolean,
)

sealed interface NotificationAppListItem {
    val id: String

    data class Defaults(
        val defaultAction: NotificationDefaultAction,
        val mediaIgnoresList: Boolean,
        val callsIgnoreList: Boolean,
    ) : NotificationAppListItem {
        override val id: String
            get() = "defaults"
    }

    data class AllApps(val config: NotificationAppConfig?) : NotificationAppListItem {
        override val id: String
            get() = "all_apps"
    }

    data class Section(@param:StringRes val title: Int) : NotificationAppListItem {
        override val id: String
            get() = "section_$title"
    }

    /**
     * An installed app, or a configured app that is not installed.
     */
    data class App(
        val packageName: String,
        val label: String,
        val installed: Boolean,
        val config: NotificationAppConfig?,
        val effectiveEnabled: Boolean,
        val selectionMode: Boolean = false,
        val selected: Boolean = false,
    ) : NotificationAppListItem {
        override val id: String
            get() = "app_$packageName"
    }
}

/**
 * Computes the next [NotificationAppConfig] when toggling an app's send switch to [enable]
 * under [defaultAction].
 *
 * When [enable] matches [defaultAction], `sendState` becomes [NotificationAppSendState.DEFAULT]
 * so uncustomized rows collapse back to default instead of leaving redundant overrides.
 */
fun toggleSendState(
    current: NotificationAppConfig,
    defaultAction: NotificationDefaultAction,
    enable: Boolean,
): NotificationAppConfig {
    val nextState = when (defaultAction) {
        NotificationDefaultAction.DO_NOT_SEND ->
            if (enable) NotificationAppSendState.ALWAYS else NotificationAppSendState.DEFAULT

        NotificationDefaultAction.SEND ->
            if (enable) NotificationAppSendState.DEFAULT else NotificationAppSendState.NEVER
    }
    return current.copy(sendState = nextState)
}

/**
 * Resets only [NotificationAppConfig.sendState] back to [NotificationAppSendState.DEFAULT],
 * preserving pebble state, filter, replacements, overrides, and local-only forwarding.
 */
fun resetSendStateOnly(current: NotificationAppConfig): NotificationAppConfig =
    current.copy(sendState = NotificationAppSendState.DEFAULT)

/**
 * True when [config] satisfies [filter] under [defaultAction].
 */
fun matchesFilter(
    config: NotificationAppConfig?,
    defaultAction: NotificationDefaultAction,
    filter: NotificationAppListFilter,
): Boolean = when (filter) {
    NotificationAppListFilter.ALL -> true
    NotificationAppListFilter.ALLOWED -> NotificationAppRules.shouldSend(config, defaultAction)
    NotificationAppListFilter.BLOCKED -> !NotificationAppRules.shouldSend(config, defaultAction)
    NotificationAppListFilter.CUSTOMIZED -> config?.isConfigured == true
}

/**
 * Counts unique apps (installed visible apps plus configured apps, excluding [NotificationAppConfig.ALL_APPS])
 * that currently evaluate to allowed under [defaultAction].
 */
fun countAllowedApps(
    apps: List<InstalledApp>,
    configs: Map<String, NotificationAppConfig>,
    showSystemApps: Boolean,
    defaultAction: NotificationDefaultAction,
): Int {
    val candidatePackages = HashSet<String>(apps.size + configs.size)
    for (app in apps) {
        if (app.packageName != NotificationAppConfig.ALL_APPS && (showSystemApps || !app.system)) {
            candidatePackages.add(app.packageName)
        }
    }
    for (packageName in configs.keys) {
        if (packageName != NotificationAppConfig.ALL_APPS) {
            candidatePackages.add(packageName)
        }
    }
    return candidatePackages.count { packageName ->
        NotificationAppRules.shouldSend(configs[packageName], defaultAction)
    }
}

/**
 * Captures the package names currently belonging to the configured section (excluding
 * [NotificationAppConfig.ALL_APPS]).
 */
fun computeConfiguredSnapshot(configs: Map<String, NotificationAppConfig>): Set<String> =
    configs.keys.filterTo(HashSet()) { it != NotificationAppConfig.ALL_APPS }

/**
 * Captures the package names currently matching [filter] (excluding [NotificationAppConfig.ALL_APPS]).
 */
fun computeVisibleSnapshot(
    apps: List<InstalledApp>,
    configs: Map<String, NotificationAppConfig>,
    showSystemApps: Boolean,
    defaultAction: NotificationDefaultAction,
    filter: NotificationAppListFilter,
): Set<String> {
    val candidatePackages = HashSet<String>(apps.size + configs.size)
    for (app in apps) {
        if (app.packageName != NotificationAppConfig.ALL_APPS && (showSystemApps || !app.system)) {
            candidatePackages.add(app.packageName)
        }
    }
    for (packageName in configs.keys) {
        if (packageName != NotificationAppConfig.ALL_APPS) {
            candidatePackages.add(packageName)
        }
    }
    return candidatePackages.filterTo(HashSet()) { packageName ->
        matchesFilter(configs[packageName], defaultAction, filter)
    }
}

/**
 * Extracts the package names of all visible [NotificationAppListItem.App] rows, explicitly
 * excluding [NotificationAppListItem.AllApps], [NotificationAppListItem.Defaults], and
 * [NotificationAppListItem.Section].
 */
fun visibleAppPackages(items: List<NotificationAppListItem>): Set<String> =
    items.asSequence()
        .filterIsInstance<NotificationAppListItem.App>()
        .mapTo(HashSet()) { it.packageName }

/**
 * Builds the list items for the notification app list using session-stable [configuredSnapshot]
 * and [visibleSnapshot] so toggling an app in place does not make it jump sections or vanish
 * mid-session.
 */
fun buildNotificationAppListItems(
    apps: List<InstalledApp>,
    configs: Map<String, NotificationAppConfig>,
    query: String,
    showSystemApps: Boolean,
    filter: NotificationAppListFilter,
    defaults: NotificationAppListItem.Defaults,
    configuredSnapshot: Set<String>?,
    visibleSnapshot: Set<String>?,
    selectionMode: Boolean = false,
    selectedPackages: Set<String> = emptySet(),
): List<NotificationAppListItem> {
    val collator = Collator.getInstance()
    val byLabel = if (nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode.isEnabled()) {
        compareBy<NotificationAppListItem.App> {
            nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeAppPrioritySorter.priorityRank(it.packageName, it.label)
        }.thenBy(collator) { it.label }.thenBy { it.packageName }
    } else {
        compareBy<NotificationAppListItem.App, String>(collator) { it.label }
            .thenBy { it.packageName }
    }
    val installedByPackage = apps.associateBy { it.packageName }
    val effectiveConfigured = configuredSnapshot ?: computeConfiguredSnapshot(configs)

    val configured = effectiveConfigured
        .asSequence()
        .filter { it != NotificationAppConfig.ALL_APPS }
        .mapNotNull { packageName ->
            val installedApp = installedByPackage[packageName]
            val config = configs[packageName]
            // Uninstalled apps that have been unconfigured (deleted from DB) naturally drop out.
            if (installedApp == null && config == null) {
                return@mapNotNull null
            }
            val label = installedApp?.label ?: packageName
            if (!matchesQuery(packageName, label, query)) {
                return@mapNotNull null
            }
            val visible = visibleSnapshot?.contains(packageName)
                ?: matchesFilter(config, defaults.defaultAction, filter)
            if (!visible) {
                return@mapNotNull null
            }
            NotificationAppListItem.App(
                packageName = packageName,
                label = label,
                installed = installedApp != null,
                config = config,
                effectiveEnabled = NotificationAppRules.shouldSend(config, defaults.defaultAction),
                selectionMode = selectionMode,
                selected = selectionMode && packageName in selectedPackages,
            )
        }
        .sortedWith(byLabel)
        .toList()

    val others = apps
        .asSequence()
        .filter {
            it.packageName != NotificationAppConfig.ALL_APPS &&
                it.packageName !in effectiveConfigured &&
                (showSystemApps || !it.system)
        }
        .filter { matchesQuery(it.packageName, it.label, query) }
        .mapNotNull { app ->
            val config = configs[app.packageName]
            val visible = visibleSnapshot?.contains(app.packageName)
                ?: matchesFilter(config, defaults.defaultAction, filter)
            if (!visible) {
                return@mapNotNull null
            }
            NotificationAppListItem.App(
                packageName = app.packageName,
                label = app.label,
                installed = true,
                config = config,
                effectiveEnabled = NotificationAppRules.shouldSend(config, defaults.defaultAction),
                selectionMode = selectionMode,
                selected = selectionMode && app.packageName in selectedPackages,
            )
        }
        .sortedWith(byLabel)
        .toList()

    val rows = mutableListOf<NotificationAppListItem>()
    if (query.isEmpty() && filter == NotificationAppListFilter.ALL) {
        rows.add(defaults)
        rows.add(NotificationAppListItem.AllApps(configs[NotificationAppConfig.ALL_APPS]))
    }
    if (configured.isNotEmpty()) {
        rows.add(NotificationAppListItem.Section(R.string.notification_apps_configured))
        rows.addAll(configured)
    }
    if (others.isNotEmpty()) {
        rows.add(NotificationAppListItem.Section(R.string.notification_apps_other_apps))
        rows.addAll(others)
    }
    return rows
}

private fun matchesQuery(packageName: String, label: String, query: String): Boolean =
    query.isEmpty() || label.contains(query, ignoreCase = true) || packageName.contains(query, ignoreCase = true)
