package nodomain.freeyourgadget.gadgetbridge.activities.notifications.apps

import android.graphics.drawable.Drawable
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CompoundButton
import android.widget.Switch
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.core.view.AccessibilityDelegateCompat
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat
import androidx.core.view.isVisible
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.databinding.ItemNotificationAppBinding
import nodomain.freeyourgadget.gadgetbridge.databinding.ItemNotificationAppDefaultsBinding
import nodomain.freeyourgadget.gadgetbridge.databinding.ItemNotificationAppSectionBinding
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationAppConfig
import nodomain.freeyourgadget.gadgetbridge.externalevents.notifications.apps.NotificationDefaultAction
import nodomain.freeyourgadget.gadgetbridge.util.NotificationUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import kotlin.math.roundToInt

class NotificationAppListAdapter(
    private val scope: CoroutineScope,
    private val onDefaultActionClick: (NotificationDefaultAction) -> Unit,
    private val onWhitelistModeChange: (Boolean) -> Unit,
    private val onMediaIgnoresListChange: (Boolean) -> Unit,
    private val onCallsIgnoreListChange: (Boolean) -> Unit,
    private val onAppClick: (packageName: String) -> Unit,
    private val onAppLongClick: (packageName: String) -> Unit,
    private val onAppSwitchChange: (packageName: String, enabled: Boolean) -> Unit,
    private val onAppSelectionToggle: (packageName: String) -> Unit,
) : ListAdapter<NotificationAppListItem, RecyclerView.ViewHolder>(DIFF) {
    private val icons = LruCache<String, Drawable>(ICON_CACHE_SIZE)

    private data class AppChangePayload(
        val chipsChanged: Boolean,
        val toggleChanged: Boolean,
    )

    override fun getItemViewType(position: Int): Int = when (getItem(position)) {
        is NotificationAppListItem.Defaults -> TYPE_DEFAULTS
        is NotificationAppListItem.AllApps -> TYPE_ALL_APPS
        is NotificationAppListItem.Section -> TYPE_SECTION
        is NotificationAppListItem.App -> TYPE_APP
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            TYPE_DEFAULTS -> DefaultsViewHolder(ItemNotificationAppDefaultsBinding.inflate(inflater, parent, false))
            TYPE_SECTION -> SectionViewHolder(ItemNotificationAppSectionBinding.inflate(inflater, parent, false))
            else -> AppViewHolder(ItemNotificationAppBinding.inflate(inflater, parent, false))
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is NotificationAppListItem.Defaults -> (holder as DefaultsViewHolder).bind(item)
            is NotificationAppListItem.AllApps -> (holder as AppViewHolder).bindAllApps(item)
            is NotificationAppListItem.Section -> (holder as SectionViewHolder).binding.notificationAppSectionTitle.setText(
                item.title
            )

            is NotificationAppListItem.App -> (holder as AppViewHolder).bindApp(item)
        }
    }

    override fun onBindViewHolder(
        holder: RecyclerView.ViewHolder,
        position: Int,
        payloads: MutableList<Any>,
    ) {
        val appPayloads = payloads.filterIsInstance<AppChangePayload>()
        if (appPayloads.isNotEmpty() && appPayloads.size == payloads.size && holder is AppViewHolder) {
            val item = getItem(position) as? NotificationAppListItem.App
            if (item != null) {
                holder.bindAppPartial(
                    item = item,
                    chipsChanged = appPayloads.any { it.chipsChanged },
                    toggleChanged = appPayloads.any { it.toggleChanged },
                )
                return
            }
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
        (holder as? AppViewHolder)?.let {
            it.cancelIconLoad()
            it.binding.notificationAppSwitch.setOnCheckedChangeListener(null)
        }
    }

    /**
     * Rebinds the switch/checkbox state of [packageName] (used to roll back failed writes)
     * without reloading its app icon.
     */
    fun rebindPackage(packageName: String) {
        val index = currentList.indexOfFirst {
            it is NotificationAppListItem.App && it.packageName == packageName
        }
        if (index != -1) {
            notifyItemChanged(index, AppChangePayload(chipsChanged = false, toggleChanged = true))
        }
    }

    private inner class DefaultsViewHolder(val binding: ItemNotificationAppDefaultsBinding) :
        RecyclerView.ViewHolder(binding.root) {
        init {
            if (VitaBridgeUiMode.isEnabled()) {
                binding.notificationAppDefaultAction.isVisible = false
                exposeSwitchState(binding.notificationAppWhitelistModeRow, binding.notificationAppWhitelistMode)
                exposeSwitchState(binding.notificationAppMediaIgnoresListRow, binding.notificationAppMediaIgnoresList)
                exposeSwitchState(binding.notificationAppCallsIgnoreListRow, binding.notificationAppCallsIgnoreList)
                val context = binding.root.context
                if (VitaBridgeUiMode.isContrastingSurfaces(context)) {
                    val card = binding.root.findViewById<MaterialCardView>(R.id.vb_notif_defaults_card)
                    card.strokeWidth = context.resources.displayMetrics.density.roundToInt()
                }
            }
        }

        private fun exposeSwitchState(row: View, toggle: CompoundButton) {
            ViewCompat.setAccessibilityDelegate(row, object : AccessibilityDelegateCompat() {
                override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfoCompat) {
                    super.onInitializeAccessibilityNodeInfo(host, info)
                    info.className = Switch::class.java.name
                    info.isCheckable = true
                    info.setChecked(
                        if (toggle.isChecked) AccessibilityNodeInfoCompat.CHECKED_STATE_TRUE
                        else AccessibilityNodeInfoCompat.CHECKED_STATE_FALSE,
                    )
                }
            })
        }

        fun bind(item: NotificationAppListItem.Defaults) {
            binding.notificationAppDefaultActionValue.setText(item.defaultAction.label)
            binding.notificationAppDefaultAction.setOnClickListener { onDefaultActionClick(item.defaultAction) }
            binding.notificationAppWhitelistMode.isChecked =
                item.defaultAction == NotificationDefaultAction.DO_NOT_SEND
            binding.notificationAppWhitelistModeRow.setOnClickListener {
                onWhitelistModeChange(!binding.notificationAppWhitelistMode.isChecked)
            }
            binding.notificationAppMediaIgnoresList.isChecked = item.mediaIgnoresList
            binding.notificationAppMediaIgnoresListRow.setOnClickListener {
                onMediaIgnoresListChange(!binding.notificationAppMediaIgnoresList.isChecked)
            }
            binding.notificationAppCallsIgnoreList.isChecked = item.callsIgnoreList
            binding.notificationAppCallsIgnoreListRow.setOnClickListener {
                onCallsIgnoreListChange(!binding.notificationAppCallsIgnoreList.isChecked)
            }
        }
    }

    private class SectionViewHolder(val binding: ItemNotificationAppSectionBinding) :
        RecyclerView.ViewHolder(binding.root)

    private inner class AppViewHolder(val binding: ItemNotificationAppBinding) : RecyclerView.ViewHolder(binding.root) {
        private var iconJob: Job? = null

        fun bindAllApps(item: NotificationAppListItem.AllApps) {
            val context = binding.root.context
            cancelIconLoad()
            binding.notificationAppIcon.setImageResource(R.drawable.ic_action_manage_apps)
            binding.notificationAppLabel.setText(R.string.notification_apps_all_apps)
            binding.notificationAppPackage.setText(R.string.notification_apps_all_apps_summary)
            binding.notificationAppPackage.isVisible = true
            bindChips(
                binding.notificationAppChips,
                notificationAppChips(context, item.config, installed = true, includeSendState = false),
            )
            binding.notificationAppSwitch.setOnCheckedChangeListener(null)
            binding.notificationAppSwitch.isVisible = false
            binding.notificationAppCheckbox.isVisible = false
            applySelectedBorder(selected = false)
            binding.root.setOnLongClickListener(null)
            binding.root.setOnClickListener { onAppClick(NotificationAppConfig.ALL_APPS) }
        }

        fun bindApp(item: NotificationAppListItem.App) {
            bindIcon(item)
            binding.notificationAppLabel.text = item.label
            if (VitaBridgeUiMode.isEnabled()) {
                binding.notificationAppPackage.isVisible = !item.installed
                binding.notificationAppPackage.setText(R.string.vb_notif_not_installed)
            } else {
                binding.notificationAppPackage.isVisible = true
                binding.notificationAppPackage.text = item.packageName
            }
            bindAppChips(item)
            bindControls(item)
        }

        fun bindAppPartial(
            item: NotificationAppListItem.App,
            chipsChanged: Boolean,
            toggleChanged: Boolean,
        ) {
            if (chipsChanged) {
                bindAppChips(item)
            }
            if (toggleChanged) {
                bindControls(item)
            }
        }

        private fun bindControls(item: NotificationAppListItem.App) {
            val switchView = binding.notificationAppSwitch
            switchView.setOnCheckedChangeListener(null)
            switchView.isChecked = item.effectiveEnabled
            switchView.contentDescription = item.label
            switchView.isVisible = !item.selectionMode

            binding.notificationAppCheckbox.isVisible = item.selectionMode
            binding.notificationAppCheckbox.isChecked = item.selected
            applySelectedBorder(item.selectionMode && item.selected)

            if (!item.selectionMode) {
                switchView.setOnCheckedChangeListener { _, isChecked ->
                    onAppSwitchChange(item.packageName, isChecked)
                }
                binding.root.setOnClickListener { onAppClick(item.packageName) }
                binding.root.setOnLongClickListener {
                    onAppLongClick(item.packageName)
                    true
                }
            } else {
                binding.root.setOnClickListener { onAppSelectionToggle(item.packageName) }
                binding.root.setOnLongClickListener(null)
            }
        }

        private fun applySelectedBorder(selected: Boolean) {
            val card = binding.root
            val density = card.resources.displayMetrics.density
            if (VitaBridgeUiMode.isEnabled()) {
                card.isSelected = selected
                card.strokeWidth = when {
                    selected -> (2f * density).roundToInt()
                    VitaBridgeUiMode.isContrastingSurfaces(card.context) -> density.roundToInt()
                    else -> 0
                }
                card.strokeColor = ContextCompat.getColor(card.context, if (selected) R.color.vb_teal else R.color.vb_hair)
                return
            }
            card.strokeWidth = ((if (selected) 2f else 1f) * density).roundToInt()
            card.strokeColor = if (selected) {
                MaterialColors.getColor(card, androidx.appcompat.R.attr.colorPrimary)
            } else {
                MaterialColors.getColor(card, R.attr.stat_tile_border)
            }
        }

        fun cancelIconLoad() {
            iconJob?.cancel()
            iconJob = null
        }

        private fun bindIcon(item: NotificationAppListItem.App) {
            cancelIconLoad()
            val context = binding.root.context
            val cached = icons[item.packageName]
            binding.notificationAppIcon.setImageDrawable(cached ?: context.packageManager.defaultActivityIcon)
            if (cached != null || !item.installed) {
                return
            }
            iconJob = scope.launch {
                val icon = withContext(Dispatchers.IO) {
                    NotificationUtils.getAppIcon(context, item.packageName)?.also { icons.put(item.packageName, it) }
                } ?: return@launch
                binding.notificationAppIcon.setImageDrawable(icon)
            }
        }

        private fun bindAppChips(item: NotificationAppListItem.App) {
            bindChips(
                binding.notificationAppChips,
                notificationAppChips(
                    binding.root.context,
                    item.config,
                    // VitaBridge presents the installation status as the subtitle.
                    installed = item.installed || VitaBridgeUiMode.isEnabled(),
                    includeSendState = false,
                ),
            )
        }

        private fun bindChips(group: ChipGroup, texts: List<String>) {
            group.isVisible = texts.isNotEmpty()
            while (group.childCount > texts.size) {
                group.removeViewAt(group.childCount - 1)
            }
            texts.forEachIndexed { i, chipText ->
                val chip = group.getChildAt(i) as? TextView
                    ?: (LayoutInflater.from(group.context)
                        .inflate(R.layout.item_notification_app_chip, group, false) as TextView).also {
                        group.addView(it)
                    }
                chip.text = chipText
            }
        }
    }

    companion object {
        private const val TYPE_DEFAULTS = 0
        private const val TYPE_ALL_APPS = 1
        private const val TYPE_SECTION = 2
        private const val TYPE_APP = 3

        private const val ICON_CACHE_SIZE = 200

        private val DIFF = object : DiffUtil.ItemCallback<NotificationAppListItem>() {
            override fun areItemsTheSame(oldItem: NotificationAppListItem, newItem: NotificationAppListItem): Boolean =
                oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: NotificationAppListItem,
                newItem: NotificationAppListItem,
            ): Boolean =
                oldItem == newItem

            override fun getChangePayload(
                oldItem: NotificationAppListItem,
                newItem: NotificationAppListItem,
            ): Any? {
                if (oldItem is NotificationAppListItem.App && newItem is NotificationAppListItem.App) {
                    val identityChanged = oldItem.label != newItem.label || oldItem.installed != newItem.installed
                    val chipsChanged = oldItem.config != newItem.config || oldItem.installed != newItem.installed
                    val toggleChanged = oldItem.effectiveEnabled != newItem.effectiveEnabled ||
                        oldItem.selectionMode != newItem.selectionMode ||
                        oldItem.selected != newItem.selected
                    if (!identityChanged && (chipsChanged || toggleChanged)) {
                        return AppChangePayload(
                            chipsChanged = chipsChanged,
                            toggleChanged = toggleChanged,
                        )
                    }
                }
                return null
            }
        }
    }
}
