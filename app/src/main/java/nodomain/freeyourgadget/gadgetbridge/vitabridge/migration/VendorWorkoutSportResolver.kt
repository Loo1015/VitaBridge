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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.migration

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.devices.xiaomi.XiaomiWorkoutType
import nodomain.freeyourgadget.gadgetbridge.model.ActivityKind
import nodomain.freeyourgadget.gadgetbridge.service.devices.huawei.HuaweiWorkoutGbParser
import nodomain.freeyourgadget.gadgetbridge.vitabridge.VitaBridgeWorkoutAssembler
import nodomain.freeyourgadget.gadgetbridge.vitabridge.WorkoutCategory
import java.util.Locale

/**
 * Brand-neutral mapper normalizing vendor export sport identifiers (Mi Fitness, Zepp Life,
 * Huawei / Honor Health) into VitaBridge [WorkoutCategory] and language-neutral [ActivityKind]
 * keys so UI titles automatically follow the active app locale.
 */
object VendorWorkoutSportResolver {

    data class ResolvedSport(
        val category: WorkoutCategory,
        val sportTypeKey: String?
    )

    private val ACTIVITY_KIND_BY_LOWER_NAME: Map<String, ActivityKind> by lazy {
        ActivityKind.values().associateBy { it.name.lowercase(Locale.ROOT) }
    }

