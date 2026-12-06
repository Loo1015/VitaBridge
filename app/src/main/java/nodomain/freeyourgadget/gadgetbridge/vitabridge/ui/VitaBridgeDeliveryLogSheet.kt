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

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Typeface
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.DeliveryLogEntry
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeHealthStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * VitaBridge dual-tab delivery log BottomSheet (Webhook | JSONL):
 * - Cleanly separates Webhook and JSONL history into two tabs.
 * - Each row shows only timestamp + delivered record count (success) or failure state.
 * - Failed rows expand inline to display full error details with 1-tap clipboard copy.
 */
object VitaBridgeDeliveryLogSheet {

    private val TIME_FMT: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm")

    fun show(context: Context, initialSinkId: String? = null) {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val allLogs = VitaBridgeHealthStore(context).getDeliveryLog()
        val cloudLogs = allLogs.filter { it.sinkId == VitaBridgePrefs.SINK_CLOUD }
        val jsonlLogs = allLogs.filter { it.sinkId == VitaBridgePrefs.SINK_SAF }
        val webhookLogs = allLogs.filter { it.sinkId == VitaBridgePrefs.SINK_WEBHOOK }

        var activeSink = when {
            initialSinkId == VitaBridgePrefs.SINK_CLOUD -> VitaBridgePrefs.SINK_CLOUD
            initialSinkId == VitaBridgePrefs.SINK_SAF -> VitaBridgePrefs.SINK_SAF
            initialSinkId == VitaBridgePrefs.SINK_WEBHOOK -> VitaBridgePrefs.SINK_WEBHOOK
            cloudLogs.isNotEmpty() -> VitaBridgePrefs.SINK_CLOUD
            jsonlLogs.isNotEmpty() -> VitaBridgePrefs.SINK_SAF
            webhookLogs.isNotEmpty() -> VitaBridgePrefs.SINK_WEBHOOK
            else -> VitaBridgePrefs.SINK_CLOUD
        }

        // Non-scrolling shell: the sheet owns a height-capped inner list viewport, so the shared
        // NestedScrollView mode would double-nest two scroll views.
        val sheet = VitaBridgeBottomSheet.create(
            context,
            title = context.getString(R.string.vb_r2_hc_log_sheet_title),
            subtitle = context.getString(R.string.vb_r2_hc_log_sheet_subtitle),
        )
        val root = sheet.body

        // Segmented 3-tab pill switch matching outlet priority (Cloud | JSONL | Webhook).
        val sinkOrder = listOf(
            VitaBridgePrefs.SINK_CLOUD,
            VitaBridgePrefs.SINK_SAF,
            VitaBridgePrefs.SINK_WEBHOOK,
        )
        var renderList: () -> Unit = {}
        val tabs = VitaBridgeSegmentedControl.build(
            context,
            listOf(
                context.getString(R.string.vb_cloud_log_tab, cloudLogs.size),
                "JSONL (${jsonlLogs.size})",
                "Webhook (${webhookLogs.size})",
            ),
            selectedIndex = sinkOrder.indexOf(activeSink).coerceAtLeast(0),
            minSegmentHeightDp = 42,
            fillWidth = true,
        ) { index ->
            val sink = sinkOrder[index]
            if (activeSink != sink) {
                activeSink = sink
                renderList()
            }
        }
        tabs.root.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { bottomMargin = dp(6) }
        root.addView(tabs.root)

        // Scrollable list container (capped height so sheet feels snappy and never overflows screen)
        val maxListHeight = (context.resources.displayMetrics.heightPixels * 0.52f).toInt()
        val scroll = NestedScrollView(context).apply {
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
            clipChildren = true
            clipToPadding = true
        }
        // Level.NESTED: 20dp radius, 1dp elevation inside the modal sheet.
        val (listCard, listBox) = VitaBridgeSurfaces.cardContainer(context, VitaBridgeSurfaces.Level.NESTED)
        val listContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            // Phase 3 shadow audit: the card keeps the 20dp sheet gutter inside the clipping
            // viewport so its nested 1dp shadow never touches the scroll viewport edge.
            setPadding(dp(20), dp(4), dp(20), dp(4))
            addView(listCard)
        }
        scroll.addView(listContent)
        // The list viewport spans the full sheet width (as before Batch 4) while its inner column
        // carries the 20dp gutter, so the viewport clips at the sheet edge and lines up with the
        // heading above. The body column holds only the tab switcher.
        sheet.root.addView(scroll)

        fun renderNow() {
            listBox.removeAllViews()
            val entries = when (activeSink) {
                VitaBridgePrefs.SINK_CLOUD -> cloudLogs
                VitaBridgePrefs.SINK_SAF -> jsonlLogs
                else -> webhookLogs
            }
            val isNetworkSink = activeSink != VitaBridgePrefs.SINK_SAF
            val emptyRes = when (activeSink) {
                VitaBridgePrefs.SINK_CLOUD -> R.string.vb_cloud_log_empty
                VitaBridgePrefs.SINK_SAF -> R.string.vb_r2_hc_log_empty_jsonl
                else -> R.string.vb_r2_hc_log_empty_webhook
            }

            if (entries.isEmpty()) {
                listBox.addView(
                    TextView(context).apply {
                        text = context.getString(emptyRes)
                        textSize = 13.5f
                        setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                        gravity = Gravity.CENTER
                        setPadding(dp(20), dp(32), dp(20), dp(32))
                    }
                )
            } else {
                entries.take(30).forEachIndexed { idx, entry ->
                    listBox.addView(buildLogRow(context, entry, isWebhook = isNetworkSink))
                    if (idx < entries.take(30).lastIndex) {
                        listBox.addView(
                            View(context).apply {
                                layoutParams = LinearLayout.LayoutParams(
                                    ViewGroup.LayoutParams.MATCH_PARENT,
                                    dp(1)
                                ).apply {
                                    marginStart = dp(16)
                                    marginEnd = dp(16)
                                }
                                setBackgroundColor(ContextCompat.getColor(context, R.color.vb_hair))
                            }
                        )
                    }
                }
            }

            // Cap scroll height dynamically when content is tall
            scroll.post {
                val lp = scroll.layoutParams
                val targetHeight = if (listContent.height > maxListHeight) maxListHeight else ViewGroup.LayoutParams.WRAP_CONTENT
                if (lp.height != targetHeight) {
                    lp.height = targetHeight
                    scroll.layoutParams = lp
                }
            }
        }

