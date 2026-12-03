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
import android.graphics.Color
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
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.card.MaterialCardView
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
        val webhookLogs = allLogs.filter { it.sinkId == VitaBridgePrefs.SINK_WEBHOOK }
        val jsonlLogs = allLogs.filter { it.sinkId == VitaBridgePrefs.SINK_SAF }

        var activeSink = when {
            initialSinkId == VitaBridgePrefs.SINK_WEBHOOK -> VitaBridgePrefs.SINK_WEBHOOK
            initialSinkId == VitaBridgePrefs.SINK_SAF -> VitaBridgePrefs.SINK_SAF
            webhookLogs.isNotEmpty() -> VitaBridgePrefs.SINK_WEBHOOK
            jsonlLogs.isNotEmpty() -> VitaBridgePrefs.SINK_SAF
            else -> VitaBridgePrefs.SINK_WEBHOOK
        }

        val dialog = BottomSheetDialog(context)
        val root = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(0, dp(12), 0, dp(24))
        }

        // Drag handle
        root.addView(
            View(context).apply {
                layoutParams = LinearLayout.LayoutParams(dp(38), dp(4)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(14)
                }
                setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
            }
        )

        val header = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), 0, dp(20), 0)
        }
        root.addView(header)
        header.addView(
            TextView(context).apply {
                text = "同步记录"
                textSize = 20f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            }
        )
        header.addView(
            TextView(context).apply {
                text = "最近导出与推送结果，失败项可展开并一键复制"
                textSize = 12.5f
                setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                setPadding(0, dp(4), 0, dp(14))
            }
        )

        // Segmented 2-tab pill switch (Webhook | JSONL)
        val tabBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundResource(R.drawable.vb_bg_pill_sunk)
            setPadding(dp(4), dp(4), dp(4), dp(4))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(42)
            ).apply { bottomMargin = dp(14) }
        }

        val webhookTab = buildTabButton(context, "Webhook (${webhookLogs.size})")
        val jsonlTab = buildTabButton(context, "JSONL (${jsonlLogs.size})")
        tabBar.addView(webhookTab)
        tabBar.addView(jsonlTab)
        header.addView(tabBar)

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
        val listCard = MaterialCardView(context).apply {
            radius = dp(20).toFloat()
            cardElevation = dp(1).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(context, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            )
        }
        val listBox = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        listCard.addView(listBox)
        val listContent = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            // Phase 3 shadow audit: prevent the list card from touching the scroll viewport edges.
            setPadding(dp(20), dp(4), dp(20), dp(4))
            addView(listCard)
        }
        scroll.addView(listContent)
        root.addView(scroll)

        fun styleTabs() {
            val isWh = activeSink == VitaBridgePrefs.SINK_WEBHOOK
            applyTabStyle(context, webhookTab, selected = isWh)
            applyTabStyle(context, jsonlTab, selected = !isWh)
        }

        fun renderList() {
            styleTabs()
            listBox.removeAllViews()
            val entries = if (activeSink == VitaBridgePrefs.SINK_WEBHOOK) webhookLogs else jsonlLogs
            val isWh = activeSink == VitaBridgePrefs.SINK_WEBHOOK

            if (entries.isEmpty()) {
                listBox.addView(
                    TextView(context).apply {
                        text = if (isWh) "暂无 Webhook 推送记录" else "暂无 JSONL 导出记录"
                        textSize = 13.5f
                        setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
                        gravity = Gravity.CENTER
                        setPadding(dp(20), dp(32), dp(20), dp(32))
                    }
                )
            } else {
                entries.take(30).forEachIndexed { idx, entry ->
                    listBox.addView(buildLogRow(context, entry, isWebhook = isWh))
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

        webhookTab.setOnClickListener {
            if (activeSink != VitaBridgePrefs.SINK_WEBHOOK) {
                activeSink = VitaBridgePrefs.SINK_WEBHOOK
                renderList()
            }
        }
        jsonlTab.setOnClickListener {
            if (activeSink != VitaBridgePrefs.SINK_SAF) {
                activeSink = VitaBridgePrefs.SINK_SAF
                renderList()
            }
        }

        renderList()
        VitaBridgeUiMode.applyVitaBridgeBottomSheet(dialog, root)
        dialog.show()
    }

    private fun buildTabButton(context: Context, label: String): TextView {
        return TextView(context).apply {
            text = label
            textSize = 13f
            gravity = Gravity.CENTER
            includeFontPadding = false
            isClickable = true
            isFocusable = true
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
        }
    }

    private fun applyTabStyle(context: Context, tv: TextView, selected: Boolean) {
        if (selected) {
            tv.setBackgroundResource(R.drawable.vb_bg_sheet_card_16)
            tv.setTextColor(ContextCompat.getColor(context, R.color.vb_ink))
            tv.setTypeface(null, Typeface.BOLD)
            tv.elevation = VitaBridgeUiMode.dp(context, 1).toFloat()
        } else {
            tv.setBackgroundColor(Color.TRANSPARENT)
            tv.setTextColor(ContextCompat.getColor(context, R.color.vb_ink3))
            tv.setTypeface(null, Typeface.NORMAL)
            tv.elevation = 0f
        }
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
            if (isWebhook) "成功投送 ${entry.recordCount} 条" else "成功写入 ${entry.recordCount} 条"
        } else {
            val httpPrefix = entry.httpCode?.let { "HTTP $it · " }.orEmpty()
            "${httpPrefix}${if (isWebhook) "推送失败" else "导出失败"}"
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
                text = "复制错误信息"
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
                    Toast.makeText(context, "已复制错误信息", Toast.LENGTH_SHORT).show()
                }
            }
            detailBox.addView(copyBtn)

            val toggleBtn = TextView(context).apply {
                text = "查看错误"
                textSize = 11.5f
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
                toggleBtn.text = if (expand) "收起" else "查看错误"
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
