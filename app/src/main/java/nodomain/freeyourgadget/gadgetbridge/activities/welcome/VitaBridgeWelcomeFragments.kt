package nodomain.freeyourgadget.gadgetbridge.activities.welcome

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.StateListDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioGroup
import android.widget.TextView
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import androidx.annotation.IdRes
import androidx.annotation.StringRes
import androidx.appcompat.widget.AppCompatButton
import androidx.appcompat.widget.AppCompatRadioButton
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.setPadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.card.MaterialCardView
import com.google.android.material.color.DynamicColors
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.DataManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission
import nodomain.freeyourgadget.gadgetbridge.util.permissions.PermissionRequestQueue
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeKeepAliveActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionCatalog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePrivacyTransparencyCard
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode

@AndroidEntryPoint
class VitaBridgeWelcomeIntroFragment : Fragment() {
    private val viewModel: WelcomeIntroViewModel by activityViewModels()

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        WelcomePage(requireContext(), R.id.vb_welcome_intro_scroll)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val page = view as WelcomePage
        val context = requireContext()
        page.add(MaterialCardView(context).apply {
            radius = context.dp(20).toFloat()
            cardElevation = context.dp(2).toFloat()
            strokeWidth = 0
            setCardBackgroundColor(context.getColor(R.color.vb_sheet))
            addView(ImageView(context).apply {
                setImageResource(R.mipmap.ic_launcher)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(context.dp(68), context.dp(68), Gravity.CENTER))
        }, width = context.dp(72), height = context.dp(72))
        page.headline(R.string.vb_welcome_intro_title, R.string.vb_welcome_intro_lede, gap = 20)
        page.add(requireContext().card().apply {
            addView(context.feature(R.drawable.ic_shield, R.string.vb_welcome_local, R.string.vb_welcome_local_detail))
            addDivider()
            addView(context.feature(R.drawable.ic_health, R.string.vb_welcome_open, R.string.vb_welcome_open_detail))
        }, gap = 20)
        page.add(requireContext().label(R.string.vb_welcome_theme, 14, R.color.vb_ink, bold = true), gap = 16)
        page.add(buildThemePicker(requireContext()), gap = 8)
    }

    private fun buildThemePicker(context: Context): RadioGroup {
        val options = viewModel.uiState.value.themes.filter {
            it.theme != AppTheme.DYNAMIC || DynamicColors.isDynamicColorAvailable()
        }
        val vertical = context.resources.configuration.fontScale >= 1.5f
        val picker = RadioGroup(context).apply {
            orientation = if (vertical) RadioGroup.VERTICAL else RadioGroup.HORIZONTAL
            background = context.rounded(R.color.vb_sunk, 14)
            setPadding(context.dp(4))
        }
        val segments = options.associateWith { option ->
            val segment = AppCompatRadioButton(context).apply {
                id = View.generateViewId()
                text = context.getString(when (option.theme) {
                    AppTheme.SYSTEM -> R.string.vb_welcome_theme_system
                    AppTheme.LIGHT -> R.string.vb_welcome_theme_light
                    AppTheme.DARK -> R.string.vb_welcome_theme_dark
                    AppTheme.DYNAMIC -> R.string.vb_welcome_theme_dynamic
                })
                buttonDrawable = null
                gravity = Gravity.CENTER
                minHeight = context.dp(48)
                minimumWidth = 0
                setPadding(context.dp(4), context.dp(6), context.dp(4), context.dp(6))
                textSize = 13f
                typeface = Typeface.DEFAULT_BOLD
                val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
                setTextColor(ColorStateList(states, intArrayOf(context.getColor(R.color.vb_teal_ink), context.getColor(R.color.vb_ink2))))
                background = StateListDrawable().apply {
                    addState(states[0], context.rounded(R.color.vb_sheet, 10))
                    addState(states[1], context.roundedColor(Color.TRANSPARENT, 10))
                }
                VitaBridgeUiMode.applyRippleForeground(this, 10)
                isSaveEnabled = false
            }
            val params = if (vertical) RadioGroup.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                         else RadioGroup.LayoutParams(0, MATCH_PARENT, 1f)
            picker.addView(segment, params)
            segment.id
        }
        val fallback = options.first { it.theme == AppTheme.SYSTEM }
        // check() fires the listener too. Reflect the stored theme without echoing it back as a new
        // selection, or an option that this control cannot show (e.g. dynamic colors unavailable)
        // would overwrite the stored theme with the fallback just by being displayed.
        var syncing = true
        fun showSelection(option: ThemeOption) {
            syncing = true
            picker.check(segments[option] ?: segments.getValue(fallback))
            syncing = false
        }
        showSelection(viewModel.uiState.value.selectedTheme)
        picker.setOnCheckedChangeListener { _, id ->
            if (syncing) return@setOnCheckedChangeListener
            val option = segments.entries.firstOrNull { it.value == id }?.key
            if (option != null && option != viewModel.uiState.value.selectedTheme) {
                viewModel.onThemeSelected(option)
            }
        }
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { showSelection(it.selectedTheme) }
            }
        }
        return picker
    }
}

