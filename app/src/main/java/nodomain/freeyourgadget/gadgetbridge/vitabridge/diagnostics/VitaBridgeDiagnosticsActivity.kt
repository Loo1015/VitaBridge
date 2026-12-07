package nodomain.freeyourgadget.gadgetbridge.vitabridge.diagnostics

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.text.InputFilter
import android.text.InputType
import android.util.Patterns
import android.view.View
import android.widget.ArrayAdapter
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast
import androidx.lifecycle.lifecycleScope
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.BuildConfig
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.AbstractGBActivity
import org.json.JSONObject
import java.util.UUID

class VitaBridgeDiagnosticsActivity : AbstractGBActivity() {
    private lateinit var upload: VitaBridgeDiagnosticsUpload
    private val address get() = intent.getStringExtra("address")
    private val pairing get() = intent.getBooleanExtra("pairing", false)
    private lateinit var content: LinearLayout
    private var busy = false
    private var saveDraft: (() -> JSONObject)? = null
    private var previewedDraft: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = getString(R.string.vb_diagnostics_title)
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
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = (24 * resources.displayMetrics.density).toInt()
            setPadding(padding, padding, padding, padding)
        }
        setContentView(ScrollView(this).apply { addView(content) })
    }

    private fun text(value: CharSequence) {
        content.addView(TextView(this).apply {
            text = value
            setTextIsSelectable(true)
        })
    }

    private fun button(label: Int, action: () -> Unit) {
        content.addView(MaterialButton(this).apply {
            setText(label)
            setOnClickListener { if (!busy) action() }
        })
    }

    private fun startPage() {
        reset()
        text(getString(R.string.vb_diagnostics_scope))
        button(R.string.vb_diagnostics_start) {
            VitaBridgeDiagnostics.begin(pairing, address)
            Toast.makeText(this, R.string.vb_diagnostics_started, Toast.LENGTH_LONG).show()
            finish()
        }
        button(R.string.vb_diagnostics_describe) { edit(VitaBridgeDiagnostics.finish(pairing, address)) }
    }

    private fun input(label: Int, value: String, type: Int, limit: Int): EditText {
        val labelView = TextView(this).apply { setText(label) }
        val field = EditText(this).apply {
            id = View.generateViewId()
            inputType = type
            filters = arrayOf(InputFilter.LengthFilter(limit))
            setText(value)
        }
        labelView.labelFor = field.id
        content.addView(labelView)
        content.addView(field)
        return field
    }

    private fun edit(capture: VitaBridgeDiagnostics.Capture, draft: JSONObject? = null) {
        reset()
        val category = Spinner(this)
        content.addView(TextView(this).apply {
            setText(R.string.vb_diagnostics_category)
            category.id = View.generateViewId()
            labelFor = category.id
        })
        category.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item,
            categoryLabels.map { getString(it) })
        val draftCategory = draft?.optString("category")?.let(categories::indexOf)
        category.setSelection(draftCategory?.takeIf { it >= 0 } ?: if (pairing) 0 else 1)
        val model = input(R.string.vb_diagnostics_model, draft?.optString("model")
            ?: capture.model ?: intent.getStringExtra("model").orEmpty(), InputType.TYPE_CLASS_TEXT, 120)
        val description = input(R.string.vb_diagnostics_description, draft?.optString("description").orEmpty(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE, 2000)
        val email = input(R.string.vb_diagnostics_email, draft?.optString("contact_email").orEmpty(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS, 254)
        val id = draft?.getString("report_id") ?: UUID.randomUUID().toString()
        saveDraft = {
            JSONObject()
                .put("report_id", id)
                .put("model", model.text.toString().trim())
                .put("firmware", intent.getStringExtra("firmware")?.takeIf { it.isNotBlank() } ?: "unknown")
                .put("app_version", BuildConfig.VERSION_NAME)
                .put("android_version", Build.VERSION.RELEASE)
                .put("category", categories.getOrElse(category.selectedItemPosition) { "other" })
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
        text(getString(R.string.vb_diagnostics_preview_details,
            body.getString("model"), body.getString("firmware"), body.getString("app_version"),
            body.getString("android_version"), getString(categoryLabels[categories.indexOf(body.getString("category"))]),
            body.getString("description"), body.optString("contact_email").ifEmpty { "—" }, body.getString("report_id")))
        val events = body.getJSONArray("events")
        text(getString(R.string.vb_diagnostics_events))
        if (events.length() == 0) text(getString(R.string.vb_diagnostics_no_events))
        for (index in 0 until events.length()) {
            val event = events.getJSONObject(index)
            text(getString(R.string.vb_diagnostics_event,
                getString(stageLabels.getValue(event.getString("stage"))),
                getString(outcomeLabels.getValue(event.getString("outcome"))),
                event.getLong("elapsed_ms")))
        }
        text(getString(R.string.vb_diagnostics_consent))
        button(if (pending) R.string.vb_diagnostics_retry else R.string.vb_diagnostics_send) {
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
                    busy = false
                }
            }
        }
        if (edit != null) button(R.string.vb_diagnostics_edit, edit)
        if (pending) button(R.string.delete) {
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.vb_diagnostics_discard)
                .setNegativeButton(R.string.cancel, null)
                .setPositiveButton(R.string.delete) { _, _ ->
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
                }.show()
        }
    }

    private suspend fun handleFailure(action: suspend () -> Unit) {
        try {
            action()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            MaterialAlertDialogBuilder(this)
                .setMessage(R.string.vb_diagnostics_failed)
                .setCancelable(false)
                .setPositiveButton(R.string.ok) { _, _ -> renderInitial(previewedDraft, previewedDraft != null) }
                .show()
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
