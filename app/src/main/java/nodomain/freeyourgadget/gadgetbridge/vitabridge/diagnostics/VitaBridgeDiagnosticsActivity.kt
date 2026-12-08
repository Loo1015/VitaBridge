package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.util.Patterns
import android.view.View
import android.content.res.ColorStateList
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeDialogs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.ui.VitaBridgeSettingsPage
import org.json.JSONObject
import java.util.UUID

class VitaBridgeDiagnosticsActivity : AbstractGBActivity() {
    private lateinit var upload: VitaBridgeDiagnosticsUpload
    private val address get() = intent.getStringExtra("address")
    private val pairing get() = intent.getBooleanExtra("pairing", false)
    private lateinit var page: VitaBridgeSettingsPage
    private var busy = false
    private var saveDraft: (() -> JSONObject)? = null
    private var previewedDraft: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        page = VitaBridgeSettingsPage(this, getString(R.string.vb_diagnostics_title), avoidKeyboard = true)
        upload = VitaBridgeDiagnosticsUpload(applicationContext)
        renderInitial(savedInstanceState?.getString("draft"), savedInstanceState?.getBoolean("preview") == true)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("draft", previewedDraft ?: saveDraft?.invoke()?.toString())
        outState.putBoolean("preview", previewedDraft != null)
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
                        val capture = VitaBridgeDiagnostics.Capture(draft.getJSONArray("events"), null)
                        if (wasPreview) preview(savedDraft, pending = false) { edit(capture, draft) }
                        else edit(capture, draft)
                    }
                    VitaBridgeDiagnostics.current(pairing, address) -> edit(VitaBridgeDiagnostics.finish(pairing, address))
                    else -> startPage()
                }
            }
        }
    }

    private fun reset() {
        previewedDraft = null
        saveDraft = null
        page.content.removeAllViews()
        (page.content.parent as? View)?.scrollTo(0, 0)
    }

    private fun text(value: CharSequence, parent: LinearLayout = page.content, subtle: Boolean = false) {
        parent.addView(page.label(value.toString(), 14f, if (subtle) R.color.vb_ink2 else R.color.vb_ink).apply {
            val inset = page.dp(16)
            setPadding(inset, page.dp(12), inset, page.dp(12))
            setLineSpacing(page.dp(3).toFloat(), 1f)
        })
    }

    private fun button(label: Int, primary: Boolean = true, action: () -> Unit): View {
        return page.pill(getString(label), primary) { if (!busy) action() }.also {
            page.content.addView(it, LinearLayout.LayoutParams(-1, -2).apply {
                topMargin = page.dp(if (primary) 16 else 8)
            })
        }
    }

    private fun startPage() {
        reset()
        text(getString(R.string.vb_diagnostics_scope), page.section(getString(R.string.vb_diagnostics_recording)))
        button(R.string.vb_diagnostics_start) {
            VitaBridgeDiagnostics.begin(pairing, address)
            Toast.makeText(this, R.string.vb_diagnostics_started, Toast.LENGTH_LONG).show()
            finish()
        }
        button(R.string.vb_diagnostics_describe, primary = false) { edit(VitaBridgeDiagnostics.finish(pairing, address)) }
    }

    private fun input(parent: LinearLayout, label: Int, value: String, type: Int, limit: Int): EditText {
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
                gravity = android.view.Gravity.TOP or android.view.Gravity.START
            }
            setText(value)
        }
        labelView.labelFor = field.id
        parent.addView(labelView)
        parent.addView(field, LinearLayout.LayoutParams(-1, -2).apply {
            setMargins(page.dp(16), 0, page.dp(16), page.dp(12))
        })
        return field
    }

    private fun edit(capture: VitaBridgeDiagnostics.Capture, draft: JSONObject? = null) {
        reset()
        val device = page.section(getString(R.string.vb_diagnostics_device))
        val draftCategory = draft?.optString("category")?.let(categories::indexOf)
        var selected = draftCategory?.takeIf { it >= 0 } ?: if (pairing) 0 else 1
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
        val model = input(device, R.string.vb_diagnostics_model, draft?.optString("model")
            ?: capture.model ?: intent.getStringExtra("model").orEmpty(), InputType.TYPE_CLASS_TEXT, 120)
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
                .put("model", model.text.toString().trim())
                .put("firmware", intent.getStringExtra("firmware")?.takeIf { it.isNotBlank() } ?: "unknown")
                .put("app_version", BuildConfig.VERSION_NAME)
                .put("android_version", Build.VERSION.RELEASE)
                .put("category", categories[selected])
                .put("description", description.text.toString().trim())
                .put("contact_email", email.text.toString().trim())
                .put("events", capture.events)
        }
        button(R.string.vb_diagnostics_preview) {
            val details = description.text.toString().trim()
            val contact = email.text.toString().trim()
            if (details.isEmpty()) {
                description.error = getString(R.string.vb_diagnostics_description_required)
                return@button
            }
            if (contact.isNotEmpty() && !Patterns.EMAIL_ADDRESS.matcher(contact).matches()) {
                email.error = getString(R.string.vb_diagnostics_email_invalid)
                return@button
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
            subtitle = resources.getQuantityString(R.plurals.vb_diagnostics_event_count, events.length(), events.length()),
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
                gravity = android.view.Gravity.CENTER_HORIZONTAL
            })
            busy = true
            lifecycleScope.launch {
                try {
                    handleFailure {
                        val id = withContext(Dispatchers.IO) { upload.send(report) }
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
            context.startActivity(Intent(context, VitaBridgeDiagnosticsActivity::class.java)
                .putExtra("pairing", pairing)
                .putExtra("address", address)
                .putExtra("model", model)
                .putExtra("firmware", firmware))
        }
    }
}