class VitaBridgeWelcomeOverviewFragment : Fragment() {
    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        WelcomePage(requireContext(), R.id.vb_welcome_overview_scroll)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val page = view as WelcomePage
        page.headline(R.string.vb_welcome_overview_title, R.string.vb_welcome_overview_lede)
        page.add(buildPipeline(requireContext()), gap = 20)
        page.add(requireContext().card().apply {
            addView(context.feature(R.drawable.ic_dashboard, R.string.vb_welcome_today, R.string.vb_welcome_today_detail))
            addDivider()
            addView(context.feature(R.drawable.ic_notifications, R.string.vb_welcome_notifications, R.string.vb_welcome_notifications_detail))
        }, gap = 12)
    }

    private fun buildPipeline(context: Context): LinearLayout = context.card().apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        fun addStage(
            @DrawableRes icon: Int,
            @StringRes title: Int,
            @StringRes detail: Int,
            @ColorRes tint: Int,
        ) {
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER_HORIZONTAL
                addView(context.iconTile(icon, tint, 23), LinearLayout.LayoutParams(context.dp(46), context.dp(46)))
                addView(context.label(title, 13, R.color.vb_ink, bold = true).apply {
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(8) })
                addView(context.label(detail, 11, R.color.vb_ink3).apply {
                    gravity = Gravity.CENTER
                }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply { topMargin = context.dp(2) })
            }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { gravity = Gravity.TOP })
        }
        fun addArrow() {
            addView(ImageView(context).apply {
                setImageResource(R.drawable.ic_arrow_forward)
                imageTintList = ColorStateList.valueOf(context.getColor(R.color.vb_teal_ink))
                scaleX = if (resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL) -1f else 1f
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(context.dp(16), context.dp(16)).apply {
                gravity = Gravity.TOP
                topMargin = context.dp(15)
            })
        }
        addStage(R.drawable.ic_devices_wearables, R.string.vb_welcome_stage_devices, R.string.vb_welcome_stage_devices_detail, R.color.vb_leaf_tint)
        addArrow()
        addStage(R.drawable.ic_health, R.string.vb_welcome_stage_health, R.string.vb_welcome_stage_health_detail, R.color.vb_teal_tint)
        addArrow()
        addStage(R.drawable.ic_file_export, R.string.vb_welcome_stage_export, R.string.vb_welcome_stage_export_detail, R.color.vb_cloud_tint)
    }
}

