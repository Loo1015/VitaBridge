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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.ingest

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.content.SharedPreferences
import android.content.UriPermission
import android.net.Uri
import io.mockk.every
import io.mockk.mockk
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.nio.charset.StandardCharsets

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [28], application = Application::class)
class VitaBridgeWorkoutInboxScannerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var prefs: VitaBridgePrefs
    private lateinit var storeContext: Context
    private val sampleTreeUri: Uri = Uri.parse("content://com.android.externalstorage.documents/tree/primary%3AOpenTracks")

    @Before
    fun setUp() {
        val app = RuntimeEnvironment.getApplication()
        val sp: SharedPreferences = app.getSharedPreferences("inbox_scanner_test_${System.nanoTime()}", Context.MODE_PRIVATE)
        sp.edit().clear().commit()
        prefs = VitaBridgePrefs(sp, app)
        val filesDir = tempFolder.newFolder("files")
        storeContext = mockk(relaxed = true) {
            every { this@mockk.filesDir } returns filesDir
            every { applicationContext } returns null
        }
    }

    private fun gpxBytes(name: String, timeShiftMin: Int = 0): ByteArray {
        val minute1 = (10 + timeShiftMin).toString().padStart(2, '0')
        val minute2 = (15 + timeShiftMin).toString().padStart(2, '0')
        return """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx version="1.1" creator="OpenTracks" xmlns="http://www.topografix.com/GPX/1/1">
              <trk>
                <name>$name</name>
                <type>running</type>
                <trkseg>
                  <trkpt lat="31.2304" lon="121.4737"><time>2026-11-28T08:$minute1:00Z</time></trkpt>
                  <trkpt lat="31.2394" lon="121.4737"><time>2026-11-28T08:$minute2:00Z</time></trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent().toByteArray(StandardCharsets.UTF_8)
    }

    @Test
    fun `unconfigured inbox returns NOT_CONFIGURED`() {
        val summary = VitaBridgeWorkoutInboxScanner.scanWithPrefs(
            context = storeContext,
            prefs = prefs,
            collectEntries = { emptyList() },
        )
        assertEquals(ScanStatus.NOT_CONFIGURED, summary.status)
        assertEquals(0, summary.scannedFiles)
    }

    @Test
    fun `incremental fingerprint skips already seen files without reading bytes`() {
        prefs.workoutInboxTreeUri = sampleTreeUri.toString()
        val bytes1 = gpxBytes("Run 1", timeShiftMin = 0)
        val bytes2 = gpxBytes("Run 2", timeShiftMin = 10)
        var readCallsForRun1 = 0
        var readCallsForRun2 = 0

        val firstSummary = VitaBridgeWorkoutInboxScanner.scanWithPrefs(
            context = storeContext,
            prefs = prefs,
            force = true,
            nowMs = 1_000_000L,
            hasReadPermission = { true },
            collectEntries = {
                listOf(
                    VitaBridgeWorkoutInboxScanner.CandidateEntry(
                        name = "run1.gpx",
                        lengthBytes = bytes1.size.toLong(),
                        lastModifiedMs = 100L,
                        readBytes = {
                            readCallsForRun1++
                            bytes1
                        },
                    )
                )
            },
        )
        assertEquals(ScanStatus.OK, firstSummary.status)
        assertEquals(1, firstSummary.scannedFiles)
        assertEquals(1, firstSummary.importedCount)
        assertEquals(1, readCallsForRun1)

        // Second scan later: run1.gpx unchanged (skipped O(1) without reading), run2.gpx is new
        val secondSummary = VitaBridgeWorkoutInboxScanner.scanWithPrefs(
            context = storeContext,
            prefs = prefs,
            force = false,
            throttleMs = 60_000L,
            nowMs = 1_100_000L,
            hasReadPermission = { true },
            collectEntries = {
                listOf(
                    VitaBridgeWorkoutInboxScanner.CandidateEntry(
                        name = "run1.gpx",
                        lengthBytes = bytes1.size.toLong(),
                        lastModifiedMs = 100L,
                        readBytes = {
                            readCallsForRun1++
                            bytes1
                        },
                    ),
                    VitaBridgeWorkoutInboxScanner.CandidateEntry(
                        name = "run2.gpx",
                        lengthBytes = bytes2.size.toLong(),
                        lastModifiedMs = 200L,
                        readBytes = {
                            readCallsForRun2++
                            bytes2
                        },
                    ),
                )
            },
        )
        assertEquals(ScanStatus.OK, secondSummary.status)
        assertEquals(1, secondSummary.scannedFiles)
        assertEquals(1, secondSummary.importedCount)
        assertEquals(1, readCallsForRun1) // NEVER re-read!
        assertEquals(1, readCallsForRun2)
        assertEquals(2, VitaBridgeImportedWorkoutStore.listAll(storeContext).size)
    }

    @Test
    fun `throttle window blocks force=false and allows force=true`() {
        prefs.workoutInboxTreeUri = sampleTreeUri.toString()
        prefs.workoutInboxLastScanMs = 1_000_000L
        var collectorCalls = 0

        val throttled = VitaBridgeWorkoutInboxScanner.scanWithPrefs(
            context = storeContext,
            prefs = prefs,
            force = false,
            throttleMs = 60_000L,
            nowMs = 1_030_000L,
            hasReadPermission = { true },
            collectEntries = {
                collectorCalls++
                emptyList()
            },
        )
        assertEquals(ScanStatus.THROTTLED, throttled.status)
        assertEquals(0, collectorCalls)

        val forced = VitaBridgeWorkoutInboxScanner.scanWithPrefs(
            context = storeContext,
            prefs = prefs,
            force = true,
            throttleMs = 60_000L,
            nowMs = 1_030_000L,
            hasReadPermission = { true },
            collectEntries = {
                collectorCalls++
                emptyList()
            },
        )
        assertEquals(ScanStatus.OK, forced.status)
        assertEquals(1, collectorCalls)
    }

    @Test
    fun `revoked SAF permission returns PERMISSION_REVOKED gracefully without throwing`() {
        val perm = mockk<UriPermission> {
            every { uri } returns sampleTreeUri
            every { isReadPermission } returns false
        }
        val resolver = mockk<ContentResolver> {
            every { persistedUriPermissions } returns listOf(perm)
        }
        val revokedCtx = mockk<Context>(relaxed = true) {
            every { contentResolver } returns resolver
        }

        assertFalse(VitaBridgeWorkoutInboxScanner.hasPersistedReadPermission(revokedCtx, sampleTreeUri))

        prefs.workoutInboxTreeUri = sampleTreeUri.toString()
        val summary = VitaBridgeWorkoutInboxScanner.scanWithPrefs(
            context = revokedCtx,
            prefs = prefs,
            force = true,
            hasReadPermission = { uri -> VitaBridgeWorkoutInboxScanner.hasPersistedReadPermission(revokedCtx, uri) },
            collectEntries = { throw AssertionError("Should not walk tree when permission is revoked") },
        )
        assertEquals(ScanStatus.PERMISSION_REVOKED, summary.status)
    }

    @Test
    fun `skips unsupported or oversized files and caps batch to 50 files per scan`() {
        prefs.workoutInboxTreeUri = sampleTreeUri.toString()
        val sample = gpxBytes("Batch Run")
        val entries = buildList {
            add(
                VitaBridgeWorkoutInboxScanner.CandidateEntry(
                    name = "notes.txt",
                    lengthBytes = 128L,
                    lastModifiedMs = 1L,
                    readBytes = { "hello".toByteArray() },
                )
            )
            add(
                VitaBridgeWorkoutInboxScanner.CandidateEntry(
                    name = "giant.gpx",
                    lengthBytes = VitaBridgeImportedWorkoutStore.MAX_FILE_BYTES + 1L,
                    lastModifiedMs = 2L,
                    readBytes = { sample },
                )
            )
            repeat(60) { idx ->
                add(
                    VitaBridgeWorkoutInboxScanner.CandidateEntry(
                        name = "run_$idx.gpx",
                        lengthBytes = sample.size.toLong(),
                        lastModifiedMs = 1000L + idx,
                        readBytes = { gpxBytes("Batch Run $idx", timeShiftMin = idx % 40) },
                    )
                )
            }
        }

        val summary = VitaBridgeWorkoutInboxScanner.scanWithPrefs(
            context = storeContext,
            prefs = prefs,
            force = true,
            hasReadPermission = { true },
            collectEntries = { entries },
            importer = { _, bytes, name ->
                ImportResult.Imported(
                    ImportedWorkoutRecord(
                        id = "import_$name",
                        sha256 = name,
                        fileName = name,
                        format = "gpx",
                        trackFileName = name,
                        sourceLabel = "OpenTracks",
                        title = name,
                        category = nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory.RUNNING,
                        startTimeMs = 1_000L,
                        endTimeMs = 2_000L,
                        importedAtMs = 3_000L,
                    )
                )
            },
        )
        assertEquals(ScanStatus.OK, summary.status)
        assertEquals(VitaBridgeWorkoutInboxScanner.MAX_FILES_PER_SCAN, summary.scannedFiles)
        assertEquals(VitaBridgeWorkoutInboxScanner.MAX_FILES_PER_SCAN, summary.importedCount)
    }

    @Test
    fun `seen fingerprints preference set stays capped at max size`() {
        val hugeSet = (1..1250).map { "file_$it.gpx|100|$it" }.toSet()
        prefs.workoutInboxSeenFingerprints = hugeSet
        assertTrue(prefs.workoutInboxSeenFingerprints.size <= VitaBridgePrefs.MAX_INBOX_SEEN_FINGERPRINTS)
    }
}