    private val TEXT_ALIASES: Map<String, ActivityKind> = mapOf(
        // Running
        "outdoor_running" to ActivityKind.OUTDOOR_RUNNING,
        "outdoor_run" to ActivityKind.OUTDOOR_RUNNING,
        "run" to ActivityKind.OUTDOOR_RUNNING,
        "running" to ActivityKind.OUTDOOR_RUNNING,
        "jogging" to ActivityKind.OUTDOOR_RUNNING,
        "marathon" to ActivityKind.OUTDOOR_RUNNING,
        "indoor_running" to ActivityKind.INDOOR_RUNNING,
        "indoor_run" to ActivityKind.INDOOR_RUNNING,
        "treadmill" to ActivityKind.TREADMILL,
        "treadmill_running" to ActivityKind.TREADMILL,
        "trail_running" to ActivityKind.TRAIL_RUN,
        "trail_run" to ActivityKind.TRAIL_RUN,
        "cross_country_running" to ActivityKind.TRAIL_RUN,
        // Walking / Hiking
        "outdoor_walking" to ActivityKind.OUTDOOR_WALKING,
        "outdoor_walk" to ActivityKind.OUTDOOR_WALKING,
        "walking" to ActivityKind.WALKING,
        "walk" to ActivityKind.WALKING,
        "brisk_walking" to ActivityKind.WALKING,
        "indoor_walking" to ActivityKind.INDOOR_WALKING,
        "indoor_walk" to ActivityKind.INDOOR_WALKING,
        "hiking" to ActivityKind.HIKING,
        "hike" to ActivityKind.HIKING,
        "outdoor_hiking" to ActivityKind.HIKING,
        "mountain_hike" to ActivityKind.MOUNTAIN_HIKE,
        "mountaineering" to ActivityKind.MOUNTAIN_HIKE,
        "climbing" to ActivityKind.CLIMBING,
        "mountain_climbing" to ActivityKind.MOUNTAIN_HIKE,
        "trekking" to ActivityKind.TREKKING,
        // Cycling
        "outdoor_riding" to ActivityKind.OUTDOOR_CYCLING,
        "outdoor_cycling" to ActivityKind.OUTDOOR_CYCLING,
        "outdoor_biking" to ActivityKind.OUTDOOR_CYCLING,
        "outdoor_bike" to ActivityKind.OUTDOOR_CYCLING,
        "cycling" to ActivityKind.OUTDOOR_CYCLING,
        "riding" to ActivityKind.OUTDOOR_CYCLING,
        "biking" to ActivityKind.OUTDOOR_CYCLING,
        "bike" to ActivityKind.OUTDOOR_CYCLING,
        "road_cycling" to ActivityKind.OUTDOOR_CYCLING,
        "mountain_biking" to ActivityKind.OUTDOOR_CYCLING,
        "indoor_riding" to ActivityKind.INDOOR_CYCLING,
        "indoor_cycling" to ActivityKind.INDOOR_CYCLING,
        "indoor_biking" to ActivityKind.INDOOR_CYCLING,
        "indoor_bike" to ActivityKind.INDOOR_CYCLING,
        "stationary_bike" to ActivityKind.INDOOR_CYCLING,
        "spinning" to ActivityKind.SPINNING,
        // Swimming
        "pool_swimming" to ActivityKind.POOL_SWIM,
        "pool_swim" to ActivityKind.POOL_SWIM,
        "indoor_swimming" to ActivityKind.POOL_SWIM,
        "swimming" to ActivityKind.SWIMMING,
        "swim" to ActivityKind.SWIMMING,
        "open_water_swimming" to ActivityKind.SWIMMING_OPENWATER,
        "open_water_swim" to ActivityKind.SWIMMING_OPENWATER,
        "outdoor_swimming" to ActivityKind.SWIMMING_OPENWATER,
        // Strength / HIIT / Core
        "strength_training" to ActivityKind.STRENGTH_TRAINING,
        "strength" to ActivityKind.STRENGTH_TRAINING,
        "weight_training" to ActivityKind.STRENGTH_TRAINING,
        "weightlifting" to ActivityKind.WEIGHTLIFTING,
        "dumbbell" to ActivityKind.DUMBBELL,
        "dumbbell_training" to ActivityKind.DUMBBELL,
        "barbell" to ActivityKind.BARBELL,
        "barbell_training" to ActivityKind.BARBELL,
        "core_training" to ActivityKind.CORE_TRAINING,
        "hiit" to ActivityKind.HIIT,
        "high_intensity_interval_training" to ActivityKind.HIIT,
        "crossfit" to ActivityKind.CROSSFIT,
        "cross_training" to ActivityKind.CROSS_TRAINING,
        "functional_training" to ActivityKind.FUNCTIONAL_TRAINING,
        "physical_training" to ActivityKind.PHYSICAL_TRAINING,
        "upper_body" to ActivityKind.UPPER_BODY,
        "lower_body" to ActivityKind.LOWER_BODY,
        "abs" to ActivityKind.ABS,
        "back" to ActivityKind.BACK,
        "deadlift" to ActivityKind.DEADLIFT,
        "burpee" to ActivityKind.BURPEE,
        "sit_ups" to ActivityKind.SIT_UPS,
        // Common Other Sports
        "free_training" to ActivityKind.FREE_TRAINING,
        "freestyle" to ActivityKind.FREE_TRAINING,
        "indoor_fitness" to ActivityKind.INDOOR_FITNESS,
        "yoga" to ActivityKind.YOGA,
        "pilates" to ActivityKind.PILATES,
        "stretching" to ActivityKind.STRETCHING,
        "elliptical" to ActivityKind.ELLIPTICAL_TRAINER,
        "elliptical_trainer" to ActivityKind.ELLIPTICAL_TRAINER,
        "rowing" to ActivityKind.ROWING_MACHINE,
        "rowing_machine" to ActivityKind.ROWING_MACHINE,
        "rower" to ActivityKind.ROWING_MACHINE,
        "rope_skipping" to ActivityKind.JUMP_ROPING,
        "jump_rope" to ActivityKind.JUMP_ROPING,
        "jump_roping" to ActivityKind.JUMP_ROPING,
        "skipping" to ActivityKind.JUMP_ROPING,
        "badminton" to ActivityKind.BADMINTON,
        "basketball" to ActivityKind.BASKETBALL,
        "football" to ActivityKind.SOCCER,
        "soccer" to ActivityKind.SOCCER,
        "tennis" to ActivityKind.TENNIS,
        "table_tennis" to ActivityKind.TABLE_TENNIS,
        "ping_pong" to ActivityKind.PINGPONG,
        "pingpong" to ActivityKind.PINGPONG,
        "volleyball" to ActivityKind.VOLLEYBALL,
        "boxing" to ActivityKind.BOXING,
        "kickboxing" to ActivityKind.KICKBOXING,
        "aerobics" to ActivityKind.AEROBICS,
        "dance" to ActivityKind.DANCE,
        "dancing" to ActivityKind.DANCE,
        "skiing" to ActivityKind.SKIING,
        "snowboarding" to ActivityKind.SNOWBOARDING,
        "ice_skating" to ActivityKind.ICE_SKATING,
        "skating" to ActivityKind.ICE_SKATING,
        "roller_skating" to ActivityKind.ROLLER_SKATING,
        "rock_climbing" to ActivityKind.ROCK_CLIMBING,
        "stair_climber" to ActivityKind.STAIR_CLIMBER,
        "stepper" to ActivityKind.STEPPER,
        "golf" to ActivityKind.GOLF,
        "triathlon" to ActivityKind.TRIATHLON,
        "padel" to ActivityKind.PADEL,
        "squash" to ActivityKind.SQUASH,
        "kayaking" to ActivityKind.KAYAKING,
        "paddleboarding" to ActivityKind.STAND_UP_PADDLEBOARDING,
    )

