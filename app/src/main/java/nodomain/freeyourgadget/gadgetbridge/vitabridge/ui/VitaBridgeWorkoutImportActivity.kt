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

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import androidx.lifecycle.lifecycleScope
import com.google.android.material.progressindicator.LinearProgressIndicator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.activities.ActivityTheme
import nodomain.freeyourgadget.gadgetbridge.util.AndroidUtils
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.ImportResult
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.ImportedWorkoutRecord
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.VitaBridgeImportedWorkoutStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest.VitaBridgeWorkoutInboxScanner
import org.slf4j.LoggerFactory

/**
 * Lightweight Direction A receiver for Android system Share (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`)
 * and Open-With (`ACTION_VIEW`) intents carrying `.gpx` or `.fit` track files.
 */
class VitaBridgeWorkoutImportActivity : AppCompatActivity() {

    private data class ImportOutcome(
        val imported: List<ImportedWorkoutRecord> = emptyList(),
        val duplicateCount: Int = 0,
        val invalidCount: Int = 0,
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        ActivityTheme.apply(this, true)
        AndroidUtils.setLanguage(this, GBApplication.getLanguage())
        super.onCreate(savedInstanceState)

        val scaffold = VitaBridgePageScaffold.attach(
            activity = this,
            title = getString(R.string.vb_import_activity_title),
        )
        val dp = { v: Int -> VitaBridgeUiMode.dp(this, v) }
        val (card, body) = VitaBridgeSurfaces.cardContainer(this, VitaBridgeSurfaces.Level.SURFACE)
        body.setPadding(dp(16), dp(16), dp(16), dp(16))
        body.addView(
            LinearProgressIndicator(this).apply {
                isIndeterminate = true
                setIndicatorColor(ContextCompat.getColor(this@VitaBridgeWorkoutImportActivity, R.color.vb_teal))
                trackColor = ContextCompat.getColor(this@VitaBridgeWorkoutImportActivity, R.color.vb_teal_tint)
                trackThickness = dp(3)
                layoutParams = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
                    bottomMargin = dp(12)
                }
            }
        )
        body.addView(
            TextView(this).apply {
                text = getString(R.string.vb_import_progress_reading)
                textSize = 13f
                setTextColor(ContextCompat.getColor(this@VitaBridgeWorkoutImportActivity, R.color.vb_ink2))
            }
        )
        scaffold.content.addView(card)

        val uris = extractUris(intent)
        if (uris.isEmpty()) {
            Toast.makeText(this, getString(R.string.vb_import_toast_none), Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        lifecycleScope.launch {
            val outcome = withContext(Dispatchers.IO) {
                importUris(uris)
            }
            if (isFinishing || isDestroyed) return@launch
            showOutcomeToast(outcome)
            if (outcome.imported.size == 1) {
                val record = outcome.imported.single()
                val unified = VitaBridgeImportedWorkoutStore.toUnifiedWorkout(this@VitaBridgeWorkoutImportActivity, record)
                startActivity(VitaBridgeWorkoutDetailActivity.createIntent(this@VitaBridgeWorkoutImportActivity, unified))
            }
            finish()
        }
    }

    private fun extractUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        val collected = LinkedHashSet<Uri>()
        when (intent.action) {
            Intent.ACTION_VIEW -> {
                intent.data?.let { collected.add(it) }
            }
            Intent.ACTION_SEND -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.let { collected.add(it) }
                intent.data?.let { collected.add(it) }
            }
            Intent.ACTION_SEND_MULTIPLE -> {
                IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.forEach { collected.add(it) }
            }
        }
        if (collected.isEmpty()) {
            intent.clipData?.let { clip ->
                for (i in 0 until clip.itemCount) {
                    clip.getItemAt(i)?.uri?.let { collected.add(it) }
                }
            }
        }
        return collected.toList()
    }

    private fun importUris(uris: List<Uri>): ImportOutcome {
        val imported = mutableListOf<ImportedWorkoutRecord>()
        var duplicates = 0
        var invalid = 0

        for (uri in uris) {
            try {
                val fileName = resolveDisplayName(uri) ?: "workout"
                val bytes = contentResolver.openInputStream(uri)?.use { stream ->
                    VitaBridgeWorkoutInboxScanner.readBoundedBytes(stream, VitaBridgeImportedWorkoutStore.MAX_FILE_BYTES)
                }
                if (bytes == null || bytes.isEmpty()) {
                    invalid++
                    continue
                }
                when (val result = VitaBridgeImportedWorkoutStore.importBytes(applicationContext, bytes, fileName)) {
                    is ImportResult.Imported -> imported.add(result.record)
                    is ImportResult.Duplicate -> duplicates++
                    is ImportResult.Invalid -> invalid++
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Throwable) {
                LOG.warn("Failed reading shared workout URI {}", uri, e)
                invalid++
            }
        }
        return ImportOutcome(imported = imported, duplicateCount = duplicates, invalidCount = invalid)
    }

    private fun resolveDisplayName(uri: Uri): String? {
        runCatching {
            contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) {
                        val name = cursor.getString(idx)
                        if (!name.isNullOrBlank()) return name
                    }
                }
            }
        }
        return uri.lastPathSegment?.substringAfterLast('/')?.takeIf { it.isNotBlank() }
    }

    private fun showOutcomeToast(outcome: ImportOutcome) {
        val msg = when {
            outcome.imported.size == 1 && outcome.duplicateCount == 0 && outcome.invalidCount == 0 ->
                getString(R.string.vb_import_toast_imported_one, outcome.imported.single().title)
            outcome.imported.isNotEmpty() && outcome.duplicateCount == 0 && outcome.invalidCount == 0 ->
                getString(R.string.vb_import_toast_imported_many, outcome.imported.size)
            outcome.imported.isEmpty() && outcome.duplicateCount > 0 && outcome.invalidCount == 0 ->
                getString(R.string.vb_import_toast_duplicate_only, outcome.duplicateCount)
            outcome.imported.isEmpty() && outcome.duplicateCount == 0 && outcome.invalidCount > 0 ->
                getString(R.string.vb_import_toast_invalid_only, outcome.invalidCount)
            else ->
                getString(R.string.vb_import_toast_summary, outcome.imported.size, outcome.duplicateCount, outcome.invalidCount)
        }
        Toast.makeText(this, msg, Toast.LENGTH_LONG).show()
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeWorkoutImportActivity::class.java)
    }
}
