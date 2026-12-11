package nodomain.freeyourgadget.gadgetbridge.activities.welcome

import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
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
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.view.setPadding
import androidx.core.widget.NestedScrollView
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.DataManagementActivity
import nodomain.freeyourgadget.gadgetbridge.activities.discovery.DiscoveryActivityV2
import nodomain.freeyourgadget.gadgetbridge.util.permissions.GBPermission
import nodomain.freeyourgadget.gadgetbridge.util.permissions.PermissionRequestQueue
import nodomain.freeyourgadget.gadgetbridge.util.ui.data.AppTheme
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeKeepAliveActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePermissionCatalog
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgePrivacyTransparencyCard
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSegmentedControl
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSurfaces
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
        page.add(VitaBridgeSurfaces.card(context, VitaBridgeSurfaces.Level.SURFACE).apply {
            setCardBackgroundColor(android.graphics.Color.WHITE)
            strokeWidth = context.dp(1).coerceAtLeast(1)
            strokeColor = androidx.core.content.ContextCompat.getColor(context, R.color.vb_hair)
            preventCornerOverlap = true
            clipToOutline = true
            addView(ImageView(context).apply {
                setImageResource(R.mipmap.ic_launcher)
                scaleType = ImageView.ScaleType.CENTER_CROP
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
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
        // VitaBridge uses a single medical-teal brand palette; only static light/dark/system modes are offered.
        val options = viewModel.uiState.value.themes.filter { it.theme != AppTheme.DYNAMIC }
        // Track geometry, thumb, state colors and large-font stacking all come from the shared
        // RadioGroup flavour of VitaBridgeSegmentedControl; this method only maps ThemeOptions.
        val picker = VitaBridgeSegmentedControl.buildRadioGroup(
            context,
            options.map { option ->
                context.getString(when (option.theme) {
                    AppTheme.SYSTEM -> R.string.vb_welcome_theme_system
                    AppTheme.LIGHT -> R.string.vb_welcome_theme_light
                    AppTheme.DARK -> R.string.vb_welcome_theme_dark
                    AppTheme.DYNAMIC -> R.string.vb_welcome_theme_dynamic
                })
            },
            selectedIndex = options.indexOf(viewModel.uiState.value.selectedTheme).coerceAtLeast(0),
        ) { index ->
            val option = options.getOrNull(index) ?: return@buildRadioGroup
            if (option != viewModel.uiState.value.selectedTheme) {
                viewModel.onThemeSelected(option)
            }
        }
        // Displaying a theme must not echo back as a new selection: an option this control cannot
        // show (e.g. dynamic colors unavailable) would otherwise overwrite the stored theme with
        // the fallback just by being rendered. selectSilently() preserves that guarantee.
        val fallback = options.first { it.theme == AppTheme.SYSTEM }
        fun showSelection(option: ThemeOption) {
            picker.selectSilently(options.indexOf(option).takeIf { it >= 0 } ?: options.indexOf(fallback))
        }
        showSelection(viewModel.uiState.value.selectedTheme)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { showSelection(it.selectedTheme) }
            }
        }
        return picker.root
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
    private val requestQueue = PermissionRequestQueue(
        ordered = true,
        onAbandon = { pendingAutoStartDiscovery = false },
    )
    private var permissionViews: PermissionViews? = null
    private var primaryCtaButton: android.widget.Button? = null
    private var pendingAutoStartDiscovery = false

    override fun onCreateView(inflater: LayoutInflater, container: ViewGroup?, savedInstanceState: Bundle?): View =
        WelcomePage(requireContext(), R.id.vb_welcome_start_scroll)

    override fun onViewCreated(view: View, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        pendingAutoStartDiscovery = savedInstanceState?.getBoolean(STATE_PENDING_AUTO_PAIR) ?: false
        val page = view as WelcomePage
        val ctx = requireContext()
        page.headline(R.string.vb_welcome_start_title, R.string.vb_welcome_start_lede)
        page.add(buildPermissionCard(ctx), gap = 20)
        page.add(View(ctx), height = 0, weight = 1f)
        val primaryCta = ctx.welcomeButton(R.string.vb_welcome_add_device, WelcomeButtonStyle.PRIMARY) {
            val activity = requireActivity()
            val essentialMissing = essentialPermissions(activity).any { !it.isGranted(activity) }
            if (!essentialMissing) {
                pendingAutoStartDiscovery = false
                launchDiscoveryAndFinish()
            } else {
                val missingPopup = welcomePopupPermissions(activity).filterNot { it.isGranted(activity) }
                pendingAutoStartDiscovery = true
                requestQueue.start(activity, missingPopup)
            }
        }
        primaryCtaButton = primaryCta
        page.add(primaryCta, gap = 24)
        page.add(ctx.welcomeButton(R.string.vb_welcome_restore, WelcomeButtonStyle.OUTLINE) {
            pendingAutoStartDiscovery = false
            startActivity(Intent(context, DataManagementActivity::class.java))
        }, gap = 8)
        page.add(ctx.welcomeButton(R.string.vb_welcome_explore, WelcomeButtonStyle.QUIET) {
            pendingAutoStartDiscovery = false
            VitaBridgeWelcomeDelegate.finishWelcome(requireActivity() as WelcomeActivity)
        }, gap = 8)
        refreshPermissionCard()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean(STATE_PENDING_AUTO_PAIR, pendingAutoStartDiscovery)
    }

    override fun onResume() {
        super.onResume()
        val activity = requireActivity()
        val dispatchedNext = requestQueue.resume(activity)
        refreshPermissionCard()
        if (!dispatchedNext && pendingAutoStartDiscovery && requestQueue.isIdle) {
            pendingAutoStartDiscovery = false
            if (essentialPermissions(activity).all { it.isGranted(activity) }) {
                launchDiscoveryAndFinish()
            }
        }
    }

    override fun onDestroyView() {
        permissionViews = null
        primaryCtaButton = null
        requestQueue.cancel()
        super.onDestroyView()
    }

    private fun launchDiscoveryAndFinish() {
        val activity = requireActivity() as WelcomeActivity
        startActivity(Intent(activity, DiscoveryActivityV2::class.java))
        VitaBridgeWelcomeDelegate.finishWelcome(activity)
    }

    private fun essentialPermissions(context: Context): List<GBPermission> =
        VitaBridgePermissionCatalog.essentialPairingPermissions(
            GBPermission.entries.filter { it.isAvailable(context) },
        )

    private fun welcomePopupPermissions(context: Context): List<GBPermission> =
        VitaBridgePermissionCatalog.welcomeOneTapPopupPermissions(
            GBPermission.entries.filter { it.isAvailable(context) },
        )

    private fun optionalSettingsPermissions(context: Context): List<GBPermission> =
        listOf(GBPermission.NOTIFICATION_ACCESS).filter { it.isAvailable(context) }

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

        addDivider()
        addView(context.label(R.string.vb_welcome_perm_tier_popup, 12, R.color.vb_ink3, bold = true))
        val popupRowsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        addView(popupRowsContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(6)
        })

        val quickPopupButton = context.welcomeButton(R.string.vb_welcome_permissions_grant_quick, WelcomeButtonStyle.OUTLINE) {
            val activity = requireActivity()
            val missingPopup = welcomePopupPermissions(activity).filterNot { it.isGranted(activity) }
            if (missingPopup.isNotEmpty()) {
                pendingAutoStartDiscovery = false
                requestQueue.start(activity, missingPopup)
            }
        }
        addView(quickPopupButton, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(8)
        })

        addDivider()
        addView(context.label(R.string.vb_welcome_perm_tier_settings_optional, 12, R.color.vb_ink3, bold = true))
        val optionalRowsContainer = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
        }
        addView(optionalRowsContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(6)
        })

        addView(
            context.label(R.string.vb_welcome_perm_advanced_note, 12, R.color.vb_ink3).apply {
                setLineSpacing(context.dp(2).toFloat(), 1f)
            },
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = context.dp(6)
            },
        )

        val checks = context.welcomeButton(R.string.vb_welcome_permissions_checks, WelcomeButtonStyle.QUIET) {
            pendingAutoStartDiscovery = false
            openPermissionDetails()
        }
        addView(checks, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            topMargin = context.dp(4)
        })
        permissionViews = PermissionViews(status, popupRowsContainer, quickPopupButton, optionalRowsContainer)

        addDivider()
        addView(context.label(R.string.vb_welcome_permissions_privacy_caption, 13, R.color.vb_ink2))
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            addPermissionLink(R.string.vb_permissions_privacy_policy, stack = false) {
                VitaBridgePrivacyTransparencyCard.showPrivacyPolicy(context)
            }
        })
    }

    private fun refreshPermissionCard() {
        val views = permissionViews ?: return
        val context = views.status.context
        val essential = essentialPermissions(context)
        val essentialReady = essential.all { it.isGranted(context) }

        val popups = welcomePopupPermissions(context)
        val missingPopups = popups.count { !it.isGranted(context) }

        val optionalSettings = optionalSettingsPermissions(context)
        val missingOptionalSettings = optionalSettings.count { !it.isGranted(context) }

        views.status.text = when {
            !essentialReady -> context.getText(
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    R.string.vb_welcome_permissions_need_bluetooth
                } else {
                    R.string.vb_welcome_permissions_need_scan
                }
            )
            missingPopups == 0 && missingOptionalSettings == 0 ->
                context.getText(R.string.vb_welcome_permissions_ready)
            missingPopups == 0 ->
                context.getText(R.string.vb_welcome_permissions_ready_to_pair)
            else ->
                context.getText(R.string.vb_welcome_permissions_essential_ready)
        }
        views.status.background = context.rounded(
            if (essentialReady) R.color.vb_leaf_tint else R.color.vb_amber_tint,
            12,
        )
        views.status.setTextColor(
            context.getColor(if (essentialReady) R.color.vb_ink else R.color.vb_amber_ink),
        )

        views.popupContainer.removeAllViews()
        for (perm in popups) {
            val (titleRes, descRes) = when (perm) {
                GBPermission.BLUETOOTH ->
                    R.string.vb_welcome_perm_bluetooth_title to R.string.vb_welcome_perm_bluetooth_desc
                GBPermission.LOCATION ->
                    R.string.vb_welcome_perm_scan_location_title to R.string.vb_welcome_perm_scan_location_desc
                GBPermission.GADGETBRIDGE_NOTIFICATIONS ->
                    R.string.vb_welcome_perm_notify_keepalive_title to R.string.vb_welcome_perm_notify_keepalive_desc
                GBPermission.BATTERY_OPTIMIZATION ->
                    R.string.vb_welcome_perm_battery_title to R.string.vb_welcome_perm_battery_desc
                else -> perm.title to perm.rationale
            }
            views.popupContainer.addView(
                buildTierRow(
                    context = context,
                    title = context.getString(titleRes),
                    detail = context.getString(descRes),
                    granted = perm.isGranted(context),
                    required = perm in essential,
                ),
            )
        }
        // Only show the secondary "enable remaining popups" button when essential pairing
        // permission is already granted (so the primary CTA is "Add my first device") while
        // Notification / Battery popups are still pending.
        views.quickPopupButton.isVisible = essentialReady && missingPopups > 0

        views.optionalContainer.removeAllViews()
        for (perm in optionalSettings) {
            val (titleRes, descRes) = when (perm) {
                GBPermission.NOTIFICATION_ACCESS ->
                    R.string.vb_welcome_perm_listener_title to R.string.vb_welcome_perm_listener_desc
                else -> perm.title to perm.rationale
            }
            views.optionalContainer.addView(
                buildTierRow(
                    context = context,
                    title = context.getString(titleRes),
                    detail = context.getString(descRes),
                    granted = perm.isGranted(context),
                    required = false,
                ),
            )
        }

        primaryCtaButton?.setText(
            if (essentialReady) R.string.vb_welcome_add_device
            else R.string.vb_welcome_grant_and_pair
        )
    }

    private fun buildTierRow(
        context: Context,
        title: String,
        detail: String,
        granted: Boolean,
        required: Boolean,
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, context.dp(5), 0, context.dp(5))

        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            addView(TextView(context).apply {
                text = title
                textSize = 14f
                typeface = Typeface.DEFAULT_BOLD
                setTextColor(context.getColor(R.color.vb_ink))
            })
            addView(TextView(context).apply {
                text = detail
                textSize = 12f
                setTextColor(context.getColor(R.color.vb_ink3))
            }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = context.dp(2)
            })
        }, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
            marginEnd = context.dp(10)
        })

        addView(TextView(context).apply {
            text = context.getString(
                when {
                    granted -> R.string.vb_permissions_granted
                    required -> R.string.vb_welcome_perm_status_required
                    else -> R.string.vb_welcome_perm_status_optional
                }
            )
            textSize = 11.5f
            typeface = Typeface.DEFAULT_BOLD
            setPadding(context.dp(8), context.dp(3), context.dp(8), context.dp(3))
            background = context.rounded(
                when {
                    granted -> R.color.vb_leaf_tint
                    required -> R.color.vb_amber_tint
                    else -> R.color.vb_sunk
                },
                10,
            )
            setTextColor(
                context.getColor(
                    when {
                        granted -> R.color.vb_leaf_ink
                        required -> R.color.vb_amber_ink
                        else -> R.color.vb_ink3
                    }
                )
            )
        })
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
        pendingAutoStartDiscovery = false
        startActivity(Intent(requireContext(), VitaBridgeKeepAliveActivity::class.java))
    }

    private data class PermissionViews(
        val status: TextView,
        val popupContainer: LinearLayout,
        val quickPopupButton: View,
        val optionalContainer: LinearLayout,
    )

    companion object {
        private const val STATE_PENDING_AUTO_PAIR = "pending_auto_start_discovery"
    }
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
) = VitaBridgeButtons.full(
    this,
    getText(label),
    tone = if (style == WelcomeButtonStyle.PRIMARY) VitaBridgeButtons.Tone.PRIMARY else VitaBridgeButtons.Tone.SECONDARY,
    horizontalPaddingDp = 12,
    onClick = action,
).apply {
    if (style == WelcomeButtonStyle.QUIET) {
        // Quiet link action: no fill, teal ink, still a 48dp touch target.
        background = null
        setTextColor(context.getColor(R.color.vb_teal_ink))
        foreground = null
    }
    textSize = if (style == WelcomeButtonStyle.QUIET) 14f else 15f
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
