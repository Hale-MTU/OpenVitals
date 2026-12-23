package tech.mmarca.openvitals.domain.model

import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.PlannedExerciseStep

/** A rest step by phase, or by a rest/pause segment type: apps are inconsistent about which. */
fun PlannedExerciseStepData.isRestStep(): Boolean =
    exercisePhase == PlannedExerciseStep.EXERCISE_PHASE_REST ||
        exerciseType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST ||
        exerciseType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE

fun restPlanStep(seconds: Long): PlannedExerciseStepData =
    PlannedExerciseStepData(
        exerciseType = ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST,
        exercisePhase = PlannedExerciseStep.EXERCISE_PHASE_REST,
        description = null,
        completion = PlannedExerciseCompletion.DurationSeconds(seconds),
    )

/**
 * What a plan's last rest is described as when a guided run keeps it. Health Connect has no field
 * for the choice, and every set of a plan is followed by its rest, so a rest at the end alone does
 * not say it. Stored, so not translated.
 */
const val KeptLastRestDescription = "Final rest"

/** Whether a guided run counts down the rest after the last step too, instead of ending with the step. */
val PlannedExerciseData.keepsLastRest: Boolean
    get() = blocks.lastOrNull()?.steps?.lastOrNull()
        ?.let { it.isRestStep() && it.description == KeptLastRestDescription } == true

/** The blocks with their last rest marked as kept, or as an ordinary one. Unchanged when they do not end in a rest. */
fun List<PlannedExerciseBlockData>.withLastRestKept(keep: Boolean): List<PlannedExerciseBlockData> {
    val block = lastOrNull() ?: return this
    val rest = block.steps.lastOrNull()?.takeIf { it.isRestStep() } ?: return this
    val description = if (keep) KeptLastRestDescription else rest.description.takeIf { it != KeptLastRestDescription }
    return dropLast(1) + block.copy(steps = block.steps.dropLast(1) + rest.copy(description = description))
}

/** The step's weight target, kg, when it has one. */
fun PlannedExerciseStepData.plannedWeightKg(): Double? =
    performanceTargets.firstNotNullOfOrNull { (it as? PlannedExercisePerformanceTarget.Weight)?.kilograms }

/** Every non-rest step across all blocks, in plan order, rounds not unrolled. */
fun PlannedExerciseData.activeSteps(): List<PlannedExerciseStepData> =
    blocks.flatMap { block -> block.steps.filterNot { it.isRestStep() } }
