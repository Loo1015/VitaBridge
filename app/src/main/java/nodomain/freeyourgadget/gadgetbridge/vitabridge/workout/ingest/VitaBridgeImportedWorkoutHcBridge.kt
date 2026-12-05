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

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Length
import androidx.preference.PreferenceManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import nodomain.freeyourgadget.gadgetbridge.GBApplication
import nodomain.freeyourgadget.gadgetbridge.util.GBPrefs
import nodomain.freeyourgadget.gadgetbridge.util.healthconnect.HealthConnectClientProvider
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.track.TrackSample
import org.slf4j.LoggerFactory
import java.time.Instant
import java.time.ZoneId

/**
 * Best-effort, idempotent Health Connect writeback for locally imported GPX/FIT workouts.
 * Never blocks or fails local import if Health Connect is unavailable, disabled, or lacks permission.
 */
object VitaBridgeImportedWorkoutHcBridge {
    private val LOG = LoggerFactory.getLogger(VitaBridgeImportedWorkoutHcBridge::class.java)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private const val MAX_HC_ROUTE_POINTS = 1500

    fun writeBackAsync(
        context: Context,
        record: ImportedWorkoutRecord,
        samples: List<TrackSample>,
    ) {
        if (GBApplication.appOrNull() == null) return
        val appCtx = context.applicationContext ?: return
        scope.launch {
            writeBackBestEffort(appCtx, record, samples)
        }
    }

    internal suspend fun writeBackBestEffort(
        context: Context,
        record: ImportedWorkoutRecord,
        samples: List<TrackSample>,
    ): Boolean {
        return try {
            val prefs = PreferenceManager.getDefaultSharedPreferences(context)
            if (!prefs.getBoolean(GBPrefs.HEALTH_CONNECT_ENABLED, false)) {
                return false
            }
            val client = HealthConnectClientProvider.healthConnectInit(context) ?: return false
            writeBackWithClient(client, record, samples)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            LOG.debug("Skipping Health Connect writeback for {}: {}", record.id, e.message)
            false
        }
    }

    internal suspend fun writeBackWithClient(
        client: HealthConnectClient,
        record: ImportedWorkoutRecord,
        samples: List<TrackSample>,
    ): Boolean {
        return try {
            val granted = client.permissionController.getGrantedPermissions()
            if (HealthPermission.getWritePermission(ExerciseSessionRecord::class) !in granted) {
                return false
            }

            val startInstant = Instant.ofEpochMilli(record.startTimeMs)
            val endInstant = Instant.ofEpochMilli(record.endTimeMs)
            if (!endInstant.isAfter(startInstant)) return false

            val zoneRules = ZoneId.systemDefault().rules
            val canWriteRoute = HealthPermission.PERMISSION_WRITE_EXERCISE_ROUTE in granted
            val route = if (canWriteRoute) {
                buildSanitizedRoute(samples, startInstant, endInstant)
            } else {
                null
            }

            val clientRecordId = deterministicClientRecordId(record.sha256)
            val session = ExerciseSessionRecord(
                startTime = startInstant,
                startZoneOffset = zoneRules.getOffset(startInstant),
                endTime = endInstant,
                endZoneOffset = zoneRules.getOffset(endInstant),
                exerciseType = mapCategoryToHcExerciseType(record.category),
                title = record.title,
                exerciseRoute = route,
                metadata = Metadata.manualEntry(
                    clientRecordId = clientRecordId,
                    clientRecordVersion = record.importedAtMs.coerceAtLeast(1L),
                ),
            )
            client.insertRecords(listOf(session))
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            LOG.warn("Best-effort HC writeback failed for {}", record.id, e)
            false
        }
    }

    internal fun deterministicClientRecordId(sha256: String): String =
        "vb_import_${sha256.take(16)}"

    internal fun buildSanitizedRoute(
        samples: List<TrackSample>,
        startInstant: Instant,
        endInstant: Instant,
    ): ExerciseRoute? {
        if (samples.size < 2) return null
        val filtered = samples
            .asSequence()
            .filter { s ->
                val ts = s.timestampMs ?: return@filter false
                val lat = s.lat
                val lon = s.lon
                lat.isFinite() && lon.isFinite() &&
                    lat in -90.0..90.0 && lon in -180.0..180.0 &&
                    !(lat == 0.0 && lon == 0.0) &&
                    ts in startInstant.toEpochMilli()..endInstant.toEpochMilli()
            }
            .sortedBy { it.timestampMs }
            .toList()

        if (filtered.size < 2) return null

        val decimated = if (filtered.size > MAX_HC_ROUTE_POINTS) {
            val step = (filtered.size - 1).toDouble() / (MAX_HC_ROUTE_POINTS - 1).toDouble()
            (0 until MAX_HC_ROUTE_POINTS).map { idx ->
                val src = if (idx == MAX_HC_ROUTE_POINTS - 1) filtered.lastIndex else (idx * step).toInt()
                filtered[src.coerceIn(0, filtered.lastIndex)]
            }
        } else {
            filtered
        }

        val seenInstants = HashSet<Instant>(decimated.size)
        val locations = ArrayList<ExerciseRoute.Location>(decimated.size)
        for (sample in decimated) {
            val instant = Instant.ofEpochMilli(sample.timestampMs ?: continue)
            if (!seenInstants.add(instant)) continue
            val altitude = sample.elevationMeters?.takeIf { it.isFinite() }?.let { Length.meters(it) }
            locations.add(
                ExerciseRoute.Location(
                    time = instant,
                    latitude = sample.lat,
                    longitude = sample.lon,
                    altitude = altitude,
                )
            )
        }
        if (locations.size < 2) return null
        return runCatching { ExerciseRoute(locations) }.getOrNull()
    }

    private fun mapCategoryToHcExerciseType(category: WorkoutCategory): Int = when (category) {
        WorkoutCategory.RUNNING -> ExerciseSessionRecord.EXERCISE_TYPE_RUNNING
        WorkoutCategory.WALKING -> ExerciseSessionRecord.EXERCISE_TYPE_WALKING
        WorkoutCategory.CYCLING -> ExerciseSessionRecord.EXERCISE_TYPE_BIKING
        WorkoutCategory.SWIMMING -> ExerciseSessionRecord.EXERCISE_TYPE_SWIMMING_OPEN_WATER
        WorkoutCategory.STRENGTH -> ExerciseSessionRecord.EXERCISE_TYPE_STRENGTH_TRAINING
        WorkoutCategory.OTHER -> ExerciseSessionRecord.EXERCISE_TYPE_OTHER_WORKOUT
    }
}