    private val GENERIC_TEXT_TOKENS = setOf(
        "sport",
        "sports",
        "workout",
        "exercise",
        "other",
        "unknown",
        "activity",
        "fitness",
        "sport_record"
    )

    fun mapCategory(kind: ActivityKind): WorkoutCategory {
        val name = kind.name
        return when {
            name.contains("STRENGTH") ||
                name.contains("WEIGHT") ||
                name.contains("GYM") ||
                name.contains("CORE") ||
                name.contains("CALISTHENICS") ||
                name == "HIIT" ||
                name.contains("CROSSFIT") ||
                name.contains("CROSS_TRAINING") ||
                name.contains("FUNCTIONAL_TRAINING") ||
                name.contains("PHYSICAL_TRAINING") ||
                name.contains("DUMBBELL") ||
                name.contains("BARBELL") ||
                name.contains("DEADLIFT") ||
                name.contains("BURPEE") ||
                name.contains("SIT_UPS") ||
                name.contains("UPPER_BODY") ||
                name.contains("LOWER_BODY") ||
                name == "ABS" ||
                name == "BACK" ||
                name.contains("HORIZONTAL_BAR") ||
                name.contains("PARALLEL_BARS") ||
                name.contains("BATTLE_ROPE") -> WorkoutCategory.STRENGTH

            name.contains("RUN") ||
                name.contains("TREADMILL") ||
                name.contains("TRAIL") -> WorkoutCategory.RUNNING

            name.contains("CYCL") ||
                name.contains("BIKE") ||
                name.contains("SPIN") ||
                name == "BMX" -> WorkoutCategory.CYCLING

            name.contains("WALK") ||
                name.contains("HIKE") ||
                name.contains("TREK") ||
                name == "CLIMBING" -> WorkoutCategory.WALKING

            name.contains("SWIM") -> WorkoutCategory.SWIMMING

            else -> WorkoutCategory.OTHER
        }
    }

    fun resolveActivityKind(kind: ActivityKind): ResolvedSport {
        if (kind == ActivityKind.UNKNOWN || kind == ActivityKind.NOT_MEASURED || kind == ActivityKind.ACTIVITY) {
            return ResolvedSport(WorkoutCategory.OTHER, null)
        }
        return ResolvedSport(mapCategory(kind), kind.name.lowercase(Locale.ROOT))
    }

