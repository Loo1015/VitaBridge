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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.fragment.app.Fragment
import androidx.lifecycle.lifecycleScope
import androidx.localbroadcastmanager.content.LocalBroadcastManager
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AboutActivity
import nodomain.freeyourgadget.gadgetbridge.activities.AboutUserPreferencesActivity
import nodomain.freeyourgadget.gadgetbridge.activities.SettingsActivity
import nodomain.freeyourgadget.gadgetbridge.databinding.FragmentVbSettingsBinding
import nodomain.freeyourgadget.gadgetbridge.model.ActivityUser
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScaleWeightSync
import java.text.NumberFormat
import java.util.Locale

/**
 * VitaBridge Tab 4 ("设置"):
 * - Top-right new VitaBridge vector brand icon
 * - Pinned search bar -> full-text SearchPreference index
 * - Profile card -> auto-synced scale weight + height + step goal
 * - "常用" 5 plain-language rows (Notifications hub, Health Connect, Webhook, JSONL auto-export, 5-item Keep-Alive check)
 * - "更多设置" 2x3 card grid cleanly separating Appearance, Connection (+ Scale power strategy),
 *   Data & Backup, Other Legacy Features, Developer Options, and About
 */
class VitaBridgeSettingsTabFragment : Fragment(), VitaBridgeScrollableTab {
    private var _binding: FragmentVbSettingsBinding? = null
    private val binding get() = _binding!!

    private var hcGrantedCount: Int = -1
    private var keepAlivePendingCount: Int = -1
    private var receiverRegistered = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            renderDynamic()
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        val binding = FragmentVbSettingsBinding.inflate(inflater, container, false)
        _binding = binding

        VitaBridgeUiMode.applyPaperOrBlackBackground(binding.vbSettingsScroll)
        VitaBridgeUiMode.applySystemTopPadding(binding.vbSettingsContent, extraTopDp = 8)

        binding.vbSettingsSearchPill.setOnClickListener {
            val intent = Intent(requireContext(), SettingsActivity::class.java).apply {
                putExtra(VitaBridgeUiMode.EXTRA_OPEN_SEARCH, true)
            }
            startActivity(intent)
        }

        binding.vbSettingsProfileCard.setOnClickListener {
            VitaBridgeScaleWeightSync.syncLatestScaleWeightToProfile(requireContext())
            startActivity(Intent(requireContext(), AboutUserPreferencesActivity::class.java))
        }

        binding.vbSettingsBrandIconCard.setOnClickListener {
            startActivity(Intent(requireContext(), VitaBridgeAboutActivity::class.java))
        }

        buildMoreSettingsGrid()
        renderDynamic()
        loadAsyncStatus()
        VitaBridgeUiMode.disableClippingRecursively(binding.root)

        val filter = IntentFilter(VitaBridgeHealthStore.ACTION_HEALTH_UPDATED)
        LocalBroadcastManager.getInstance(requireContext()).registerReceiver(receiver, filter)
        receiverRegistered = true

