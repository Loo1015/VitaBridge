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
 * Searchable Brand -> Models directory dynamically built from all supported DeviceType coordinators.
 */
class VitaBridgeSupportedDevicesActivity : AppCompatActivity() {

    private data class BrandGroup(
        val brand: String,
        val models: List<String>
    )

    private lateinit var listContainer: LinearLayout
    private lateinit var countLabel: TextView
    private var healthGroups: List<BrandGroup> = emptyList()
    private var peripheralGroups: List<BrandGroup> = emptyList()
    private val expandedBrands = mutableSetOf<String>()
    private var peripheralsExpanded = false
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
            clipChildren = false
            clipToPadding = false
        }
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(dp(20), dp(12), dp(20), dp(36))
        }

        // Top header
        val header = LinearLayout(this).apply {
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
            ).apply { bottomMargin = dp(14) }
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
            val loaded = withContext(Dispatchers.IO) { loadSupportedBrandGroups() }
            healthGroups = loaded.first
            peripheralGroups = loaded.second
            val healthBrands = healthGroups.size
            val healthModels = healthGroups.sumOf { it.models.size }
            countLabel.text =
                "收录 $healthBrands 个品牌 · $healthModels 款健康穿戴与监测设备（底部可展开其他兼容外设）"
            renderGroups()
        }
    }

    /**
     * Health/fitness wearables, scales and monitors first; non-health upstream peripherals
     * (headphones, gamepads, cameras, …) folded into a separate collapsible section.
     */
    private fun loadSupportedBrandGroups(): Pair<List<BrandGroup>, List<BrandGroup>> {
        val healthGrouped = linkedMapOf<String, MutableList<String>>()
        val peripheralGrouped = linkedMapOf<String, MutableList<String>>()

        for (type in DeviceType.values()) {
            if (!type.isSupported || type == DeviceType.TEST) continue
            val kind = resolveDeviceKind(type)
            val isPeripheral = kind in PERIPHERAL_KINDS ||
                (kind == DeviceCoordinator.DeviceKind.UNKNOWN && !supportsAnyHealthMetric(type))
            val brandRaw = runCatching { type.deviceCoordinator.manufacturer }.getOrNull().orEmpty().trim()
            val brand = normalizeBrand(brandRaw, type.name)
            val model = formatModelName(type.name)
            if (isPeripheral) {
                peripheralGrouped.getOrPut(brand) { mutableListOf() }.add(model)
            } else {
                healthGrouped.getOrPut(brand) { mutableListOf() }.add(model)
            }
        }

        val priorityBrands = listOf("Honor", "Huawei", "Xiaomi", "Huami / Amazfit", "Garmin", "Samsung", "Withings", "Pebble", "Casio", "Bangle.js")
        fun build(grouped: Map<String, List<String>>): List<BrandGroup> =
            grouped.entries
                .map { (brand, models) -> BrandGroup(brand, models.distinct().sorted()) }
                .sortedWith(
                    compareBy<BrandGroup> {
                        val idx = priorityBrands.indexOf(it.brand)
                        if (idx >= 0) idx else priorityBrands.size
                    }.thenBy { it.brand.lowercase(Locale.US) }
                )

        return build(healthGrouped) to build(peripheralGrouped)
    }

    private val PERIPHERAL_KINDS = setOf(
        DeviceCoordinator.DeviceKind.HEADPHONES,
        DeviceCoordinator.DeviceKind.EARBUDS,
        DeviceCoordinator.DeviceKind.SPEAKER,
        DeviceCoordinator.DeviceKind.GAMEPAD,
        DeviceCoordinator.DeviceKind.CAMERA,
        DeviceCoordinator.DeviceKind.VACUUM,
        DeviceCoordinator.DeviceKind.SCOOTER,
        DeviceCoordinator.DeviceKind.PV_EQUIPMENT,
        DeviceCoordinator.DeviceKind.BATTERY_MONITOR,
        DeviceCoordinator.DeviceKind.SMART_DISPLAY,
        DeviceCoordinator.DeviceKind.SMART_CLOCK,
        DeviceCoordinator.DeviceKind.SMART_GLASSES,
        DeviceCoordinator.DeviceKind.HEAD_MOUNTED,
        DeviceCoordinator.DeviceKind.PHONE
    )

    /**
     * getDeviceKind(@NonNull GBDevice) is annotated non-null, so pass a detached dummy device
     * (address/brand never touch Bluetooth here) and fall back to UNKNOWN defensively.
     */
    private fun resolveDeviceKind(type: DeviceType): DeviceCoordinator.DeviceKind {
        val dummy = GBDevice("00:00:00:00:00:00", type.name, type.name, null, type)
        return runCatching { type.deviceCoordinator.getDeviceKind(dummy) }
            .getOrDefault(DeviceCoordinator.DeviceKind.UNKNOWN)
    }

    private fun supportsAnyHealthMetric(type: DeviceType): Boolean {
        val dummy = GBDevice("00:00:00:00:00:00", type.name, type.name, null, type)
        val coordinator = type.deviceCoordinator
        return runCatching {
            coordinator.supportsStepCounter(dummy) ||
                coordinator.supportsSleepMeasurement(dummy) ||
                coordinator.supportsWeightMeasurement(dummy) ||
                coordinator.supportsHeartRateMeasurement(dummy) ||
                coordinator.supportsActivityDistance(dummy) ||
                coordinator.supportsActiveCalories(dummy) ||
                coordinator.supportsCharts(dummy)
        }.getOrDefault(false)
    }

    private fun normalizeBrand(raw: String, enumName: String): String {
        val lower = raw.lowercase(Locale.US)
        return when {
            lower.contains("honor") || enumName.startsWith("HONOR_") -> "Honor"
            lower.contains("huawei") || enumName.startsWith("HUAWEI_") -> "Huawei"
            lower.contains("xiaomi") || enumName.startsWith("XIAOMI_") || enumName.startsWith("MI") -> "Xiaomi"
            lower.contains("huami") || lower.contains("amazfit") || lower.contains("zepp") -> "Huami / Amazfit"
            lower.contains("garmin") -> "Garmin"
            lower.contains("samsung") -> "Samsung"
            lower.contains("withings") -> "Withings"
            lower.contains("pebble") -> "Pebble"
            lower.contains("casio") -> "Casio"
            lower.contains("bangle") -> "Bangle.js"
            raw.isNotBlank() -> raw
            else -> this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_9f91f615)
        }
    }

    private fun formatModelName(enumName: String): String {
        val upperTokens = setOf("GT", "SE", "HR", "GPS", "NFC", "PRO", "BLE", "ECG", "BP", "LTE", "LED", "USB", "GTS", "GTR", "BIP", "MIBCS", "MIBFS")
        return enumName.split('_')
            .filter { it.isNotBlank() }
            .joinToString(" ") { token ->
                val up = token.uppercase(Locale.US)
                if (up in upperTokens || token.all { it.isDigit() }) {
                    up
                } else {
                    token.lowercase(Locale.US).replaceFirstChar { it.titlecase(Locale.US) }
                }
            }
    }

    private fun renderGroups() {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        listContainer.removeAllViews()
        val q = currentQuery.lowercase(Locale.US)

        fun filter(groups: List<BrandGroup>): List<BrandGroup> =
            if (q.isEmpty()) {
                groups
            } else {
                groups.mapNotNull { g ->
                    if (g.brand.lowercase(Locale.US).contains(q)) {
                        g
                    } else {
                        val matched = g.models.filter { it.lowercase(Locale.US).contains(q) }
                        if (matched.isNotEmpty()) BrandGroup(g.brand, matched) else null
                    }
                }
            }

        val visibleHealth = filter(healthGroups)
        val visiblePeripherals = filter(peripheralGroups)

        if (visibleHealth.isEmpty() && visiblePeripherals.isEmpty()) {
            listContainer.addView(
                TextView(this).apply {
                    text = this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_36c4d4b2)
                    textSize = 14f
                    gravity = Gravity.CENTER
                    setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
                    setPadding(dp(20), dp(40), dp(20), dp(40))
                }
            )
            return
        }

        for (group in visibleHealth) {
            listContainer.addView(buildBrandCard(group, q.isNotEmpty()))
        }

        if (visiblePeripherals.isNotEmpty()) {
            if (q.isEmpty()) {
                listContainer.addView(buildPeripheralSection(visiblePeripherals, dp))
            } else {
                // Search matched peripherals: show them below health matches, auto-expanded.
                listContainer.addView(
                    TextView(this).apply {
                        text = this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_eec77d2c)
                        textSize = 13f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink2))
                        setPadding(dp(2), dp(14), 0, dp(8))
                    }
                )
                for (group in visiblePeripherals) {
                    listContainer.addView(buildBrandCard(group, true))
                }
            }
        }
        VitaBridgeUiMode.disableClippingRecursively(listContainer)
    }

    private fun buildBrandCard(group: BrandGroup, forceExpanded: Boolean): MaterialCardView {
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val isExpanded = forceExpanded || group.brand in expandedBrands
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(16), dp(14), dp(14), dp(14))
            setOnClickListener {
                if (group.brand in expandedBrands) expandedBrands.remove(group.brand)
                else expandedBrands.add(group.brand)
                renderGroups()
            }
        }
        headerRow.addView(
            TextView(this).apply {
                text = group.brand
                textSize = 15.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink))
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            }
        )
        headerRow.addView(
            TextView(this).apply {
                text = "${group.models.size} 款"
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_teal_ink))
                setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                setPadding(dp(9), dp(3), dp(9), dp(3))
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            }
        )
        headerRow.addView(
            ImageView(this).apply {
                layoutParams = LinearLayout.LayoutParams(dp(16), dp(16))
                rotation = if (isExpanded) 90f else 0f
                setImageResource(R.drawable.ic_vb_chev)
                setColorFilter(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink4))
            }
        )
        inner.addView(headerRow)

        if (isExpanded) {
            inner.addView(
                View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        marginStart = dp(16)
                        marginEnd = dp(16)
                    }
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_hair))
                }
            )
            val modelsBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(10), dp(16), dp(14))
            }
            for (model in group.models) {
                modelsBox.addView(
                    TextView(this).apply {
                        text = "• $model"
                        textSize = 13f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink2))
                        setPadding(0, dp(3), 0, dp(3))
                    }
                )
            }
            inner.addView(modelsBox)
        }

        card.addView(inner)
        return card
    }

    private fun buildPeripheralSection(groups: List<BrandGroup>, dp: (Int) -> Int): MaterialCardView {
        val card = MaterialCardView(this).apply {
            radius = dp(18).toFloat()
            cardElevation = dp(2).toFloat()
            setCardBackgroundColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_sheet))
            strokeWidth = 0
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8); bottomMargin = dp(10) }
        }
        val inner = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }

        val brands = groups.size
        val models = groups.sumOf { it.models.size }
        val headerRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(16), dp(14), dp(14), dp(14))
            setOnClickListener {
                peripheralsExpanded = !peripheralsExpanded
                renderGroups()
            }
        }
        val textCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        textCol.addView(
            TextView(this).apply {
                text = this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_231eb6ad)
                textSize = 15f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink))
            }
        )
        textCol.addView(
            TextView(this).apply {
                text = "基于 Gadgetbridge 开源驱动支持 · 共 $brands 个品牌 $models 款"
                textSize = 12f
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink3))
                setPadding(0, dp(2), 0, 0)
            }
        )
        headerRow.addView(textCol)
        headerRow.addView(
            TextView(this).apply {
                text = if (peripheralsExpanded) this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_5d581564) else this@VitaBridgeSupportedDevicesActivity.getString(R.string.vb_ui_s_b0e24833)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_teal_ink))
                setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                setPadding(dp(10), dp(4), dp(10), dp(4))
            }
        )
        inner.addView(headerRow)

        if (peripheralsExpanded) {
            inner.addView(
                View(this).apply {
                    layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(1)).apply {
                        marginStart = dp(16)
                        marginEnd = dp(16)
                    }
                    setBackgroundColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_hair))
                }
            )
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(12), dp(4), dp(12), dp(12))
            }
            for (group in groups) {
                box.addView(
                    TextView(this).apply {
                        text = "${group.brand} · ${group.models.joinToString("、")}"
                        textSize = 12.5f
                        setTextColor(ContextCompat.getColor(this@VitaBridgeSupportedDevicesActivity, R.color.vb_ink2))
                        setPadding(dp(4), dp(6), dp(4), dp(6))
                    }
                )
            }
            inner.addView(box)
        }

        card.addView(inner)
        return card
    }
}