        renderList = ::renderNow
        renderNow()
        sheet.show()
    }

    private fun buildLogRow(context: Context, entry: DeliveryLogEntry, isWebhook: Boolean): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(context, v) }
        val numTypeface = ResourcesCompat.getFont(context, R.font.vb_num)
        val ts = TIME_FMT.format(Instant.ofEpochMilli(entry.timestampMs).atZone(ZoneId.systemDefault()))

        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(13), dp(16), dp(13))
        }

        val topRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }

        // Status indicator dot
        topRow.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(8), dp(8)).apply { marginEnd = dp(10) }
                setBackgroundResource(R.drawable.vb_bg_dot)
                background?.mutate()?.setTint(
                    ContextCompat.getColor(
                        context,
                        if (entry.success) R.color.vb_leaf else R.color.vb_amber
                    )
                )
            }
        )

        // Timestamp
        topRow.addView(
            TextView(context).apply {
                text = ts
                textSize = 12.5f
                typeface = Typeface.create(numTypeface, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(10) }
            }
        )

        // Concise status text: only count on success, or failure label
        val statusText = if (entry.success) {
            val countText = context.resources.getQuantityString(
                R.plurals.vb_r2_hc_record_count,
                entry.recordCount,
                entry.recordCount,
            )
            context.getString(
                if (isWebhook) R.string.vb_r2_hc_log_webhook_success else R.string.vb_r2_hc_log_jsonl_success,
                countText,
            )
        } else {
            val httpPrefix = entry.httpCode?.let { "HTTP $it · " }.orEmpty()
            val failLabel = context.getString(
                if (isWebhook) R.string.vb_r2_hc_log_webhook_failed else R.string.vb_r2_hc_log_jsonl_failed
            )
            "$httpPrefix$failLabel"
        }
        topRow.addView(
            TextView(context).apply {
                text = statusText
                textSize = 13.5f
                setTypeface(null, if (entry.success) Typeface.NORMAL else Typeface.BOLD)
                setTextColor(
                    ContextCompat.getColor(
                        context,
                        if (entry.success) R.color.vb_ink else R.color.vb_amber_ink
                    )
                )
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )

        wrapper.addView(topRow)

        if (!entry.success) {
            val detailBox = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                isVisible = false
                setBackgroundResource(R.drawable.vb_bg_tile_12)
                setPadding(dp(12), dp(10), dp(12), dp(10))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }

            val rawError = entry.message.ifBlank { VitaBridgeUiMode.formatSinkErrorKind(entry.errorKind) }
            detailBox.addView(
                TextView(context).apply {
                    text = rawError
                    textSize = 12f
                    setTextColor(ContextCompat.getColor(context, R.color.vb_ink2))
                    setTextIsSelectable(true)
                }
            )

            val copyBtn = TextView(context).apply {
                text = context.getString(R.string.vb_r2_hc_log_copy_error)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.vb_teal_ink))
                setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                setPadding(dp(12), dp(6), dp(12), dp(6))
                isClickable = true
                isFocusable = true
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply {
                    topMargin = dp(10)
                    gravity = Gravity.END
                }
                setOnClickListener {
                    val channel = if (isWebhook) "Webhook" else "JSONL"
                    val copyPayload = buildString {
                        append("[$ts][$channel]")
                        entry.httpCode?.let { append("[HTTP $it]") }
                        append(" ")
                        append(rawError)
                    }
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
                    cm?.setPrimaryClip(ClipData.newPlainText("VitaBridge Error", copyPayload))
                    Toast.makeText(context, context.getString(R.string.vb_r2_hc_log_copied_toast), Toast.LENGTH_SHORT).show()
                }
            }
            detailBox.addView(copyBtn)

            val toggleBtn = TextView(context).apply {
                text = context.getString(R.string.vb_r2_hc_log_view_error)
                textSize = 12f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.vb_amber_ink))
                setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
                setPadding(dp(10), dp(4), dp(10), dp(4))
                isClickable = true
                isFocusable = true
            }

            val toggleAction = View.OnClickListener {
                val expand = !detailBox.isVisible
                detailBox.isVisible = expand
                toggleBtn.text = context.getString(
                    if (expand) R.string.vb_r2_hc_log_collapse else R.string.vb_r2_hc_log_view_error
                )
            }
            toggleBtn.setOnClickListener(toggleAction)
            topRow.isClickable = true
            topRow.setOnClickListener(toggleAction)

            topRow.addView(toggleBtn)
            wrapper.addView(detailBox)
        }

        return wrapper
    }
}
