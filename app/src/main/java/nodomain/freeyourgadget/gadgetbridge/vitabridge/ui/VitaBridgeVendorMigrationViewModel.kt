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

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeImportedHistorySync
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeSecretStore
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ArchiveInsufficientSpaceException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ArchiveInvalidException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ArchiveLimitExceededException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ArchivePasswordRequiredException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ArchiveUnrecognizedVendorException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ArchiveWrongPasswordException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.DuplicateImportException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.EmptyImportException
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.ImportBatchSummary
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.StagedZipFile
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VendorExportDiagnosticBuilder
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VendorExportMigrationEngine
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VendorExportPreview
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VendorExportTempStaging
import nodomain.freeyourgadget.gadgetbridge.vitabridge.migration.VitaBridgeImportedHistoryDb
import org.slf4j.LoggerFactory
import java.io.File

class VitaBridgeVendorMigrationViewModel(
    application: Application
) : AndroidViewModel(application) {

    enum class ErrorKind {
        UNRECOGNIZED_VENDOR,
        INVALID_ARCHIVE,
        LIMIT_EXCEEDED,
        INSUFFICIENT_SPACE,
        EMPTY_IMPORT,
        DUPLICATE_IMPORT,
        GENERIC,
    }

    sealed class UiState {
        data object Idle : UiState()
        data object Staging : UiState()
        data class Previewing(val fileName: String) : UiState()
        data class PasswordRequired(
            val fileName: String,
            val wrongPassword: Boolean,
            val requestId: Long,
        ) : UiState()
        data class PreviewReady(
            val fileName: String,
            val preview: VendorExportPreview,
        ) : UiState()
        data class Importing(val fileName: String) : UiState()
        data class ImportSucceeded(
            val summary: ImportBatchSummary,
            val showCloudBackfillCta: Boolean,
        ) : UiState()
        data class Error(
            val kind: ErrorKind,
            val detailMessage: String? = null,
            val canExportDiagnostic: Boolean = false,
        ) : UiState()
    }

    private val app: Application get() = getApplication()
    private val db: VitaBridgeImportedHistoryDb by lazy { VitaBridgeImportedHistoryDb.getInstance(app) }
    private val tempRoot: File get() = File(app.cacheDir, VendorExportTempStaging.TEMP_DIR_NAME)

    private val _uiState = MutableStateFlow<UiState>(UiState.Idle)
    val uiState: StateFlow<UiState> = _uiState.asStateFlow()

    private val _batches = MutableStateFlow<List<ImportBatchSummary>>(emptyList())
    val batches: StateFlow<List<ImportBatchSummary>> = _batches.asStateFlow()

    @Volatile
    private var stagedZip: StagedZipFile? = null
    private var pendingPassword: CharArray? = null
    private var activeJob: Job? = null
    private var passwordRequestCounter: Long = 0L

    init {
        refreshBatches()
    }

    fun refreshBatches() {
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                runCatching { db.listBatches() }.getOrDefault(emptyList())
            }
            _batches.value = loaded
        }
    }

    fun onArchiveSelected(uri: Uri) {
        val previousJob = activeJob
        val previousStaged = stagedZip
        stagedZip = null
        wipePassword()

        activeJob = viewModelScope.launch {
            previousJob?.cancelAndJoin()
            deleteStagedQuietly(previousStaged)

            _uiState.value = UiState.Staging
            val staged = try {
                withContext(Dispatchers.IO) {
                    VendorExportTempStaging.copyUriToTempZip(app, uri)
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                LOG.warn("Failed staging vendor export archive", t)
                _uiState.value = mapErrorState(t, stagedFile = null)
                return@launch
            }

            stagedZip = staged
            runPreviewInternal(staged)
        }
    }

    /**
     * Takes ownership of [passwordChars] (never converted to String), copies it into memory,
     * wipes the caller's array immediately, and retries dry-run preview.
     */
    fun submitPassword(passwordChars: CharArray) {
        val staged = stagedZip
        if (staged == null || !staged.file.isFile) {
            passwordChars.fill('\u0000')
            wipePassword()
            _uiState.value = UiState.Idle
            return
        }
        val ownedCopy = passwordChars.copyOf()
        passwordChars.fill('\u0000')
        wipePassword()
        pendingPassword = ownedCopy

        val previousJob = activeJob
        activeJob = viewModelScope.launch {
            previousJob?.cancelAndJoin()
            runPreviewInternal(staged)
        }
    }

    fun cancelPasswordPrompt() {
        resetSession()
    }

    fun cancelPreview() {
        resetSession()
    }

    fun resetSession() {
        val previousJob = activeJob
        val previousStaged = stagedZip
        stagedZip = null
        wipePassword()
        _uiState.value = UiState.Idle

        activeJob = viewModelScope.launch {
            previousJob?.cancelAndJoin()
            deleteStagedQuietly(previousStaged)
        }
    }

    fun confirmImport() {
        val ready = _uiState.value as? UiState.PreviewReady ?: return
        val isBlockedDuplicate = ready.preview.alreadyImportedBatchId != null && !ready.preview.existingBatchCanUpgrade
        if (ready.preview.totalRecordCount <= 0 || isBlockedDuplicate) {
            return
        }
        val replaceBatchId = if (ready.preview.existingBatchCanUpgrade) {
            ready.preview.alreadyImportedBatchId
        } else {
            null
        }
        val staged = stagedZip ?: return
        if (!staged.file.isFile) {
            _uiState.value = UiState.Error(ErrorKind.INVALID_ARCHIVE, null, canExportDiagnostic = false)
            return
        }
        val previousJob = activeJob
        activeJob = viewModelScope.launch {
            previousJob?.cancelAndJoin()
            _uiState.value = UiState.Importing(staged.displayName)
            val passwordCopy = pendingPassword?.copyOf()
            var succeeded = false
            try {
                val summary = withContext(Dispatchers.IO) {
                    VendorExportMigrationEngine.import(
                        zipFile = staged.file,
                        fileName = staged.displayName,
                        fileSha256 = staged.sha256,
                        db = db,
                        password = passwordCopy,
                        tempRoot = tempRoot,
                        replaceBatchId = replaceBatchId,
                    )
                }
                succeeded = true
                withContext(NonCancellable) {
                    VitaBridgeImportedHistorySync.invalidateAllCaches(app)
                    val refreshed = withContext(Dispatchers.IO) {
                        runCatching { db.listBatches() }.getOrDefault(emptyList())
                    }
                    _batches.value = refreshed
                    val showCloudCta = isCloudBackfillAvailable()
                    _uiState.value = UiState.ImportSucceeded(
                        summary = summary,
                        showCloudBackfillCta = showCloudCta,
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: ArchiveWrongPasswordException) {
                wipePassword()
                _uiState.value = UiState.PasswordRequired(
                    fileName = staged.displayName,
                    wrongPassword = true,
                    requestId = ++passwordRequestCounter,
                )
            } catch (_: ArchivePasswordRequiredException) {
                wipePassword()
                _uiState.value = UiState.PasswordRequired(
                    fileName = staged.displayName,
                    wrongPassword = false,
                    requestId = ++passwordRequestCounter,
                )
            } catch (t: Throwable) {
                LOG.warn("Vendor export import failed", t)
                _uiState.value = mapErrorState(t, stagedFile = staged.file)
            } finally {
                passwordCopy?.fill('\u0000')
                if (succeeded) {
                    wipePassword()
                    val toDelete = stagedZip
                    stagedZip = null
                    deleteStagedQuietly(toDelete)
                }
            }
        }
    }

    fun deleteBatch(batchId: String, onDone: ((Boolean) -> Unit)? = null) {
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO + NonCancellable) {
                val deleted = runCatching { db.deleteBatch(batchId) }.getOrNull()
                if (deleted != null) {
                    VitaBridgeImportedHistorySync.invalidateAllCaches(app)
                }
                val refreshed = runCatching { db.listBatches() }.getOrDefault(emptyList())
                _batches.value = refreshed
                deleted != null
            }
            onDone?.invoke(removed)
        }
    }

    suspend fun buildDiagnosticJson(): Result<String> {
        val file = stagedZip?.file?.takeIf { it.isFile }
            ?: return Result.failure(IllegalStateException("No staged archive available"))
        val passwordCopy = pendingPassword?.copyOf()
        return try {
            withContext(Dispatchers.IO) {
                runCatching {
                    VendorExportDiagnosticBuilder.build(
                        zipFile = file,
                        password = passwordCopy,
                    ).toJsonString()
                }
            }
        } finally {
            passwordCopy?.fill('\u0000')
        }
    }

    private suspend fun runPreviewInternal(staged: StagedZipFile) {
        _uiState.value = UiState.Previewing(staged.displayName)
        val passwordCopy = pendingPassword?.copyOf()
        try {
            val preview = withContext(Dispatchers.IO) {
                VendorExportMigrationEngine.preview(
                    zipFile = staged.file,
                    fileSha256 = staged.sha256,
                    db = db,
                    password = passwordCopy,
                    tempRoot = tempRoot,
                )
            }
            _uiState.value = UiState.PreviewReady(staged.displayName, preview)
        } catch (cancel: CancellationException) {
            throw cancel
        } catch (_: ArchiveWrongPasswordException) {
            wipePassword()
            _uiState.value = UiState.PasswordRequired(
                fileName = staged.displayName,
                wrongPassword = true,
                requestId = ++passwordRequestCounter,
            )
        } catch (_: ArchivePasswordRequiredException) {
            wipePassword()
            _uiState.value = UiState.PasswordRequired(
                fileName = staged.displayName,
                wrongPassword = false,
                requestId = ++passwordRequestCounter,
            )
        } catch (t: Throwable) {
            LOG.warn("Vendor export preview failed", t)
            _uiState.value = mapErrorState(t, stagedFile = staged.file)
        } finally {
            passwordCopy?.fill('\u0000')
        }
    }

    private fun mapErrorState(t: Throwable, stagedFile: File?): UiState.Error {
        val fileExists = stagedFile?.isFile == true
        return when (t) {
            is ArchiveUnrecognizedVendorException -> UiState.Error(
                kind = ErrorKind.UNRECOGNIZED_VENDOR,
                detailMessage = null,
                canExportDiagnostic = fileExists,
            )
            is ArchiveInvalidException -> UiState.Error(
                kind = ErrorKind.INVALID_ARCHIVE,
                detailMessage = null,
                canExportDiagnostic = fileExists,
            )
            is ArchiveLimitExceededException -> UiState.Error(
                kind = ErrorKind.LIMIT_EXCEEDED,
                detailMessage = null,
                canExportDiagnostic = false,
            )
            is ArchiveInsufficientSpaceException -> UiState.Error(
                kind = ErrorKind.INSUFFICIENT_SPACE,
                detailMessage = null,
                canExportDiagnostic = false,
            )
            is EmptyImportException -> UiState.Error(
                kind = ErrorKind.EMPTY_IMPORT,
                detailMessage = null,
                canExportDiagnostic = fileExists,
            )
            is DuplicateImportException -> UiState.Error(
                kind = ErrorKind.DUPLICATE_IMPORT,
                detailMessage = null,
                canExportDiagnostic = false,
            )
            else -> UiState.Error(
                kind = ErrorKind.GENERIC,
                detailMessage = t.localizedMessage?.takeIf { it.isNotBlank() },
                canExportDiagnostic = fileExists,
            )
        }
    }

    private fun isCloudBackfillAvailable(): Boolean {
        val prefs = VitaBridgePrefs(app)
        if (!prefs.cloudEnabled) return false
        return runCatching { VitaBridgeSecretStore(app).cloudV1Session() }.getOrNull() != null
    }

    private suspend fun deleteStagedQuietly(target: StagedZipFile?) {
        if (target == null) return
        withContext(Dispatchers.IO + NonCancellable) {
            runCatching { target.file.delete() }
        }
    }

    private fun wipePassword() {
        pendingPassword?.fill('\u0000')
        pendingPassword = null
    }

    override fun onCleared() {
        wipePassword()
        val remaining = stagedZip
        stagedZip = null
        val job = activeJob
        activeJob = null
        if (remaining != null) {
            if (job != null && job.isActive) {
                job.invokeOnCompletion {
                    runCatching { remaining.file.delete() }
                }
            } else {
                runCatching { remaining.file.delete() }
            }
        }
        super.onCleared()
    }

    companion object {
        private val LOG = LoggerFactory.getLogger(VitaBridgeVendorMigrationViewModel::class.java)
    }
}
