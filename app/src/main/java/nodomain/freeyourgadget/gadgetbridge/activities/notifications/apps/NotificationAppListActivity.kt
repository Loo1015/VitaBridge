package nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps

import android.content.Intent
import android.os.Bundle
import android.view.Menu
import android.view.MenuItem
import androidx.activity.viewModels
import androidx.appcompat.view.ActionMode
import androidx.appcompat.widget.SearchView
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.ActivityNotificationAppListBinding
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationDefaultAction
import nodomain.freeyourgadget.gadgetbridge.util.BarShade
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import android.text.Editable
import android.text.TextWatcher
import android.view.View
import android.widget.EditText
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat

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
            supportActionBar?.hide()
            findViewById<View?>(R.id.vb_notif_list_root)?.let { VitaBridgeUiMode.applyPaperOrBlackBackground(it) }
            findViewById<View?>(R.id.vb_notif_header)?.let { header ->
                val baseLeft = header.paddingLeft
                val baseTop = header.paddingTop
                val baseRight = header.paddingRight
                val baseBottom = header.paddingBottom
                ViewCompat.setOnApplyWindowInsetsListener(header) { v, insets ->
                    val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                    v.setPadding(baseLeft + bars.left, baseTop + bars.top, baseRight + bars.right, baseBottom)
                    insets
                }
            }
            findViewById<View?>(R.id.vb_notif_back)?.let { back ->
                VitaBridgeUiMode.applyRippleForeground(back, 20)
                back.setOnClickListener { finish() }
            }
            val searchClear = findViewById<View?>(R.id.vb_notif_search_clear)
            val searchInput = findViewById<EditText?>(R.id.vb_notif_search_input)
            searchClear?.setOnClickListener { searchInput?.setText("") }
            searchInput?.addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    val q = s?.toString().orEmpty()
                    searchClear?.visibility = if (q.isNotEmpty()) View.VISIBLE else View.GONE
                    viewModel.setQuery(q)
                }
            })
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
                        binding.notificationAppAllowedCount.text =
                            getString(R.string.notification_apps_allowed_count, state.allowedCount)
                        syncFilterChip(state.filter)
                        adapter.submitList(state.items.orEmpty())
                        updateActionMode(state)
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
                VitaBridgeDialogs.showConfirm(
                    this,
                    getText(R.string.notification_apps_reset_all),
                    getText(R.string.notification_apps_reset_all_confirm),
                    getText(R.string.reset),
                    destructive = true,
                    badgeIcon = R.drawable.ic_vb_info,
                ) { viewModel.resetAll() }
                return true
            }
        }
        return super.onOptionsItemSelected(item)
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
