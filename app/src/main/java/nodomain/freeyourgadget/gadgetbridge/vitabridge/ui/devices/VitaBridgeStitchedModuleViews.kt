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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.devices

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.view.ViewCompat
import androidx.recyclerview.widget.GridLayoutManager
import androidx.recyclerview.widget.ItemTouchHelper
import androidx.recyclerview.widget.RecyclerView
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeRows
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeStatusLampView
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.newVitaBridgeSlimSwitch

/**
 * Pure presentation models and builders for the Devices page stitched micro-seam modules.
 *
 * Intentionally decoupled from `GBDevice`, `DeviceCoordinator`, and any tile catalog enum so
 * adding, removing, or rearranging tile types never requires layout or view changes.
 */
sealed interface HeaderRightAccessory {
    data class BatteryIndicator(val percent: Int, val onClick: (() -> Unit)? = null) : HeaderRightAccessory
    data class ActionPill(
        val label: String,
        @DrawableRes val iconRes: Int? = null,
        val tone: VitaBridgeButtons.Tone = VitaBridgeButtons.Tone.TONAL,
        val enabled: Boolean = true,
        val onClick: () -> Unit,
    ) : HeaderRightAccessory
    data class CountdownPill(
        val initialText: String,
        val onClick: () -> Unit,
        val onBindLamp: (VitaBridgeStatusLampView) -> Unit,
    ) : HeaderRightAccessory
    data object ChevronOnly : HeaderRightAccessory
}

data class StitchedHeaderUiModel(
    val title: String,
    @DrawableRes val iconRes: Int,
    val showSpinner: Boolean,
    val lampKind: VitaBridgeStatusLampView.Kind,
    val lampText: String,
    val caption: String?,
    val rightAccessory: HeaderRightAccessory,
    val onClick: () -> Unit,
    val onBindLamp: ((VitaBridgeStatusLampView) -> Unit)? = null,
)

data class StitchedTileUiModel(
    val key: String,
    val title: String,
    val subtitle: String?,
    val expandedSubtitle: String? = null,
    @DrawableRes val iconRes: Int,
    val usable: Boolean = true,
    val showChevron: Boolean = true,
    val trailingValue: String? = null,
    val progressFraction: Float? = null,
    val contentDescription: String? = null,
)

data class StitchedQuickOptionUiModel(
    val value: String,
    val label: String,
    @DrawableRes val iconRes: Int = 0,
)

sealed interface StitchedQuickControlUiModel {
    val id: String
    val title: String
    @get:DrawableRes
    val iconRes: Int

    data class ToggleGroup(
        override val id: String,
        override val title: String,
        @DrawableRes override val iconRes: Int,
        val options: List<StitchedQuickOptionUiModel>,
        val selectedValue: String,
        val currentLabel: String?,
        val onSelect: (String) -> Unit,
    ) : StitchedQuickControlUiModel

    data class SwitchControl(
        override val id: String,
        override val title: String,
        @DrawableRes override val iconRes: Int,
        val checked: Boolean,
        val onChange: (Boolean) -> Unit,
    ) : StitchedQuickControlUiModel

    data class PickerControl(
        override val id: String,
        override val title: String,
        @DrawableRes override val iconRes: Int,
        val options: List<StitchedQuickOptionUiModel>,
        val selectedValue: String,
        val currentLabel: String,
        val onSelect: (String) -> Unit,
    ) : StitchedQuickControlUiModel

    data class SliderControl(
        override val id: String,
        override val title: String,
        @DrawableRes override val iconRes: Int,
        val min: Int,
        val max: Int,
        val step: Int,
        val value: Int,
        val formattedValue: String,
        val formatValue: (Int) -> String,
        val onChange: (Int) -> Unit,
    ) : StitchedQuickControlUiModel
}

data class BatterySegmentUiModel(
    val label: String,
    val percent: Int,
)

data class StitchedMultiBatteryUiModel(
    val title: String,
    val segments: List<BatterySegmentUiModel>,
    val onClick: () -> Unit,
)

data class StitchedTileGridCallbacks(
    val onClick: (key: String) -> Unit,
    val onRemove: (key: String) -> Unit,
    val onAdd: () -> Unit,
    val onMove: (fromIndex: Int, toIndex: Int) -> Boolean,
    val onLongPressEdit: () -> Unit = {},
    val onDragStateChanged: (Boolean) -> Unit = {},
)

