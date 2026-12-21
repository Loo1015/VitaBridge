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

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.inputmethod.EditorInfo
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.AuthKeyProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.FetchedDeviceKey
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.MiFitnessRegion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.MiHomeRegion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthKeySecurity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.VendorAuthKeySecurity.UrlScope
import nodomain.freeyourgadget.gadgetbridge.vitabridge.authkey.ZeppRegion
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel.AuthSubMode
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel.SelectionOptions
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel.UiState
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeVendorAuthKeyFetchViewModel.WorkingStage
import java.io.ByteArrayInputStream

/**
 * Direction A screen for one-tap pairing key retrieval directly from official vendor endpoints
 * (Mi Fitness, Zepp / Huami, Mi Home). Never relays credentials through third-party servers,
 * disables password state saving/autofill, and wipes cookies/credentials immediately on exit.
 */
class VitaBridgeVendorAuthKeyFetchActivity : AppCompatActivity() {

    private lateinit var viewModel: VitaBridgeVendorAuthKeyFetchViewModel
    private lateinit var scaffold: VitaBridgePageScaffold.Scaffold
    private lateinit var providerSwitcher: VitaBridgeSegmentedControl.Handle
    private lateinit var bodyContainer: LinearLayout

    // Exposed internally for deterministic Robolectric tests.
    internal var accountField: VitaBridgeCloudAuthDialogs.SimpleField? = null
        private set
    internal var passwordField: VitaBridgeCloudAuthDialogs.SimpleField? = null
        private set

    private var typedAccount: String = ""
    private var captchaDialog: AlertDialog? = null
    private var shownCaptchaRequestId: Long = -1L

    private var twoFactorOverlay: FrameLayout? = null
    private var activeTwoFactorWebView: WebView? = null
    private var shownTwoFactorRequestId: Long = -1L
    private var twoFactorIntercepted: Boolean = false
    private var officialLoginOverlay: FrameLayout? = null
    private var activeOfficialLoginWebView: WebView? = null
    private var shownOfficialLoginRequestId: Long = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        if (!VitaBridgeUiMode.isEnabled() || !BuildConfig.INTERNET_ACCESS) {
            finish()
            return
        }

        val targetMac = intent.getStringExtra(EXTRA_TARGET_MAC).orEmpty().trim()
        val targetName = intent.getStringExtra(EXTRA_TARGET_NAME).orEmpty().trim()
        val defaultProvider = AuthKeyProvider.fromId(intent.getStringExtra(EXTRA_DEFAULT_PROVIDER))
            ?: AuthKeyProvider.MI_FITNESS
        val defaultZeppRegion = if (VitaBridgeAuthKeyGuideHelper.isChineseLanguage(this)) {
            ZeppRegion.CHINA
        } else {
            ZeppRegion.GLOBAL
        }

        viewModel = ViewModelProvider(this)[VitaBridgeVendorAuthKeyFetchViewModel::class.java]
        viewModel.initialize(defaultProvider, targetMac, targetName, defaultZeppRegion)

        val subtitle = targetName.takeUnless { it.isEmpty() }?.let {
            getString(R.string.vb_ak_fetch_subtitle_target, it)
        }

