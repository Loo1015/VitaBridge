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

import android.app.Activity
import android.app.TimePickerDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.net.Uri
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.ActivityResultLauncher
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputEditText
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.util.GB
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeEventWorker
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthReader
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSafExporter
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScalePowerManager
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeScheduler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSyncCoordinator
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWebhookClient
import java.time.Instant

/**
 * Unified single-scroll page for the three data-outlet concerns: Health Connect read status,
 * file export (SAF), Webhook push, instant-trigger events and advanced options.
 */
class VitaBridgeDataOutletsActivity : AppCompatActivity() {

    private lateinit var contentBox: LinearLayout
    private lateinit var scroll: NestedScrollView
    private val cardViews = mutableMapOf<String, MaterialCardView>()

    private val safDirLauncher: ActivityResultLauncher<Intent> =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode != Activity.RESULT_OK) return@registerForActivityResult
            val uri = result.data?.data ?: return@registerForActivityResult
            handlePickedSafUri(uri)
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        scroll = NestedScrollView(this).apply {
            VitaBridgeUiMode.applyPaperOrBlackBackground(this)
            clipChildren = false
            clipToPadding = false
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }

        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(14))
        }
        header.addView(
            FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setBackgroundResource(R.drawable.vb_bg_round_btn)
                elevation = dp(2).toFloat()
                contentDescription = getString(R.string.vb_settings_back)
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this, 20)
                setOnClickListener { finish() }
                addView(
                    ImageView(this@VitaBridgeDataOutletsActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                        setImageResource(R.drawable.ic_vb_back)
                        setColorFilter(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink))
                    }
                )
            }
        )
        header.addView(
            TextView(this).apply {
                text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e2296972)
                textSize = 22f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(12)
                }
            }
        )

        contentBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        root.addView(header)
        root.addView(contentBox)
        scroll.addView(root)
        setContentView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(20), bars.top + dp(10), dp(20), bars.bottom + dp(36))
            insets
        }

        renderAll()

        when (intent.getStringExtra(EXTRA_FOCUS_SECTION)) {
            SECTION_WEBHOOK -> scroll.post { cardViews[SECTION_WEBHOOK]?.let { focusCard(it) } }
            SECTION_FILE -> scroll.post { cardViews[SECTION_FILE]?.let { focusCard(it) } }
        }
    }

    override fun onResume() {
        super.onResume()
        renderAll()
    }

    private fun renderAll() {
        contentBox.removeAllViews()
        cardViews.clear()
        renderTopStatusCard()
        addSectionTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_7f6a75bc), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b49944b8))
        renderFileCard()
        addSectionTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_a2e8d1cf), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_eca9e255))
        renderWebhookCard()
        addSectionTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d7723063), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c8d43d05))
        renderEventsCard()
        addSectionTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_378a5408))
        renderAdvancedCard()
        VitaBridgeUiMode.disableClippingRecursively(contentBox)
    }

    private fun focusCard(card: MaterialCardView) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val target = (card.top - scroll.paddingTop - dp(12)).coerceAtLeast(0)
        scroll.smoothScrollTo(0, target)
        card.animate().alpha(0.6f).setDuration(150L).withEndAction {
            card.animate().alpha(1f).setDuration(350L).start()
        }.start()
    }

    // ---------- Top: Health Connect read permission traffic-light ----------

    private fun renderTopStatusCard() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val card = newCard(bottomMarginDp = 10)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(12) }
            setBackgroundResource(R.drawable.vb_bg_dot)
            background?.mutate()?.setTint(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink4))
        }
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        val title = TextView(this).apply {
            text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e6caba5d)
            textSize = 15f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink))
        }
        val subtitle = TextView(this).apply {
            text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d13d8ef9)
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
            setPadding(0, dp(3), 0, 0)
        }
        col.addView(title)
        col.addView(subtitle)
        box.addView(dot)
        box.addView(col)
        card.addView(box)
        VitaBridgeUiMode.applyRippleForeground(card, 20)
        card.setOnClickListener { startActivity(Intent(this, VitaBridgeHealthConnectActivity::class.java)) }
        contentBox.addView(card)

        lifecycleScope.launch {
            val ctx = this@VitaBridgeDataOutletsActivity
            val status = withContext(Dispatchers.IO) {
                runCatching {
                    val client = HealthConnectClientProvider.healthConnectInit(ctx)
                        ?: return@runCatching Triple(-2, 0, false)
                    val granted = client.permissionController.getGrantedPermissions()
                    val total = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.size
                    val grantedCount = VitaBridgeHealthReader.SUPPORTED_RECORD_TYPES.count { type ->
                        HealthPermission.getReadPermission(type) in granted
                    }
                    val bgSupported = runCatching {
                        client.features.getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
                            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
                    }.getOrDefault(false)
                    val bgOk = !bgSupported || HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND in granted
                    Triple(total, grantedCount, bgOk)
                }.getOrDefault(Triple(-1, 0, false))
            }
            if (isFinishing || isDestroyed) return@launch
            val (total, grantedCount, bgOk) = status
            if (total == -2) {
                dot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_coral))
                title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_01ec3505)
                subtitle.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_152ab2bf)
                return@launch
            }
            if (total <= 0) {
                dot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_coral))
                title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b4182a9e)
                subtitle.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_ede20535)
                return@launch
            }
            when {
                grantedCount >= total && bgOk -> {
                    dot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_leaf))
                    title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_4fc0f1f5)
                    subtitle.text = "已授权 $grantedCount/$total 类指标 · 后台读取已开启"
                }
                grantedCount > 0 -> {
                    dot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_amber))
                    title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b8b28031)
                    subtitle.text = "已授权 $grantedCount/$total 类 · 后台读取：${if (bgOk) "已开启" else "未开启"}（点击补全）"
                }
                else -> {
                    dot.background?.mutate()?.setTint(ContextCompat.getColor(ctx, R.color.vb_coral))
                    title.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_0bf18f83)
                    subtitle.text = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_0b18f8b1)
                }
            }
        }
    }

    // ---------- Group 1: file export ----------

    private fun renderFileCard() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val prefs = VitaBridgePrefs(this)
        val health = VitaBridgeHealthStore(this).getSinkHealth(VitaBridgePrefs.SINK_SAF)
        val card = newCard()
        cardViews[SECTION_FILE] = card
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(switchRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_1747e21b),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b52e1225),
            checked = prefs.safEnabled
        ) { checked ->
            prefs.safEnabled = checked
            VitaBridgeScheduler.reschedulePeriodicSync(this)
        })
        addDivider(box)

        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_7b248d32),
            subtitle = if (prefs.safTreeUri.isBlank()) {
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e21f8a35)
            } else {
                VitaBridgeSafExporter.formatLocationSummary(this, prefs.safTreeUri)
            }
        ) {
            val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                addFlags(
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                        Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                        Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                )
            }
            safDirLauncher.launch(intent)
        })
        addDivider(box)

        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_ce8d402d),
            subtitle = "每 ${VitaBridgeUiMode.formatIntervalMinutes(prefs.safIntervalMinutes)}检查增量并追加写入"
        ) {
            val options = listOf(
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_cfc1d0a5) to 15, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f83df1e0) to 30, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c8fb1c7a) to 60,
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_bfdad727) to 180, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_43499b16) to 360, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_a43b0a5b) to 720
            )
            showSingleChoice(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_ce8d402d), options.map { it.first },
                options.indexOfFirst { it.second == prefs.safIntervalMinutes }.coerceAtLeast(0)) { idx ->
                prefs.safIntervalMinutes = options[idx].second
                VitaBridgeScheduler.reschedulePeriodicSync(this)
                renderAll()
            }
        })

        box.addView(statusRow(health, isWebhook = false))

        box.addView(buttonBar(
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_6ca53cdd), R.drawable.vb_bg_pill_teal_solid) {
                if (prefs.safTreeUri.isBlank()) {
                    Toast.makeText(this, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e860d951), Toast.LENGTH_SHORT).show()
                } else {
                    lifecycleScope.launch {
                        val summary = withContext(Dispatchers.IO) {
                            VitaBridgeEventWorker.refreshSourcesBestEffort(applicationContext)
                            VitaBridgeSyncCoordinator(applicationContext)
                                .runSync(runWebhook = false, runSaf = true)
                        }
                        if (!isFinishing && !isDestroyed) {
                            GB.toast(this@VitaBridgeDataOutletsActivity,
                                summary.messages.joinToString("; ").ifBlank { this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_2715df8c) },
                                Toast.LENGTH_LONG, GB.INFO)
                            renderAll()
                        }
                    }
                }
            },
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_673cf911), R.drawable.vb_bg_pill_sunk) {
                VitaBridgeDeliveryLogSheet.show(this, VitaBridgePrefs.SINK_SAF)
            }
        ))

        card.addView(box)
        contentBox.addView(card)
    }

    private fun handlePickedSafUri(uri: Uri) {
        val prefs = VitaBridgePrefs(this)
        val wasUnconfigured = prefs.safTreeUri.isBlank()
        val resolver = contentResolver
        val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        runCatching { resolver.takePersistableUriPermission(uri, rwFlags) }
            .onFailure { runCatching { resolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
        prefs.safTreeUri = uri.toString()
        if (wasUnconfigured && !prefs.safEnabled) {
            prefs.safEnabled = true
        }
        if (uri.toString().contains("google.android.apps.docs", ignoreCase = true)) {
            com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_a917552e))
                .setMessage(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_256c284e))
                .setPositiveButton(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_6a7a6365)) { _, _ ->
                    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
                        addFlags(
                            Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                                Intent.FLAG_GRANT_PREFIX_URI_PERMISSION or
                                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                                Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                        )
                    }
                    safDirLauncher.launch(intent)
                }
                .setNegativeButton(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_63ee9e17)) { _, _ ->
                    VitaBridgeScheduler.reschedulePeriodicSync(this)
                    renderAll()
                }
                .show()
            return
        }
        VitaBridgeScheduler.reschedulePeriodicSync(this)
        renderAll()
    }

    // ---------- Group 2: Webhook ----------

    private fun renderWebhookCard() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val prefs = VitaBridgePrefs(this)
        val secrets = VitaBridgeSecretStore(this)
        val health = VitaBridgeHealthStore(this).getSinkHealth(VitaBridgePrefs.SINK_WEBHOOK)
        val card = newCard()
        cardViews[SECTION_WEBHOOK] = card
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val sw = switchRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e22826d7),
            subtitle = if (BuildConfig.INTERNET_ACCESS) {
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_eca9e255)
            } else {
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f3a169b9)
            },
            checked = prefs.webhookEnabled && BuildConfig.INTERNET_ACCESS,
            enabled = BuildConfig.INTERNET_ACCESS
        ) { checked ->
            prefs.webhookEnabled = checked
            VitaBridgeScheduler.reschedulePeriodicSync(this)
        }
        box.addView(sw)
        addDivider(box)

        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_eefe7b0b),
            subtitle = prefs.webhookUrl.ifBlank { this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d98b5fcc) }
        ) {
            val input = TextInputEditText(this).apply {
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
                setText(prefs.webhookUrl)
                setPadding(dp(20), dp(12), dp(20), dp(12))
            }
            val frame = FrameLayout(this).apply {
                setPadding(dp(16), dp(8), dp(16), dp(4))
                addView(input, FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            }
            MaterialAlertDialogBuilder(this)
                .setTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d0adcf93))
                .setView(frame)
                .setNegativeButton(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_4d0b4688), null)
                .setPositiveButton(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_fadf24db)) { _, _ ->
                    val raw = input.text?.toString().orEmpty().trim()
                    if (raw.isNotBlank() && !VitaBridgeWebhookClient.isValidWebhookUrl(raw)) {
                        Toast.makeText(this, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_12907f1d), Toast.LENGTH_SHORT).show()
                        return@setPositiveButton
                    }
                    prefs.webhookUrl = raw
                    VitaBridgeScheduler.reschedulePeriodicSync(this)
                    renderAll()
                }
                .show()
        })
        addDivider(box)

        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_32831e23),
            subtitle = if (secrets.bearerToken.isNotBlank()) this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_232447bf) else this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_328dc32c)
        ) {
            showSecretDialog("Bearer Token", secrets.bearerToken) { value ->
                secrets.bearerToken = value
                renderAll()
            }
        })
        addDivider(box)
        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c12d0c10),
            subtitle = if (secrets.hmacSecret.isNotBlank()) this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_232447bf) else this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_928d5201)
        ) {
            showSecretDialog(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_a10a811c), secrets.hmacSecret) { value ->
                secrets.hmacSecret = value
                renderAll()
            }
        })
        addDivider(box)

        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_16351e58),
            subtitle = "每 ${VitaBridgeUiMode.formatIntervalMinutes(prefs.webhookIntervalMinutes)}推送增量"
        ) {
            val options = listOf(
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_cfc1d0a5) to 15, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f83df1e0) to 30, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_c8fb1c7a) to 60,
                this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_bfdad727) to 180, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_43499b16) to 360, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_a43b0a5b) to 720
            )
            showSingleChoice(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_16351e58), options.map { it.first },
                options.indexOfFirst { it.second == prefs.webhookIntervalMinutes }.coerceAtLeast(0)) { idx ->
                prefs.webhookIntervalMinutes = options[idx].second
                VitaBridgeScheduler.reschedulePeriodicSync(this)
                renderAll()
            }
        })

        box.addView(statusRow(health, isWebhook = true))

        box.addView(buttonBar(
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_26c11506), R.drawable.vb_bg_pill_sunk) {
                if (prefs.webhookUrl.isBlank()) {
                    Toast.makeText(this, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d2d8c37b), Toast.LENGTH_SHORT).show()
                } else {
                    lifecycleScope.launch {
                        val summary = withContext(Dispatchers.IO) {
                            VitaBridgeSyncCoordinator(applicationContext).emitEvent(
                                eventType = "test_ping",
                                occurredAt = Instant.now(),
                                device = null,
                                payload = mapOf("message" to "VitaBridge webhook test"),
                                deliverWebhook = true,
                                deliverSaf = false
                            )
                        }
                        if (!isFinishing && !isDestroyed) {
                            GB.toast(this@VitaBridgeDataOutletsActivity,
                                summary.messages.joinToString("; ").ifBlank { this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_6f0ccaf5) },
                                Toast.LENGTH_LONG, GB.INFO)
                            renderAll()
                        }
                    }
                }
            },
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_4d904865), R.drawable.vb_bg_pill_teal_solid) {
                if (prefs.webhookUrl.isBlank()) {
                    Toast.makeText(this, this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d2d8c37b), Toast.LENGTH_SHORT).show()
                } else {
                    lifecycleScope.launch {
                        val summary = withContext(Dispatchers.IO) {
                            VitaBridgeEventWorker.refreshSourcesBestEffort(applicationContext)
                            VitaBridgeSyncCoordinator(applicationContext)
                                .runSync(runWebhook = true, runSaf = false)
                        }
                        if (!isFinishing && !isDestroyed) {
                            GB.toast(this@VitaBridgeDataOutletsActivity,
                                summary.messages.joinToString("; ").ifBlank { this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_ef169fbe) },
                                Toast.LENGTH_LONG, GB.INFO)
                            renderAll()
                        }
                    }
                }
            },
            Triple(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b923b26d), R.drawable.vb_bg_pill_sunk) {
                VitaBridgeDeliveryLogSheet.show(this, VitaBridgePrefs.SINK_WEBHOOK)
            }
        ))

        card.addView(box)
        contentBox.addView(card)
    }

    private fun showSecretDialog(title: String, current: String, onSave: (String) -> Unit) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val input = TextInputEditText(this).apply {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            setText(current)
            setSelection(text?.length ?: 0)
            setPadding(dp(20), dp(12), dp(20), dp(12))
        }
        val frame = FrameLayout(this).apply {
            setPadding(dp(16), dp(8), dp(16), dp(4))
            addView(input, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(frame)
            .setNegativeButton(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_4d0b4688), null)
            .setPositiveButton(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_fadf24db)) { _, _ -> onSave(input.text?.toString().orEmpty()) }
            .show()
    }

    // ---------- Group 3: instant events ----------

    private fun renderEventsCard() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val prefs = VitaBridgePrefs(this)
        val card = newCard()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(switchRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_168b0e32),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_473bc210),
            checked = prefs.eventScaleWeighedEnabled
        ) { checked -> prefs.eventScaleWeighedEnabled = checked })
        addDivider(box)

        box.addView(switchRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_975b4549),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_12795351),
            checked = prefs.eventMorningWakeupEnabled
        ) { checked -> prefs.eventMorningWakeupEnabled = checked })
        addDivider(box)

        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_e0a6999c),
            subtitle = VitaBridgeScalePowerManager.formatMinute(prefs.morningWakeupStartMinute)
        ) {
            TimePickerDialog(
                this,
                { _, h, m ->
                    prefs.morningWakeupStartMinute = h * 60 + m
                    renderAll()
                },
                prefs.morningWakeupStartMinute / 60,
                prefs.morningWakeupStartMinute % 60,
                true
            ).apply { setTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_39ff3442)) }.show()
        })
        addDivider(box)
        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_21131b73),
            subtitle = VitaBridgeScalePowerManager.formatMinute(prefs.morningWakeupEndMinute)
        ) {
            TimePickerDialog(
                this,
                { _, h, m ->
                    prefs.morningWakeupEndMinute = h * 60 + m
                    renderAll()
                },
                prefs.morningWakeupEndMinute / 60,
                prefs.morningWakeupEndMinute % 60,
                true
            ).apply { setTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_6b9d7653)) }.show()
        })

        card.addView(box)
        contentBox.addView(card)
    }

    // ---------- Group 4: advanced ----------

    private fun renderAdvancedCard() {
        val prefs = VitaBridgePrefs(this)
        val card = newCard()
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        box.addView(actionRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_2a919e33),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_def77a2c)
        ) {
            val labels = arrayOf(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_2a0a052c), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_f6845cc9), this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_279e4c24))
            val values = listOf(7, 14, 30)
            MaterialAlertDialogBuilder(this)
                .setTitle(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_34fe38b7))
                .setSingleChoiceItems(labels, values.indexOf(prefs.initialLookbackDays).coerceAtLeast(0)) { dialog, idx ->
                    val days = values[idx]
                    prefs.initialLookbackDays = days
                    prefs.setChangesToken(VitaBridgePrefs.SINK_WEBHOOK, null)
                    prefs.setChangesToken(VitaBridgePrefs.SINK_SAF, null)
                    VitaBridgeScheduler.triggerOneTimeSync(this, delaySeconds = 0)
                    Toast.makeText(this, "已发起最近 $days 天历史数据补导（不会删除已有文件）", Toast.LENGTH_LONG).show()
                    dialog.dismiss()
                }
                .setNegativeButton(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_4d0b4688), null)
                .show()
        })
        addDivider(box)

        box.addView(switchRow(
            title = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_d0416dde),
            subtitle = this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b190e658),
            checked = prefs.eventDeviceSyncedEnabled
        ) { checked -> prefs.eventDeviceSyncedEnabled = checked })

        card.addView(box)
        contentBox.addView(card)
    }

    // ---------- Shared builders ----------

    private fun newCard(bottomMarginDp: Int = 8): MaterialCardView {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return MaterialCardView(this).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(bottomMarginDp) }
        }
    }

    private fun addSectionTitle(title: String, subtitle: String? = null) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val wrap = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        wrap.addView(TextView(this).apply {
            text = title
            textSize = 13f
            setTypeface(null, Typeface.BOLD)
            setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink2))
            setPadding(dp(2), dp(14), 0, dp(2))
        })
        if (subtitle != null) {
            wrap.addView(TextView(this).apply {
                text = subtitle
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
                setPadding(dp(2), 0, 0, dp(8))
            })
        }
        contentBox.addView(wrap)
    }

    /** Full-width clickable row with title + subtitle + chevron. */
    private fun actionRow(title: String, subtitle: String, onClick: () -> Unit): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            VitaBridgeUiMode.applyRippleForeground(this)
            setPadding(dp(16), dp(13), dp(14), dp(13))
            setOnClickListener { onClick() }
            addView(LinearLayout(this@VitaBridgeDataOutletsActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(10)
                }
                addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                    text = title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink))
                })
                addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                    text = subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
                    setPadding(0, dp(3), 0, 0)
                    maxLines = 2
                })
            })
            addView(ImageView(this@VitaBridgeDataOutletsActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                setImageResource(R.drawable.ic_vb_chev)
                setColorFilter(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink4))
            })
        }
    }

    private fun addDivider(parent: LinearLayout) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        parent.addView(View(this).apply {
            layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                marginStart = dp(16)
                marginEnd = dp(16)
            }
            setBackgroundColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_hair))
        })
    }

    private fun switchRow(
        title: String,
        subtitle: String,
        checked: Boolean,
        enabled: Boolean = true,
        onToggle: (Boolean) -> Unit
    ): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            alpha = if (enabled) 1f else 0.55f
            setPadding(dp(16), dp(12), dp(14), dp(12))
            addView(LinearLayout(this@VitaBridgeDataOutletsActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginEnd = dp(12)
                }
                addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                    text = title
                    textSize = 15f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink))
                })
                addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                    text = subtitle
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink3))
                    setPadding(0, dp(2), 0, 0)
                })
            })
            addView(MaterialSwitch(this@VitaBridgeDataOutletsActivity).apply {
                isChecked = checked
                isEnabled = enabled
                setOnCheckedChangeListener { _, value -> onToggle(value) }
            })
        }
    }

    private fun statusRow(health: nodomain.freeyourgadget.gadgetbridge.vitabridge.SinkHealth, isWebhook: Boolean): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val timeFmt = java.time.format.DateTimeFormatter.ofPattern("MM-dd HH:mm")
        val statusText = when {
            health.needsAttention -> {
                val msg = health.lastMessage.ifBlank { if (isWebhook) this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_eb6e8f87) else this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_67533812) }
                val prefix = health.httpCode?.takeIf { !msg.contains("HTTP $it") }?.let { "HTTP $it · " }.orEmpty()
                "$prefix$msg"
            }
            health.lastSuccessMs > 0L -> {
                val t = timeFmt.format(Instant.ofEpochMilli(health.lastSuccessMs).atZone(java.time.ZoneId.systemDefault()))
                if (isWebhook) "上次推送 $t · ${health.lastRecordCount} 条" else "上次导出 $t · ${health.lastRecordCount} 条"
            }
            else -> this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_b796f2d4)
        }
        val warn = health.needsAttention
        val color = if (warn) R.color.vb_amber_ink else R.color.vb_leaf_ink
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                marginStart = dp(14)
                marginEnd = dp(14)
                topMargin = dp(4)
            }
            setPadding(dp(14), dp(10), dp(14), dp(10))
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            addView(View(this@VitaBridgeDataOutletsActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(7), dp(7)).apply { marginEnd = dp(9) }
                setBackgroundResource(R.drawable.vb_bg_dot)
                background?.mutate()?.setTint(
                    ContextCompat.getColor(this@VitaBridgeDataOutletsActivity,
                        if (warn) R.color.vb_amber else R.color.vb_leaf)
                )
            })
            addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                text = statusText
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, color))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
        }
    }

    /** Pill button bar; each entry is (label, background drawable, onClick). */
    private fun buttonBar(vararg buttons: Triple<String, Int, () -> Unit>): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(12), dp(12), dp(12), dp(12))
            buttons.forEachIndexed { idx, (label, bg, onClick) ->
                addView(TextView(this@VitaBridgeDataOutletsActivity).apply {
                    text = label
                    textSize = 12.5f
                    setTypeface(null, Typeface.BOLD)
                    gravity = Gravity.CENTER
                    setTextColor(
                        if (bg == R.drawable.vb_bg_pill_teal_solid) {
                            android.graphics.Color.rgb(15, 34, 48)
                        } else {
                            ContextCompat.getColor(this@VitaBridgeDataOutletsActivity, R.color.vb_ink)
                        }
                    )
                    setBackgroundResource(bg)
                    setPadding(dp(10), dp(9), dp(10), dp(9))
                    isClickable = true
                    isFocusable = true
                    VitaBridgeUiMode.applyRippleForeground(this, 19)
                    setOnClickListener { onClick() }
                    layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply {
                        if (idx > 0) marginStart = dp(8)
                    }
                })
            }
        }
    }

    private fun showSingleChoice(title: String, labels: List<String>, checkedIdx: Int, onPick: (Int) -> Unit) {
        MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setSingleChoiceItems(labels.toTypedArray(), checkedIdx) { dialog, idx ->
                onPick(idx)
                dialog.dismiss()
            }
            .setNegativeButton(this@VitaBridgeDataOutletsActivity.getString(R.string.vb_ui_s_4d0b4688), null)
            .show()
    }

    companion object {
        const val SECTION_FILE = "file"
        const val SECTION_WEBHOOK = "webhook"
        private const val EXTRA_FOCUS_SECTION = "vb_outlets_focus_section"

        fun createIntent(context: Context, section: String? = null): Intent =
            Intent(context, VitaBridgeDataOutletsActivity::class.java).apply {
                if (section != null) putExtra(EXTRA_FOCUS_SECTION, section)
            }
    }
}
