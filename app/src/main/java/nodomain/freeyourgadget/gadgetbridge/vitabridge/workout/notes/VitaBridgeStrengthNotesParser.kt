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
package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes

import android.content.Context
import nodomain.freeyourgadget.gadgetbridge.R
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.opengym.OpenGymStrengthNotesParser
import java.io.Serializable

internal data class StrengthSetPart(
    val weight: Double?,
    val reps: Int
) : Serializable {
    val volume: Double get() = (weight ?: 0.0) * reps
}

internal data class ParsedStrengthSet(
    val parts: List<StrengthSetPart>,
    val tag: String? = null,
    val originalText: String? = null
) : Serializable {
    val reps: Int get() = parts.sumOf { it.reps }
    val volume: Double get() = parts.sumOf { it.volume }
}

internal data class ParsedStrengthExercise(
    val name: String,
    val sets: List<ParsedStrengthSet>,
    val hasUnparsedSets: Boolean = false
) : Serializable {
    val totalReps: Int get() = sets.sumOf { it.reps }
    val totalVolume: Double get() = sets.sumOf { it.volume }
}

internal data class ParsedStrengthWorkout(
    val exercises: List<ParsedStrengthExercise>,
    val incomplete: Boolean = false,
    val showRawNotes: Boolean = false,
    val weightUnit: String? = "kg"
) : Serializable {
    val totalSets: Int get() = exercises.sumOf { it.sets.size }
    val totalReps: Int get() = exercises.sumOf { it.totalReps }
    val totalVolume: Double get() = exercises.sumOf { it.totalVolume }
}

/**
 * Routes source-specific notes formats and parses simple strength notes from other sources.
 * Supports blank-line separated exercise blocks such as:
 *   引体向上 (Pull-Up)
 *   8, 8, 8 F, 6
 *
 *   绳索颈后下拉 (Cable Rear Pulldown)
 *   40×8, 40×8, 40×8, 40×8
 */
internal object VitaBridgeStrengthNotesParser {

    // Matches weighted set: "40×8", "42.5x10 F", "40 kg * 8 W"
    private val WEIGHTED_SET_REGEX = Regex(
        """^\s*(\d+(?:\.\d+)?)\s*(?:kg|lb|lbs)?\s*[×xX*]\s*(\d+)\s*([A-Za-z]+)?\s*$"""
    )

    // Matches bodyweight / rep-only set: "8", "8 F", "12 W"
    private val REPS_ONLY_REGEX = Regex(
        """^\s*(\d+)\s*([A-Za-z]+)?\s*$"""
    )

    fun parse(notes: String?, sourcePackage: String? = null): ParsedStrengthWorkout? {
        if (notes.isNullOrBlank()) return null
        val normalized = notes.replace("\r\n", "\n").replace('\r', '\n').trim()
        if (OpenGymStrengthNotesParser.supports(sourcePackage)) {
            return OpenGymStrengthNotesParser.parse(normalized)
        }

        val rawBlocks = normalized.split(Regex("""\n\s*\n+"""))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val exercises = mutableListOf<ParsedStrengthExercise>()
        for (block in rawBlocks) {
            val lines = block.lines().map { it.trim() }.filter { it.isNotEmpty() }
            if (lines.size < 2) continue

            // Find the line(s) containing sets (usually the last line, or lines after the title)
            val setLineIdx = lines.indexOfFirst { parseSetsLine(it) != null }
            if (setLineIdx <= 0) continue

            val name = lines.subList(0, setLineIdx).joinToString(" ").trim()
            val allSets = mutableListOf<ParsedStrengthSet>()
            for (i in setLineIdx until lines.size) {
                parseSetsLine(lines[i])?.let { allSets.addAll(it) }
            }
            if (name.isNotEmpty() && allSets.isNotEmpty()) {
                exercises.add(ParsedStrengthExercise(name = name, sets = allSets))
            }
        }

        return if (exercises.isNotEmpty()) ParsedStrengthWorkout(exercises) else null
    }

    internal fun parseSetsLine(line: String): List<ParsedStrengthSet>? {
        val tokens = line.split(',', '，').map { it.trim() }.filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return null
        val parsed = mutableListOf<ParsedStrengthSet>()
        for (tok in tokens) {
            val wMatch = WEIGHTED_SET_REGEX.matchEntire(tok)
            if (wMatch != null) {
                val weight = wMatch.groupValues[1].toDoubleOrNull() ?: return null
                val reps = wMatch.groupValues[2].toIntOrNull()?.takeIf { it > 0 } ?: return null
                val tag = wMatch.groupValues[3].takeIf { it.isNotBlank() }?.uppercase()
                parsed.add(ParsedStrengthSet(listOf(StrengthSetPart(weight, reps)), tag))
                continue
            }
            val rMatch = REPS_ONLY_REGEX.matchEntire(tok)
            if (rMatch != null) {
                val reps = rMatch.groupValues[1].toIntOrNull()?.takeIf { it > 0 } ?: return null
                val tag = rMatch.groupValues[2].takeIf { it.isNotBlank() }?.uppercase()
                parsed.add(ParsedStrengthSet(listOf(StrengthSetPart(null, reps)), tag))
                continue
            }
            return null
        }
        return parsed.takeIf { it.isNotEmpty() }
    }

    @JvmOverloads
    fun formatTagLabel(tag: String?, context: Context? = null): String? = when (tag?.uppercase()) {
        "F" -> context?.getString(R.string.vb_r3_ar_tag_failure) ?: "力竭"
        "W" -> context?.getString(R.string.vb_r3_ar_tag_warmup) ?: "热身"
        "D" -> context?.getString(R.string.vb_r3_ar_tag_drop) ?: "递减"
        "R" -> context?.getString(R.string.vb_r3_ar_tag_rest_pause) ?: "休息暂停"
        null, "" -> null
        else -> tag
    }
}
