package tech.mmarca.openvitals.domain.model

import androidx.health.connect.client.records.ExerciseSegment
import tech.mmarca.healthcalculations.insights.HeartRateRecoveryWindow
import tech.mmarca.healthcalculations.insights.heartRateRecoveryWindowFor
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseSegmentData

fun ExerciseSegmentData.isRestOrPause(): Boolean =
    segmentType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_REST || segmentType == ExerciseSegment.EXERCISE_SEGMENT_TYPE_PAUSE

/**
 * What to read for a guided recovery test; null for any other workout. The test is saved with its rest and its
 * pauses alone. A workout with steps or sets may end in a long rest too, and that is not a test.
 */
fun recoveryTestWindowFor(workout: ExerciseData): HeartRateRecoveryWindow? =
    heartRateRecoveryWindowFor(workout)?.takeIf { workout.segments.all(ExerciseSegmentData::isRestOrPause) }