    fun resolveMiFitness(
        key: String?,
        category: String?,
        sportTypeCode: Int?,
        sportTypeStr: String?
    ): ResolvedSport {
        // 1. Prefer explicit text key or string sport_type when recognized.
        for (raw in arrayOf(key, sportTypeStr)) {
            resolveTextKnownOrNull(raw)?.let { return it }
        }
        // 2. Numeric Xiaomi workout code (device/cloud enum).
        if (sportTypeCode != null && sportTypeCode > 0) {
            val kind = XiaomiWorkoutType.fromCode(sportTypeCode)
            if (kind != ActivityKind.UNKNOWN) {
                return resolveActivityKind(kind)
            }
        }
        // 3. Category column fallback.
        resolveTextKnownOrNull(category)?.let { return it }

        // 4. Preserve unrecognized non-generic key (e.g. "pickleball") with keyword category hint.
        val cleanedKey = normalizeToken(key) ?: normalizeToken(sportTypeStr) ?: normalizeToken(category)
        if (cleanedKey != null && cleanedKey !in GENERIC_TEXT_TOKENS && cleanedKey.any { it.isLetter() }) {
            return ResolvedSport(inferCategoryFromKeywords(cleanedKey), cleanedKey)
        }
        return ResolvedSport(WorkoutCategory.OTHER, null)
    }

    fun resolveZeppLife(rawType: String?): ResolvedSport {
        val trimmed = rawType?.trim().orEmpty()
        if (trimmed.isEmpty()) return ResolvedSport(WorkoutCategory.OTHER, null)
        trimmed.toIntOrNull()?.let { code ->
            val kind = when (code) {
                1 -> ActivityKind.OUTDOOR_RUNNING
                2 -> ActivityKind.TREADMILL
                3 -> ActivityKind.WALKING
                4 -> ActivityKind.OUTDOOR_CYCLING
                5 -> ActivityKind.FREE_TRAINING
                6 -> ActivityKind.WALKING
                7 -> ActivityKind.TRAIL_RUN
                8 -> ActivityKind.TREADMILL
                9 -> ActivityKind.OUTDOOR_CYCLING
                10 -> ActivityKind.INDOOR_CYCLING
                11, 12 -> ActivityKind.ELLIPTICAL_TRAINER
                14 -> ActivityKind.POOL_SWIM
                15 -> ActivityKind.SWIMMING_OPENWATER
                16 -> ActivityKind.FREE_TRAINING
                17 -> ActivityKind.HIKING
                18 -> ActivityKind.STRENGTH_TRAINING
                23 -> ActivityKind.ROWING_MACHINE
                60 -> ActivityKind.YOGA
                112 -> ActivityKind.JUMP_ROPING
                else -> ActivityKind.UNKNOWN
            }
            if (kind != ActivityKind.UNKNOWN) {
                return resolveActivityKind(kind)
            }
            return ResolvedSport(WorkoutCategory.OTHER, null)
        }
        resolveTextKnownOrNull(trimmed)?.let { return it }
        val norm = normalizeToken(trimmed)
        if (norm != null && norm !in GENERIC_TEXT_TOKENS && norm.any { it.isLetter() }) {
            return ResolvedSport(inferCategoryFromKeywords(norm), norm)
        }
        return ResolvedSport(WorkoutCategory.OTHER, null)
    }

    fun resolveHuawei(sportTypeCode: Int?, rawSportType: String?): ResolvedSport {
        if (sportTypeCode != null && sportTypeCode > 0) {
            val hiHealthKind = when (sportTypeCode) {
                257 -> ActivityKind.OUTDOOR_WALKING
                258 -> ActivityKind.OUTDOOR_RUNNING
                259 -> ActivityKind.OUTDOOR_CYCLING
                260 -> ActivityKind.MOUNTAIN_HIKE
                262 -> ActivityKind.POOL_SWIM
                264 -> ActivityKind.TREADMILL
                265 -> ActivityKind.INDOOR_CYCLING
                266 -> ActivityKind.SWIMMING_OPENWATER
                279 -> ActivityKind.FREE_TRAINING
                280 -> ActivityKind.TRAIL_RUN
                281 -> ActivityKind.ELLIPTICAL_TRAINER
                282 -> ActivityKind.HIKING
                283 -> ActivityKind.JUMP_ROPING
                284 -> ActivityKind.ROWING_MACHINE
                286 -> ActivityKind.YOGA
                287 -> ActivityKind.STRENGTH_TRAINING
                else -> null
            }
            if (hiHealthKind != null) {
                return resolveActivityKind(hiHealthKind)
            }
            if (sportTypeCode in 1..255) {
                val opt = HuaweiWorkoutGbParser.HuaweiActivityType.fromByte(sportTypeCode.toByte())
                if (opt.isPresent) {
                    return resolveActivityKind(opt.get().activityKind)
                }
            }
        }
        resolveTextKnownOrNull(rawSportType)?.let { return it }
        val norm = normalizeToken(rawSportType)
        if (norm != null && norm !in GENERIC_TEXT_TOKENS && norm.any { it.isLetter() }) {
            return ResolvedSport(inferCategoryFromKeywords(norm), norm)
        }
        return ResolvedSport(WorkoutCategory.OTHER, null)
    }

