package nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps

import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.widget.EditText
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.viewModels
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.SearchView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityNotificationAppListBinding
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationDefaultAction
import nodomain.freeyourgadget.gadgetbridge.util.BarShade
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

class NotificationAppListActivity : AbstractGBActivity() {
    private val viewModel: NotificationAppListViewModel by viewModels()
    private lateinit var binding: ActivityNotificationAppListBinding
    private lateinit var adapter: NotificationAppListAdapter
    private var actionMode: ActionMode? = null
    private var syncingFilterChip = false

    private val actionModeCallback = object : ActionMode.Callback {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            mode.menuInflater.inflate(R.menu.menu_notification_app_list_action_mode, menu)
            return true
        }

        override fun onPrepareActionMode(mode: ActionMode, menu: Menu): Boolean {
            val state = viewModel.uiState.value
            val selectedCount = state.selectedPackages.size
            val hasSelection = selectedCount > 0
            val hasVisibleApps = state.visibleAppPackages.isNotEmpty()
            mode.title = getString(R.string.notification_apps_selected_count, selectedCount)

            menu.findItem(R.id.notification_app_list_action_select_all)?.apply {
                isEnabled = hasVisibleApps
                icon?.alpha = if (hasVisibleApps) ALPHA_ENABLED else ALPHA_DISABLED
            }
            listOf(
                R.id.notification_app_list_action_allow,
                R.id.notification_app_list_action_block,
                R.id.notification_app_list_action_reset_default,
            ).forEach { id ->
                menu.findItem(id)?.apply {
                    isEnabled = hasSelection
                    icon?.alpha = if (hasSelection) ALPHA_ENABLED else ALPHA_DISABLED
                }
            }
            return true
        }

        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean =
            when (item.itemId) {
                R.id.notification_app_list_action_select_all -> {
                    viewModel.selectAllVisible()
                    true
                }

                R.id.notification_app_list_action_allow -> {
                    viewModel.allowSelected()
                    true
                }

                R.id.notification_app_list_action_block -> {
                    viewModel.blockSelected()
                    true
                }

                R.id.notification_app_list_action_reset_default -> {
                    viewModel.resetSelectedToDefault()
                    true
                }

                else -> false
            }

