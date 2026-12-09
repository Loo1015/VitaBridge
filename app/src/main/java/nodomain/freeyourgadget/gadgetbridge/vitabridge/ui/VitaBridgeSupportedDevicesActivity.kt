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
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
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

    enum class Category(@StringRes val labelRes: Int) {
        ALL(R.string.vb_r2_dev_supported_cat_all),
        WATCH(R.string.vb_r2_dev_supported_cat_watch),
        BAND(R.string.vb_r2_dev_supported_cat_band),
        SCALE(R.string.vb_r2_dev_supported_cat_scale),
        RING_STRAP(R.string.vb_r2_dev_supported_cat_ring_strap),
        MEDICAL(R.string.vb_r2_dev_supported_cat_medical),
        PERIPHERAL(R.string.vb_r2_dev_supported_cat_peripheral)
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
        // Page skeleton (collapsing 20sp header + dynamic subtitle + clipped scroll) from the scaffold.
        val scaffold = VitaBridgePageScaffold.attach(
            this,
            getString(R.string.vb_ui_s_20502e27),
            subtitle = getString(R.string.vb_ui_s_5007f40f),
            avoidKeyboard = true,
        )
        val root = scaffold.content
        countLabel = scaffold.subtitleView

        val search = VitaBridgeSearchBar.create(this, getText(R.string.vb_ui_s_959042a4), bottomMarginDp = 10)
        root.addView(search.card)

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

        search.onQueryChanged {
            currentQuery = it.trim()
            renderGroups()
        }

        lifecycleScope.launch {
            allEntries = withContext(Dispatchers.IO) { loadAllDevices() }
            val brandCount = allEntries.map { it.brand }.distinct().size
            val expCount = allEntries.count { it.experimental }
            countLabel.text = getString(R.string.vb_r2_dev_supported_summary, brandCount, allEntries.size, expCount)
            renderCategoryStrip()
            renderGroups()
        }
    }

    private fun renderCategoryStrip() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        categoryStrip.removeAllViews()
        val categories = Category.values().filter { cat ->
            cat == Category.ALL || allEntries.any { it.category == cat }
        }
        val labels = categories.map { cat ->
            val count = if (cat == Category.ALL) allEntries.size else allEntries.count { it.category == cat }
            "${getString(cat.labelRes)} $count"
        }
        // Direction A chip strip: 32dp pill in a 48dp touch target, teal_solid + on_accent when
        // picked, sunk_outline + ink2 otherwise. No raw white on brand teal.
        val chips = VitaBridgeFilterChips.build(
            this,
            labels,
            selectedIndex = categories.indexOf(selectedCategory),
        ) { index ->
            val cat = categories[index]
            if (cat != selectedCategory) {
                selectedCategory = cat
                renderCategoryStrip()
                renderGroups()
            }
        }
        chips.root.layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
        categoryStrip.addView(chips.root)
    }

    private fun renderGroups() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        listContainer.removeAllViews()

        val activeLocale = currentLocale()
        val q = currentQuery.lowercase(Locale.ROOT)
        val filtered = allEntries.filter { entry ->
            val catOk = selectedCategory == Category.ALL || entry.category == selectedCategory
            val qOk = q.isEmpty() || matchesQuery(
                brand = entry.brand,
                model = entry.model,
                categoryLabel = getString(entry.category.labelRes),
                query = q,
                locale = activeLocale,
            )
            catOk && qOk
        }

        if (filtered.isEmpty()) {
            listContainer.addView(TextView(this).apply {
                text = getString(R.string.vb_r2_dev_supported_empty_search)
                textSize = 13.5f
                gravity = Gravity.CENTER
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
                setPadding(0, dp(32), 0, dp(32))
            })
            return
        }

        val pairedBrands = runCatching {
            GBApplication.app().deviceManager.devices.mapNotNull { device ->
                val type = device.type ?: return@mapNotNull null
                val rawManufacturer = runCatching { device.deviceCoordinator?.manufacturer }.getOrNull().orEmpty().trim()
                normalizeBrand(rawManufacturer, type.name)
            }.toSet()
        }.getOrDefault(emptySet())
        val otherLabel = getString(R.string.vb_r2_dev_supported_other_brands)
        val brandComparator = brandSortComparator(pairedBrands, activeLocale, otherLabel)
        val byBrand = filtered.groupBy { it.brand }.entries.sortedWith { a, b ->
            brandComparator.compare(a.key, b.key)
        }

        for ((brand, models) in byBrand) {
            val isExpanded = q.isNotEmpty() || brand in expandedBrands || byBrand.size <= 3
            val brandCard = VitaBridgeSurfaces.card(
                this,
                VitaBridgeSurfaces.Level.SURFACE,
                bottomMarginDp = 10,
            )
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
                text = displayBrandName(brand, activeLocale)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            })
            val expInBrand = models.count { it.experimental }
            headerRow.addView(TextView(this).apply {
                text = if (expInBrand > 0) {
                    getString(R.string.vb_r2_dev_supported_brand_count_exp, models.size, expInBrand)
                } else {
                    resources.getQuantityString(R.plurals.vb_r2_dev_supported_brand_count, models.size, models.size)
                }
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, 0, dp(8), 0)
            })
            headerRow.addView(VitaBridgeRows.chevron(this, tintRes = R.color.vb_ink4).apply {
                layoutParams = LinearLayout.LayoutParams(dp(15), dp(15))
                rotation = if (isExpanded) 90f else 0f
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
                text = getString(entry.category.labelRes)
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                setSingleLine()
                ellipsize = TextUtils.TruncateAt.END
            })
            if (entry.experimental) {
                metaRow.addView(TextView(this@VitaBridgeSupportedDevicesActivity).apply {
                    text = getString(R.string.vb_r2_dev_supported_experimental_badge)
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_amber_ink))
                    setBackgroundResource(R.drawable.vb_bg_pill_amber_tint)
                    setPadding(dp(7), dp(2), dp(7), dp(2))
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { marginStart = dp(6) }
                    setSingleLine()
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
            else -> getString(R.string.vb_r2_dev_supported_other_brands)
        }
    }

    private fun currentLocale(): Locale {
        val locales = resources.configuration.locales
        return if (!locales.isEmpty) locales[0] else Locale.getDefault()
    }

    private fun formatModelName(enumName: String): String =
        enumName.replace('_', ' ').lowercase(Locale.US)
            .split(' ').joinToString(" ") { w -> w.replaceFirstChar { it.uppercaseChar() } }

    companion object {
        /**
         * Popular wearable, smart-scale, and sports-accessory brands surfaced first when the UI
         * language is Chinese. All remaining brands stay visible in A-Z order; non-Chinese locales
         * stay strictly alphabetical after paired brands so the catalog remains brand-neutral.
         */
        internal val ZH_PRIORITY_BRANDS: List<String> = listOf(
            "Huawei",
            "Honor",
            "Xiaomi",
            "Huami / Amazfit",
            "Garmin",
            "Samsung",
            "Realme",
            "Shokz",
            "Casio",
            "Sony",
            "Lenovo",
            "Haylou",
            "iGPSPORT",
            "Coospo",
            "Colmi",
            "Zeblaze",
            "Kieslect",
            "LeFu",
            "Chipsea",
            "Viatom",
            "DJI",
            "1MORE",
            "Moondrop",
            "Pebble",
            "Fossil",
            "Withings",
            "Polar",
            "Nothing",
            "Beurer",
        )

        private val ZH_PRIORITY_RANK: Map<String, Int> =
            ZH_PRIORITY_BRANDS.withIndex().associate { (index, name) ->
                name.lowercase(Locale.US) to index
            }

        private val ZH_DISPLAY_LABELS: Map<String, String> = mapOf(
            "Huawei" to "华为 · Huawei",
            "Honor" to "荣耀 · Honor",
            "Xiaomi" to "小米 / Redmi · Xiaomi",
            "Huami / Amazfit" to "华米 · Amazfit",
            "Garmin" to "佳明 · Garmin",
            "Samsung" to "三星 · Samsung",
            "Realme" to "真我 · Realme",
            "Shokz" to "韶音 · Shokz",
            "Casio" to "卡西欧 · Casio",
            "Sony" to "索尼 · Sony",
            "Lenovo" to "联想 · Lenovo",
            "LeFu" to "乐福 · LeFu",
            "Chipsea" to "芯海 / 轻牛 · Chipsea",
            "DJI" to "大疆 · DJI",
            "1MORE" to "万魔 · 1MORE",
            "Moondrop" to "水月雨 · Moondrop",
        )

        private val ZH_SEARCH_ALIASES: Map<String, List<String>> = mapOf(
            "Xiaomi" to listOf("小米", "红米", "米家"),
            "Huami / Amazfit" to listOf("华米", "跃我", "zepp"),
            "LeFu" to listOf("乐福", "onebyone"),
            "Chipsea" to listOf("芯海", "轻牛", "yolanda"),
            "Viatom" to listOf("乐普", "wellue"),
            "iGPSPORT" to listOf("迹驰"),
            "Coospo" to listOf("酷思"),
            "Haylou" to listOf("嘿喽"),
            "Beurer" to listOf("博雅"),
            "Withings" to listOf("诺基亚"),
            "Polar" to listOf("博能"),
        )

        private val TRAILING_GENERIC_BRANDS: Set<String> = setOf(
            "generic",
            "unknown",
            "brandless",
        )

        internal fun displayBrandName(brand: String, locale: Locale): String =
            if (locale.language.equals("zh", ignoreCase = true)) {
                ZH_DISPLAY_LABELS[brand] ?: brand
            } else {
                brand
            }

        internal fun brandSortComparator(
            pairedBrands: Set<String>,
            locale: Locale,
            otherLabel: String,
        ): Comparator<String> {
            val preferZh = locale.language.equals("zh", ignoreCase = true)
            val otherLower = otherLabel.lowercase(Locale.US)
            fun isTrailing(brand: String): Boolean {
                val lower = brand.lowercase(Locale.US)
                return lower == otherLower || lower in TRAILING_GENERIC_BRANDS
            }
            fun zhRank(brand: String): Int =
                ZH_PRIORITY_RANK[brand.lowercase(Locale.US)] ?: Int.MAX_VALUE

            return Comparator { a, b ->
                val pairedCmp = (b in pairedBrands).compareTo(a in pairedBrands)
                if (pairedCmp != 0) return@Comparator pairedCmp

                val trailingCmp = isTrailing(a).compareTo(isTrailing(b))
                if (trailingCmp != 0) return@Comparator trailingCmp

                if (preferZh) {
                    val rankCmp = zhRank(a).compareTo(zhRank(b))
                    if (rankCmp != 0) return@Comparator rankCmp
                }
                a.lowercase(Locale.US).compareTo(b.lowercase(Locale.US))
            }
        }

        internal fun matchesQuery(
            brand: String,
            model: String,
            categoryLabel: String,
            query: String,
            locale: Locale,
        ): Boolean {
            val q = query.trim().lowercase(Locale.ROOT)
            if (q.isEmpty()) return true
            if (model.lowercase(Locale.ROOT).contains(q)) return true
            if (brand.lowercase(Locale.ROOT).contains(q)) return true
            if (displayBrandName(brand, locale).lowercase(Locale.ROOT).contains(q)) return true
            if (categoryLabel.lowercase(Locale.ROOT).contains(q)) return true
            if (locale.language.equals("zh", ignoreCase = true)) {
                val aliases = ZH_SEARCH_ALIASES[brand].orEmpty()
                if (aliases.any { it.lowercase(Locale.ROOT).contains(q) }) return true
            }
            return false
        }
    }
}