class VitaBridgeWelcomeStartFragment : Fragment() {
    private val requestQueue = PermissionRequestQueue(ordered = true)
    private var permissionViews: PermissionViews? = null

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        WelcomePage(requireContext(), R.id.vb_welcome_start_scroll)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        val page = view as WelcomePage
        page.headline(R.string.vb_welcome_start_title, R.string.vb_welcome_start_lede)
        page.add(buildPermissionCard(requireContext()), gap = 20)
        refreshPermissionCard()
        page.add(View(requireContext()), height = 0, weight = 1f)
        page.add(requireContext().welcomeButton(R.string.vb_welcome_add_device, WelcomeButtonStyle.PRIMARY) {
            startActivity(Intent(context, DiscoveryActivityV2::class.java))
            VitaBridgeWelcomeDelegate.finishWelcome(requireActivity() as WelcomeActivity)
        }, gap = 24)
        page.add(requireContext().welcomeButton(R.string.vb_welcome_restore, WelcomeButtonStyle.OUTLINE) {
            startActivity(Intent(context, DataManagementActivity::class.java))
        }, gap = 8)
        page.add(requireContext().welcomeButton(R.string.vb_welcome_explore, WelcomeButtonStyle.QUIET) {
            VitaBridgeWelcomeDelegate.finishWelcome(requireActivity() as WelcomeActivity)
        }, gap = 8)
    }

    override fun onResume() {
        super.onResume()
        refreshPermissionCard()
        requestQueue.resume(requireActivity())
    }

    override fun onDestroyView() {
        permissionViews = null
        requestQueue.cancel()
        super.onDestroyView()
    }

    private fun corePermissions(context: Context): List<GBPermission> =
        VitaBridgePermissionCatalog.oneTapCorePermissions(GBPermission.entries.filter { it.isAvailable(context) })

    private fun buildPermissionCard(context: Context): LinearLayout = context.card().apply {
        addView(context.feature(R.drawable.ic_shield, R.string.vb_welcome_readiness, R.string.vb_welcome_readiness_detail))
        val status = TextView(context).apply {
            textSize = 13f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(context.dp(10), context.dp(5), context.dp(10), context.dp(5))
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        addView(status, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT).apply {
            topMargin = context.dp(10)
        })

        val request = context.welcomeButton(R.string.vb_welcome_permissions_request, WelcomeButtonStyle.PRIMARY) {
            val activity = requireActivity()
            requestQueue.start(activity, corePermissions(activity))
        }
        val checks = context.welcomeButton(R.string.vb_welcome_permissions_checks, WelcomeButtonStyle.QUIET) {
            openPermissionDetails()
        }
        for (action in listOf(request, checks)) {
            addView(action, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = context.dp(8)
            })
        }
        permissionViews = PermissionViews(status, request, checks)

        addDivider()
        addView(context.label(R.string.vb_welcome_permissions_privacy_caption, 13, R.color.vb_ink2))
        addView(LinearLayout(context).apply {
            val stack = resources.configuration.fontScale >= 1.5f
            orientation = if (stack) LinearLayout.VERTICAL else LinearLayout.HORIZONTAL
            addPermissionLink(R.string.vb_permissions_privacy_policy, stack) {
                VitaBridgePrivacyTransparencyCard.showPrivacyPolicy(context)
            }
            addPermissionLink(R.string.vb_welcome_permissions_details, stack, ::openPermissionDetails)
        })
    }

    private fun refreshPermissionCard() {
        val (status, request, checks) = permissionViews ?: return
        val context = status.context
        val missing = corePermissions(context).count { !it.isGranted(context) }
        val ready = missing == 0
        status.text = if (ready) {
            context.getText(R.string.vb_welcome_permissions_ready)
        } else {
            resources.getQuantityString(R.plurals.vb_welcome_permissions_pending, missing, missing)
        }
        status.background = context.rounded(if (ready) R.color.vb_leaf_tint else R.color.vb_amber_tint, 12)
        status.setTextColor(context.getColor(if (ready) R.color.vb_ink else R.color.vb_amber_ink))
        request.isVisible = !ready
        checks.isVisible = ready
    }

    private fun LinearLayout.addPermissionLink(@StringRes label: Int, stack: Boolean, action: () -> Unit) {
        val link = context.welcomeButton(label, WelcomeButtonStyle.QUIET, action).apply {
            textSize = 13f
        }
        val params = if (stack) LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
                     else LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f)
        addView(link, params)
    }

    private fun openPermissionDetails() {
        startActivity(Intent(requireContext(), VitaBridgeKeepAliveActivity::class.java))
    }

    private data class PermissionViews(val status: TextView, val request: View, val checks: View)
}