        return binding.root
    }

    override fun onResume() {
        super.onResume()
        renderDynamic()
        loadAsyncStatus()
    }

    override fun onDestroyView() {
        if (receiverRegistered) {
            LocalBroadcastManager.getInstance(requireContext()).unregisterReceiver(receiver)
            receiverRegistered = false
        }
        _binding = null
        super.onDestroyView()
    }

    override fun onVitaBridgeTabReselected() {
        _binding?.vbSettingsScroll?.smoothScrollTo(0, 0)
    }

    private fun loadAsyncStatus() {
        val ctx = context ?: return
        viewLifecycleOwner.lifecycleScope.launch {
            val hcCount = withContext(Dispatchers.IO) {
                try {
                    val client = HealthConnectClientProvider.healthConnectInit(ctx) ?: return@withContext -1
                    val granted = client.permissionController.getGrantedPermissions()
                    VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count { type ->
                        androidx.health.connect.client.permission.HealthPermission.getReadPermission(type) in granted
                    }
                } catch (_: Exception) {
                    -1
                }
            }
            val keepAlive = VitaBridgeKeepAliveHelper.evaluateFull(ctx)
            hcGrantedCount = hcCount
            keepAlivePendingCount = keepAlive.pendingCount
            renderDynamic()
        }
    }

    private fun renderDynamic() {
        val binding = _binding ?: return
        val ctx = context ?: return

        val scaleWeightKg = VitaBridgeScaleWeightSync.syncLatestScaleWeightToProfile(ctx)
        val gbPrefs = GBApplication.getPrefs()
        val vbPrefs = VitaBridgePrefs(ctx)
        val healthStore = VitaBridgeHealthStore(ctx)
        val user = ActivityUser()

        // Profile avatar & summary (vendor-agnostic scale weight auto-sync)
        val avatarDrawable = nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeProfileAvatarHelper
            .loadCircularDrawable(ctx)
        if (avatarDrawable != null) {
            binding.vbSettingsProfileAvatarImg.setImageDrawable(avatarDrawable)
            binding.vbSettingsProfileAvatarImg.visibility = View.VISIBLE
            binding.vbSettingsProfileAvatarDefault.visibility = View.GONE
        } else {
            binding.vbSettingsProfileAvatarImg.setImageDrawable(null)
            binding.vbSettingsProfileAvatarImg.visibility = View.GONE
            binding.vbSettingsProfileAvatarDefault.visibility = View.VISIBLE
        }

        val numFmt = NumberFormat.getIntegerInstance(Locale.US)
        val weightPart = if (scaleWeightKg != null && VitaBridgeScaleWeightSync.isWeightSyncedFromScale(ctx)) {
            String.format(Locale.US, requireContext().getString(R.string.vb_ui_s_d8d589be), scaleWeightKg)
        } else {
            "${user.weightKg} kg"
        }
        binding.vbSettingsProfileSub.text = "${user.heightCm} cm · $weightPart · 目标 ${numFmt.format(user.stepsGoal)} 步/天"

        // 1. Notifications unified entry
        val notifSub = "推送到手表 / 手环 · ${buildNotificationSubtitle(gbPrefs)}"

        // 2. Unified data outlets (file export + Webhook) — one row to rule them all.
        val whHealth = healthStore.getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
        val whActive = vbPrefs.webhookEnabled && vbPrefs.webhookUrl.isNotBlank()
        val whWarn = whActive && whHealth.needsAttention
        val safHealth = healthStore.getSinkHealth(VitaBridgePrefs.SINK_SAF)
        val safActive = vbPrefs.safEnabled && vbPrefs.safTreeUri.isNotBlank()
        val safWarn = safActive && safHealth.needsAttention
        val outletsSub = when {
            whActive && safActive -> requireContext().getString(R.string.vb_ui_s_04ac163d)
            safActive -> requireContext().getString(R.string.vb_ui_s_e52f442f)
            whActive -> requireContext().getString(R.string.vb_ui_s_cb9f251d)
            else -> requireContext().getString(R.string.vb_ui_s_97e9368b)
        }

        // 4. Health Connect
        val hcTotal = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size
        val hcSub = if (hcGrantedCount > 0) {
            "已授权 $hcGrantedCount/$hcTotal 类 · 与第三方运动和体征双向互通"
        } else {
            requireContext().getString(R.string.vb_ui_s_33fa6626)
        }
        val hcOk = hcGrantedCount > 0

        // 5. Permission & Keep-Alive health check (vendor-agnostic)
        val pendingChecks = if (keepAlivePendingCount >= 0) {
            keepAlivePendingCount
        } else {
            VitaBridgeKeepAliveHelper.evaluateSyncPart(ctx).pendingCount
        }
        val keepAliveSub = if (pendingChecks == 0) {
            requireContext().getString(R.string.vb_ui_s_6b5b71aa)
        } else {
            "有 $pendingChecks 项待开启 · 保障后台稳定运行"
        }

        val rows = listOf(
            FrequentRow(
                iconRes = R.drawable.ic_vb_bell,
                tintColorRes = R.color.vb_orange_tint,
                iconColorRes = R.color.vb_orange,
                title = requireContext().getString(R.string.vb_ui_s_7a66c0d0),
                subtitle = notifSub,
                badge = RowBadge.NONE
            ) {
                startActivity(
                    VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_NOTIFICATIONS)
                )
            },
            FrequentRow(
                iconRes = R.drawable.ic_vb_send,
                tintColorRes = R.color.vb_cloud_tint,
                iconColorRes = R.color.vb_cloud,
                title = requireContext().getString(R.string.vb_ui_s_e2296972),
                subtitle = outletsSub,
                badge = if (whWarn || safWarn) RowBadge.WARN else if (whActive || safActive) RowBadge.OK else RowBadge.NONE
            ) { startActivity(Intent(ctx, VitaBridgeDataOutletsActivity::class.java)) },
            FrequentRow(
                iconRes = R.drawable.ic_vb_hc,
                tintColorRes = R.color.vb_teal_tint,
                iconColorRes = R.color.vb_teal_ink,
                title = "Health Connect",
                subtitle = hcSub,
                badge = if (hcOk) RowBadge.OK else RowBadge.NONE
            ) { startActivity(Intent(ctx, VitaBridgeHealthConnectActivity::class.java)) },
            FrequentRow(
                iconRes = R.drawable.ic_vb_bolt,
                tintColorRes = if (pendingChecks == 0) R.color.vb_leaf_tint else R.color.vb_amber_tint,
                iconColorRes = if (pendingChecks == 0) R.color.vb_leaf_ink else R.color.vb_amber_ink,
                title = requireContext().getString(R.string.vb_ui_s_1d755b4b),
                subtitle = keepAliveSub,
                badge = if (pendingChecks == 0) RowBadge.OK else RowBadge.WARN
            ) { startActivity(Intent(ctx, VitaBridgeKeepAliveActivity::class.java)) }
        )

        val container = binding.vbSettingsFrequentContainer
        container.removeAllViews()
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }

        rows.forEachIndexed { idx, row ->
            val item = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this)
                setPadding(dp(16), dp(13), dp(14), dp(13))
                setOnClickListener { row.onClick() }
            }

            val tile = FrameLayout(ctx).apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                background = android.graphics.drawable.GradientDrawable().apply {
                    cornerRadius = dp(12).toFloat()
                    setColor(ContextCompat.getColor(ctx, row.tintColorRes))
                }
            }
            tile.addView(
                ImageView(ctx).apply {
                    layoutParams = FrameLayout.LayoutParams(dp(20), dp(20), Gravity.CENTER)
                    setImageResource(row.iconRes)
                    setColorFilter(ContextCompat.getColor(ctx, row.iconColorRes))
                }
            )

            val textCol = LinearLayout(ctx).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(14)
                    marginEnd = dp(8)
                }
            }
            textCol.addView(
                TextView(ctx).apply {
                    text = row.title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                }
            )
            textCol.addView(
                TextView(ctx).apply {
                    text = row.subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    setPadding(0, dp(2), 0, 0)
                }
            )

            item.addView(tile)
            item.addView(textCol)

            when (row.badge) {
                RowBadge.WARN -> {
                    item.addView(
                        TextView(ctx).apply {
                            text = getString(R.string.vb_outlet_needs_action)
                            textSize = 11f
                            gravity = Gravity.CENTER
                            includeFontPadding = false
                            setTypeface(null, Typeface.BOLD)
                            setTextColor(ContextCompat.getColor(ctx, R.color.vb_amber_ink))
                            setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
                            setPadding(dp(10), dp(4), dp(10), dp(4))
                            layoutParams = LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT
                            ).apply { marginEnd = dp(6) }
                        }
                    )
                }
                RowBadge.OK -> {
                    val okCircle = FrameLayout(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(20), dp(20)).apply { marginEnd = dp(8) }
                        setBackgroundResource(R.drawable.vb_bg_pill_leaf_tint)
                    }
                    okCircle.addView(
                        ImageView(ctx).apply {
                            layoutParams = FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER)
                            setImageResource(R.drawable.ic_vb_check)
                            setColorFilter(ContextCompat.getColor(ctx, R.color.vb_leaf_ink))
                        }
                    )
                    item.addView(okCircle)
                }
                RowBadge.NONE -> Unit
            }

            item.addView(
                ImageView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                    setImageResource(R.drawable.ic_vb_chev)
                    setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink4))
                }
            )

            container.addView(item)
            if (idx < rows.lastIndex) {
                container.addView(
                    View(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            dp(1)
                        ).apply { marginStart = dp(66) }
                        setBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_hair))
                    }
                )
            }
        }
    }

    private fun buildMoreSettingsGrid() {
        val ctx = requireContext()
        val dp = { v: Int -> VitaBridgeUiMode.dp(ctx, v) }
        val grid = binding.vbSettingsAllGrid
        grid.removeAllViews()

        val items = listOf(
            GridEntry(R.drawable.ic_vb_palette, "表盘中心", "导入和管理本地表盘") {
                startActivity(VitaBridgeWatchfaceActivity.intent(ctx))
            },
            GridEntry(R.drawable.ic_vb_palette, requireContext().getString(R.string.vb_ui_s_ca708436), requireContext().getString(R.string.vb_ui_s_b42519bb)) {
                startActivity(VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_THEME))
            },
            GridEntry(R.drawable.ic_vb_info, requireContext().getString(R.string.vb_ui_s_e1fbe90d), requireContext().getString(R.string.vb_ui_s_4c7921a8)) {
                startActivity(VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_LANGUAGE_UNITS))
            },
            GridEntry(R.drawable.ic_vb_tab_devices, requireContext().getString(R.string.vb_ui_s_46b95e64), requireContext().getString(R.string.vb_ui_s_a1b9adca)) {
                startActivity(VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_CONNECTION))
            },
            GridEntry(R.drawable.ic_vb_db, requireContext().getString(R.string.vb_ui_s_9199a160), requireContext().getString(R.string.vb_ui_s_54c7fa18)) {
                startActivity(VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_DATA_BACKUP))
            },
            GridEntry(R.drawable.ic_vb_chart, requireContext().getString(R.string.vb_ui_s_2d93308f), requireContext().getString(R.string.vb_ui_s_9380aa2f)) {
                startActivity(VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_OTHER))
            },
            GridEntry(R.drawable.ic_vb_code, requireContext().getString(R.string.vb_ui_s_e3046cc9), requireContext().getString(R.string.vb_ui_s_a8afda45)) {
                startActivity(VitaBridgeSettingsGroupActivity.createIntent(ctx, VitaBridgeSettingsGroupActivity.MODE_DEVELOPER))
            },
            GridEntry(R.drawable.ic_vb_scale, requireContext().getString(R.string.vb_ui_s_d1864cd2), requireContext().getString(R.string.vb_ui_s_185bb1c6)) {
                startActivity(Intent(ctx, VitaBridgeSupportedDevicesActivity::class.java))
            },
            GridEntry(R.drawable.ic_vb_info, requireContext().getString(R.string.vb_ui_s_599ad7e6), requireContext().getString(R.string.vb_ui_s_9560fe2a)) {
                startActivity(Intent(ctx, VitaBridgeAboutActivity::class.java))
            }
        )

        items.chunked(2).forEachIndexed { rowIdx, rowEntries ->
            val row = LinearLayout(ctx).apply {
                orientation = LinearLayout.HORIZONTAL
                clipChildren = false
                clipToPadding = false
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    if (rowIdx > 0) topMargin = dp(10)
                }
            }
            rowEntries.forEachIndexed { colIdx, entry ->
                val card = MaterialCardView(ctx).apply {
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        if (colIdx > 0) marginStart = dp(10)
                    }
                    radius = dp(18).toFloat()
                    cardElevation = dp(2).toFloat()
                    setCardBackgroundColor(ContextCompat.getColor(ctx, R.color.vb_sheet))
                    strokeWidth = 0
                    isClickable = true
                    isFocusable = true
                    setOnClickListener { entry.onClick() }
                }
                val inner = LinearLayout(ctx).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(14), dp(12), dp(12), dp(12))
                }
                inner.addView(
                    ImageView(ctx).apply {
                        layoutParams = LinearLayout.LayoutParams(dp(20), dp(20))
                        setImageResource(entry.iconRes)
                        setColorFilter(ContextCompat.getColor(ctx, R.color.vb_ink2))
                    }
                )
                val col = LinearLayout(ctx).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(10)
                    }
                }
                col.addView(
                    TextView(ctx).apply {
                        text = entry.label
                        textSize = 13.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink))
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                    }
                )
                col.addView(
                    TextView(ctx).apply {
                        text = entry.caption
                        textSize = 11f
                        setTextColor(ContextCompat.getColor(ctx, R.color.vb_ink3))
                        maxLines = 1
                        ellipsize = android.text.TextUtils.TruncateAt.END
                        setPadding(0, dp(2), 0, 0)
                    }
                )
                inner.addView(col)
                card.addView(inner)
                row.addView(card)
            }
            grid.addView(row)
        }
    }

    private fun buildNotificationSubtitle(gbPrefs: GBPrefs): String {
        val screenOffOnly = !gbPrefs.getBoolean("notifications_generic_whenscreenon", false)
        val quietOn = gbPrefs.getBoolean("notification_times_enabled", false)
        val flags = buildList {
            add(requireContext().getString(R.string.vb_ui_s_7395ba05))
            if (screenOffOnly) add(requireContext().getString(R.string.vb_ui_s_eeb5b370))
            if (quietOn) add(requireContext().getString(R.string.vb_ui_s_e6e20ae5))
        }
        return flags.joinToString(" · ")
    }

    private fun extractSafLabel(uriStr: String): String {
        if (uriStr.isBlank()) return requireContext().getString(R.string.vb_ui_s_1f4213a5)
        val decoded = runCatching { Uri.decode(uriStr) }.getOrDefault(uriStr)
        return if (decoded.contains("google.android.apps.docs", ignoreCase = true)) {
            requireContext().getString(R.string.vb_ui_s_df251c1c)
        } else {
            decoded.substringAfterLast('/').substringAfterLast(':').take(20).ifBlank { requireContext().getString(R.string.vb_ui_s_1f4213a5) }
        }
    }

    private enum class RowBadge { NONE, OK, WARN }

    private data class FrequentRow(
        val iconRes: Int,
        val tintColorRes: Int,
        val iconColorRes: Int,
        val title: String,
        val subtitle: String,
        val badge: RowBadge,
        val onClick: () -> Unit
    )

    private data class GridEntry(
        val iconRes: Int,
        val label: String,
        val caption: String,
        val onClick: () -> Unit
    )
}