/** Compact horizontal battery bar glyph used in the connected device header (`极简电量`). */
class VitaBridgeBatteryGaugeView(
    context: Context,
    private val percent: Int,
    private val strokeColor: Int,
    private val fillColor: Int,
) : View(context) {
    private val density = context.resources.displayMetrics.density
    private val bodyRect = RectF()
    private val fillRect = RectF()
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * density
        color = strokeColor
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = fillColor
    }
    private val capPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.8f * density
        strokeCap = Paint.Cap.ROUND
        color = strokeColor
    }

    init {
        layoutParams = LinearLayout.LayoutParams(VitaBridgeUiMode.dp(context, 23), VitaBridgeUiMode.dp(context, 13))
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        val inset = strokePaint.strokeWidth / 2f
        val bodyRight = w - 4f * density
        bodyRect.set(inset, inset + 1f * density, bodyRight, h - inset - 1f * density)
        val r = 2.6f * density
        canvas.drawRoundRect(bodyRect, r, r, strokePaint)

        val clamped = percent.coerceIn(0, 100) / 100f
        val pad = 2.4f * density
        val maxFillW = (bodyRect.width() - pad * 2f).coerceAtLeast(0f)
        val fillW = (maxFillW * clamped).coerceAtLeast(if (percent > 0) 2f * density else 0f)
        if (fillW > 0f) {
            fillRect.set(
                bodyRect.left + pad,
                bodyRect.top + pad,
                bodyRect.left + pad + fillW,
                bodyRect.bottom - pad,
            )
            val innerR = 1.1f * density
            canvas.drawRoundRect(fillRect, innerR, innerR, fillPaint)
        }

        val capX = bodyRight + 2.2f * density
        canvas.drawLine(capX, h * 0.34f, capX, h * 0.66f, capPaint)
    }
}

object VitaBridgeStitchedModuleViews {