        override fun onDestroyActionMode(mode: ActionMode) {
            actionMode = null
            if (!isChangingConfigurations) {
                viewModel.exitSelectionMode()
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityNotificationAppListBinding.inflate(layoutInflater)
        setContentView(binding.root)
        if (VitaBridgeUiMode.isEnabled()) {
            setupVitaBridgeLayout()
        } else if (BarShade.continuesToolbar(this, R.attr.toolbar_bg)) {
            setTopShade(binding.notificationAppFilterShade.root)
        }

        adapter = NotificationAppListAdapter(
            scope = lifecycleScope,
            onDefaultActionClick = { showDefaultActionDialog(it) },
            onWhitelistModeChange = { viewModel.setWhitelistMode(it) },
            onMediaIgnoresListChange = { viewModel.setMediaIgnoresList(it) },
            onCallsIgnoreListChange = { viewModel.setCallsIgnoreList(it) },
            onAppClick = { appPackageName ->
                startActivity(
                    Intent(this, NotificationAppSettingsActivity::class.java)
                        .putExtra(NotificationAppSettingsActivity.EXTRA_PACKAGE_NAME, appPackageName)
                )
            },
            onAppLongClick = { viewModel.enterSelectionMode(it) },
            onAppSwitchChange = { packageName, enabled -> viewModel.setAppEnabled(packageName, enabled) },
            onAppSelectionToggle = { viewModel.toggleSelection(it) },
        )
        binding.notificationAppList.layoutManager = LinearLayoutManager(this)
        binding.notificationAppList.adapter = adapter

        binding.notificationAppFilterChips.setOnCheckedStateChangeListener { _, checkedIds ->
            if (syncingFilterChip) {
                return@setOnCheckedStateChangeListener
            }
            val filter = when (checkedIds.firstOrNull()) {
                R.id.notification_app_filter_allowed -> NotificationAppListFilter.ALLOWED
                R.id.notification_app_filter_blocked -> NotificationAppListFilter.BLOCKED
                R.id.notification_app_filter_customized -> NotificationAppListFilter.CUSTOMIZED
                else -> NotificationAppListFilter.ALL
            }
            viewModel.setFilter(filter)
        }

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.uiState.collect { state ->
                        binding.notificationAppListLoading.isVisible = state.items == null
                        binding.notificationAppListEmpty.isVisible = state.items != null && state.items.isEmpty()
                        val countLabel = if (VitaBridgeUiMode.isEnabled()) R.string.vb_notif_allowed_count
                            else R.string.notification_apps_allowed_count
                        binding.notificationAppAllowedCount.text = getString(countLabel, state.allowedCount)
                        syncFilterChip(state.filter)
                        adapter.submitList(state.items.orEmpty())
                        if (!VitaBridgeUiMode.isEnabled()) updateActionMode(state)
                    }
                }
                launch {
                    viewModel.rollbackPackage.collect { packageName ->
                        adapter.rebindPackage(packageName)
                    }
                }
            }
        }
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        if (VitaBridgeUiMode.isEnabled()) return super.onCreateOptionsMenu(menu)
        menuInflater.inflate(R.menu.menu_notification_app_list, menu)
        val searchItem = menu.findItem(R.id.notification_app_list_search)
        val searchView = searchItem.actionView as SearchView
        val query = viewModel.query.value
        if (query.isNotEmpty()) {
            searchItem.expandActionView()
            searchView.setQuery(query, false)
        }
        searchView.setOnQueryTextListener(object : SearchView.OnQueryTextListener {
            override fun onQueryTextSubmit(query: String?): Boolean = false

            override fun onQueryTextChange(newText: String?): Boolean {
                viewModel.setQuery(newText.orEmpty())
                return true
            }
        })
        menu.findItem(R.id.notification_app_list_show_system).isChecked = viewModel.showSystemApps.value
        return super.onCreateOptionsMenu(menu)
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean {
        when (item.itemId) {
            android.R.id.home -> {
                finish()
                return true
            }

            R.id.notification_app_list_batch_manage -> {
                viewModel.enterSelectionMode()
                return true
            }

            R.id.notification_app_list_show_system -> {
                item.isChecked = !item.isChecked
                viewModel.setShowSystemApps(item.isChecked)
                return true
            }

            R.id.notification_app_list_reset_all -> {
                showResetAllDialog()
                return true
            }
        }
        return super.onOptionsItemSelected(item)
    }

    private fun setupVitaBridgeLayout() {
        supportActionBar?.hide()
        setTopShade(null)
        // Keep the transparent status bar and any area outside the content on the same canvas.
        val canvasColor = VitaBridgeUiMode.canvasColor(this)
        window.setBackgroundDrawable(ColorDrawable(canvasColor))
        binding.root.setBackgroundColor(canvasColor)
        val topZone = findViewById<View>(R.id.vb_notif_top_zone)
        findViewById<View>(R.id.vb_notif_back).apply {
            VitaBridgeUiMode.applyRippleForeground(this, 20)
            setOnClickListener { onBackPressedDispatcher.onBackPressed() }
        }
        findViewById<View>(R.id.vb_notif_more).apply {
            VitaBridgeUiMode.applyRippleForeground(this, 20)
            setOnClickListener { showVitaBridgeMenu() }
        }

        val searchClear = findViewById<View>(R.id.vb_notif_search_clear)
        val searchInput = findViewById<EditText>(R.id.vb_notif_search_input)
        val query = viewModel.query.value
        searchInput.setText(query)
        searchClear.isVisible = query.isNotEmpty()
        VitaBridgeUiMode.applyRippleForeground(searchClear, 22)
        searchClear.setOnClickListener { searchInput.text.clear() }
        searchInput.doAfterTextChanged { text ->
            val newQuery = text?.toString().orEmpty()
            searchClear.isVisible = newQuery.isNotEmpty()
            viewModel.setQuery(newQuery)
        }

        val list = binding.notificationAppList
        val divider = findViewById<View>(R.id.vb_notif_top_divider)
        fun updateScrollDivider() {
            divider.visibility = if (list.canScrollVertically(-1)) View.VISIBLE else View.INVISIBLE
        }
        list.addOnScrollListener(object : RecyclerView.OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = updateScrollDivider()
        })
        list.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> updateScrollDivider() }

        val batchBar = findViewById<View>(R.id.vb_notif_batch_bar)
        val selectionCount = findViewById<TextView>(R.id.vb_notif_selection_count)
        val selectAll = findViewById<View>(R.id.vb_notif_select_all)
        val allow = findViewById<View>(R.id.vb_notif_allow)
        val block = findViewById<View>(R.id.vb_notif_block)
        val reset = findViewById<View>(R.id.vb_notif_reset_default)
        val done = findViewById<View>(R.id.vb_notif_done)
        selectAll.setOnClickListener { viewModel.selectAllVisible() }
        allow.setOnClickListener { viewModel.allowSelected() }
        block.setOnClickListener { viewModel.blockSelected() }
        reset.setOnClickListener { viewModel.resetSelectedToDefault() }
        done.setOnClickListener { viewModel.exitSelectionMode() }
        listOf(selectAll, allow, block, reset, done).forEach { VitaBridgeUiMode.applyRippleForeground(it, 18) }

        val selectionBack = object : OnBackPressedCallback(viewModel.selectionMode.value) {
            override fun handleOnBackPressed() = viewModel.exitSelectionMode()
        }
        onBackPressedDispatcher.addCallback(this, selectionBack)

        val content = findViewById<View>(android.R.id.content)
        ViewCompat.setOnApplyWindowInsetsListener(content, null)
        content.setPadding(0, 0, 0, 0)
        val listBottom = list.paddingBottom
        var bottomInset = 0
        fun updateBottomPadding() {
            // The batch bar occupies its own space below the list when visible.
            list.setPadding(0, list.paddingTop, 0, listBottom + if (batchBar.isVisible) 0 else bottomInset)
            batchBar.setPadding(0, 0, 0, bottomInset)
        }
        ViewCompat.setOnApplyWindowInsetsListener(binding.root) { root, insets ->
            val safe = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            bottomInset = maxOf(safe.bottom, insets.getInsets(WindowInsetsCompat.Type.ime()).bottom)
            root.setPadding(safe.left, 0, safe.right, 0)
            topZone.setPadding(0, safe.top, 0, 0)
            updateBottomPadding()
            insets
        }
        ViewCompat.requestApplyInsets(binding.root)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    viewModel.selectionMode.collect { selecting ->
                        selectionBack.isEnabled = selecting
                        batchBar.isVisible = selecting
                        updateBottomPadding()
                    }
                }
                launch {
                    viewModel.uiState.collect { state ->
                        selectionCount.text = getString(R.string.vb_notif_selected_count, state.selectedPackages.size)
                        selectAll.isEnabled = state.visibleAppPackages.isNotEmpty()
                        val hasSelection = state.selectedPackages.isNotEmpty()
                        allow.isEnabled = hasSelection
                        block.isEnabled = hasSelection
                        reset.isEnabled = hasSelection
                        listOf(selectAll, allow, block, reset).forEach { it.alpha = if (it.isEnabled) 1f else 0.45f }
                    }
                }
            }
        }
    }

    private fun showVitaBridgeMenu() {
        val showSystemApps = !viewModel.showSystemApps.value
        val systemAppsLabel = if (showSystemApps) R.string.notification_apps_show_system_apps
            else R.string.vb_notif_hide_system_apps
        val items = listOf(systemAppsLabel, R.string.notification_apps_batch_manage, R.string.vb_notif_reset_all)
            .map { VitaBridgeDialogs.ChoiceItem(getText(it)) }
        VitaBridgeDialogs.showActionList(this, getText(R.string.vb_notif_more), items) { index ->
            when (index) {
                0 -> viewModel.setShowSystemApps(showSystemApps)
                1 -> viewModel.enterSelectionMode()
                2 -> showResetAllDialog()
            }
        }
    }

    private fun showResetAllDialog() {
        val title = if (VitaBridgeUiMode.isEnabled()) R.string.vb_notif_reset_all else R.string.notification_apps_reset_all
        VitaBridgeDialogs.showConfirm(
            this,
            getText(title),
            getText(R.string.notification_apps_reset_all_confirm),
            getText(R.string.reset),
            destructive = true,
            badgeIcon = R.drawable.ic_vb_info,
        ) { viewModel.resetAll() }
    }

    private fun syncFilterChip(filter: NotificationAppListFilter) {
        val targetChipId = when (filter) {
            NotificationAppListFilter.ALL -> R.id.notification_app_filter_all
            NotificationAppListFilter.ALLOWED -> R.id.notification_app_filter_allowed
            NotificationAppListFilter.BLOCKED -> R.id.notification_app_filter_blocked
            NotificationAppListFilter.CUSTOMIZED -> R.id.notification_app_filter_customized
        }
        if (binding.notificationAppFilterChips.checkedChipId != targetChipId) {
            syncingFilterChip = true
            binding.notificationAppFilterChips.check(targetChipId)
            syncingFilterChip = false
        }
    }

    private fun updateActionMode(state: NotificationAppListUiState) {
        if (!state.selectionMode) {
            actionMode?.finish()
            return
        }
        val mode = actionMode ?: startSupportActionMode(actionModeCallback)?.also { actionMode = it } ?: return
        mode.invalidate()
    }

    private fun showDefaultActionDialog(current: NotificationDefaultAction) {
        val actions = NotificationDefaultAction.entries
        val items = actions.map { action ->
            val hint = when (action) {
                NotificationDefaultAction.SEND -> R.string.vb_notification_default_send_hint
                NotificationDefaultAction.DO_NOT_SEND -> R.string.vb_notification_default_block_hint
            }
            VitaBridgeDialogs.ChoiceItem(getText(action.label), getText(hint))
        }
        VitaBridgeDialogs.showSingleChoice(
            this, getText(R.string.notification_apps_default_action), items, actions.indexOf(current),
        ) { viewModel.setDefaultAction(actions[it]) }
    }

    companion object {
        private const val ALPHA_ENABLED = 255
        private const val ALPHA_DISABLED = 96
    }
}
