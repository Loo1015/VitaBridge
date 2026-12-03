package nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.opengym

import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.ParsedStrengthExercise
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.ParsedStrengthSet
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.ParsedStrengthWorkout
import nodomain.freeyourgadget.gadgetbridge.vitabridge.workout.notes.StrengthSetPart

/** Reads the text openGym writes to Health Connect. See the format notes next to this file. */
internal object OpenGymStrengthNotesParser {
    private val blockSeparator = Regex("""\n\s*\n+""")
    // openGym joins sets with comma-space. A comma without a space can be a decimal separator.
    private val groupSeparator = Regex("""，|,(?=\s|$)""")
    private val bidiMarks = Regex("""[\u061c\u200e\u200f\u202a-\u202e\u2066-\u2069]""")
    private val effortSuffix = Regex("""\s+\((?:RIR|RPE) \d+(?:[.,]\d+)?\)$""")
    private val tagSuffix = Regex("""\s+([A-Za-z]+)$""")
    private val partPattern = Regex("""(?:(\+?\d+(?:[.,]\d{1,2})?)\s*[×xX*]\s*)?(\d+(?:\+\d+)*)""")
    // Timed, distance, and per-side rows can still identify an exercise even without rep metrics.
    private val setPrefix = Regex("""^(?:[LR]\s+(?:\d|[–-])|\+?\d+(?:[.,]\d+)?\s*(?:[×xX*+]|(?:min|sec|m|s)\b))""")

    fun supports(packageName: String?): Boolean =
        packageName == "ch.duartesantos.opengym" ||
            packageName?.startsWith("ch.duartesantos.opengym.") == true

    fun parse(notes: String): ParsedStrengthWorkout? {
        val exercises = mutableListOf<ParsedStrengthExercise>()
        // openGym appends this marker when Health Connect notes exceed its export limit.
        var incomplete = notes.endsWith('…')
        var showRawNotes = incomplete
        for (block in notes.split(blockSeparator)) {
            val lines = block.lines().map { it.replace(bidiMarks, "").trim() }.filter { it.isNotEmpty() }
            val exercisesInBlock = mutableListOf<IndexedValue<ParsedStrengthExercise>>()
            var row = 1
            while (row < lines.size) {
                val exercise = parseExercise(lines[row - 1], lines[row])
                if (exercise == null) {
                    row++
                    continue
                }
                exercisesInBlock.add(IndexedValue(row, exercise))
                incomplete = incomplete || exercise.hasUnparsedSets
                row += 2
            }
            // Supersets add one localized heading before the first name and set line.
            val headingCount = if (exercisesInBlock.size > 1 && exercisesInBlock.first().index == 2) 1 else 0
            val unrecognizedLines = lines.size - exercisesInBlock.size * 2 - headingCount
            if (unrecognizedLines > 0) {
                showRawNotes = true
                // One extra line can be a note. Multiple lines can also be an unsupported name/set pair.
                incomplete = incomplete || unrecognizedLines > 1
            }
            exercises.addAll(exercisesInBlock.map { it.value })
        }

        return exercises.takeIf { it.isNotEmpty() }?.let {
            // The Health Connect exporter strips the workout heading containing the weight unit.
            ParsedStrengthWorkout(it, incomplete, showRawNotes || incomplete, weightUnit = null)
        }
    }

    private fun parseExercise(name: String, setsLine: String): ParsedStrengthExercise? {
        val groups = setsLine.split(groupSeparator).map { it.trim() }.filter { it.isNotEmpty() }
        val sets = groups.mapNotNull(::parseSet)
        if (sets.isEmpty() && groups.none { setPrefix.containsMatchIn(it) }) return null
        return ParsedStrengthExercise(name, sets, hasUnparsedSets = sets.size != groups.size)
    }

    private fun parseSet(group: String): ParsedStrengthSet? {
        val withoutEffort = group.replace(effortSuffix, "")
        val tag = tagSuffix.find(withoutEffort)?.groupValues?.get(1)?.uppercase()
        if (tag != null && tag !in setOf("F", "W", "D", "R")) return null
        val load = withoutEffort.replace(tagSuffix, "")
        val parts = load.split('↘').map { parsePart(it.trim()) ?: return null }
        return ParsedStrengthSet(parts, tag, originalText = group)
    }

    private fun parsePart(text: String): StrengthSetPart? {
        val match = partPattern.matchEntire(text) ?: return null
        val weight = match.groupValues[1].replace(',', '.').toDoubleOrNull()
        // OpenGym renders rest-pause bursts at one load (for example 60×10+4+2).
        val reps = match.groupValues[2].split('+').sumOf {
            it.toIntOrNull()?.takeIf { count -> count > 0 }?.toLong() ?: return null
        }
        if (reps > Int.MAX_VALUE) return null
        return StrengthSetPart(weight, reps.toInt())
    }
}