    fun buildModuleContainer(context: Context, topMarginDp: Int): LinearLayout =
        LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = dp(context, 16)
                marginEnd = dp(context, 16)
                topMargin = dp(context, topMarginDp)
            }
        }

    fun buildStitchedHeader(
        context: Context,
        model: StitchedHeaderUiModel,
        colors: ResolvedDeviceSurfaceColors,
        corners: VitaBridgeStitchedGeometry.StitchedCorners,
    ): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            isClickable = true
            isFocusable = true
            setPadding(dp(context, 13), dp(context, 13), dp(context, 12), dp(context, 13))
            applySurface(this, context, colors.headerBg, corners, colors.strokeColor, colors.strokeWidthPx, ripple = true)
            setOnClickListener { model.onClick() }
        }

        row.addView(buildOrb(context, model.iconRes, 42, 20, colors, model.showSpinner))

        val info = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(context, 10)
                marginEnd = dp(context, 8)
            }
        }
        info.addView(TextView(context).apply {
            text = model.title
            textSize = 14.5f
            setTypeface(null, Typeface.BOLD)
            letterSpacing = -0.015f
            setTextColor(colors.ink)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val lamp = VitaBridgeStatusLampView(context).apply {
            setLamp(model.lampKind, model.lampText)
            setPadding(0, dp(context, 3), 0, 0)
        }
        info.addView(lamp)
        model.onBindLamp?.invoke(lamp)

        if (!model.caption.isNullOrBlank()) {
            info.addView(TextView(context).apply {
                text = model.caption
                textSize = 12f
                setTextColor(colors.ink3)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(context, 2), 0, 0)
            })
        }
        row.addView(info)

        val right = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        when (val acc = model.rightAccessory) {
            is HeaderRightAccessory.BatteryIndicator -> {
                val clickAction = acc.onClick
                val gaugeAndText = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(context, 36)
                    setPadding(dp(context, 8), dp(context, 4), dp(context, 8), dp(context, 4))
                    if (clickAction != null) {
                        isClickable = true
                        isFocusable = true
                        setBackgroundResource(R.drawable.vb_bg_pill_sunk_outline)
                        VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 18)
                        setOnClickListener { clickAction() }
                    }
                    addView(VitaBridgeBatteryGaugeView(context, acc.percent, colors.batteryStroke, colors.barFill))
                    addView(TextView(context).apply {
                        text = "${acc.percent}%"
                        textSize = 13.5f
                        setTypeface(numTypeface(context), Typeface.BOLD)
                        fontFeatureSettings = "tnum"
                        setTextColor(colors.ink)
                        setPadding(dp(context, 5), 0, 0, 0)
                    })
                }
                right.addView(gaugeAndText)
                right.addView(VitaBridgeRows.chevron(context, marginStartDp = 4))
            }
            is HeaderRightAccessory.ActionPill -> {
                right.addView(
                    VitaBridgeButtons.rowCapsule(
                        context,
                        acc.label,
                        tone = acc.tone,
                        onClick = acc.onClick,
                        leadingIconRes = acc.iconRes,
                    ).apply {
                        isEnabled = acc.enabled
                        alpha = if (acc.enabled) 1f else VitaBridgeButtons.DISABLED_ALPHA
                        isFocusable = acc.enabled
                    },
                )
            }
            is HeaderRightAccessory.CountdownPill -> {
                val countdown = VitaBridgeStatusLampView(context).apply {
                    setLamp(VitaBridgeStatusLampView.Kind.ACTIVE, acc.initialText, bold = true)
                    background = ContextCompat.getDrawable(context, R.drawable.vb_bg_pill_teal_tint)
                    minimumHeight = dp(context, 30)
                    setPadding(dp(context, 8), 0, dp(context, 10), 0)
                }
                right.addView(FrameLayout(context).apply {
                    minimumHeight = dp(context, 48)
                    isFocusable = true
                    setOnClickListener { acc.onClick() }
                    VitaBridgeUiMode.applyRippleForeground(this, cornerRadiusDp = 24)
                    addView(
                        countdown,
                        FrameLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            Gravity.CENTER,
                        ),
                    )
                })
                acc.onBindLamp(countdown)
            }
            HeaderRightAccessory.ChevronOnly -> {
                right.addView(VitaBridgeRows.chevron(context, marginStartDp = 2))
            }
        }
        row.addView(right)
        return row
    }

    fun buildStitchedQuickControl(
        context: Context,
        model: StitchedQuickControlUiModel,
        colors: ResolvedDeviceSurfaceColors,
        corners: VitaBridgeStitchedGeometry.StitchedCorners,
    ): View {
        val palette = colors
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(context, 13), dp(context, 12), dp(context, 13), dp(context, 12))
            applySurface(this, context, palette.pieceBg, corners, palette.strokeColor, palette.strokeWidthPx, ripple = false)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(context, VitaBridgeStitchedGeometry.SEAM_DP)
            }
        }

        when (model) {
            is StitchedQuickControlUiModel.ToggleGroup -> {
                val head = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                head.addView(buildOrb(context, model.iconRes, 34, 16, colors, showSpinner = false))
                head.addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(context, 10)
                    }
                    addView(TextView(context).apply {
                        text = model.title
                        textSize = 13.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(colors.ink)
                    })
                    if (!model.currentLabel.isNullOrBlank()) {
                        addView(TextView(context).apply {
                            text = model.currentLabel
                            textSize = 12f
                            setTextColor(colors.ink2)
                            setPadding(0, dp(context, 1), 0, 0)
                        })
                    }
                })
                card.addView(head)

                val track = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(dp(context, 3), dp(context, 3), dp(context, 3), dp(context, 3))
                    background = GradientDrawable().apply {
                        setColor(palette.controlTrack)
                        cornerRadius = dp(context, 12).toFloat()
                    }
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(context, 10) }
                }
                model.options.forEachIndexed { index, option ->
                    val selected = option.value == model.selectedValue
                    val seg = LinearLayout(context).apply {
                        orientation = LinearLayout.VERTICAL
                        gravity = Gravity.CENTER
                        minimumHeight = dp(context, 48)
                        isClickable = true
                        isFocusable = true
                        isSelected = selected
                        contentDescription = option.label
                        setPadding(dp(context, 4), dp(context, 7), dp(context, 4), dp(context, 7))
                        background = GradientDrawable().apply {
                            cornerRadius = dp(context, 9).toFloat()
                            setColor(if (selected) palette.orbBg else android.graphics.Color.TRANSPARENT)
                        }
                        if (option.iconRes != 0) {
                            addView(ImageView(context).apply {
                                setImageResource(option.iconRes)
                                scaleType = ImageView.ScaleType.FIT_CENTER
                                setColorFilter(if (selected) colors.onOrb else colors.ink2)
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            }, LinearLayout.LayoutParams(dp(context, 17), dp(context, 17)).apply {
                                gravity = Gravity.CENTER_HORIZONTAL
                            })
                        }
                        addView(TextView(context).apply {
                            text = option.label
                            textSize = 12f
                            gravity = Gravity.CENTER_HORIZONTAL
                            textAlignment = View.TEXT_ALIGNMENT_CENTER
                            setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
                            setTextColor(if (selected) colors.onOrb else colors.ink2)
                            setPadding(0, if (option.iconRes != 0) dp(context, 3) else 0, 0, 0)
                            maxLines = 1
                            ellipsize = TextUtils.TruncateAt.END
                        }, LinearLayout.LayoutParams(
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                            ViewGroup.LayoutParams.WRAP_CONTENT,
                        ).apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                        })
                        setOnClickListener {
                            if (!selected) model.onSelect(option.value)
                        }
                    }
                    track.addView(
                        seg,
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (index > 0) marginStart = dp(context, 2)
                        },
                    )
                }
                card.addView(track)
            }

            is StitchedQuickControlUiModel.SwitchControl -> {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                row.addView(buildOrb(context, model.iconRes, 34, 16, colors, showSpinner = false))
                row.addView(TextView(context).apply {
                    text = model.title
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(colors.ink)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(context, 10)
                        marginEnd = dp(context, 8)
                    }
                })
                val toggle = context.newVitaBridgeSlimSwitch().apply {
                    isChecked = model.checked
                    contentDescription = model.title
                    setOnCheckedChangeListener { _, checked -> model.onChange(checked) }
                }
                row.addView(toggle)
                card.setOnClickListener { toggle.toggle() }
                card.addView(row)
            }

            is StitchedQuickControlUiModel.PickerControl -> {
                val row = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    isClickable = true
                    isFocusable = true
                    setOnClickListener {
                        val selectedIndex = model.options.indexOfFirst { it.value == model.selectedValue }
                        VitaBridgeDialogs.showSingleChoice(
                            context = context,
                            title = model.title,
                            items = model.options.map { VitaBridgeDialogs.ChoiceItem(it.label) },
                            selectedIndex = selectedIndex,
                        ) { index ->
                            val picked = model.options.getOrNull(index) ?: return@showSingleChoice
                            if (picked.value != model.selectedValue) {
                                model.onSelect(picked.value)
                            }
                        }
                    }
                }
                row.addView(buildOrb(context, model.iconRes, 34, 16, colors, showSpinner = false))
                row.addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(context, 10)
                    }
                    addView(TextView(context).apply {
                        text = model.title
                        textSize = 13.5f
                        setTypeface(null, Typeface.BOLD)
                        setTextColor(colors.ink)
                    })
                    addView(TextView(context).apply {
                        text = model.currentLabel
                        textSize = 12f
                        setTextColor(colors.ink2)
                        setPadding(0, dp(context, 1), 0, 0)
                    })
                })
                row.addView(VitaBridgeRows.chevron(context, marginStartDp = 6))
                card.addView(row)
            }

            is StitchedQuickControlUiModel.SliderControl -> {
                val head = LinearLayout(context).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }
                head.addView(buildOrb(context, model.iconRes, 34, 16, colors, showSpinner = false))
                head.addView(TextView(context).apply {
                    text = model.title
                    textSize = 13.5f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(colors.ink)
                    layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                        marginStart = dp(context, 10)
                    }
                })
                val valueView = TextView(context).apply {
                    text = model.formattedValue
                    textSize = 13f
                    setTypeface(numTypeface(context), Typeface.BOLD)
                    fontFeatureSettings = "tnum"
                    setTextColor(colors.ink)
                }
                head.addView(valueView)
                card.addView(head)

                val step = model.step.coerceAtLeast(1)
                val maxSteps = ((model.max - model.min) / step).coerceAtLeast(1)
                val currentStep = ((model.value.coerceIn(model.min, model.max) - model.min) / step)
                card.addView(SeekBar(context).apply {
                    max = maxSteps
                    progress = currentStep
                    progressTintList = ColorStateList.valueOf(colors.barFill)
                    thumbTintList = ColorStateList.valueOf(colors.barFill)
                    progressBackgroundTintList = ColorStateList.valueOf(colors.barTrack)
                    contentDescription = model.title
                    layoutParams = LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ).apply { topMargin = dp(context, 6) }
                    setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                        override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                            valueView.text = model.formatValue(model.min + progress * step)
                        }
                        override fun onStartTrackingTouch(seekBar: SeekBar?) = Unit
                        override fun onStopTrackingTouch(seekBar: SeekBar?) {
                            val finalVal = model.min + (seekBar?.progress ?: 0) * step
                            model.onChange(finalVal)
                        }
                    })
                })
            }
        }
        return card
    }

    fun buildStitchedMultiBattery(
        context: Context,
        model: StitchedMultiBatteryUiModel,
        colors: ResolvedDeviceSurfaceColors,
        corners: VitaBridgeStitchedGeometry.StitchedCorners,
    ): View {
        val palette = colors
        val card = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true
            isFocusable = true
            setPadding(dp(context, 13), dp(context, 12), dp(context, 12), dp(context, 12))
            applySurface(this, context, palette.pieceBg, corners, palette.strokeColor, palette.strokeWidthPx, ripple = true)
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = dp(context, VitaBridgeStitchedGeometry.SEAM_DP)
            }
            setOnClickListener { model.onClick() }
        }

        val head = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        head.addView(buildOrb(context, R.drawable.ic_vb_battery, 34, 16, colors, showSpinner = false))
        head.addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(context, 10)
            }
            addView(TextView(context).apply {
                text = model.title
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colors.ink)
            })
            val breakdown = model.segments.joinToString("  ") { seg ->
                "${seg.label} ${seg.percent}%"
            }
            addView(TextView(context).apply {
                text = breakdown
                textSize = 12f
                setTypeface(numTypeface(context), Typeface.NORMAL)
                fontFeatureSettings = "tnum"
                setTextColor(colors.ink2)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(context, 1), 0, 0)
            })
        })
        head.addView(VitaBridgeRows.chevron(context, marginStartDp = 6))
        card.addView(head)

        // Thin segmented progress bar matching the exact number of battery segments
        val barRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                dp(context, 4),
            ).apply { topMargin = dp(context, 8) }
        }
        model.segments.forEachIndexed { idx, seg ->
            val segTrack = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    setColor(palette.barTrack)
                    cornerRadius = dp(context, 99).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f).apply {
                    if (idx > 0) marginStart = dp(context, VitaBridgeStitchedGeometry.SEAM_DP)
                }
            }
            val pct = seg.percent.coerceIn(0, 100)
            if (pct > 0) {
                segTrack.post {
                    val w = (segTrack.width * pct / 100f).toInt().coerceAtLeast(dp(context, 4))
                    val fill = segTrack.getChildAt(0)
                    fill?.layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT)
                }
                segTrack.addView(View(context).apply {
                    background = GradientDrawable().apply {
                        setColor(palette.barFill)
                        cornerRadius = dp(context, 99).toFloat()
                    }
                    layoutParams = FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT)
                })
            }
            barRow.addView(segTrack)
        }
        card.addView(barRow)
        return card
    }

    fun buildStitchedTileGrid(
        context: Context,
        tiles: List<StitchedTileUiModel>,
        editing: Boolean,
        maxSlots: Int,
        isLastSection: Boolean,
        colors: ResolvedDeviceSurfaceColors,
        callbacks: StitchedTileGridCallbacks,
    ): RecyclerView? {
        val slots = VitaBridgeStitchedGeometry.tileGridSlots(
            count = tiles.size,
            editing = editing,
            maxSlots = maxSlots,
            isLastSection = isLastSection,
        )
        if (slots.isEmpty()) return null

        val items = ArrayList<GridItem>(slots.size)
        for (i in slots.indices) {
            val tile = tiles.getOrNull(i)
            items.add(if (tile != null) GridItem.Tile(tile, slots[i]) else GridItem.Empty(slots[i]))
        }

        val tileAdapter = StitchedTileAdapter(context, items, editing, colors, callbacks)
        val seamPx = dp(context, VitaBridgeStitchedGeometry.SEAM_DP)
        val gridLayoutManager = GridLayoutManager(context, 2).apply {
            spanSizeLookup = object : GridLayoutManager.SpanSizeLookup() {
                override fun getSpanSize(position: Int): Int =
                    tileAdapter.spanAt(position)
            }
        }
        val grid = RecyclerView(context).apply {
            layoutManager = gridLayoutManager
            adapter = tileAdapter
            itemAnimator = null
            isNestedScrollingEnabled = false
            setHasFixedSize(false)
            overScrollMode = View.OVER_SCROLL_NEVER
            // Strict guard: never disable clipChildren on RecyclerView.
            clipChildren = true
            clipToPadding = true
            addItemDecoration(StitchedSeamDecoration(seamPx))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                topMargin = seamPx
            }
            contentDescription = context.getString(
                if (editing) R.string.vb_devices_tiles_edit_content_description
                else R.string.vb_devices_tiles_grid_content_description,
            )
        }

        if (editing) {
            val touchHelper = ItemTouchHelper(object : ItemTouchHelper.SimpleCallback(
                ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
                0,
            ) {
                override fun getMovementFlags(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                ): Int {
                    if (viewHolder !is StitchedTileAdapter.TileHolder) return 0
                    return makeMovementFlags(
                        ItemTouchHelper.UP or ItemTouchHelper.DOWN or ItemTouchHelper.LEFT or ItemTouchHelper.RIGHT,
                        0,
                    )
                }

                override fun onMove(
                    recyclerView: RecyclerView,
                    viewHolder: RecyclerView.ViewHolder,
                    target: RecyclerView.ViewHolder,
                ): Boolean {
                    val from = viewHolder.bindingAdapterPosition
                    val to = target.bindingAdapterPosition
                    return tileAdapter.requestMove(from, to)
                }

                override fun onSelectedChanged(viewHolder: RecyclerView.ViewHolder?, actionState: Int) {
                    super.onSelectedChanged(viewHolder, actionState)
                    if (actionState == ItemTouchHelper.ACTION_STATE_DRAG) {
                        callbacks.onDragStateChanged(true)
                    }
                }

                override fun clearView(recyclerView: RecyclerView, viewHolder: RecyclerView.ViewHolder) {
                    super.clearView(recyclerView, viewHolder)
                    callbacks.onDragStateChanged(false)
                }

                override fun onSwiped(viewHolder: RecyclerView.ViewHolder, direction: Int) = Unit
            })
            touchHelper.attachToRecyclerView(grid)
        }
        return grid
    }

    private sealed interface GridItem {
        val slot: VitaBridgeStitchedGeometry.StitchedGridSlot

        data class Tile(
            val model: StitchedTileUiModel,
            override val slot: VitaBridgeStitchedGeometry.StitchedGridSlot,
        ) : GridItem

        data class Empty(
            override val slot: VitaBridgeStitchedGeometry.StitchedGridSlot,
        ) : GridItem
    }

    private class StitchedSeamDecoration(private val seamPx: Int) : RecyclerView.ItemDecoration() {
        override fun getItemOffsets(
            outRect: Rect,
            view: View,
            parent: RecyclerView,
            state: RecyclerView.State,
        ) {
            val pos = parent.getChildAdapterPosition(view)
            if (pos == RecyclerView.NO_POSITION) return
            val lm = parent.layoutManager as? GridLayoutManager ?: return
            val spanLookup = lm.spanSizeLookup
            val spanSize = spanLookup.getSpanSize(pos)
            val spanIndex = spanLookup.getSpanIndex(pos, lm.spanCount)
            val groupIndex = spanLookup.getSpanGroupIndex(pos, lm.spanCount)

            outRect.top = if (groupIndex > 0) seamPx else 0
            outRect.bottom = 0
            if (spanSize == lm.spanCount) {
                outRect.left = 0
                outRect.right = 0
            } else {
                val half = seamPx / 2
                if (spanIndex == 0) {
                    outRect.left = 0
                    outRect.right = half
                } else {
                    outRect.left = seamPx - half
                    outRect.right = 0
                }
            }
        }
    }

    private class StitchedTileAdapter(
        private val context: Context,
        private val items: MutableList<GridItem>,
        private val editing: Boolean,
        private val colors: ResolvedDeviceSurfaceColors,
        private val callbacks: StitchedTileGridCallbacks,
    ) : RecyclerView.Adapter<RecyclerView.ViewHolder>() {

        fun spanAt(position: Int): Int = items.getOrNull(position)?.slot?.span ?: 1

        fun filledCount(): Int = items.count { it is GridItem.Tile }

        fun requestMove(from: Int, to: Int): Boolean {
            val filled = filledCount()
            if (from !in 0 until filled || to !in 0 until filled || from == to) return false
            if (!callbacks.onMove(from, to)) return false
            val movedItem = items.removeAt(from)
            items.add(to, movedItem)
            notifyItemMoved(from, to)
            // Keep each slot's stitched outer corner anchored to its grid position.
            val start = minOf(from, to)
            val end = maxOf(from, to)
            val slots = VitaBridgeStitchedGeometry.tileGridSlots(
                count = filled,
                editing = editing,
                maxSlots = items.size,
                isLastSection = true,
            )
            for (i in start..end) {
                val item = items[i]
                if (item is GridItem.Tile) items[i] = item.copy(slot = slots[i])
            }
            notifyItemRangeChanged(start, end - start + 1)
            return true
        }

        override fun getItemViewType(position: Int): Int =
            if (items[position] is GridItem.Empty) TYPE_EMPTY else TYPE_TILE

        override fun getItemCount(): Int = items.size

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder =
            if (viewType == TYPE_EMPTY) EmptyHolder(buildEmptySlot()) else TileHolder(FrameLayout(context))

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val item = items[position]) {
                is GridItem.Empty -> (holder as EmptyHolder).bind(item.slot.corners)
                is GridItem.Tile -> (holder as TileHolder).bind(item.model, item.slot)
            }
        }

        private fun buildEmptySlot(): LinearLayout = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 66)
            isClickable = true
            isFocusable = true
            contentDescription = context.getString(R.string.vb_devices_tiles_add)
            layoutParams = RecyclerView.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            )
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_vb_plus)
                setColorFilter(colors.ink2)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(dp(context, 15), dp(context, 15)).apply {
                marginEnd = dp(context, 6)
            })
            addView(TextView(context).apply {
                text = context.getString(R.string.vb_devices_tiles_add)
                textSize = 12.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colors.ink2)
            })
            setOnClickListener { callbacks.onAdd() }
        }

        inner class EmptyHolder(private val root: LinearLayout) : RecyclerView.ViewHolder(root) {
            fun bind(corners: VitaBridgeStitchedGeometry.StitchedCorners) {
                val shape = GradientDrawable().apply {
                    setColor(this@StitchedTileAdapter.colors.dashBg)
                    cornerRadii = corners.toRadiiPx(context.resources.displayMetrics.density)
                    setStroke(
                        dp(context, 1) + 1,
                        this@StitchedTileAdapter.colors.dashStroke,
                        dp(context, 5).toFloat(),
                        dp(context, 4).toFloat(),
                    )
                }
                root.background = shape
                root.foreground = makeRipple(context, corners)
            }
        }

        inner class TileHolder(private val root: FrameLayout) : RecyclerView.ViewHolder(root) {
            private val content = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(context, 66)
            }
            private val orb = buildOrb(context, R.drawable.ic_vb_bell, 34, 16, colors, showSpinner = false)
            private val orbIcon: ImageView = orb.getChildAt(0) as ImageView
            private val textCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(context, 9)
                    marginEnd = dp(context, 4)
                }
            }
            private val titleView = TextView(context).apply {
                textSize = 13.5f
                setTypeface(null, Typeface.BOLD)
                setTextColor(colors.ink)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }
            private val subtitleView = TextView(context).apply {
                textSize = 12f
                setTextColor(colors.ink2)
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(context, 1), 0, 0)
            }
            private val progressTrack = FrameLayout(context).apply {
                background = GradientDrawable().apply {
                    setColor(this@StitchedTileAdapter.colors.barTrack)
                    cornerRadius = dp(context, 99).toFloat()
                }
                layoutParams = LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    dp(context, 4),
                ).apply { topMargin = dp(context, 6) }
                visibility = View.GONE
            }
            private val progressFill = View(context).apply {
                background = GradientDrawable().apply {
                    setColor(this@StitchedTileAdapter.colors.barFill)
                    cornerRadius = dp(context, 99).toFloat()
                }
            }
            private val trailingValView = TextView(context).apply {
                textSize = 15.5f
                setTypeface(numTypeface(context), Typeface.BOLD)
                fontFeatureSettings = "tnum"
                setTextColor(colors.ink)
                setPadding(dp(context, 4), 0, dp(context, 4), 0)
                visibility = View.GONE
            }
            private val chevron = VitaBridgeRows.chevron(context, marginStartDp = 2)
            private val removeWrap = FrameLayout(context).apply {
                isClickable = true
                isFocusable = true
                minimumWidth = dp(context, 48)
                minimumHeight = dp(context, 48)
                visibility = View.GONE
            }

            init {
                root.layoutParams = RecyclerView.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                )
                root.isFocusable = true
                root.isClickable = true
                progressTrack.addView(progressFill, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
                textCol.addView(titleView)
                textCol.addView(subtitleView)
                textCol.addView(progressTrack)
                content.addView(orb)
                content.addView(textCol)
                content.addView(trailingValView)
                content.addView(chevron)
                root.addView(
                    content,
                    FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )

                val badge = FrameLayout(context).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.OVAL
                        setColor(ContextCompat.getColor(context, R.color.vb_coral))
                    }
                    addView(
                        ImageView(context).apply {
                            setImageResource(R.drawable.ic_vb_trash)
                            setColorFilter(ContextCompat.getColor(context, R.color.vb_on_danger))
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        },
                        FrameLayout.LayoutParams(dp(context, 12), dp(context, 12), Gravity.CENTER),
                    )
                }
                removeWrap.addView(
                    badge,
                    FrameLayout.LayoutParams(dp(context, 22), dp(context, 22), Gravity.TOP or Gravity.END).apply {
                        topMargin = dp(context, 6)
                        marginEnd = dp(context, 6)
                    },
                )
                root.addView(
                    removeWrap,
                    FrameLayout.LayoutParams(dp(context, 48), dp(context, 48), Gravity.TOP or Gravity.END),
                )

                if (editing) {
                    fun addMoveAction(label: String, target: (Int, Int) -> Int) {
                        ViewCompat.addAccessibilityAction(root, label) { _, _ ->
                            val from = bindingAdapterPosition
                            val adapter = bindingAdapter as? StitchedTileAdapter ?: return@addAccessibilityAction false
                            val filled = adapter.filledCount()
                            if (from == RecyclerView.NO_POSITION || from !in 0 until filled) {
                                return@addAccessibilityAction false
                            }
                            adapter.requestMove(from, target(from, filled - 1).coerceIn(0, filled - 1))
                        }
                    }
                    addMoveAction(context.getString(R.string.vb_r2_tdy_mgr_move_up)) { from, _ -> from - 1 }
                    addMoveAction(context.getString(R.string.vb_r2_tdy_mgr_move_down)) { from, _ -> from + 1 }
                    addMoveAction(context.getString(R.string.vb_r2_tdy_mgr_move_top)) { _, _ -> 0 }
                    addMoveAction(context.getString(R.string.vb_r2_tdy_mgr_move_bottom)) { _, last -> last }
                }
            }

            fun bind(model: StitchedTileUiModel, slot: VitaBridgeStitchedGeometry.StitchedGridSlot) {
                val isExpanded = slot.span == 2 && !editing
                applySurface(
                    root,
                    context,
                    colors.pieceBg,
                    slot.corners,
                    colors.strokeColor,
                    colors.strokeWidthPx,
                    ripple = !editing,
                )
                content.setPadding(
                    dp(context, if (isExpanded) 13 else 11),
                    dp(context, if (isExpanded) 13 else 12),
                    dp(context, if (editing) 28 else if (isExpanded) 12 else 9),
                    dp(context, if (isExpanded) 13 else 12),
                )
                orbIcon.setImageResource(model.iconRes)
                orbIcon.setColorFilter(colors.onOrb)
                titleView.text = model.title
                val sub = if (isExpanded && !model.expandedSubtitle.isNullOrBlank()) {
                    model.expandedSubtitle
                } else {
                    model.subtitle
                }
                subtitleView.text = sub
                subtitleView.visibility = if (sub.isNullOrBlank()) View.GONE else View.VISIBLE

                val frac = if (isExpanded) model.progressFraction else null
                if (frac != null) {
                    progressTrack.visibility = View.VISIBLE
                    progressTrack.post {
                        val w = (progressTrack.width * frac.coerceIn(0f, 1f)).toInt()
                            .coerceAtLeast(if (frac > 0f) dp(context, 4) else 0)
                        progressFill.layoutParams = FrameLayout.LayoutParams(w, ViewGroup.LayoutParams.MATCH_PARENT)
                    }
                } else {
                    progressTrack.visibility = View.GONE
                }

                if (isExpanded && !model.trailingValue.isNullOrBlank()) {
                    trailingValView.text = model.trailingValue
                    trailingValView.visibility = View.VISIBLE
                } else {
                    trailingValView.visibility = View.GONE
                }

                chevron.visibility = if (!editing && model.showChevron) View.VISIBLE else View.GONE
                removeWrap.visibility = if (editing) View.VISIBLE else View.GONE
                root.alpha = if (model.usable) 1f else 0.55f
                root.contentDescription = model.contentDescription ?: buildString {
                    append(model.title)
                    if (!sub.isNullOrBlank()) append(", ").append(sub)
                }
                if (editing) {
                    root.setOnClickListener(null)
                    root.setOnLongClickListener(null)
                    root.isClickable = false
                    removeWrap.contentDescription = context.getString(R.string.vb_devices_tiles_remove, model.title)
                    removeWrap.setOnClickListener { callbacks.onRemove(model.key) }
                } else {
                    root.isClickable = true
                    root.setOnClickListener { callbacks.onClick(model.key) }
                    root.setOnLongClickListener {
                        callbacks.onLongPressEdit()
                        true
                    }
                    removeWrap.setOnClickListener(null)
                }
            }
        }

        private companion object {
            const val TYPE_TILE = 0
            const val TYPE_EMPTY = 1
        }
    }

    private fun buildOrb(
        context: Context,
        @DrawableRes iconRes: Int,
        sizeDp: Int,
        innerDp: Int,
        colors: ResolvedDeviceSurfaceColors,
        showSpinner: Boolean,
    ): FrameLayout {
        val palette = colors
        val tile = FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp))
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(palette.orbBg)
            }
        }
        tile.addView(
            ImageView(context).apply {
                setImageResource(iconRes)
                setColorFilter(colors.onOrb)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            FrameLayout.LayoutParams(dp(context, innerDp), dp(context, innerDp), Gravity.CENTER),
        )
        if (showSpinner) {
            tile.addView(
                ProgressBar(context).apply {
                    isIndeterminate = true
                    indeterminateTintList = ColorStateList.valueOf(colors.onOrb)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                },
                FrameLayout.LayoutParams(dp(context, sizeDp), dp(context, sizeDp)),
            )
        }
        return tile
    }

    private fun applySurface(
        view: View,
        context: Context,
        bgColor: Int,
        corners: VitaBridgeStitchedGeometry.StitchedCorners,
        strokeColor: Int,
        strokeWidthPx: Int,
        ripple: Boolean,
    ) {
        val radii = corners.toRadiiPx(context.resources.displayMetrics.density)
        view.background = GradientDrawable().apply {
            setColor(bgColor)
            cornerRadii = radii
            if (strokeWidthPx > 0) setStroke(strokeWidthPx, strokeColor)
        }
        view.foreground = if (ripple) makeRipple(context, corners) else null
    }

    private fun makeRipple(context: Context, corners: VitaBridgeStitchedGeometry.StitchedCorners): RippleDrawable {
        val mask = GradientDrawable().apply {
            setColor(ContextCompat.getColor(context, R.color.vb_dev_on_orb))
            cornerRadii = corners.toRadiiPx(context.resources.displayMetrics.density)
        }
        return RippleDrawable(
            ColorStateList.valueOf(ContextCompat.getColor(context, R.color.vb_hair)),
            null,
            mask,
        )
    }

    private fun numTypeface(context: Context): Typeface? =
        runCatching { ResourcesCompat.getFont(context, R.font.vb_num) }.getOrNull()

    private fun dp(context: Context, value: Int): Int = VitaBridgeUiMode.dp(context, value)
}