        scaffold = VitaBridgePageScaffold.attach(
            activity = this,
            title = getString(R.string.vb_ak_fetch_title),
            subtitle = subtitle,
            avoidKeyboard = true,
            onBack = { handleBackPress() },
        )

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                handleBackPress()
            }
        })

        buildStaticHeaderSection()

        bodyContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        scaffold.content.addView(bodyContainer, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                combine(viewModel.options, viewModel.uiState) { opts, state -> opts to state }
                    .collect { (opts, state) ->
                        providerSwitcher.setSelectedIndex(providerIndex(opts.provider))
                        renderBody(opts, state)
                    }
            }
        }

        if (savedInstanceState == null && defaultProvider == AuthKeyProvider.MI_HOME) {
            viewModel.startXiaomiLogin(currentXiaomiLocale())
        }
    }

    override fun onDestroy() {
        dismissCaptchaDialog()
        destroyTwoFactorOverlay()
        destroyOfficialLoginOverlay()
        super.onDestroy()
    }

    private fun handleBackPress() {
        if (twoFactorOverlay != null) {
            cancelTwoFactorOverlay()
            return
        }
        if (officialLoginOverlay?.visibility == View.VISIBLE) {
            cancelOfficialLogin()
            return
        }
        finish()
    }

    private fun buildStaticHeaderSection() {
        val privacyBanner = VitaBridgeCloudAuthDialogs.buildAmberStatusBanner(
            context = this,
            title = getString(R.string.vb_ak_fetch_privacy_title),
            body = getString(R.string.vb_ak_fetch_privacy_body),
            horizontalMarginDp = 0,
            topMarginDp = 4,
            bottomMarginDp = 10,
        )
        scaffold.content.addView(privacyBanner)

        providerSwitcher = VitaBridgeSegmentedControl.build(
            context = this,
            labels = listOf(
                getText(R.string.vb_ak_fetch_provider_mi_fitness),
                getText(R.string.vb_ak_fetch_provider_zepp),
                getText(R.string.vb_ak_fetch_provider_mi_home),
            ),
            selectedIndex = providerIndex(viewModel.options.value.provider),
            minSegmentHeightDp = 44,
            allowVerticalOnLargeFont = true,
            fillWidth = true,
            slideSelection = true,
        ) { index ->
            captureTypedAccount()
            val provider = when (index) {
                0 -> AuthKeyProvider.MI_FITNESS
                1 -> AuthKeyProvider.ZEPP
                else -> AuthKeyProvider.MI_HOME
            }
            viewModel.selectProvider(provider)
        }
        providerSwitcher.root.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }
        scaffold.content.addView(providerSwitcher.root)
    }

    internal fun selectProviderForTest(provider: AuthKeyProvider) {
        captureTypedAccount()
        viewModel.selectProvider(provider)
    }

    internal fun selectSubModeForTest(subMode: AuthSubMode) {
        captureTypedAccount()
        viewModel.selectSubMode(subMode)
    }

    private fun captureTypedAccount() {
        accountField?.let { typedAccount = it.value.trim() }
    }

    private fun renderBody(opts: SelectionOptions, state: UiState) {
        if (state !is UiState.CaptchaRequired) {
            dismissCaptchaDialog()
        }
        if (state !is UiState.TwoFactorRequired) {
            destroyTwoFactorOverlay()
        }
        if (state is UiState.DevicesReady || state is UiState.Error || state is UiState.Idle) {
            destroyOfficialLoginOverlay()
        } else if (state is UiState.Working && state.stage != WorkingStage.SIGNING_IN) {
            // Keep the session until lookup finishes, but don't leave the phone prompt on screen.
            officialLoginOverlay?.visibility = View.GONE
        }

        captureTypedAccount()
        bodyContainer.removeAllViews()
        accountField = null
        passwordField = null

        when (state) {
            is UiState.DevicesReady -> {
                renderResults(state.devices)
                return
            }

            is UiState.CaptchaRequired -> {
                renderAuthControls(opts, state)
                if (shownCaptchaRequestId != state.requestId && lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                    shownCaptchaRequestId = state.requestId
                    showCaptchaDialog(state)
                }
                return
            }

            is UiState.WebLogin -> {
                if (shownOfficialLoginRequestId != state.requestId) {
                    shownOfficialLoginRequestId = state.requestId
                    openOfficialLoginUrl(state.challenge.loginUrl)
                }
                return
            }

            is UiState.TwoFactorRequired -> {
                renderAuthControls(opts, state)
                if (shownTwoFactorRequestId != state.requestId) {
                    shownTwoFactorRequestId = state.requestId
                    showTwoFactorOverlay(state)
                }
                return
            }

            else -> renderAuthControls(opts, state)
        }
    }

    private fun renderAuthControls(opts: SelectionOptions, state: UiState) {
        val isBusy = state is UiState.Working

        if (opts.provider != AuthKeyProvider.ZEPP) {
            if (opts.provider != AuthKeyProvider.MI_HOME) {
                val modeSwitcher = VitaBridgeSegmentedControl.build(
                    context = this,
                    labels = listOf(
                        getText(R.string.vb_ak_fetch_mode_qr),
                        getText(R.string.vb_ak_fetch_mode_password),
                    ),
                    selectedIndex = if (opts.subMode == AuthSubMode.QR) 0 else 1,
                    minSegmentHeightDp = 40,
                    allowVerticalOnLargeFont = true,
                    fillWidth = true,
                    slideSelection = true,
                ) { idx ->
                    captureTypedAccount()
                    viewModel.selectSubMode(if (idx == 0) AuthSubMode.QR else AuthSubMode.PASSWORD)
                }
                modeSwitcher.root.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(10)
                }
                bodyContainer.addView(modeSwitcher.root)
            }

            renderXiaomiRegionCard(opts, enabled = !isBusy)
        } else {
            renderZeppRegionSwitcher(opts.zeppRegion)
        }

        if (state is UiState.Error) {
            if (state.kind == VendorAuthException.ErrorKind.RATE_LIMITED && opts.provider != AuthKeyProvider.ZEPP) {
                bodyContainer.addView(buildErrorBanner(R.string.vb_ak_fetch_err_xiaomi_limit))
                renderManualKeyButton()
                return
            }
            bodyContainer.addView(buildErrorBanner(errorMessageRes(state.kind)))
        }

        val (card, cardOuter) = VitaBridgeSurfaces.cardContainer(
            context = this,
            level = VitaBridgeSurfaces.Level.SURFACE,
            topMarginDp = 4,
            bottomMarginDp = 8,
        )
        val inner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
        }

        when {
            state is UiState.Working -> renderWorkingContent(inner, state.stage)
            state is UiState.QrReady -> renderQrContent(inner, state)
            opts.provider == AuthKeyProvider.MI_HOME -> {
                inner.addView(
                    VitaBridgeButtons.full(this, getString(R.string.vb_ak_fetch_qr_open_browser)) {
                        viewModel.startXiaomiLogin(currentXiaomiLocale())
                    },
                )
                if (state is UiState.Error) {
                    inner.addView(
                        VitaBridgeButtons.full(
                            this, getString(R.string.vb_ak_fetch_mode_qr), tone = VitaBridgeButtons.Tone.SECONDARY,
                        ) { viewModel.startXiaomiLogin(currentXiaomiLocale(), showQr = true) },
                    )
                }
            }
            opts.provider == AuthKeyProvider.MI_FITNESS && opts.subMode == AuthSubMode.QR ->
                renderQrContent(inner, null)
            else -> renderPasswordContent(inner, opts)
        }

        cardOuter.addView(inner, MATCH_PARENT, WRAP_CONTENT)
        bodyContainer.addView(card)
        if (!isBusy) renderManualKeyButton()
    }

    private fun renderManualKeyButton() {
        bodyContainer.addView(
            VitaBridgeButtons.full(
                context = this,
                text = getString(R.string.vb_ak_fetch_manual_button),
                tone = VitaBridgeButtons.Tone.SECONDARY,
                onClick = { showManualKeyDialog() },
            ).apply {
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                }
            },
        )
    }

    private fun renderXiaomiRegionCard(opts: SelectionOptions, enabled: Boolean) {
        val (card, rows) = VitaBridgeSurfaces.cardContainer(
            context = this,
            level = VitaBridgeSurfaces.Level.SURFACE,
            bottomMarginDp = 10,
        )
        if (opts.provider == AuthKeyProvider.MI_FITNESS) {
            val currentLabel = miFitnessRegionLabel(opts.miFitnessRegion)
            rows.addView(
                VitaBridgeRows.choiceRow(
                    context = this,
                    title = getString(R.string.vb_ak_fetch_region_mi_fitness_label),
                    value = currentLabel,
                    enabled = enabled,
                ) { showMiFitnessRegionPicker(opts.miFitnessRegion) }.root,
            )
        } else {
            val currentLabel = miHomeRegionLabel(opts.miHomeRegion)
            rows.addView(
                VitaBridgeRows.choiceRow(
                    context = this,
                    title = getString(R.string.vb_ak_fetch_region_mi_home_label),
                    value = currentLabel,
                    enabled = enabled,
                ) { showMiHomeRegionPicker(opts.miHomeRegion) }.root,
            )
        }
        bodyContainer.addView(card)
    }

    private fun renderZeppRegionSwitcher(selected: ZeppRegion) {
        bodyContainer.addView(
            VitaBridgeSurfaces.sectionHeader(
                context = this,
                title = getString(R.string.vb_ak_fetch_region_section),
                topPaddingDp = 4,
                bottomPaddingDp = 6,
            ),
        )
        val switcher = VitaBridgeSegmentedControl.build(
            context = this,
            labels = listOf(
                getText(R.string.vb_ak_fetch_region_zepp_cn),
                getText(R.string.vb_ak_fetch_region_zepp_global),
            ),
            selectedIndex = if (selected == ZeppRegion.CHINA) 0 else 1,
            minSegmentHeightDp = 40,
            allowVerticalOnLargeFont = true,
            fillWidth = true,
            slideSelection = true,
        ) { idx ->
            viewModel.selectZeppRegion(if (idx == 0) ZeppRegion.CHINA else ZeppRegion.GLOBAL)
        }
        switcher.root.layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }
        bodyContainer.addView(switcher.root)
    }

    private fun renderWorkingContent(container: LinearLayout, stage: WorkingStage) {
        val statusRes = when (stage) {
            WorkingStage.SIGNING_IN -> R.string.vb_ak_fetch_status_signing_in
            WorkingStage.WAITING_FOR_APPROVAL -> R.string.vb_ak_fetch_status_waiting_approval
            WorkingStage.FETCHING_DEVICES -> R.string.vb_ak_fetch_status_fetching_devices
            WorkingStage.COMPLETING_TWO_FACTOR -> R.string.vb_ak_fetch_status_completing_2fa
        }
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8), 0, dp(12))
            addView(
                ProgressBar(this@VitaBridgeVendorAuthKeyFetchActivity).apply {
                    isIndeterminate = true
                },
                LinearLayout.LayoutParams(dp(24), dp(24)).apply {
                    marginEnd = dp(12)
                },
            )
            addView(
                TextView(this@VitaBridgeVendorAuthKeyFetchActivity).apply {
                    text = getString(statusRes)
                    textSize = 14f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeVendorAuthKeyFetchActivity, R.color.vb_ink))
                },
                LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f),
            )
        }
        container.addView(row)
        container.addView(
            VitaBridgeButtons.full(
                context = this,
                text = getString(R.string.vb_ak_fetch_qr_cancel),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) { viewModel.cancelFlow() }.apply {
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(8)
                }
            },
        )
    }

    private fun renderQrContent(container: LinearLayout, qrState: UiState.QrReady?) {
        container.addView(
            TextView(this).apply {
                text = getString(R.string.vb_ak_fetch_qr_intro)
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@VitaBridgeVendorAuthKeyFetchActivity, R.color.vb_ink2))
                setLineSpacing(dp(3).toFloat(), 1f)
            },
        )

        if (qrState == null) {
            container.addView(
                VitaBridgeButtons.full(
                    context = this,
                    text = getString(R.string.vb_ak_fetch_qr_generate),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                ) {
                    viewModel.startXiaomiLogin(currentXiaomiLocale(), showQr = true)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(14)
                    }
                },
            )
            return
        }

        // White quiet zone (MARGIN=4) is baked directly into qrState.qrBitmap by VendorQrCodeRenderer.
        val qrSizePx = dp(220)
        container.addView(
            ImageView(this).apply {
                setImageBitmap(qrState.qrBitmap)
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = getString(R.string.vb_ak_fetch_qr_cd)
            },
            LinearLayout.LayoutParams(qrSizePx, qrSizePx).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                topMargin = dp(16)
                bottomMargin = dp(12)
            },
        )

        val waitingRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            addView(
                ProgressBar(this@VitaBridgeVendorAuthKeyFetchActivity).apply {
                    isIndeterminate = true
                },
                LinearLayout.LayoutParams(dp(18), dp(18)).apply {
                    marginEnd = dp(8)
                },
            )
            addView(
                TextView(this@VitaBridgeVendorAuthKeyFetchActivity).apply {
                    text = getString(R.string.vb_ak_fetch_qr_waiting)
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeVendorAuthKeyFetchActivity, R.color.vb_ink2))
                },
            )
        }
        container.addView(
            waitingRow,
            LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                bottomMargin = dp(14)
            },
        )

        container.addView(
            VitaBridgeButtons.full(
                context = this,
                text = getString(R.string.vb_ak_fetch_qr_open_browser),
                tone = VitaBridgeButtons.Tone.PRIMARY,
            ) {
                openOfficialLoginUrl(qrState.challenge.loginUrl)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT)
            },
        )

        val secondaryRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                topMargin = dp(8)
            }
            addView(
                VitaBridgeButtons.full(
                    context = this@VitaBridgeVendorAuthKeyFetchActivity,
                    text = getString(R.string.vb_ak_fetch_qr_refresh),
                    tone = VitaBridgeButtons.Tone.TONAL,
                    horizontalPaddingDp = 12,
                ) {
                    viewModel.startXiaomiLogin(currentXiaomiLocale(), showQr = true)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        marginEnd = dp(6)
                    }
                },
            )
            addView(
                VitaBridgeButtons.full(
                    context = this@VitaBridgeVendorAuthKeyFetchActivity,
                    text = getString(R.string.vb_ak_fetch_qr_cancel),
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                    horizontalPaddingDp = 12,
                ) {
                    viewModel.cancelFlow()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f).apply {
                        marginStart = dp(6)
                    }
                },
            )
        }
        container.addView(secondaryRow)
    }

    private fun renderPasswordContent(container: LinearLayout, opts: SelectionOptions) {
        val isZepp = opts.provider == AuthKeyProvider.ZEPP
        val account = VitaBridgeCloudAuthDialogs.buildInput(
            context = this,
            label = getString(
                if (isZepp) R.string.vb_ak_fetch_account_label_zepp else R.string.vb_ak_fetch_account_label_xiaomi,
            ),
            hint = getString(
                if (isZepp) R.string.vb_ak_fetch_account_hint_zepp else R.string.vb_ak_fetch_account_hint_xiaomi,
            ),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS,
            initialText = typedAccount,
            imeOptions = EditorInfo.IME_ACTION_NEXT,
        )
        accountField = account
        container.addView(account.root)

        val password = VitaBridgeCloudAuthDialogs.buildInput(
            context = this,
            label = getString(R.string.vb_ak_fetch_password_label),
            hint = getString(R.string.vb_ak_fetch_password_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            topMarginDp = 12,
            imeOptions = EditorInfo.IME_ACTION_DONE,
        )
        // Strictly disable instance-state saving and Autofill on the password input.
        password.edit.isSaveEnabled = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            password.edit.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        password.edit.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) {
                submitPasswordForm(opts)
                true
            } else {
                false
            }
        }
        passwordField = password
        container.addView(password.root)

        container.addView(
            VitaBridgeButtons.full(
                context = this,
                text = getString(R.string.vb_ak_fetch_submit),
                tone = VitaBridgeButtons.Tone.PRIMARY,
            ) {
                submitPasswordForm(opts)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(14)
                }
            },
        )
    }

    private fun submitPasswordForm(opts: SelectionOptions) {
        val acc = accountField ?: return
        val pwd = passwordField ?: return
        val username = acc.value.trim()
        if (username.isEmpty()) {
            acc.showError(getString(R.string.vb_ak_fetch_account_required))
            acc.edit.requestFocus()
            return
        }
        val editable = pwd.edit.text
        val len = editable?.length ?: 0
        if (len == 0) {
            pwd.showError(getString(R.string.vb_ak_fetch_password_required))
            pwd.edit.requestFocus()
            return
        }
        typedAccount = username
        val passwordChars = CharArray(len)
        TextUtils.getChars(editable, 0, len, passwordChars, 0)
        editable?.clear()

        if (opts.provider == AuthKeyProvider.ZEPP) {
            viewModel.submitZeppLogin(username, passwordChars)
        } else {
            viewModel.submitXiaomiPassword(username, passwordChars, currentXiaomiLocale())
        }
    }

    private fun renderResults(devices: List<FetchedDeviceKey>) {
        bodyContainer.addView(
            VitaBridgeSurfaces.sectionHeader(
                context = this,
                title = getString(R.string.vb_ak_fetch_results_section, devices.size),
                topPaddingDp = 4,
                bottomPaddingDp = 8,
            ),
        )

        val matched = devices.firstOrNull { it.exactMacMatch }
        val remaining = if (matched != null) devices.drop(1) else devices

        if (matched != null) {
            val (card, cardOuter) = VitaBridgeSurfaces.cardContainer(
                context = this,
                level = VitaBridgeSurfaces.Level.SURFACE,
                bottomMarginDp = 10,
            )
            val box = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(dp(16), dp(14), dp(16), dp(16))
            }
            box.addView(
                TextView(this).apply {
                    text = getString(R.string.vb_ak_fetch_matched_badge)
                    textSize = 12f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeVendorAuthKeyFetchActivity, R.color.vb_teal_ink))
                    setBackgroundResource(R.drawable.vb_bg_pill_teal_tint)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                },
                LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT),
            )
            box.addView(
                TextView(this).apply {
                    text = matched.name
                    textSize = 16f
                    setTypeface(null, Typeface.BOLD)
                    setTextColor(ContextCompat.getColor(this@VitaBridgeVendorAuthKeyFetchActivity, R.color.vb_ink))
                    setPadding(0, dp(10), 0, dp(2))
                },
            )
            box.addView(
                TextView(this).apply {
                    text = formatDeviceSubtitle(matched)
                    textSize = 13f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeVendorAuthKeyFetchActivity, R.color.vb_ink2))
                },
            )
            box.addView(
                VitaBridgeButtons.full(
                    context = this,
                    text = getString(R.string.vb_ak_fetch_use_matched),
                    tone = VitaBridgeButtons.Tone.PRIMARY,
                ) {
                    returnKeyAndFinish(matched.authKey)
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        topMargin = dp(14)
                    }
                },
            )
            cardOuter.addView(box, MATCH_PARENT, WRAP_CONTENT)
            bodyContainer.addView(card)
        }

        if (remaining.isNotEmpty()) {
            val (listCard, rows) = VitaBridgeSurfaces.cardContainer(
                context = this,
                level = VitaBridgeSurfaces.Level.SURFACE,
                bottomMarginDp = 10,
            )
            remaining.forEachIndexed { index, device ->
                if (index > 0) {
                    VitaBridgeSurfaces.addDivider(rows)
                }
                rows.addView(
                    VitaBridgeRows.actionRow(
                        context = this,
                        title = device.name,
                        actionLabel = getString(R.string.vb_ak_fetch_use_key),
                        subtitle = formatDeviceSubtitle(device),
                        tone = VitaBridgeButtons.Tone.TONAL,
                    ) {
                        returnKeyAndFinish(device.authKey)
                    }.root,
                )
            }
            bodyContainer.addView(listCard)
        }

        bodyContainer.addView(
            VitaBridgeButtons.full(
                context = this,
                text = getString(R.string.vb_ak_fetch_fetch_again),
                tone = VitaBridgeButtons.Tone.SECONDARY,
            ) {
                viewModel.cancelFlow()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    topMargin = dp(4)
                }
            },
        )
    }

    private fun showCaptchaDialog(state: UiState.CaptchaRequired) {
        if (isFinishing || isDestroyed || !lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return
        dismissCaptchaDialog()
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val bmp = decodeCaptchaBitmap(state.imageBytes)
        if (bmp != null) {
            form.addView(
                ImageView(this).apply {
                    setImageBitmap(bmp)
                    scaleType = ImageView.ScaleType.FIT_CENTER
                    contentDescription = getString(R.string.vb_ak_fetch_captcha_cd)
                },
                LinearLayout.LayoutParams(MATCH_PARENT, dp(72)).apply {
                    bottomMargin = dp(12)
                },
            )
        } else {
            form.addView(
                TextView(this).apply {
                    text = getString(R.string.vb_ak_fetch_captcha_unavailable)
                    textSize = 14f
                    setTextColor(ContextCompat.getColor(this@VitaBridgeVendorAuthKeyFetchActivity, R.color.vb_ink2))
                    setPadding(0, 0, 0, dp(12))
                },
            )
            form.addView(
                VitaBridgeButtons.full(
                    context = this,
                    text = getString(R.string.vb_ak_fetch_captcha_reload),
                    tone = VitaBridgeButtons.Tone.SECONDARY,
                    onClick = {
                        dismissCaptchaDialog()
                        viewModel.retryCaptcha()
                    },
                ).apply {
                    layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                        bottomMargin = dp(12)
                    }
                },
            )
        }
        val codeField = VitaBridgeCloudAuthDialogs.buildInput(
            context = this,
            label = getString(R.string.vb_ak_fetch_captcha_label),
            hint = getString(R.string.vb_ak_fetch_captcha_hint),
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD,
            imeOptions = EditorInfo.IME_ACTION_DONE,
        )
        codeField.edit.isSaveEnabled = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            codeField.edit.importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        }
        form.addView(codeField.root)

        var submitted = false
        val dialog = VitaBridgeDialogs.showCustomForm(
            context = this,
            title = getString(R.string.vb_ak_fetch_captcha_title),
            subtitle = getString(
                if (state.isRetry) R.string.vb_ak_fetch_captcha_retry_subtitle
                else R.string.vb_ak_fetch_captcha_subtitle,
            ),
            bodyView = form,
            positiveLabel = getString(R.string.vb_ak_fetch_captcha_submit),
            onCancel = {
                if (!submitted) viewModel.onCaptchaCancelled()
            },
        ) { dlg, _ ->
            val code = codeField.value.trim()
            if (code.isEmpty()) {
                codeField.showError(getString(R.string.vb_ak_fetch_captcha_empty))
                codeField.edit.requestFocus()
                return@showCustomForm
            }
            submitted = true
            dlg.dismiss()
            viewModel.submitCaptchaCode(code)
        }
        dialog.setOnCancelListener {
            if (!submitted) viewModel.onCaptchaCancelled()
        }
        captchaDialog = dialog
    }

    private fun decodeCaptchaBitmap(bytes: ByteArray): android.graphics.Bitmap? {
        if (bytes.isEmpty() || bytes.size > MAX_CAPTCHA_BYTES) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
            val sample = maxOf(
                1,
                Integer.highestOneBit(maxOf(bounds.outWidth, bounds.outHeight) / MAX_CAPTCHA_EDGE)
                    .coerceAtLeast(1),
            )
            val options = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = android.graphics.Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options)
        }.getOrNull()
    }

    private fun dismissCaptchaDialog() {
        captchaDialog?.dismiss()
        captchaDialog = null
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showTwoFactorOverlay(state: UiState.TwoFactorRequired) {
        destroyTwoFactorOverlay()
        val validatedNotifUrl = try {
            VendorAuthKeySecurity.requireAllowedUrl(state.notificationUrl, UrlScope.XIAOMI_2FA_NAV)
        } catch (_: VendorAuthException) {
            viewModel.onTwoFactorCancelled()
            return
        }

        twoFactorIntercepted = false
        val closeButton = VitaBridgeButtons.inline(
            context = this,
            text = getString(R.string.vb_ak_fetch_2fa_close),
            tone = VitaBridgeButtons.Tone.SECONDARY,
        ) {
            cancelTwoFactorOverlay()
        }
        val headerHandle = VitaBridgePageScaffold.buildHeader(
            context = this,
            title = getString(R.string.vb_ak_fetch_2fa_title),
            subtitle = getString(R.string.vb_ak_fetch_2fa_subtitle),
            trailing = closeButton,
            onBack = { cancelTwoFactorOverlay() },
        )

        val webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            @Suppress("DEPRECATION")
            settings.saveFormData = false
            @Suppress("DEPRECATION")
            settings.databaseEnabled = false
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url ?: return true
                    val urlStr = uri.toString()
                    if (!request.isForMainFrame) {
                        return !uri.scheme.equals("https", ignoreCase = true)
                    }
                    if (!VendorAuthKeySecurity.isAllowedUrl(urlStr, UrlScope.XIAOMI_2FA_NAV)) {
                        return true
                    }
                    val path = uri.encodedPath.orEmpty()
                    if (isTwoFactorCompletionPath(path)) {
                        if (twoFactorIntercepted) return true
                        twoFactorIntercepted = true
                        val cm = CookieManager.getInstance()
                        // General -> specific order preserves Path=/identity identity_session.
                        val mergedCookies = listOf(
                            XIAOMI_ROOT_COOKIE_URL to cm.getCookie(XIAOMI_ROOT_COOKIE_URL).orEmpty(),
                            XIAOMI_IDENTITY_COOKIE_URL to cm.getCookie(XIAOMI_IDENTITY_COOKIE_URL).orEmpty(),
                            urlStr to cm.getCookie(urlStr).orEmpty(),
                        )
                        destroyTwoFactorOverlay()
                        viewModel.onTwoFactorIntercepted(urlStr, mergedCookies)
                        return true
                    }
                    return false
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    val scheme = request.url?.scheme?.lowercase().orEmpty()
                    return if (scheme == "https" || scheme == "data" || scheme == "blob") {
                        null
                    } else {
                        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
            }
        }
        activeTwoFactorWebView = webView

        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(headerHandle.header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(VitaBridgeSurfaces.divider(this@VitaBridgeVendorAuthKeyFetchActivity, horizontalInsetDp = 0))
            addView(webView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }

        val overlay = FrameLayout(this).apply {
            setBackgroundColor(VitaBridgeUiMode.canvasColor(this@VitaBridgeVendorAuthKeyFetchActivity))
            isClickable = true
            isFocusable = true
            clipChildren = true
            clipToPadding = true
            addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        twoFactorOverlay = overlay
        scaffold.root.addView(overlay, CoordinatorLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        // Chain CookieManager.removeAllCookies asynchronously before prefilling and loading so
        // the async clear cannot wipe freshly seeded deviceId / ick / account.xiaomi.com cookies.
        val cookieManager = CookieManager.getInstance()
        cookieManager.setAcceptThirdPartyCookies(webView, false)
        WebStorage.getInstance().deleteAllData()
        cookieManager.removeAllCookies {
            if (isFinishing || isDestroyed || activeTwoFactorWebView !== webView) return@removeAllCookies
            cookieManager.setAcceptCookie(true)
            for (cookie in state.prefillCookies) {
                val cookieUrl = "https://${cookie.domain.trimStart('.')}${cookie.path.ifBlank { "/" }}"
                if (VendorAuthKeySecurity.isAllowedUrl(cookieUrl, UrlScope.XIAOMI_2FA_NAV)) {
                    cookieManager.setCookie(cookieUrl, cookie.toSetCookieHeader())
                }
            }
            cookieManager.flush()
            webView.loadUrl(validatedNotifUrl.toString())
        }
    }

    private fun cancelTwoFactorOverlay() {
        destroyTwoFactorOverlay()
        viewModel.onTwoFactorCancelled()
    }

    private fun destroyTwoFactorOverlay() {
        val wv = activeTwoFactorWebView
        activeTwoFactorWebView = null
        twoFactorOverlay?.let { overlay ->
            scaffold.root.removeView(overlay)
        }
        twoFactorOverlay = null
        if (wv != null) {
            runCatching {
                wv.stopLoading()
                wv.webViewClient = WebViewClient()
                wv.clearCache(true)
                wv.clearHistory()
                wv.removeAllViews()
                wv.destroy()
            }
            runCatching {
                val cm = CookieManager.getInstance()
                cm.removeAllCookies(null)
                cm.flush()
            }
            runCatching {
                WebStorage.getInstance().deleteAllData()
            }
        }
    }

    private fun cancelOfficialLogin() {
        destroyOfficialLoginOverlay()
        viewModel.cancelFlow()
    }

    private fun openOfficialLoginUrl(loginUrl: String) {
        val validated = try {
            VendorAuthKeySecurity.requireAllowedUrl(loginUrl, UrlScope.XIAOMI_AUTH)
        } catch (_: VendorAuthException) {
            viewModel.cancelFlow()
            Toast.makeText(this, R.string.vb_ak_fetch_err_untrusted_redirect, Toast.LENGTH_LONG).show()
            return
        }
        showOfficialLoginOverlay(validated.toString())
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun showOfficialLoginOverlay(loginUrl: String) {
        destroyOfficialLoginOverlay()
        val closeButton = VitaBridgeButtons.inline(
            context = this,
            text = getString(R.string.vb_ak_fetch_qr_close_login),
            tone = VitaBridgeButtons.Tone.SECONDARY,
        ) { cancelOfficialLogin() }
        val headerHandle = VitaBridgePageScaffold.buildHeader(
            context = this,
            title = getString(R.string.vb_ak_fetch_qr_login_title),
            subtitle = getString(R.string.vb_ak_fetch_qr_login_subtitle),
            trailing = closeButton,
            onBack = { cancelOfficialLogin() },
        )
        val webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.allowFileAccess = false
            settings.allowContentAccess = false
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            @Suppress("DEPRECATION")
            settings.saveFormData = false
            @Suppress("DEPRECATION")
            settings.databaseEnabled = false
            settings.setSupportMultipleWindows(false)
            settings.javaScriptCanOpenWindowsAutomatically = false
            webViewClient = object : WebViewClient() {
                override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                    val uri = request.url ?: return true
                    if (!request.isForMainFrame) {
                        return !uri.scheme.equals("https", ignoreCase = true)
                    }
                    val url = uri.toString()
                    if (VendorAuthKeySecurity.isAllowedUrl(url, UrlScope.XIAOMI_AUTH) ||
                        VendorAuthKeySecurity.isAllowedUrl(url, UrlScope.XIAOMI_STS)
                    ) return false
                    reportFailure(view, VendorAuthException.ErrorKind.UNTRUSTED_REDIRECT)
                    return true
                }

                override fun doUpdateVisitedHistory(view: WebView, url: String?, isReload: Boolean) {
                    if (view === activeOfficialLoginWebView && VendorAuthKeySecurity.isPhoneConfirmationClosed(url.orEmpty())) {
                        viewModel.onLoginPageClosed()
                    }
                }

                override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, response: WebResourceResponse) {
                    if (response.statusCode == 429 &&
                        VendorAuthKeySecurity.isAllowedUrl(request.url.toString(), UrlScope.XIAOMI_AUTH)
                    ) {
                        reportFailure(view, VendorAuthException.ErrorKind.RATE_LIMITED)
                    } else if (request.isForMainFrame) {
                        reportFailure(view, VendorAuthException.ErrorKind.NETWORK_ERROR)
                    }
                }

                override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                    if (request.isForMainFrame) reportFailure(view, VendorAuthException.ErrorKind.NETWORK_ERROR)
                }

                private fun reportFailure(view: WebView, kind: VendorAuthException.ErrorKind) {
                    // Avoid destroying WebView while Chromium is still dispatching a navigation callback.
                    view.post {
                        if (view === activeOfficialLoginWebView) viewModel.onLoginPageError(kind)
                    }
                }

                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest,
                ): WebResourceResponse? {
                    val scheme = request.url?.scheme?.lowercase().orEmpty()
                    return if (scheme == "https" || scheme == "data" || scheme == "blob") {
                        null
                    } else {
                        WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                    }
                }
            }
        }
        activeOfficialLoginWebView = webView
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(headerHandle.header, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
            addView(VitaBridgeSurfaces.divider(this@VitaBridgeVendorAuthKeyFetchActivity, horizontalInsetDp = 0))
            addView(webView, LinearLayout.LayoutParams(MATCH_PARENT, 0, 1f))
        }
        val overlay = FrameLayout(this).apply {
            setBackgroundColor(VitaBridgeUiMode.canvasColor(this@VitaBridgeVendorAuthKeyFetchActivity))
            isClickable = true
            isFocusable = true
            clipChildren = true
            clipToPadding = true
            addView(column, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        }
        officialLoginOverlay = overlay
        scaffold.root.addView(overlay, CoordinatorLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        val cookies = CookieManager.getInstance()
        cookies.setAcceptThirdPartyCookies(webView, false)
        cookies.removeAllCookies {
            if (!isFinishing && !isDestroyed && activeOfficialLoginWebView === webView) {
                webView.loadUrl(loginUrl)
            }
        }
    }

    private fun destroyOfficialLoginOverlay() {
        val webView = activeOfficialLoginWebView
        activeOfficialLoginWebView = null
        officialLoginOverlay?.let { scaffold.root.removeView(it) }
        officialLoginOverlay = null
        if (webView != null) {
            runCatching {
                webView.stopLoading()
                webView.webViewClient = WebViewClient()
                webView.clearCache(true)
                webView.clearHistory()
                webView.removeAllViews()
                webView.destroy()
            }
            runCatching {
                val cookies = CookieManager.getInstance()
                cookies.removeAllCookies { cookies.flush() }
                WebStorage.getInstance().deleteAllData()
            }
        }
    }

    private fun showMiFitnessRegionPicker(current: MiFitnessRegion?) {
        val regions: List<MiFitnessRegion?> = listOf(null) + MiFitnessRegion.entries
        val items = regions.map { VitaBridgeDialogs.ChoiceItem(miFitnessRegionLabel(it)) }
        val selectedIdx = regions.indexOf(current).coerceAtLeast(0)
        VitaBridgeDialogs.showSingleChoice(
            context = this,
            title = getString(R.string.vb_ak_fetch_region_mi_fitness_label),
            items = items,
            selectedIndex = selectedIdx,
        ) { idx ->
            viewModel.selectMiFitnessRegion(regions[idx])
        }
    }

    private fun showMiHomeRegionPicker(current: MiHomeRegion) {
        val regions = MiHomeRegion.entries
        val items = regions.map { VitaBridgeDialogs.ChoiceItem(miHomeRegionLabel(it)) }
        val selectedIdx = regions.indexOf(current).coerceAtLeast(0)
        VitaBridgeDialogs.showSingleChoice(
            context = this,
            title = getString(R.string.vb_ak_fetch_region_mi_home_label),
            items = items,
            selectedIndex = selectedIdx,
        ) { idx ->
            viewModel.selectMiHomeRegion(regions[idx])
        }
    }

    private fun miFitnessRegionLabel(region: MiFitnessRegion?): String = when (region) {
        null -> getString(R.string.vb_ak_fetch_region_mi_fitness_auto)
        MiFitnessRegion.DEFAULT -> getString(R.string.vb_ak_fetch_region_cn)
        MiFitnessRegion.DE -> getString(R.string.vb_ak_fetch_region_de)
        MiFitnessRegion.SG -> getString(R.string.vb_ak_fetch_region_sg)
        MiFitnessRegion.US -> getString(R.string.vb_ak_fetch_region_us)
        MiFitnessRegion.RU -> getString(R.string.vb_ak_fetch_region_ru)
        MiFitnessRegion.I2 -> getString(R.string.vb_ak_fetch_region_i2)
    }

    private fun miHomeRegionLabel(region: MiHomeRegion): String = when (region) {
        MiHomeRegion.AUTO -> getString(R.string.vb_ak_fetch_region_mi_home_auto)
        MiHomeRegion.CN -> getString(R.string.vb_ak_fetch_region_cn)
        MiHomeRegion.DE -> getString(R.string.vb_ak_fetch_region_de)
        MiHomeRegion.US -> getString(R.string.vb_ak_fetch_region_us)
        MiHomeRegion.RU -> getString(R.string.vb_ak_fetch_region_ru)
        MiHomeRegion.SG -> getString(R.string.vb_ak_fetch_region_sg)
        MiHomeRegion.TW -> getString(R.string.vb_ak_fetch_region_tw)
        MiHomeRegion.IN -> getString(R.string.vb_ak_fetch_region_in)
        MiHomeRegion.I2 -> getString(R.string.vb_ak_fetch_region_i2)
    }

    private fun buildErrorBanner(messageRes: Int): TextView = TextView(this).apply {
        text = getString(messageRes)
        textSize = 13f
        setTextColor(ContextCompat.getColor(this@VitaBridgeVendorAuthKeyFetchActivity, R.color.vb_coral))
        setBackgroundResource(R.drawable.vb_bg_box_coral_tint_r12)
        setPadding(dp(14), dp(11), dp(14), dp(11))
        setLineSpacing(dp(2).toFloat(), 1f)
        layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
            bottomMargin = dp(10)
        }
    }

    private fun errorMessageRes(kind: VendorAuthException.ErrorKind): Int = when (kind) {
        VendorAuthException.ErrorKind.INVALID_CREDENTIALS -> R.string.vb_ak_fetch_err_invalid_credentials
        VendorAuthException.ErrorKind.CAPTCHA_INVALID -> R.string.vb_ak_fetch_err_captcha_invalid
        VendorAuthException.ErrorKind.QR_EXPIRED -> R.string.vb_ak_fetch_err_qr_expired
        VendorAuthException.ErrorKind.QR_REFUSED -> R.string.vb_ak_fetch_err_qr_refused
        VendorAuthException.ErrorKind.NETWORK_ERROR -> R.string.vb_ak_fetch_err_network
        VendorAuthException.ErrorKind.RATE_LIMITED -> R.string.vb_ak_fetch_err_rate_limited
        VendorAuthException.ErrorKind.NO_DEVICES_FOUND -> R.string.vb_ak_fetch_err_no_devices
        VendorAuthException.ErrorKind.UNTRUSTED_REDIRECT -> R.string.vb_ak_fetch_err_untrusted_redirect
        else -> R.string.vb_ak_fetch_err_unexpected
    }

    private fun formatDeviceSubtitle(device: FetchedDeviceKey): String {
        return device.model?.takeIf { it.isNotBlank() } ?: ""
    }

    private fun returnKeyAndFinish(authKey: String) {
        setResult(RESULT_OK, Intent().putExtra(EXTRA_FETCHED_AUTH_KEY, authKey))
        finish()
    }

    private fun showManualKeyDialog() {
        val input = EditText(this).apply {
            hint = getString(R.string.vb_ak_fetch_manual_hint)
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD
            filters = arrayOf(InputFilter.LengthFilter(32))
            setSingleLine(true)
            setPadding(dp(12), dp(10), dp(12), dp(10))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.vb_ak_fetch_manual_title)
            .setMessage(R.string.vb_ak_fetch_manual_body)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.vb_ak_fetch_manual_save, null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val key = input.text?.toString()?.trim().orEmpty()
                if (!key.matches(Regex("[0-9a-fA-F]{32}"))) {
                    input.error = getString(R.string.vb_ak_fetch_manual_invalid)
                    return@setOnClickListener
                }
                dialog.dismiss()
                returnKeyAndFinish(key)
            }
        }
        dialog.show()
    }

    private fun currentXiaomiLocale(): String =
        if (VitaBridgeAuthKeyGuideHelper.isChineseLanguage(this)) "zh_CN" else "en_US"

    private fun providerIndex(provider: AuthKeyProvider): Int = when (provider) {
        AuthKeyProvider.MI_FITNESS -> 0
        AuthKeyProvider.ZEPP -> 1
        AuthKeyProvider.MI_HOME -> 2
    }

    private fun dp(value: Int): Int = VitaBridgeUiMode.dp(this, value)

    companion object {
        private const val MAX_CAPTCHA_BYTES = 512 * 1024
        private const val MAX_CAPTCHA_EDGE = 512
        const val EXTRA_TARGET_MAC = "EXTRA_VB_AK_TARGET_MAC"
        const val EXTRA_TARGET_NAME = "EXTRA_VB_AK_TARGET_NAME"
        const val EXTRA_DEFAULT_PROVIDER = "EXTRA_VB_AK_DEFAULT_PROVIDER"
        const val EXTRA_FETCHED_AUTH_KEY = "EXTRA_VB_AK_FETCHED_AUTH_KEY"

        private const val XIAOMI_ROOT_COOKIE_URL = "https://account.xiaomi.com/"
        private const val XIAOMI_IDENTITY_COOKIE_URL = "https://account.xiaomi.com/identity/result/check"

        internal fun isTwoFactorCompletionPath(encodedPath: String): Boolean =
            encodedPath.contains("/identity/result/check") ||
                encodedPath.contains("Auth2/end", ignoreCase = true)

        @JvmStatic
        @JvmOverloads
        fun newIntent(
            context: Context,
            targetMac: String? = null,
            targetName: String? = null,
            defaultProvider: AuthKeyProvider = AuthKeyProvider.MI_FITNESS,
        ): Intent = Intent(context, VitaBridgeVendorAuthKeyFetchActivity::class.java).apply {
            if (!targetMac.isNullOrBlank()) putExtra(EXTRA_TARGET_MAC, targetMac)
            if (!targetName.isNullOrBlank()) putExtra(EXTRA_TARGET_NAME, targetName)
            putExtra(EXTRA_DEFAULT_PROVIDER, defaultProvider.id)
        }
    }
}