private class WelcomePage(context: Context, @IdRes scrollId: Int) : NestedScrollView(context) {
    private val column = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        clipChildren = false
        clipToPadding = false
        setPadding(context.dp(24), context.dp(12), context.dp(24), context.dp(16))
    }

    init {
        id = scrollId
        isFillViewport = true
        // AGENTS.md red line: a scrolling container always clips its children so scrolled cards
        // never bleed over the top bar or the footer.
        clipChildren = true
        addView(column, LayoutParams(MATCH_PARENT, WRAP_CONTENT))
    }

    fun add(view: View, gap: Int = 0, width: Int = MATCH_PARENT, height: Int = WRAP_CONTENT, weight: Float = 0f) {
        column.addView(view, LinearLayout.LayoutParams(width, height, weight).apply { topMargin = context.dp(gap) })
    }

    fun headline(@StringRes title: Int, @StringRes detail: Int, gap: Int = 0) {
        add(context.label(title, 26, R.color.vb_ink, bold = true).also {
            ViewCompat.setAccessibilityHeading(it, true)
        }, gap = gap)
        add(context.label(detail, 14, R.color.vb_ink2), gap = 8)
    }
}

internal enum class WelcomeButtonStyle { PRIMARY, OUTLINE, QUIET }

internal fun Context.welcomeButton(
    @StringRes label: Int,
    style: WelcomeButtonStyle,
    action: () -> Unit,
) = AppCompatButton(this).apply {
    setText(label)
    isAllCaps = false
    minWidth = dp(48)
    minHeight = dp(48)
    setPadding(dp(12), dp(6), dp(12), dp(6))
    textSize = if (style == WelcomeButtonStyle.QUIET) 14f else 15f
    typeface = Typeface.DEFAULT_BOLD
    backgroundTintList = null
    when (style) {
        WelcomeButtonStyle.PRIMARY -> {
            setBackgroundResource(R.drawable.vb_bg_pill_teal_solid)
            setTextColor(context.getColor(R.color.vb_welcome_on_teal))
        }
        WelcomeButtonStyle.OUTLINE -> {
            val capsule = context.getDrawable(R.drawable.vb_bg_pill_sunk_outline)!!.mutate() as GradientDrawable
            capsule.setColor(context.getColor(R.color.vb_sheet))
            background = capsule
            setTextColor(context.getColor(R.color.vb_ink))
        }
        WelcomeButtonStyle.QUIET -> {
            background = null
            setTextColor(context.getColor(R.color.vb_teal_ink))
        }
    }
    VitaBridgeUiMode.applyRippleForeground(this, 24)
    setOnClickListener { action() }
}

private fun Context.card() = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    setBackgroundResource(R.drawable.vb_bg_sheet_card_20)
    setPadding(dp(16))
    elevation = dp(2).toFloat()
}

private fun Context.feature(@DrawableRes icon: Int, @StringRes title: Int, @StringRes detail: Int) =
    LinearLayout(this).apply {
        addView(context.iconTile(icon, R.color.vb_teal_tint, 12), LinearLayout.LayoutParams(dp(36), dp(36)))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(context.label(title, 15, R.color.vb_ink, bold = true))
            addView(context.label(detail, 13, R.color.vb_ink2), LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(2)
            })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply { marginStart = dp(12) })
    }

private fun LinearLayout.addDivider() {
    addView(View(context).apply { setBackgroundColor(context.getColor(R.color.vb_hair)) },
        LinearLayout.LayoutParams(MATCH_PARENT, context.dp(1)).apply {
            topMargin = context.dp(12)
            bottomMargin = context.dp(12)
        })
}

private fun Context.iconTile(@DrawableRes icon: Int, @ColorRes tint: Int, radius: Int) = ImageView(this).apply {
    background = context.rounded(tint, radius)
    setPadding(dp(8))
    setImageResource(icon)
    scaleType = ImageView.ScaleType.CENTER_INSIDE
    imageTintList = ColorStateList.valueOf(context.getColor(R.color.vb_teal_ink))
    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

private fun Context.label(@StringRes label: Int, size: Int, @ColorRes color: Int, bold: Boolean = false) =
    TextView(this).apply {
        setText(label)
        textSize = size.toFloat()
        setTextColor(context.getColor(color))
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

private fun Context.rounded(@ColorRes color: Int, radius: Int) = roundedColor(getColor(color), radius)

private fun Context.roundedColor(color: Int, radius: Int) = GradientDrawable().apply {
    cornerRadius = dp(radius).toFloat()
    setColor(color)
}

internal fun Context.dp(value: Int): Int = VitaBridgeUiMode.dp(this, value)