    /**
     * Resolves a localized display title for an imported workout using Gadgetbridge's [ActivityKind]
     * string table when available, falling back to a prettified custom key or [WorkoutCategory] label.
     */
    fun displayTitle(context: Context?, sportTypeKey: String?, category: WorkoutCategory): String {
        val norm = normalizeToken(sportTypeKey)
        if (norm != null) {
            val kind = ACTIVITY_KIND_BY_LOWER_NAME[norm] ?: TEXT_ALIASES[norm]
            if (kind != null && kind != ActivityKind.UNKNOWN && kind != ActivityKind.NOT_MEASURED && kind != ActivityKind.ACTIVITY) {
                if (context != null) {
                    val localized = runCatching { kind.getLabel(context) }.getOrNull()
                    if (!localized.isNullOrBlank()) return localized
                }
            }
            if (norm !in GENERIC_TEXT_TOKENS && norm.any { it.isLetter() }) {
                return norm.split('_')
                    .filter { it.isNotEmpty() }
                    .joinToString(" ") { part ->
                        part.replaceFirstChar { ch ->
                            if (ch.isLowerCase()) ch.titlecase(Locale.ROOT) else ch.toString()
                        }
                    }
            }
        }
        return VitaBridgeWorkoutAssembler.categoryDisplayTitle(category, context)
    }

    private fun resolveTextKnownOrNull(raw: String?): ResolvedSport? {
        val norm = normalizeToken(raw) ?: return null
        if (norm in GENERIC_TEXT_TOKENS) return null
        TEXT_ALIASES[norm]?.let { return resolveActivityKind(it) }
        ACTIVITY_KIND_BY_LOWER_NAME[norm]?.let { return resolveActivityKind(it) }
        return null
    }

    private fun inferCategoryFromKeywords(norm: String): WorkoutCategory = when {
        norm.contains("strength") || norm.contains("weight") || norm.contains("dumbbell") ||
            norm.contains("barbell") || norm.contains("hiit") || norm.contains("core") ||
            norm.contains("crossfit") || norm.contains("calisthenics") -> WorkoutCategory.STRENGTH
        norm.contains("run") || norm.contains("treadmill") || norm.contains("jog") ||
            norm.contains("marathon") -> WorkoutCategory.RUNNING
        norm.contains("cycl") || norm.contains("bik") || norm.contains("rid") ||
            norm.contains("spin") -> WorkoutCategory.CYCLING
        norm.contains("walk") || norm.contains("hik") || norm.contains("trek") -> WorkoutCategory.WALKING
        norm.contains("swim") -> WorkoutCategory.SWIMMING
        else -> WorkoutCategory.OTHER
    }

    private fun normalizeToken(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val sb = StringBuilder(raw.length)
        var prevUnderscore = true
        for (ch in raw.trim().lowercase(Locale.ROOT)) {
            when {
                ch.isLetterOrDigit() -> {
                    sb.append(ch)
                    prevUnderscore = false
                }
                ch == '_' || ch == '-' || ch == ' ' || ch == '/' -> {
                    if (!prevUnderscore) {
                        sb.append('_')
                        prevUnderscore = true
                    }
                }
            }
        }
        val out = sb.toString().trim('_')
        return out.takeIf { it.isNotEmpty() }
    }
}
