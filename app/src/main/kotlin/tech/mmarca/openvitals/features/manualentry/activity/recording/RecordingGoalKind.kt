package tech.mmarca.openvitals.features.manualentry.activity.recording

/** One number of a goal: stepped between [min] and [max]; [label] names it where a kind has several. */
internal class RecordingGoalField(val label: Label?, val step: Int, val min: Int, val max: Int) {
    enum class Label { HARD, EASY, ROUNDS, DISTANCE, MINUTES, FAST, SLOW }
}

/**
 * A kind of goal and the numbers that make it up, as the watch's goal screen has them: the user picks the kind,
 * then steps its fields. [valuesOf] reads a goal of this kind as field values, [build] makes the goal from them,
 * [default] is the first offer.
 */
internal class RecordingGoalKind(
    val key: String,
    val fields: List<RecordingGoalField>,
    val default: RecordingGoal,
    private val read: (RecordingGoal) -> List<Int>?,
    private val build: (List<Int>) -> RecordingGoal,
) {
    fun valuesOf(goal: RecordingGoal): List<Int>? = read(goal)
    fun goalOf(values: List<Int>): RecordingGoal = build(values)

    /**
     * The goal of this kind [id] was last set to, made again from its values so that a zone has today's bounds and
     * not the ones it was set with; [default] for no id or a value no longer offered.
     */
    fun goalSetTo(id: String?): RecordingGoal = RecordingGoal.fromId(id)?.let(read)?.let(build) ?: default

    fun bounds(goal: RecordingGoal, index: Int): IntRange {
        val field = fields[index]
        if (goal !is PaceRange) return field.min..field.max
        return if (index == 0) field.min..(goal.slow - field.step) else (goal.fast + field.step)..field.max
    }

    /** [goal] with its field [index] moved by [steps], held within the field's bounds. */
    fun stepped(goal: RecordingGoal, index: Int, steps: Int): RecordingGoal {
        val field = fields[index]
        val values = read(goal) ?: return goal
        return build(values.mapIndexed { i, v -> if (i == index) (v + steps * field.step).coerceIn(bounds(goal, index)) else v })
    }
}

private fun km(label: RecordingGoalField.Label? = null) = RecordingGoalField(label, step = 1, min = 1, max = 100)

/**
 * The kinds offered before a start: a time always, a distance and a pace where the recording has a route,
 * energy where the profile has a weight, and the zones the profile's bounds give.
 */
internal fun recordingGoalKinds(
    gps: Boolean,
    choices: RecordingGoalChoices = RecordingGoalChoices(),
    miles: Boolean = false,
): List<RecordingGoalKind> = buildList {
    if (choices.zones.isNotEmpty()) {
        add(
            RecordingGoalKind(
                "zone",
                listOf(RecordingGoalField(null, step = 1, min = 0, max = choices.zones.lastIndex)),
                choices.zones.first(),
                { g -> (g as? RecordingGoal.Zone)?.let { z -> choices.zones.indexOfFirst { it.zone == z.zone }.takeIf { it >= 0 }?.let(::listOf) } },
                { choices.zones[it[0]] },
            ),
        )
    }
    add(
        RecordingGoalKind(
            "time",
            listOf(RecordingGoalField(null, step = 5, min = 5, max = 300)),
            RecordingGoal.Time(30 * 60L),
            { (it as? RecordingGoal.Time)?.let { g -> listOf((g.seconds / 60).toInt()) } },
            { RecordingGoal.Time(it[0] * 60L) },
        ),
    )
    if (gps) {
        add(
            RecordingGoalKind(
                "distance",
                listOf(km()),
                RecordingGoal.Distance(5_000),
                { (it as? RecordingGoal.Distance)?.let { g -> listOf(g.metres / 1000) } },
                { RecordingGoal.Distance(it[0] * 1000) },
            ),
        )
        add(
            RecordingGoalKind(
                "pace",
                listOf(km(RecordingGoalField.Label.DISTANCE), RecordingGoalField(RecordingGoalField.Label.MINUTES, step = 1, min = 1, max = 600)),
                RecordingGoal.Pace(5_000, 30 * 60),
                { (it as? RecordingGoal.Pace)?.let { g -> listOf(g.metres / 1000, g.seconds / 60) } },
                { RecordingGoal.Pace(it[0] * 1000, it[1] * 60) },
            ),
        )
        add(
            RecordingGoalKind(
                "range",
                listOf(RecordingGoalField.Label.FAST, RecordingGoalField.Label.SLOW).map {
                    RecordingGoalField(it, PaceRange.Step, PaceRange.Min, PaceRange.Max)
                },
                if (miles) PaceRange(480, 580, true) else PaceRange(300, 360, false),
                { (it as? PaceRange)?.takeIf { range -> range.miles == miles }?.let { range -> listOf(range.fast, range.slow) } },
                { PaceRange(it[0], it[1], miles) },
            ),
        )
    }
    if (choices.calories) {
        add(
            RecordingGoalKind(
                "calories",
                listOf(RecordingGoalField(null, step = 50, min = 50, max = 3000)),
                RecordingGoal.Calories(400),
                { (it as? RecordingGoal.Calories)?.let { g -> listOf(g.kcal) } },
                { RecordingGoal.Calories(it[0]) },
            ),
        )
    }
    add(
        RecordingGoalKind(
            "interval",
            listOf(
                RecordingGoalField(RecordingGoalField.Label.HARD, step = 15, min = 15, max = 1800),
                RecordingGoalField(RecordingGoalField.Label.EASY, step = 15, min = 15, max = 1800),
                RecordingGoalField(RecordingGoalField.Label.ROUNDS, step = 1, min = 1, max = 30),
            ),
            RecordingGoal.Interval(60, 60, 8),
            { (it as? RecordingGoal.Interval)?.let { g -> listOf(g.workSeconds, g.restSeconds, g.rounds) } },
            { RecordingGoal.Interval(it[0], it[1], it[2]) },
        ),
    )
}
