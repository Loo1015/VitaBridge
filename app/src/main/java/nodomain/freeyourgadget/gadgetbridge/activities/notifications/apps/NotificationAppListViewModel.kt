package nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps

import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import androidx.core.content.edit
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.externalevents.NotificationListener
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppConfig
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppRepository
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationDefaultAction
import nodomain.freeyourgadget.gadgetbridge.util.NotificationUtils
import org.slf4j.LoggerFactory

data class NotificationAppListUiState(
    val items: List<NotificationAppListItem>? = null,
    val allowedCount: Int = 0,
    val filter: NotificationAppListFilter = NotificationAppListFilter.ALL,
    val selectionMode: Boolean = false,
    val selectedPackages: Set<String> = emptySet(),
    val visibleAppPackages: Set<String> = emptySet(),
)

class NotificationAppListViewModel(application: Application) : AndroidViewModel(application) {
    private data class FilterInputs(
        val query: String,
        val showSystemApps: Boolean,
        val filter: NotificationAppListFilter,
        val generation: Int,
    )

    private data class SnapshotKey(
        val filter: NotificationAppListFilter,
        val query: String,
        val showSystemApps: Boolean,
        val generation: Int,
    )

    private data class ListSnapshot(
        val configured: Set<String>,
        val visible: Set<String>,
    )

    private data class BaseListState(
        val apps: List<InstalledApp>,
        val configs: Map<String, NotificationAppConfig>,
        val defaults: NotificationAppListItem.Defaults,
        val query: String,
        val showSystemApps: Boolean,
        val filter: NotificationAppListFilter,
        val configuredSnapshot: Set<String>,
        val visibleSnapshot: Set<String>,
        val visibleAppPackages: Set<String>,
        val allowedCount: Int,
    )

    private val installedApps = MutableStateFlow<List<InstalledApp>?>(null)
    private val defaults = MutableStateFlow<NotificationAppListItem.Defaults?>(null)

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()

    private val _showSystemApps = MutableStateFlow(false)
    val showSystemApps: StateFlow<Boolean> = _showSystemApps.asStateFlow()

    private val _filter = MutableStateFlow(NotificationAppListFilter.ALL)
    val filter: StateFlow<NotificationAppListFilter> = _filter.asStateFlow()

    private val _selectionMode = MutableStateFlow(false)
    val selectionMode: StateFlow<Boolean> = _selectionMode.asStateFlow()

    private val _selectedPackages = MutableStateFlow<Set<String>>(emptySet())
    val selectedPackages: StateFlow<Set<String>> = _selectedPackages.asStateFlow()

    private val snapshotGeneration = MutableStateFlow(0)
    private val snapshotLock = Any()
    private var cachedSnapshotKey: SnapshotKey? = null
    private var cachedSnapshot: ListSnapshot? = null

    private val _rollbackPackage = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val rollbackPackage: SharedFlow<String> = _rollbackPackage.asSharedFlow()

    private val filterInputs = combine(
        _query,
        _showSystemApps,
        _filter,
        snapshotGeneration,
    ) { text, showSystem, currentFilter, generation ->
        FilterInputs(text.trim(), showSystem, currentFilter, generation)
    }

    private val baseListState = combine(
        installedApps,
        NotificationAppEditor.configs,
        defaults,
        filterInputs,
    ) { apps, configs, defaultsItem, filters ->
        if (apps == null || defaultsItem == null) {
            null
        } else {
            val key = SnapshotKey(filters.filter, filters.query, filters.showSystemApps, filters.generation)
            val snapshot = synchronized(snapshotLock) {
                val existing = cachedSnapshot
                if (cachedSnapshotKey == key && existing != null) {
                    existing
                } else {
                    ListSnapshot(
                        configured = computeConfiguredSnapshot(configs),
                        visible = computeVisibleSnapshot(
                            apps = apps,
                            configs = configs,
                            showSystemApps = filters.showSystemApps,
                            defaultAction = defaultsItem.defaultAction,
                            filter = filters.filter,
                        ),
                    ).also {
                        cachedSnapshotKey = key
                        cachedSnapshot = it
                    }
                }
            }
            val baseItems = buildNotificationAppListItems(
                apps = apps,
                configs = configs,
                query = filters.query,
                showSystemApps = filters.showSystemApps,
                filter = filters.filter,
                defaults = defaultsItem,
                configuredSnapshot = snapshot.configured,
                visibleSnapshot = snapshot.visible,
            )
            BaseListState(
                apps = apps,
                configs = configs,
                defaults = defaultsItem,
                query = filters.query,
                showSystemApps = filters.showSystemApps,
                filter = filters.filter,
                configuredSnapshot = snapshot.configured,
                visibleSnapshot = snapshot.visible,
                visibleAppPackages = visibleAppPackages(baseItems),
                allowedCount = countAllowedApps(
                    apps = apps,
                    configs = configs,
                    showSystemApps = filters.showSystemApps,
                    defaultAction = defaultsItem.defaultAction,
                ),
            )
        }
    }.onEach { base ->
        if (base != null) {
            _selectedPackages.update { selected ->
                val intersected = selected intersect base.visibleAppPackages
                if (intersected.size == selected.size) selected else intersected
            }
        }
    }

