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

import android.graphics.Typeface
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.lifecycleScope
import com.google.android.material.card.MaterialCardView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.devices.DeviceCoordinator
import nodomain.freeyourgadget.gadgetbridge.impl.GBDevice
import nodomain.freeyourgadget.gadgetbridge.model.DeviceType
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import java.util.Locale

/**
 * Categorized & searchable Supported Devices directory:
 * - Filter pills by DeviceKind (手表 / 手环 / 体脂秤 / 戒指与胸带 / 健康监测 / 耳机与外设)
 * - 2-column visual mini-cards per brand with each device's vector thumbnail
 *   (automatically falling back to a generic category icon when unavailable)
 * - Explicit "实验性" badge for experimental coordinators
 */
class VitaBridgeSupportedDevicesActivity : AppCompatActivity() {

    enum class Category(val label: String) {
        ALL("全部"),
        WATCH("手表"),
        BAND("手环"),
        SCALE("体脂秤"),
        RING_STRAP("戒指与胸带"),
        MEDICAL("健康监测"),
        PERIPHERAL("耳机与外设")
    }

    private data class DeviceEntry(
        val brand: String,
        val model: String,
        val category: Category,
        val iconRes: Int,
        val experimental: Boolean
    )

    private lateinit var categoryStrip: LinearLayout
    private lateinit var listContainer: LinearLayout
    private lateinit var countLabel: TextView
    private var allEntries: List<DeviceEntry> = emptyList()
    private var selectedCategory: Category = Category.ALL
    private val expandedBrands = mutableSetOf<String>()
    private var currentQuery: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val scroll = NestedScrollView(this).apply {
            VitaBridgeUiMode.applyPaperOrBlackBackground(this)
            isFillViewport = true
            isVerticalScrollBarEnabled = false
            overScrollMode = View.OVER_SCROLL_NEVER
            clipChildren = true
            clipToPadding = true
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }

        // Top header
        val header = LinearLayout(this).apply {
            clipChildren = false
            clipToPadding = false
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(4), 0, dp(12))
        }
        header.addView(
            FrameLayout(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(40), dp(40))
                setBackgroundResource(R.drawable.vb_bg_round_btn)
                elevation = dp(2).toFloat()
                isClickable = true
                isFocusable = true
                VitaBridgeUiMode.applyRippleForeground(this, 20)
                setOnClickListener { finish() }
                addView(
                    ImageView(this@VitaBridgeSupportedDevicesActivity).apply {
                        layoutParams = FrameLayout.LayoutParams(dp(18), dp(18), Gravity.CENTER)
                        setImageResource(R.drawable.ic_vb_back)
                        setColorFilter(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink))
                    }
                )
            }
        )
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(12)
            }
        }
        titleCol.addView(
            TextView(this).apply {
                text = this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_20502e27)
                textSize = 21f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink))
            }
        )
        countLabel = TextView(this).apply {
            text = this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_5007f40f)
            textSize = 12f
            setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
        }
        titleCol.addView(countLabel)
        header.addView(titleCol)
        root.addView(header)

        // Search pill
        val searchCard = MaterialCardView(this).apply {
            radius = dp(22).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(46)
            ).apply { bottomMargin = dp(10) }
        }
        val searchRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
        }
        searchRow.addView(
            ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(18), dp(18))
                setImageResource(R.drawable.ic_vb_search)
                setColorFilter(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
            }
        )
        val clearBtn = TextView(this).apply {
            text = "×"
            textSize = 18f
            gravity = Gravity.CENTER
            setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
            layoutParams = LinearLayout.LayoutParams(dp(32), dp(32))
            visibility = View.GONE
            isClickable = true
            isFocusable = true
            VitaBridgeUiMode.applyRippleForeground(this, 16)
        }
        val searchInput = EditText(this).apply {
            hint = this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_959042a4)
            textSize = 14f
            background = null
            setSingleLine(true)
            setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink))
            setHintTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                marginStart = dp(10)
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    currentQuery = s?.toString().orEmpty().trim()
                    clearBtn.visibility = if (currentQuery.isNotEmpty()) View.VISIBLE else View.GONE
                    renderGroups()
                }
            })
        }
        clearBtn.setOnClickListener { searchInput.setText("") }
        searchRow.addView(searchInput)
        searchRow.addView(clearBtn)
        searchCard.addView(searchRow)
        root.addView(searchCard)

        // Category filter strip
        val catScroll = HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        categoryStrip = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        catScroll.addView(categoryStrip)
        root.addView(catScroll)

        listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        root.addView(listContainer)
        scroll.addView(root)
        setContentView(scroll)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            v.setPadding(dp(20), bars.top + dp(10), dp(20), bars.bottom + dp(36))
            insets
        }

        lifecycleScope.launch {
            allEntries = withContext(Dispatchers.IO) { loadAllDevices() }
            val brandCount = allEntries.map { it.brand }.distinct().size
            val expCount = allEntries.count { it.experimental }
            countLabel.text = "共收录 $brandCount 个品牌 · ${allEntries.size} 款设备（含 $expCount 款实验性适配）"
            renderCategoryStrip()
            renderGroups()
        }
    }

    private fun renderCategoryStrip() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        categoryStrip.removeAllViews()
        Category.values().forEachIndexed { idx, cat ->
            val count = if (cat == Category.ALL) allEntries.size else allEntries.count { it.category == cat }
            if (cat != Category.ALL && count == 0) return@forEachIndexed
            val selected = cat == selectedCategory
            categoryStrip.addView(
                TextView(this).apply {
                    text = "${cat.label} $count"
                    textSize = 12f
                    includeFontPadding = false
                    setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                    setTextColor(
                        ContextCompat.getColor(
                            this@VitaBridgeSupportedDevicesActivity,
                            if (selected) android.R.color.white else R.color.vb_ink2
                        )
                    )
                    setBackgroundResource(
                        if (selected) R.drawable.vb_bg_pill_teal_solid else R.drawable.vb_bg_tile_12
                    )
                    setPadding(dp(12), dp(7), dp(12), dp(7))
                    isClickable = true
                    isFocusable = true
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply {
                        if (idx > 0) marginStart = dp(8)
                    }
                    setOnClickListener {
                        selectedCategory = cat
                        renderCategoryStrip()
                        renderGroups()
                    }
                }
            )
        }
    }

    private fun renderGroups() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        listContainer.removeAllViews()

        val q = currentQuery.lowercase(Locale.ROOT)
        val filtered = allEntries.filter { entry ->
            val catOk = selectedCategory == Category.ALL || entry.category == selectedCategory
            val qOk = q.isEmpty() ||
                entry.model.lowercase(Locale.ROOT).contains(q) ||
                entry.brand.lowercase(Locale.ROOT).contains(q) ||
                entry.category.label.contains(q)
            catOk && qOk
        }

        if (filtered.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = "未找到匹配的设备型号"
                textSize = 13.5f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
                setPadding(0, dp(32), 0, dp(32))
            })
            return
        }

        val priorityBrands = listOf("Honor", "Huawei", "Xiaomi", "Huami / Amazfit", "Garmin", "Samsung", "Withings", "Pebble", "Casio", "Bangle.js")
        val byBrand = filtered.groupBy { it.brand }.entries.sortedWith(
            compareBy<Map.Entry<String, List<DeviceEntry>>> {
                val idx = priorityBrands.indexOf(it.key)
                if (idx >= 0) idx else priorityBrands.size
            }.thenBy { it.key.lowercase(Locale.US) }
        )

        for ((brand, models) in byBrand) {
            val isExpanded = q.isNotEmpty() || brand in expandedBrands || byBrand.size <= 3
            val brandCard = MaterialCardView(this).apply {
                radius = dp(18).toFloat()
                cardElevation = dp(2).toFloat()
                setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_sheet))
                strokeWidth = 0
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
            }
            val inner = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(14), dp(12), dp(14), dp(12))
            }

            val headerRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
                isFocusable = true
                setOnClickListener {
                    if (brand in expandedBrands) expandedBrands.remove(brand) else expandedBrands.add(brand)
                    renderGroups()
                }
            }
            headerRow.addView(TextView(this).apply {
                text = brand
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val expInBrand = models.count { it.experimental }
            headerRow.addView(TextView(this).apply {
                text = if (expInBrand > 0) "${models.size} 款 · 含 $expInBrand 实验" else "${models.size} 款"
                textSize = 11.5f
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
                setPadding(0, 0, dp(8), 0)
            })
            headerRow.addView(ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15))
                setImageResource(R.drawable.ic_vb_chev)
                rotation = if (isExpanded) 90f else 0f
                setColorFilter(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink4))
            })
            inner.addView(headerRow)

            if (isExpanded) {
                val gridWrap = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(0, dp(10), 0, 0)
                }
                models.sortedBy { it.model.lowercase(Locale.US) }.chunked(2).forEach { pair ->
                    val row = LinearLayout(this).apply {
                        orientation = LinearLayout.HORIZONTAL
                        layoutParams = LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT
                        ).apply { bottomMargin = dp(8) }
                    }
                    pair.forEachIndexed { idx, entry ->
                        row.addView(buildDeviceMiniCard(entry, marginStartDp = if (idx == 1) 8 else 0))
                    }
                    if (pair.size == 1) {
                        row.addView(View(this).apply {
                            layoutParams = LinearLayout.LayoutParams(0, 1, 1f).apply { marginStart = dp(8) }
                        })
                    }
                    gridWrap.addView(row)
                }
                inner.addView(gridWrap)
            }

            brandCard.addView(inner)
            listContainer.addView(brandCard)
        }
    }

    private fun buildDeviceMiniCard(entry: DeviceEntry, marginStartDp: Int): View {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setBackgroundResource(R.drawable.vb_bg_tile_12)
            setPadding(dp(10), dp(9), dp(10), dp(9))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (marginStartDp > 0) marginStart = dp(marginStartDp)
            }

            addView(ImageView(this@VitaBridgeSupportedDevicesActivity).apply {
                layoutParams = LinearLayout.LayoutParams(dp(30), dp(30)).apply { marginEnd = dp(8) }
                scaleType = ImageView.ScaleType.FIT_CENTER
                val resolvedRes = runCatching {
                    setImageResource(entry.iconRes)
                    entry.iconRes
                }.getOrElse {
                    val fb = genericIconForCategory(entry.category)
                    setImageResource(fb)
                    fb
                }
                // Only tint monochrome metric icons; preserve original colors of multi-color ic_device_* drawables
                if (resolvedRes == R.drawable.ic_weight || resolvedRes == R.drawable.ic_heartrate) {
                    setColorFilter(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink2))
                } else {
                    clearColorFilter()
                }
            })

            val col = LinearLayout(this@VitaBridgeSupportedDevicesActivity).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this@VitaBridgeSupportedDevicesActivity).apply {
                text = entry.model
                textSize = 12f
                maxLines = 2
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink))
            })
            val metaRow = LinearLayout(this@VitaBridgeSupportedDevicesActivity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(2), 0, 0)
            }
            metaRow.addView(TextView(this@VitaBridgeSupportedDevicesActivity).apply {
                text = entry.category.label
                textSize = 10f
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
            })
            if (entry.experimental) {
                metaRow.addView(TextView(this@VitaBridgeSupportedDevicesActivity).apply {
                    text = "实验性"
                    textSize = 9.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_amber_ink))
                    setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
                    setPadding(dp(5), dp(1), dp(5), dp(1))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(5) }
                })
            }
            col.addView(metaRow)
            addView(col)
        }
    }

    private fun loadAllDevices(): List<DeviceEntry> {
        val entries = mutableListOf<DeviceEntry>()
        for (type in DeviceType.values()) {
            if (!type.isSupported || type == DeviceType.TEST) continue
            val coordinator = runCatching { type.deviceCoordinator }.getOrNull() ?: continue
            val kind = resolveDeviceKind(type, coordinator)
            val category = mapKindToCategory(kind, type, coordinator)
            val brand = normalizeBrand(runCatching { coordinator.manufacturer }.getOrNull().orEmpty().trim(), type.name)
            val model = runCatching { getString(coordinator.deviceNameResource) }
                .getOrNull()?.takeIf { it.isNotBlank() } ?: formatModelName(type.name)
            val rawIcon = runCatching { coordinator.defaultIconResource }.getOrDefault(0)
            val iconRes = if (rawIcon != 0 && rawIcon != R.drawable.ic_device_default) {
                rawIcon
            } else {
                genericIconForCategory(category)
            }
            val experimental = runCatching { coordinator.isExperimental }.getOrDefault(false)
            entries.add(DeviceEntry(brand, model, category, iconRes, experimental))
        }
        return entries.distinctBy { "${it.brand}|${it.model}" }
    }

    private fun mapKindToCategory(
        kind: DeviceCoordinator.DeviceKind,
        type: DeviceType,
        coordinator: DeviceCoordinator
    ): Category = when (kind) {
        DeviceCoordinator.DeviceKind.WATCH -> Category.WATCH
        DeviceCoordinator.DeviceKind.FITNESS_BAND -> Category.BAND
        DeviceCoordinator.DeviceKind.SCALE -> Category.SCALE
        DeviceCoordinator.DeviceKind.RING,
        DeviceCoordinator.DeviceKind.CHEST_STRAP -> Category.RING_STRAP
        DeviceCoordinator.DeviceKind.THERMOMETER,
        DeviceCoordinator.DeviceKind.GLUCOSE_METER,
        DeviceCoordinator.DeviceKind.BLOOD_PRESSURE_METER -> Category.MEDICAL
        DeviceCoordinator.DeviceKind.HEADPHONES,
        DeviceCoordinator.DeviceKind.EARBUDS,
        DeviceCoordinator.DeviceKind.SPEAKER,
        DeviceCoordinator.DeviceKind.SMART_DISPLAY,
        DeviceCoordinator.DeviceKind.SMART_CLOCK,
        DeviceCoordinator.DeviceKind.SMART_GLASSES,
        DeviceCoordinator.DeviceKind.HEAD_MOUNTED,
        DeviceCoordinator.DeviceKind.PHONE,
        DeviceCoordinator.DeviceKind.PV_EQUIPMENT,
        DeviceCoordinator.DeviceKind.BATTERY_MONITOR,
        DeviceCoordinator.DeviceKind.BIKE_COMPUTER -> Category.PERIPHERAL
        else -> {
            val dummy = GBDevice("00:00:00:00:00:00", type.name, type.name, null, type)
            when {
                runCatching { coordinator.supportsWeightMeasurement(dummy) }.getOrDefault(false) -> Category.SCALE
                runCatching { coordinator.supportsStepCounter(dummy) || coordinator.supportsHeartRateMeasurement(dummy) }.getOrDefault(false) -> Category.WATCH
                else -> Category.PERIPHERAL
            }
        }
    }

    private fun genericIconForCategory(category: Category): Int = when (category) {
        Category.WATCH -> R.drawable.ic_device_amazfit_bip
        Category.BAND -> R.drawable.ic_device_miband6
        Category.SCALE -> R.drawable.ic_weight
        Category.RING_STRAP -> R.drawable.ic_heartrate
        Category.MEDICAL -> R.drawable.ic_heartrate
        Category.PERIPHERAL -> R.drawable.ic_device_headphones
        Category.ALL -> R.drawable.ic_device_default
    }

    private fun resolveDeviceKind(type: DeviceType, coordinator: DeviceCoordinator): DeviceCoordinator.DeviceKind {
        val dummy = GBDevice("00:00:00:00:00:00", type.name, type.name, null, type)
        return runCatching { coordinator.getDeviceKind(dummy) }
            .getOrDefault(DeviceCoordinator.DeviceKind.UNKNOWN)
    }

    private fun normalizeBrand(raw: String, enumName: String): String {
        val s = raw.lowercase(Locale.US)
        return when {
            s.contains("honor") || enumName.startsWith("HONOR") -> "Honor"
            s.contains("huawei") || enumName.startsWith("HUAWEI") -> "Huawei"
            s.contains("huami") || s.contains("amazfit") || s.contains("zepp") -> "Huami / Amazfit"
            s.contains("xiaomi") || s.contains("redmi") || enumName.startsWith("MIBAND") -> "Xiaomi"
            s.contains("garmin") -> "Garmin"
            s.contains("samsung") -> "Samsung"
            s.contains("withings") -> "Withings"
            s.contains("pebble") -> "Pebble"
            s.contains("casio") -> "Casio"
            raw.isNotBlank() -> raw
            else -> "其他品牌"
        }
    }

    private fun formatModelName(enumName: String): String =
        enumName.replace('_', ' ').lowercase(Locale.US)
            .split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }
}
