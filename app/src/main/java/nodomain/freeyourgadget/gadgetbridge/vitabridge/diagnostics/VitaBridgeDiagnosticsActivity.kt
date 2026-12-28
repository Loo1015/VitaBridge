package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.util.Patterns
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.coordinatorlayout.widget.CoordinatorLayout
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeButtons
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsPage
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeUiMode
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class VitaBridgeDiagnosticsActivity : AbstractGBActivity() {
    private lateinit var upload: VitaBridgeDiagnosticsUpload
    private lateinit var page: VitaBridgeSettingsPage
    private lateinit var footerBar: LinearLayout
    private var busy = false
    private var saveDraft: (() -> JSONObject)? = null
    private var previewedDraft: String? = null
    private var countdownJob: Job? = null

    private var targetPairing: Boolean = false
    private var targetAddress: String? = null
    private var targetModel: String? = null
    private var targetFirmware: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        VitaBridgeDiagnosticsPrompt.clearPending()
        if (savedInstanceState != null) {
            targetPairing = savedInstanceState.getBoolean(
                STATE_TARGET_PAIRING,
                intent.getBooleanExtra("pairing", false),
            )
            targetAddress = savedInstanceState.getString(STATE_TARGET_ADDRESS)
                ?: intent.getStringExtra("address")?.takeIf { it.isNotBlank() }
            targetModel = savedInstanceState.getString(STATE_TARGET_MODEL)
                ?: intent.getStringExtra("model")?.takeIf { it.isNotBlank() }
            targetFirmware = savedInstanceState.getString(STATE_TARGET_FIRMWARE)
                ?: intent.getStringExtra("firmware")?.takeIf { it.isNotBlank() }
        } else {
            readTargetsFromIntent(intent)
        }
        page = VitaBridgeSettingsPage(this, getString(R.string.vb_diagnostics_title), avoidKeyboard = true)
        footerBar = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = ColorDrawable(VitaBridgeUiMode.canvasColor(this@VitaBridgeDiagnosticsActivity))
            visibility = View.GONE
            addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> syncFooterInset() }
        }
        page.scaffold?.root?.addView(
            footerBar,
            CoordinatorLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                gravity = Gravity.BOTTOM
            },
        )
        upload = VitaBridgeDiagnosticsUpload(applicationContext)
        renderInitial(savedInstanceState?.getString("draft"), savedInstanceState?.getBoolean("preview") == true)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (busy) return
        if (saveDraft != null || previewedDraft != null) return
        readTargetsFromIntent(intent)
        renderInitial()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("draft", previewedDraft ?: saveDraft?.invoke()?.toString())
        outState.putBoolean("preview", previewedDraft != null)
        outState.putBoolean(STATE_TARGET_PAIRING, targetPairing)
        outState.putString(STATE_TARGET_ADDRESS, targetAddress)
        outState.putString(STATE_TARGET_MODEL, targetModel)
        outState.putString(STATE_TARGET_FIRMWARE, targetFirmware)
    }

    override fun onDestroy() {
        countdownJob?.cancel()
        countdownJob = null
        super.onDestroy()
    }

    private fun readTargetsFromIntent(src: Intent) {
        if (src.hasExtra("pairing") || src.hasExtra("address")) {
            targetPairing = src.getBooleanExtra("pairing", false)
            targetAddress = src.getStringExtra("address")?.takeIf { it.isNotBlank() }
            targetModel = src.getStringExtra("model")?.takeIf { it.isNotBlank() }
            targetFirmware = src.getStringExtra("firmware")?.takeIf { it.isNotBlank() }
        }
    }

    private fun absorbTargetFrom(snap: VitaBridgeDiagnostics.SessionSnapshot) {
        if (snap.phase == VitaBridgeDiagnostics.Phase.IDLE) return
        if (snap.pairing || !snap.address.isNullOrBlank()) {
            targetPairing = snap.pairing
            targetAddress = snap.address
        }
        snap.model?.takeIf { it.isNotBlank() }?.let { targetModel = it }
        snap.firmware?.takeIf { it.isNotBlank() }?.let { targetFirmware = it }
    }

    private fun absorbTargetFrom(capture: VitaBridgeDiagnostics.Capture) {
        if (capture.fromRecording && (capture.pairing || !capture.address.isNullOrBlank())) {
            targetPairing = capture.pairing
            targetAddress = capture.address
        }
        capture.model?.takeIf { it.isNotBlank() }?.let { targetModel = it }
        capture.firmware?.takeIf { it.isNotBlank() }?.let { targetFirmware = it }
    }

    private fun canRecord(): Boolean = targetPairing || !targetAddress.isNullOrBlank()

    private data class RecordTargetOption(
        val label: String,
        val subtitle: String?,
        val pairing: Boolean,
        val address: String?,
        val model: String?,
        val firmware: String?,
    )

    private fun buildRecordTargetOptions(): List<RecordTargetOption> = buildList {
        val devices = runCatching { GBApplication.app().deviceManager.devices }.getOrDefault(emptyList())
        for (dev in devices) {
            val address = dev.address?.takeIf { it.isNotBlank() } ?: continue
            val model = dev.model?.takeIf { it.isNotBlank() }
                ?: runCatching { getString(dev.deviceCoordinator.deviceNameResource) }.getOrNull()
            add(
                RecordTargetOption(
                    label = dev.aliasOrName,
                    subtitle = model?.takeIf { it != dev.aliasOrName },
                    pairing = false,
                    address = address,
                    model = model ?: dev.aliasOrName,
                    firmware = dev.firmwareVersion,
                )
            )
        }
        add(
            RecordTargetOption(
                label = getString(R.string.vb_diagnostics_target_pairing),
                subtitle = getString(R.string.vb_diagnostics_target_pairing_hint),
                pairing = true,
                address = null,
                model = null,
                firmware = null,
            )
        )
    }

    private fun applyRecordTarget(option: RecordTargetOption) {
        targetPairing = option.pairing
        targetAddress = option.address
        targetModel = option.model
        targetFirmware = option.firmware
    }

    private fun startPage() {
        reset()
        val showTargetPicker = !canRecord()
        val options = if (showTargetPicker) buildRecordTargetOptions() else emptyList()
        var selectedIdx = 0
        if (showTargetPicker && options.isNotEmpty()) {
            applyRecordTarget(options[0])
        }

        val recordingCard = page.section(getString(R.string.vb_diagnostics_recording))
        text(getString(R.string.vb_diagnostics_scope), recordingCard)
        if (showTargetPicker && options.isNotEmpty()) {
            page.divider(recordingCard)
            lateinit var targetValue: TextView
            targetValue = page.choiceRow(
                recordingCard,
                getString(R.string.vb_diagnostics_recording_target),
                options[selectedIdx].label,
                subtitle = options[selectedIdx].subtitle,
            ) {
                val choices = options.map { VitaBridgeDialogs.ChoiceItem(it.label, it.subtitle) }
                VitaBridgeDialogs.showSingleChoice(
                    this,
                    getString(R.string.vb_diagnostics_target_select_title),
                    choices,
                    selectedIndex = selectedIdx,
                ) { index ->
                    selectedIdx = index
                    val picked = options[index]
                    applyRecordTarget(picked)
                    targetValue.text = picked.label
                }
            }
        }

        button(R.string.vb_diagnostics_start, primary = true) {
            VitaBridgeDiagnostics.begin(
                applicationContext,
                pairing = targetPairing,
                address = targetAddress,
                model = targetModel,
                firmware = targetFirmware,
            )
            Toast.makeText(this, R.string.vb_diagnostics_started, Toast.LENGTH_LONG).show()
            finish()
        }
        button(R.string.vb_diagnostics_describe, primary = false) {
            edit(
                VitaBridgeDiagnostics.Capture(
                    events = JSONArray(),
                    model = targetModel,
                    firmware = targetFirmware,
                    fromRecording = false,
                    pairing = targetPairing,
                    address = targetAddress,
                )
            )
        }
    }

    private fun renderInitial(savedDraft: String? = null, wasPreview: Boolean = false) {
        reset()
        text(getString(R.string.vb_diagnostics_loading))
        lifecycleScope.launch {
            handleFailure {
                val pending = withContext(Dispatchers.IO) { upload.read() }
                when {
                    pending != null -> preview(pending, pending = true)
                    savedDraft != null -> {
                        val draft = JSONObject(savedDraft)
                        val peeked = VitaBridgeDiagnostics.peekCapture(applicationContext)
                        val capture = if (peeked != null) {
                            absorbTargetFrom(peeked)
                            peeked
                        } else {
                            VitaBridgeDiagnostics.Capture(
                                events = draft.getJSONArray("events"),
                                model = draft.optString("model").takeIf { it.isNotBlank() && it != "unknown" },
                                firmware = draft.optString("firmware").takeIf { it.isNotBlank() && it != "unknown" },
                                fromRecording = false,
                                pairing = targetPairing,
                                address = targetAddress,
                            )
                        }
                        if (wasPreview) preview(savedDraft, pending = false) { edit(capture, draft) }
                        else edit(capture, draft)
                    }
                    else -> {
                        val snap = VitaBridgeDiagnostics.snapshot(applicationContext)
                        when (snap.phase) {
                            VitaBridgeDiagnostics.Phase.RECORDING -> {
                                absorbTargetFrom(snap)
                                if (intent.getBooleanExtra(EXTRA_STOP_AND_EDIT, false)) {
                                    intent.removeExtra(EXTRA_STOP_AND_EDIT)
                                    edit(VitaBridgeDiagnostics.stopRecording(applicationContext))
                                } else {
                                    recordingPage(snap)
                                }
                            }
                            VitaBridgeDiagnostics.Phase.READY -> {
                                absorbTargetFrom(snap)
                                intent.removeExtra(EXTRA_STOP_AND_EDIT)
                                edit(
                                    VitaBridgeDiagnostics.peekCapture(applicationContext)
                                        ?: VitaBridgeDiagnostics.Capture(JSONArray(), targetModel, targetFirmware)
                                )
                            }
                            VitaBridgeDiagnostics.Phase.IDLE -> startPage()
                        }
                    }
                }
            }
        }
    }

    private fun syncFooterInset() {
        val scroll = page.scaffold?.scrollView ?: return
        val lp = scroll.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val targetBottom = if (footerBar.visibility == View.VISIBLE) footerBar.height else 0
        if (lp.bottomMargin != targetBottom) {
            lp.bottomMargin = targetBottom
            scroll.layoutParams = lp
        }
    }

    private fun reset() {
        countdownJob?.cancel()
        countdownJob = null
        previewedDraft = null
        saveDraft = null
        page.content.removeAllViews()
        footerBar.removeAllViews()
        footerBar.visibility = View.GONE
        syncFooterInset()
        (page.content.parent as? View)?.scrollTo(0, 0)
    }

    private fun text(value: CharSequence, parent: LinearLayout = page.content, subtle: Boolean = false) {
        parent.addView(page.label(value.toString(), 14f, if (subtle) R.color.vb_ink2 else R.color.vb_ink).apply {
            val inset = page.dp(16)
            setPadding(inset, page.dp(12), inset, page.dp(12))
            setLineSpacing(page.dp(3).toFloat(), 1f)
        })
    }

    private fun button(
        label: Int,
        primary: Boolean = true,
        tone: VitaBridgeButtons.Tone? = null,
        action: () -> Unit,
    ): View {
        val resolvedTone = tone ?: if (primary) VitaBridgeButtons.Tone.PRIMARY else VitaBridgeButtons.Tone.SECONDARY
        return VitaBridgeButtons.full(this, getString(label), tone = resolvedTone, heightDp = 48) {
            if (!busy) action()
        }.also {
            page.content.addView(it, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = page.dp(if (resolvedTone == VitaBridgeButtons.Tone.PRIMARY) 16 else 8)
            })
        }
    }

    private fun stickyButton(label: Int, action: () -> Unit): View {
        footerBar.removeAllViews()
        footerBar.addView(
            View(this).apply {
                setBackgroundColor(page.color(R.color.vb_hair))
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(MATCH_PARENT, page.dp(1)),
        )
        val btn = VitaBridgeButtons.full(this, getString(label), tone = VitaBridgeButtons.Tone.PRIMARY, heightDp = 48) {
            if (!busy) action()
        }
        val wrap = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(page.dp(20), page.dp(12), page.dp(20), page.dp(12))
            addView(btn, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        }
        footerBar.addView(wrap, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        footerBar.visibility = View.VISIBLE
        syncFooterInset()
        return btn
    }

    private fun formatEventCount(count: Int): String =
        resources.getQuantityString(R.plurals.vb_diagnostics_event_count, count, count)

    private fun resolveTargetLabel(snap: VitaBridgeDiagnostics.SessionSnapshot): String =
        snap.model?.takeIf { it.isNotBlank() }
            ?: targetModel?.takeIf { it.isNotBlank() }
            ?: if (snap.pairing) getString(R.string.vb_diagnostics_target_pairing) else getString(R.string.unknown)

    private fun recordingPage(initial: VitaBridgeDiagnostics.SessionSnapshot) {
        reset()
        absorbTargetFrom(initial)

        val card = page.section(getString(R.string.vb_diagnostics_recording))
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(page.dp(16), page.dp(16), page.dp(16), page.dp(14))
        }
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val dot = View(this).apply {
            layoutParams = LinearLayout.LayoutParams(page.dp(8), page.dp(8))
            background = ContextCompat.getDrawable(this@VitaBridgeDiagnosticsActivity, R.drawable.vb_bg_dot)?.mutate()?.apply {
                setTint(page.color(R.color.vb_amber))
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val statusTitle = page.label(getString(R.string.vb_diagnostics_recording_active), 14f, R.color.vb_ink, bold = true).apply {
            setPadding(page.dp(8), 0, 0, 0)
        }
        statusRow.addView(dot)
        statusRow.addView(statusTitle)
        header.addView(statusRow)

        val countdownView = TextView(this).apply {
            text = VitaBridgeDiagnostics.formatCountdown(initial.remainingMs())
            textSize = 36f
            setTextColor(page.color(R.color.vb_ink))
            setTypeface(ResourcesCompat.getFont(this@VitaBridgeDiagnosticsActivity, R.font.vb_num), Typeface.BOLD)
            fontFeatureSettings = "tnum"
            layoutParams = LinearLayout.LayoutParams(-2, -2).apply {
                topMargin = page.dp(8)
            }
        }
        header.addView(countdownView)
        header.addView(page.label(getString(R.string.vb_diagnostics_recording_remaining), 12f, R.color.vb_ink2))
        card.addView(header)

        page.divider(card)
        val targetSub = page.row(
            card,
            getString(R.string.vb_diagnostics_recording_target),
            subtitle = resolveTargetLabel(initial),
        )
        page.divider(card)
        val eventsSub = page.row(
            card,
            getString(R.string.vb_diagnostics_recording_events_label),
            subtitle = formatEventCount(initial.eventCount),
        )
        page.divider(card)
        text(getString(R.string.vb_diagnostics_recording_hint), card, subtle = true)

        button(R.string.vb_diagnostics_stop_and_edit, primary = true) {
            edit(VitaBridgeDiagnostics.stopRecording(applicationContext))
        }
        button(R.string.vb_diagnostics_continue_repro, primary = false) {
            finish()
        }
        button(R.string.vb_diagnostics_cancel_recording, tone = VitaBridgeButtons.Tone.DANGER_TONAL) {
            VitaBridgeDialogs.showConfirm(
                context = this,
                title = getString(R.string.vb_diagnostics_cancel_recording),
                message = getString(R.string.vb_diagnostics_cancel_confirm),
                positiveLabel = getString(R.string.vb_diagnostics_cancel_recording),
                negativeLabel = getString(R.string.cancel),
                destructive = true,
            ) {
                absorbTargetFrom(VitaBridgeDiagnostics.snapshot(applicationContext))
                VitaBridgeDiagnostics.clearSession(applicationContext)
                if (canRecord()) startPage() else finish()
            }
        }

        countdownJob = lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (true) {
                    val current = VitaBridgeDiagnostics.snapshot(applicationContext)
                    when (current.phase) {
                        VitaBridgeDiagnostics.Phase.READY -> {
                            absorbTargetFrom(current)
                            edit(
                                VitaBridgeDiagnostics.peekCapture(applicationContext)
                                    ?: VitaBridgeDiagnostics.Capture(JSONArray(), targetModel, targetFirmware)
                            )
                            return@repeatOnLifecycle
                        }
                        VitaBridgeDiagnostics.Phase.IDLE -> {
                            if (canRecord()) startPage() else finish()
                            return@repeatOnLifecycle
                        }
                        VitaBridgeDiagnostics.Phase.RECORDING -> {
                            absorbTargetFrom(current)
                            countdownView.text = VitaBridgeDiagnostics.formatCountdown(current.remainingMs())
                            targetSub?.text = resolveTargetLabel(current)
                            eventsSub?.text = formatEventCount(current.eventCount)
                        }
                    }
                    delay(1_000L)
                }
            }
        }
    }

    private data class FormField(
        val editText: EditText,
        val errorView: TextView,
        val sectionCard: View,
    )

    private fun clearFieldError(field: FormField) {
        field.errorView.text = ""
        field.errorView.visibility = View.GONE
        field.editText.error = null
        field.editText.backgroundTintList = ColorStateList.valueOf(page.color(R.color.vb_teal))
    }

    private fun showFieldError(field: FormField, messageRes: Int) {
        field.errorView.text = getString(messageRes)
        field.errorView.visibility = View.VISIBLE
        field.editText.backgroundTintList = ColorStateList.valueOf(page.color(R.color.vb_coral))
        field.editText.requestFocus()
        field.editText.setSelection(field.editText.text?.length ?: 0)
        val scrollView = page.scaffold?.scrollView ?: return
        scrollView.post {
            var targetTop = 0
            var node: View? = field.sectionCard
            while (node != null && node !== page.content) {
                targetTop += node.top
                node = node.parent as? View
            }
            scrollView.smoothScrollTo(0, (targetTop - page.dp(12)).coerceAtLeast(0))
        }
    }

    private fun input(parent: LinearLayout, label: Int, value: String, type: Int, limit: Int): FormField {
        val sectionCard = parent.parent as? View ?: parent
        val labelView = page.label(getString(label), 13f, R.color.vb_ink2, bold = true).apply {
            setPadding(page.dp(16), page.dp(12), page.dp(16), 0)
        }
        val field = EditText(this).apply {
            id = View.generateViewId()
            inputType = type
            textSize = 16f
            setTextColor(page.color(R.color.vb_ink))
            backgroundTintList = ColorStateList.valueOf(page.color(R.color.vb_teal))
            minHeight = page.dp(48)
            filters = arrayOf(InputFilter.LengthFilter(limit))
            if (type and InputType.TYPE_TEXT_FLAG_MULTI_LINE != 0) {
                minLines = 3
                gravity = Gravity.TOP or Gravity.START
            }
            setText(value)
        }
        val errorView = TextView(this).apply {
            textSize = 12f
            setTextColor(page.color(R.color.vb_coral))
            setPadding(page.dp(16), 0, page.dp(16), page.dp(10))
            visibility = View.GONE
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        val formField = FormField(field, errorView, sectionCard)
        field.doAfterTextChanged { clearFieldError(formField) }
        labelView.labelFor = field.id
        parent.addView(labelView)
        parent.addView(field, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(page.dp(16), 0, page.dp(16), page.dp(8))
        })
        parent.addView(errorView, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        return formField
    }

    private fun edit(capture: VitaBridgeDiagnostics.Capture, draft: JSONObject? = null) {
        reset()
        absorbTargetFrom(capture)

        if (capture.fromRecording) {
            val summaryCard = page.section(getString(R.string.vb_diagnostics_recording))
            val durationText = VitaBridgeDiagnostics.formatDuration(capture.durationMs)
            val count = capture.events.length()
            val summarySub = if (count > 0) {
                getString(R.string.vb_diagnostics_summary_with_events, durationText, formatEventCount(count))
            } else {
                getString(R.string.vb_diagnostics_summary_zero_events, durationText)
            }
            if (canRecord()) {
                page.actionRow(
                    summaryCard,
                    title = getString(R.string.vb_diagnostics_summary_title),
                    actionLabel = getString(R.string.vb_diagnostics_rerecord),
                    subtitle = summarySub,
                ) {
                    if (busy) return@actionRow
                    VitaBridgeDialogs.showConfirm(
                        context = this,
                        title = getString(R.string.vb_diagnostics_rerecord),
                        message = getString(R.string.vb_diagnostics_rerecord_confirm),
                        positiveLabel = getString(R.string.vb_diagnostics_rerecord),
                        negativeLabel = getString(R.string.cancel),
                        destructive = true,
                    ) {
                        absorbTargetFrom(VitaBridgeDiagnostics.snapshot(applicationContext))
                        VitaBridgeDiagnostics.clearSession(applicationContext)
                        startPage()
                    }
                }
            } else {
                page.row(
                    summaryCard,
                    title = getString(R.string.vb_diagnostics_summary_title),
                    subtitle = summarySub,
                )
            }
        }

        val device = page.section(getString(R.string.vb_diagnostics_device))
        val draftCategory = draft?.optString("category")?.let(categories::indexOf)
        val isPairingCapture = if (capture.fromRecording) capture.pairing else targetPairing
        var selected = draftCategory?.takeIf { it >= 0 } ?: if (isPairingCapture) 0 else 1
        val choices = categoryLabels.map { VitaBridgeDialogs.ChoiceItem(getString(it)) }
        lateinit var categoryValue: TextView
        categoryValue = page.choiceRow(
            device, getString(R.string.vb_diagnostics_category), getString(categoryLabels[selected]),
        ) {
            VitaBridgeDialogs.showSingleChoice(
                this, getText(R.string.vb_diagnostics_category), choices, selectedIndex = selected,
            ) { index ->
                selected = index
                categoryValue.setText(categoryLabels[index])
            }
        }
        page.divider(device)
        val effectiveModel = draft?.optString("model")?.takeIf { it.isNotBlank() }
            ?: capture.model
            ?: targetModel.orEmpty()
        val effectiveFirmware = (draft?.optString("firmware")?.takeIf { it.isNotBlank() }
            ?: capture.firmware
            ?: targetFirmware)
            ?.trim()
            ?.take(120)
            ?.ifEmpty { "unknown" }
            ?: "unknown"
        val model = input(device, R.string.vb_diagnostics_model, effectiveModel, InputType.TYPE_CLASS_TEXT, 120)
        val problem = page.section(getString(R.string.vb_diagnostics_problem))
        val description = input(problem, R.string.vb_diagnostics_description, draft?.optString("description").orEmpty(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 2000)
        text(getString(R.string.vb_diagnostics_privacy_hint), problem, subtle = true)
        val contactCard = page.section(topMarginDp = 12)
        val email = input(contactCard, R.string.vb_diagnostics_email, draft?.optString("contact_email").orEmpty(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 254)
        val id = draft?.getString("report_id") ?: UUID.randomUUID().toString()
        saveDraft = {
            JSONObject()
                .put("report_id", id)
                .put("model", model.editText.text.toString().trim().take(120))
                .put("firmware", effectiveFirmware)
                .put("app_version", BuildConfig.VERSION_NAME.trim().take(120))
                .put("android_version", Build.VERSION.RELEASE.orEmpty().trim().take(120).ifEmpty { "unknown" })
                .put("category", categories[selected])
                .put("description", description.editText.text.toString().trim())
                .put("contact_email", email.editText.text.toString().trim())
                .put("events", capture.events)
        }
        stickyButton(R.string.vb_diagnostics_preview) {
            clearFieldError(description)
            clearFieldError(email)
            val details = description.editText.text.toString().trim()
            val contact = email.editText.text.toString().trim()
            if (details.isEmpty()) {
                showFieldError(description, R.string.vb_diagnostics_description_required)
                return@stickyButton
            }
            if (contact.isNotEmpty() && !Patterns.EMAIL_ADDRESS.matcher(contact).matches()) {
                showFieldError(email, R.string.vb_diagnostics_email_invalid)
                return@stickyButton
            }
            val report = checkNotNull(saveDraft).invoke()
            if (report.getString("model").isEmpty()) report.put("model", "unknown")
            if (contact.isEmpty()) report.remove("contact_email")
            preview(report.toString(), pending = false) { edit(capture, report) }
        }
    }

    private fun preview(report: String, pending: Boolean, edit: (() -> Unit)? = null) {
        reset()
        if (!pending) previewedDraft = report
        val body = JSONObject(report)
        val summary = page.section(getString(R.string.vb_diagnostics_problem))
        val category = categoryLabels[categories.indexOf(body.getString("category"))]
        page.row(summary, getString(category), subtitle = body.getString("model"))
        page.divider(summary)
        text(body.getString("description"), summary)

        val events = body.getJSONArray("events")
        val diagnostics = page.section(getString(R.string.vb_diagnostics_recording))
        val details = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        val metadata = getString(R.string.vb_diagnostics_preview_metadata,
            body.getString("firmware"), body.getString("app_version"), body.getString("android_version"),
            body.optString("contact_email").ifEmpty { "—" }, body.getString("report_id"))
        text(metadata, details)
        for (index in 0 until events.length()) {
            val event = events.getJSONObject(index)
            page.divider(details)
            page.row(details,
                getString(stageLabels.getValue(event.getString("stage"))),
                subtitle = getString(R.string.vb_diagnostics_event_detail,
                    getString(outcomeLabels.getValue(event.getString("outcome"))), event.getLong("elapsed_ms")))
        }
        lateinit var detailToggle: TextView
        detailToggle = page.choiceRow(
            diagnostics, getString(R.string.vb_diagnostics_report_details), getString(R.string.vb_diagnostics_expand),
            subtitle = formatEventCount(events.length()),
        ) {
            val expanded = details.visibility != View.VISIBLE
            details.visibility = if (expanded) View.VISIBLE else View.GONE
            detailToggle.setText(if (expanded) R.string.vb_diagnostics_collapse else R.string.vb_diagnostics_expand)
        }
        diagnostics.addView(details)
        text(getString(R.string.vb_diagnostics_consent), subtle = true)
        lateinit var send: View
        send = button(if (pending) R.string.vb_diagnostics_retry else R.string.vb_diagnostics_send) {
            send.isEnabled = false
            val progress = ProgressBar(this).apply {
                contentDescription = getString(R.string.vb_diagnostics_sending)
            }
            page.content.addView(progress, page.content.indexOfChild(send), LinearLayout.LayoutParams(page.dp(24), page.dp(24)).apply {
                gravity = Gravity.CENTER_HORIZONTAL
            })
            busy = true
            lifecycleScope.launch {
                try {
                    handleFailure {
                        val id = withContext(Dispatchers.IO) { upload.send(report) }
                        VitaBridgeDiagnostics.clearSession(applicationContext)
                        reset()
                        text(getString(R.string.vb_diagnostics_sent, id))
                        button(R.string.ok) { finish() }
                    }
                } finally {
                    progress.parent?.let { (it as LinearLayout).removeView(progress) }
                    send.isEnabled = true
                    busy = false
                }
            }
        }
        if (edit != null) button(R.string.vb_diagnostics_edit, primary = false, action = edit)
        if (pending) button(R.string.delete, primary = false) {
            VitaBridgeDialogs.showConfirm(
                context = this,
                title = getString(R.string.delete),
                message = getString(R.string.vb_diagnostics_discard),
                positiveLabel = getString(R.string.delete),
                negativeLabel = getString(R.string.cancel),
                destructive = true,
            ) {
                busy = true
                lifecycleScope.launch {
                    try {
                        handleFailure {
                            withContext(Dispatchers.IO) { upload.discard(report) }
                            VitaBridgeDiagnostics.clearSession(applicationContext)
                            startPage()
                        }
                    } finally {
                        busy = false
                    }
                }
            }
        }
    }

    private suspend fun handleFailure(action: suspend () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            VitaBridgeDialogs.showConfirm(
                context = this,
                title = getString(R.string.vb_diagnostics_title),
                message = getString(R.string.vb_diagnostics_failed),
                positiveLabel = getString(R.string.ok),
                negativeLabel = null,
            ) {
                renderInitial(previewedDraft, previewedDraft != null)
            }.apply {
                setCancelable(false)
                setCanceledOnTouchOutside(false)
            }
        }
    }

    companion object {
        const val EXTRA_STOP_AND_EDIT = "stop_and_edit"
        private const val STATE_TARGET_PAIRING = "target_pairing"
        private const val STATE_TARGET_ADDRESS = "target_address"
        private const val STATE_TARGET_MODEL = "target_model"
        private const val STATE_TARGET_FIRMWARE = "target_firmware"

        private val categories = listOf("pairing", "connection", "sync", "feature", "other")
        private val categoryLabels = listOf(R.string.vb_diagnostics_pair, R.string.vb_diagnostics_connection,
            R.string.vb_diagnostics_sync, R.string.vb_diagnostics_feature, R.string.vb_diagnostics_other)
        private val stageLabels = mapOf("scan" to R.string.vb_diagnostics_scan,
            "pair" to R.string.vb_diagnostics_pair, "connection" to R.string.vb_diagnostics_connection,
            "sync" to R.string.vb_diagnostics_sync, "driver" to R.string.vb_diagnostics_driver)
        private val outcomeLabels = mapOf("started" to R.string.vb_diagnostics_event_started,
            "success" to R.string.vb_diagnostics_event_success, "failed" to R.string.vb_diagnostics_event_failed,
            "observed" to R.string.vb_diagnostics_event_observed)

        @JvmStatic
        fun open(context: Context, pairing: Boolean, address: String?, model: String?, firmware: String?) {
            context.startActivity(Intent(context, VitaBridgeDiagnosticsActivity::class.java).apply {
                if (context !is Activity) addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                putExtra("pairing", pairing)
                putExtra("address", address)
                putExtra("model", model)
                putExtra("firmware", firmware)
            })
        }

        @JvmStatic
        @JvmOverloads
        fun intentForActiveSession(context: Context, stopAndEdit: Boolean = false): Intent =
            Intent(context, VitaBridgeDiagnosticsActivity::class.java).apply {
                addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                if (context !is Activity) {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                putExtra(EXTRA_STOP_AND_EDIT, stopAndEdit)
            }

        @JvmStatic
        @JvmOverloads
        fun openActive(context: Context, stopAndEdit: Boolean = false) {
            context.startActivity(intentForActiveSession(context, stopAndEdit))
        }
    }
}
