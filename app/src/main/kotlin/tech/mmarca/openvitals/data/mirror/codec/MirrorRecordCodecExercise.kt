package tech.mmarca.openvitals.data.mirror.codec

import androidx.health.connect.client.records.ExerciseCompletionGoal
import androidx.health.connect.client.records.ExerciseLap
import androidx.health.connect.client.records.ExercisePerformanceTarget
import androidx.health.connect.client.records.ExerciseRoute
import androidx.health.connect.client.records.ExerciseRouteResult
import androidx.health.connect.client.records.ExerciseSegment
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.PlannedExerciseBlock
import androidx.health.connect.client.records.PlannedExerciseSessionRecord
import androidx.health.connect.client.records.PlannedExerciseStep
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Velocity
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Duration
import java.time.Instant

// A workout with its segments, laps and route, and a planned workout with its blocks and steps.

internal fun BinaryWriter.exerciseSession(record: ExerciseSessionRecord) {
    val startMillis = record.startTime.toEpochMilli()
    int(record.exerciseType)
    nullableString(record.title)
    nullableString(record.notes)
    nullableString(record.plannedExerciseSessionId)
    nullableFloat(record.rateOfPerceivedExertion)
    count(record.segments.size)
    for (segment in record.segments) {
        val start = segment.startTime.toEpochMilli()
        long(start - startMillis)
        long(segment.endTime.toEpochMilli() - start)
        int(segment.segmentType)
        int(segment.repetitions)
        nullableDouble(segment.weight?.inGrams)
        nullableInt(segment.setIndex)
        nullableFloat(segment.rateOfPerceivedExertion)
    }
    count(record.laps.size)
    for (lap in record.laps) {
        val start = lap.startTime.toEpochMilli()
        long(start - startMillis)
        long(lap.endTime.toEpochMilli() - start)
        nullableDouble(lap.length?.inMeters)
    }
    route(record.exerciseRouteResult, startMillis)
}

internal fun BinaryReader.exerciseSessionRecord(frame: RecordFrame): ExerciseSessionRecord {
    val startMillis = frame.startMillis
    val exerciseType = int()
    val title = nullableString()
    val notes = nullableString()
    val plannedExerciseSessionId = nullableString()
    val rateOfPerceivedExertion = nullableFloat()
    val segments = List(count()) {
        val start = startMillis + long()
        val end = start + long()
        ExerciseSegment(
            startTime = Instant.ofEpochMilli(start),
            endTime = Instant.ofEpochMilli(end),
            segmentType = int(),
            repetitions = int(),
            weight = nullableDouble()?.let(Mass::grams),
            setIndex = nullableInt(),
            rateOfPerceivedExertion = nullableFloat(),
        )
    }
    val laps = List(count()) {
        val start = startMillis + long()
        val end = start + long()
        ExerciseLap(
            startTime = Instant.ofEpochMilli(start),
            endTime = Instant.ofEpochMilli(end),
            length = nullableDouble()?.let(Length::meters),
        )
    }
    val route = route(startMillis)
    return HealthRecordInternals.exerciseSession(
        frame.start,
        frame.startOffset,
        frame.end,
        frame.endOffset,
        frame.metadata,
        exerciseType,
        title,
        notes,
        segments,
        laps,
        route,
        plannedExerciseSessionId,
        rateOfPerceivedExertion,
    )
}

/**
 * The three things Health Connect can say about a route: there is none, there is one this app may
 * not see until the user agrees, or here it is. The second must come back as it was, or the
 * workout would show as having no route at all.
 */
private fun BinaryWriter.route(result: ExerciseRouteResult, startMillis: Long) {
    when (result) {
        is ExerciseRouteResult.Data -> {
            byte(RouteData)
            val points = result.exerciseRoute.route
            count(points.size)
            var lastMillis = startMillis
            for (point in points) {
                val millis = point.time.toEpochMilli()
                long(millis - lastMillis)
                lastMillis = millis
                double(point.latitude)
                double(point.longitude)
                nullableDouble(point.horizontalAccuracy?.inMeters)
                nullableDouble(point.verticalAccuracy?.inMeters)
                nullableDouble(point.altitude?.inMeters)
            }
        }
        is ExerciseRouteResult.ConsentRequired -> byte(RouteConsentRequired)
        else -> byte(RouteNone)
    }
}

