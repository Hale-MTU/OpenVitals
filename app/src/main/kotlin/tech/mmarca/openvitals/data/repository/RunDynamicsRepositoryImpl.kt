package tech.mmarca.openvitals.data.repository

import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.openlink.OpenLinkRunDynamics
import tech.mmarca.openvitals.data.local.rundynamics.RunDynamicsDao
import tech.mmarca.openvitals.data.local.rundynamics.RunDynamicsMinuteEntity
import tech.mmarca.openvitals.data.repository.contract.RunDynamicsRepository

@Singleton
class RunDynamicsRepositoryImpl @Inject constructor(
    private val dao: RunDynamicsDao,
) : RunDynamicsRepository {

    override suspend fun readFromMillis(): Long = dao.latestWorkoutStart()?.minus(1) ?: 0L

    override suspend fun store(runs: List<OpenLinkRunDynamics>) {
        val rows = runs.flatMap { run -> run.minutes.map { it.toEntity(run) } }
        if (rows.isNotEmpty()) dao.upsert(rows)
    }

    override suspend fun minutesOf(sessionStart: Instant): List<DynamicsMinute> {
        val slack = RunDynamicsRepository.MATCH_SECONDS * 1_000
        val rows = dao.minutesOfRunsStarted(sessionStart.toEpochMilli() - slack, sessionStart.toEpochMilli() + slack)
        // Two watches on one run: the one closest to the session's start.
        val start = rows.minByOrNull { kotlin.math.abs(it.workoutStartMillis - sessionStart.toEpochMilli()) } ?: return emptyList()
        return rows.filter { it.deviceId == start.deviceId && it.workoutStartMillis == start.workoutStartMillis }.map { it.toMinute() }
    }

    override suspend fun runsBetween(from: Instant, until: Instant): Map<Instant, List<DynamicsMinute>> =
        dao.minutesOfRunsStarted(from.toEpochMilli(), until.toEpochMilli() - 1)
            .groupBy { Instant.ofEpochMilli(it.workoutStartMillis) }
            .mapValues { (_, rows) -> rows.map { it.toMinute() } }

    private fun OpenLinkRunDynamics.Minute.toEntity(run: OpenLinkRunDynamics) = RunDynamicsMinuteEntity(
        deviceId = run.deviceId.orEmpty(),
        minuteMillis = startMillis,
        workoutStartMillis = run.workoutStartMillis,
        steps = steps,
        cadenceSpm = cadenceSpm,
        stepTimeCvPercent = stepTimeCvPercent,
        contactMs = contactMs,
        flightMs = flightMs,
        impactG = impactG,
        swingDeg = swingDeg,
        forearmTiltDeg = forearmTiltDeg,
        impactAsymmetryPercent = impactAsymmetryPercent,
        contactAsymmetryPercent = contactAsymmetryPercent,
    )

    private fun RunDynamicsMinuteEntity.toMinute() = DynamicsMinute(
        minuteStart = Instant.ofEpochMilli(minuteMillis),
        steps = steps,
        cadenceSpm = cadenceSpm,
        stepTimeCvPercent = stepTimeCvPercent,
        contactMs = contactMs,
        flightMs = flightMs,
        impactG = impactG,
        swingDeg = swingDeg,
        forearmTiltDeg = forearmTiltDeg,
        impactAsymmetryPercent = impactAsymmetryPercent,
        contactAsymmetryPercent = contactAsymmetryPercent,
    )
}