    /**
     * Full reactive UI state for [NotificationAppListActivity].
     */
    val uiState: StateFlow<NotificationAppListUiState> = combine(
        baseListState,
        _selectionMode,
        _selectedPackages,
        _filter,
    ) { base, inSelectionMode, selected, currentFilter ->
        if (base == null) {
            NotificationAppListUiState(
                items = null,
                allowedCount = 0,
                filter = currentFilter,
                selectionMode = inSelectionMode,
                selectedPackages = emptySet(),
                visibleAppPackages = emptySet(),
            )
        } else {
            val effectiveSelected = if (inSelectionMode) {
                selected intersect base.visibleAppPackages
            } else {
                emptySet()
            }
            val items = buildNotificationAppListItems(
                apps = base.apps,
                configs = base.configs,
                query = base.query,
                showSystemApps = base.showSystemApps,
                filter = base.filter,
                defaults = base.defaults,
                configuredSnapshot = base.configuredSnapshot,
                visibleSnapshot = base.visibleSnapshot,
                selectionMode = inSelectionMode,
                selectedPackages = effectiveSelected,
            )
            NotificationAppListUiState(
                items = items,
                allowedCount = base.allowedCount,
                filter = base.filter,
                selectionMode = inSelectionMode,
                selectedPackages = effectiveSelected,
                visibleAppPackages = base.visibleAppPackages,
            )
        }
    }.flowOn(Dispatchers.Default).stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        NotificationAppListUiState(),
    )

    init {
        viewModelScope.launch {
            installedApps.value = withContext(Dispatchers.IO) { loadInstalledApps(getApplication()) }
        }
        viewModelScope.launch {
            defaults.value = withContext(Dispatchers.IO) {
                NotificationAppListItem.Defaults(
                    NotificationAppRepository.getDefaultAction(),
                    GBApplication.getPrefs().getBoolean(
                        NotificationListener.PREF_MEDIA_IGNORES_APP_LIST,
                        NotificationListener.DEFAULT_MEDIA_IGNORES_APP_LIST,
                    ),
                    GBApplication.getPrefs().getBoolean(PREF_CALLS_IGNORE_LIST, true),
                )
            }
        }
    }

    fun setQuery(newQuery: String) {
        _query.value = newQuery
    }

    fun setShowSystemApps(show: Boolean) {
        _showSystemApps.value = show
    }

    fun setFilter(newFilter: NotificationAppListFilter) {
        _filter.value = newFilter
    }

    fun setDefaultAction(action: NotificationDefaultAction) {
        NotificationAppRepository.setDefaultAction(action)
        defaults.update { it?.copy(defaultAction = action) }
    }

    fun setWhitelistMode(enabled: Boolean) {
        setDefaultAction(if (enabled) NotificationDefaultAction.DO_NOT_SEND else NotificationDefaultAction.SEND)
    }

    fun setMediaIgnoresList(enabled: Boolean) {
        LOG.debug("Storing {} = {}", NotificationListener.PREF_MEDIA_IGNORES_APP_LIST, enabled)
        GBApplication.getPrefs().preferences.edit { putBoolean(NotificationListener.PREF_MEDIA_IGNORES_APP_LIST, enabled) }
        defaults.update { it?.copy(mediaIgnoresList = enabled) }
    }

    fun setCallsIgnoreList(enabled: Boolean) {
        LOG.debug("Storing {} = {}", PREF_CALLS_IGNORE_LIST, enabled)
        GBApplication.getPrefs().preferences.edit { putBoolean(PREF_CALLS_IGNORE_LIST, enabled) }
        defaults.update { it?.copy(callsIgnoreList = enabled) }
    }

    fun setAppEnabled(packageName: String, enable: Boolean) {
        if (packageName == NotificationAppConfig.ALL_APPS) {
            return
        }
        val defaultAction = defaults.value?.defaultAction ?: NotificationAppRepository.getDefaultAction()
        NotificationAppEditor.update(
            packageName = packageName,
            onFailure = { _rollbackPackage.tryEmit(packageName) },
        ) { current ->
            toggleSendState(current, defaultAction, enable)
        }
    }

    fun enterSelectionMode(initialPackage: String? = null) {
        _selectionMode.value = true
        _selectedPackages.value = if (initialPackage != null && initialPackage != NotificationAppConfig.ALL_APPS) {
            setOf(initialPackage)
        } else {
            emptySet()
        }
    }

    fun exitSelectionMode() {
        _selectionMode.value = false
        _selectedPackages.value = emptySet()
    }

    fun toggleSelection(packageName: String) {
        if (!_selectionMode.value || packageName == NotificationAppConfig.ALL_APPS) {
            return
        }
        _selectedPackages.update { current ->
            if (packageName in current) current - packageName else current + packageName
        }
    }

    fun selectAllVisible() {
        if (!_selectionMode.value) {
            _selectionMode.value = true
        }
        _selectedPackages.value = uiState.value.visibleAppPackages
    }

    fun allowSelected() {
        applyBatchSendState { current, defaultAction -> toggleSendState(current, defaultAction, true) }
    }

    fun blockSelected() {
        applyBatchSendState { current, defaultAction -> toggleSendState(current, defaultAction, false) }
    }

    fun resetSelectedToDefault() {
        applyBatchSendState { current, _ -> resetSendStateOnly(current) }
    }

    fun resetAll() {
        NotificationAppEditor.launch(
            onSuccess = {
                exitSelectionMode()
                refreshSnapshots()
            },
        ) {
            NotificationAppRepository.resetAll()
        }
    }

    private fun applyBatchSendState(
        transform: (NotificationAppConfig, NotificationDefaultAction) -> NotificationAppConfig,
    ) {
        val targets = _selectedPackages.value intersect uiState.value.visibleAppPackages
        if (targets.isEmpty()) {
            return
        }
        val defaultAction = defaults.value?.defaultAction ?: NotificationAppRepository.getDefaultAction()
        NotificationAppEditor.updateBatch(
            packageNames = targets,
            onSuccess = {
                exitSelectionMode()
                refreshSnapshots()
            },
        ) { current ->
            transform(current, defaultAction)
        }
    }

    private fun refreshSnapshots() {
        snapshotGeneration.update { it + 1 }
    }

    private suspend fun loadInstalledApps(context: Context): List<InstalledApp> = coroutineScope {
        val pm = context.packageManager
        val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val launchable = pm.queryIntentActivities(launcherIntent, 0).map { it.activityInfo.packageName }.toSet()
        val packages = pm.getInstalledPackages(0)
        val ownPackages = packages.map { it.packageName }.toSet()
        val profileActivities = NotificationUtils.getOtherProfileActivities(context).filter { it.applicationInfo.packageName !in ownPackages }

        val apps = packages.chunked(LABEL_BATCH_SIZE).map { batch ->
            async(Dispatchers.IO) {
                batch.map { info ->
                    val appInfo = info.applicationInfo
                    val label = appInfo?.let { pm.getApplicationLabel(it).toString() } ?: info.packageName
                    val system =
                        appInfo != null && (appInfo.flags and ApplicationInfo.FLAG_SYSTEM) != 0 && info.packageName !in launchable
                    InstalledApp(info.packageName, label, system)
                }
            }
        }.awaitAll().flatten() + profileActivities.distinctBy { it.applicationInfo.packageName }.map {
            InstalledApp(it.applicationInfo.packageName, it.label.toString(), false)
        }
        LOG.debug("Loaded {} applications", apps.size)
        apps
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(NotificationAppListViewModel::class.java)

        private const val PREF_CALLS_IGNORE_LIST = "notification_calls_ignore_application_list"
        private const val LABEL_BATCH_SIZE = 50
    }
}