private fun BinaryReader.route(startMillis: Long): ExerciseRouteResult =
    when (val kind = byte()) {
        RouteNone -> ExerciseRouteResult.NoData()
        RouteConsentRequired -> ExerciseRouteResult.ConsentRequired()
        RouteData -> {
            var millis = startMillis
            val points = List(count()) {
                millis += long()
                ExerciseRoute.Location(
                    time = Instant.ofEpochMilli(millis),
                    latitude = double(),
                    longitude = double(),
                    horizontalAccuracy = nullableDouble()?.let(Length::meters),
                    verticalAccuracy = nullableDouble()?.let(Length::meters),
                    altitude = nullableDouble()?.let(Length::meters),
                )
            }
            ExerciseRouteResult.Data(ExerciseRoute(points))
        }
        else -> throw MirrorPayloadException("route kind $kind")
    }

internal fun BinaryWriter.plannedExerciseSession(record: PlannedExerciseSessionRecord) {
    bool(record.hasExplicitTime)
    int(record.exerciseType)
    nullableString(record.completedExerciseSessionId)
    nullableString(record.title)
    nullableString(record.notes)
    count(record.blocks.size)
    for (block in record.blocks) {
        int(block.repetitions)
        nullableString(block.description)
        count(block.steps.size)
        for (step in block.steps) {
            int(step.exerciseType)
            int(step.exercisePhase)
            nullableString(step.description)
            goal(step.completionGoal)
            count(step.performanceTargets.size)
            step.performanceTargets.forEach { target(it) }
        }
    }
}

internal fun BinaryReader.plannedExerciseSessionRecord(frame: RecordFrame): PlannedExerciseSessionRecord {
    val hasExplicitTime = bool()
    val exerciseType = int()
    val completedExerciseSessionId = nullableString()
    val title = nullableString()
    val notes = nullableString()
    val blocks = List(count()) {
        val repetitions = int()
        val description = nullableString()
        val steps = List(count()) {
            val stepType = int()
            val phase = int()
            val stepDescription = nullableString()
            val goal = goal()
            val targets = List(count()) { target() }
            PlannedExerciseStep(
                exerciseType = stepType,
                exercisePhase = phase,
                completionGoal = goal,
                performanceTargets = targets,
                description = stepDescription,
            )
        }
        PlannedExerciseBlock(repetitions = repetitions, steps = steps, description = description)
    }
    return HealthRecordInternals.plannedExerciseSession(
        frame.start,
        frame.startOffset,
        frame.end,
        frame.endOffset,
        frame.metadata,
        hasExplicitTime,
        exerciseType,
        completedExerciseSessionId,
        blocks,
        title,
        notes,
    )
}

private fun BinaryWriter.duration(value: Duration) {
    long(value.seconds)
    int(value.nano)
}

private fun BinaryReader.duration(): Duration {
    val seconds = long()
    return Duration.ofSeconds(seconds, int().toLong())
}

/** What ends a step. A kind this build does not know is kept as "unknown", as the library does. */
private fun BinaryWriter.goal(goal: ExerciseCompletionGoal) {
    when (goal) {
        is ExerciseCompletionGoal.ManualCompletion -> byte(GoalManual)
        is ExerciseCompletionGoal.DistanceGoal -> {
            byte(GoalDistance)
            double(goal.distance.inMeters)
        }
        is ExerciseCompletionGoal.DistanceAndDurationGoal -> {
            byte(GoalDistanceAndDuration)
            double(goal.distance.inMeters)
            duration(goal.duration)
        }
        is ExerciseCompletionGoal.StepsGoal -> {
            byte(GoalSteps)
            int(goal.steps)
        }
        is ExerciseCompletionGoal.DurationGoal -> {
            byte(GoalDuration)
            duration(goal.duration)
        }
        is ExerciseCompletionGoal.RepetitionsGoal -> {
            byte(GoalRepetitions)
            int(goal.repetitions)
        }
        is ExerciseCompletionGoal.TotalCaloriesBurnedGoal -> {
            byte(GoalTotalCalories)
            double(goal.totalCalories.inCalories)
        }
        is ExerciseCompletionGoal.ActiveCaloriesBurnedGoal -> {
            byte(GoalActiveCalories)
            double(goal.activeCalories.inCalories)
        }
        else -> byte(GoalUnknown)
    }
}

private fun BinaryReader.goal(): ExerciseCompletionGoal =
    when (val kind = byte()) {
        GoalUnknown -> ExerciseCompletionGoal.UnknownGoal
        GoalManual -> ExerciseCompletionGoal.ManualCompletion
        GoalDistance -> ExerciseCompletionGoal.DistanceGoal(Length.meters(double()))
        GoalDistanceAndDuration -> {
            val distance = Length.meters(double())
            ExerciseCompletionGoal.DistanceAndDurationGoal(distance, duration())
        }
        GoalSteps -> ExerciseCompletionGoal.StepsGoal(int())
        GoalDuration -> ExerciseCompletionGoal.DurationGoal(duration())
        GoalRepetitions -> ExerciseCompletionGoal.RepetitionsGoal(int())
        GoalTotalCalories -> ExerciseCompletionGoal.TotalCaloriesBurnedGoal(Energy.calories(double()))
        GoalActiveCalories -> ExerciseCompletionGoal.ActiveCaloriesBurnedGoal(Energy.calories(double()))
        else -> throw MirrorPayloadException("step goal kind $kind")
    }

private fun BinaryWriter.target(target: ExercisePerformanceTarget) {
    when (target) {
        is ExercisePerformanceTarget.AmrapTarget -> byte(TargetAmrap)
        is ExercisePerformanceTarget.PowerTarget -> {
            byte(TargetPower)
            double(target.minPower.inWatts)
            double(target.maxPower.inWatts)
        }
        is ExercisePerformanceTarget.SpeedTarget -> {
            byte(TargetSpeed)
            double(target.minSpeed.inMetersPerSecond)
            double(target.maxSpeed.inMetersPerSecond)
        }
        is ExercisePerformanceTarget.CadenceTarget -> {
            byte(TargetCadence)
            double(target.minCadence)
            double(target.maxCadence)
        }
        is ExercisePerformanceTarget.HeartRateTarget -> {
            byte(TargetHeartRate)
            double(target.minHeartRate)
            double(target.maxHeartRate)
        }
        is ExercisePerformanceTarget.WeightTarget -> {
            byte(TargetWeight)
            double(target.mass.inGrams)
        }
        is ExercisePerformanceTarget.RateOfPerceivedExertionTarget -> {
            byte(TargetRpe)
            int(target.rpe)
        }
        else -> byte(TargetUnknown)
    }
}

private fun BinaryReader.target(): ExercisePerformanceTarget =
    when (val kind = byte()) {
        TargetUnknown -> ExercisePerformanceTarget.UnknownTarget
        TargetAmrap -> ExercisePerformanceTarget.AmrapTarget
        TargetPower -> {
            val min = Power.watts(double())
            ExercisePerformanceTarget.PowerTarget(minPower = min, maxPower = Power.watts(double()))
        }
        TargetSpeed -> {
            val min = Velocity.metersPerSecond(double())
            ExercisePerformanceTarget.SpeedTarget(minSpeed = min, maxSpeed = Velocity.metersPerSecond(double()))
        }
        TargetCadence -> {
            val min = double()
            ExercisePerformanceTarget.CadenceTarget(minCadence = min, maxCadence = double())
        }
        TargetHeartRate -> {
            val min = double()
            ExercisePerformanceTarget.HeartRateTarget(minHeartRate = min, maxHeartRate = double())
        }
        TargetWeight -> ExercisePerformanceTarget.WeightTarget(Mass.grams(double()))
        TargetRpe -> ExercisePerformanceTarget.RateOfPerceivedExertionTarget(int())
        else -> throw MirrorPayloadException("step target kind $kind")
    }

// Stored. A number is never reused.
private const val RouteNone = 0
private const val RouteConsentRequired = 1
private const val RouteData = 2

private const val GoalUnknown = 0
private const val GoalManual = 1
private const val GoalDistance = 2
private const val GoalDistanceAndDuration = 3
private const val GoalSteps = 4
private const val GoalDuration = 5
private const val GoalRepetitions = 6
private const val GoalTotalCalories = 7
private const val GoalActiveCalories = 8

private const val TargetUnknown = 0
private const val TargetAmrap = 1
private const val TargetPower = 2
private const val TargetSpeed = 3
private const val TargetCadence = 4
private const val TargetHeartRate = 5
private const val TargetWeight = 6
private const val TargetRpe = 7
