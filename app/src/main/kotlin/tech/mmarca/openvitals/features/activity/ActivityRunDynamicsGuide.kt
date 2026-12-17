package tech.mmarca.openvitals.features.activity

import androidx.annotation.StringRes
import kotlin.math.max
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.healthcalculations.insights.DynamicsSummary
import java.time.Instant
import tech.mmarca.openvitals.R

/**
 * Each figure of a run's dynamics, with what the card shows of it: its name, its unit, the margin its
 * chart's axis leaves around the values, and what it says ([guide]). No figure has a value that is right
 * for every runner, so none has a range to be in: the usual run is the reference. What the research says
 * of each, with its sources, is in docs/features/running-dynamics.md.
 */
internal enum class RunDynamicsFigure(
    @param:StringRes val label: Int,
    @param:StringRes val guide: Int,
    val format: String,
    val unit: String,
    private val axisMargin: Double,
    val value: (DynamicsSummary) -> Double?,
    val minute: (DynamicsMinute) -> Double?,
) {
    CADENCE(R.string.activity_run_dynamics_cadence, R.string.activity_run_dynamics_guide_cadence, "%.0f", "spm", 6.0, { it.cadenceSpm }, { it.cadenceSpm }),
    CONTACT(R.string.activity_run_dynamics_contact, R.string.activity_run_dynamics_guide_contact, "%.0f", "ms", 20.0, { it.contactMs }, { it.contactMs }),
    FLIGHT(R.string.activity_run_dynamics_flight, R.string.activity_run_dynamics_guide_flight, "%.0f", "ms", 20.0, { it.flightMs }, { it.flightMs }),
    STEP_VARIABILITY(R.string.activity_run_dynamics_step_variability, R.string.activity_run_dynamics_guide_variability, "%.1f", "%", 1.0, { it.stepTimeCvPercent }, { it.stepTimeCvPercent }),
    IMPACT(R.string.activity_run_dynamics_impact, R.string.activity_run_dynamics_guide_impact, "%.1f", "g", 0.5, { it.impactG }, { it.impactG }),
    SWING(R.string.activity_run_dynamics_swing, R.string.activity_run_dynamics_guide_swing, "%.0f", "°", 12.0, { it.swingDeg }, { it.swingDeg }),
    FOREARM(R.string.activity_run_dynamics_forearm, R.string.activity_run_dynamics_guide_forearm, "%.0f", "°", 13.5, { it.forearmTiltDeg }, { it.forearmTiltDeg }),
    IMPACT_BALANCE(R.string.activity_run_dynamics_impact_balance, R.string.activity_run_dynamics_guide_impact_balance, "%.1f", "%", 1.5, { it.impactAsymmetryPercent }, { it.impactAsymmetryPercent }),
    CONTACT_BALANCE(R.string.activity_run_dynamics_contact_balance, R.string.activity_run_dynamics_guide_contact_balance, "%.1f", "%", 1.5, { it.contactAsymmetryPercent }, { it.contactAsymmetryPercent }),
    ;

    /**
     * The chart's value axis: [values] with the figure's margin on each side, so a steady run is not
     * blown up into a jagged one, and never below zero for values that are not.
     */
    fun axisRange(values: List<Double>): ClosedFloatingPointRange<Double> {
        val low = values.min()
        val start = low - axisMargin
        return (if (low >= 0.0) max(0.0, start) else start)..(values.max() + axisMargin)
    }
}

/**
 * The points of [figure] over [minutes], the minutes it has no value for left out. A minute's value
 * is its median, so it is drawn at the minute's middle, the last one no later than [sessionEnd].
 */
internal fun runDynamicsPoints(
    minutes: List<DynamicsMinute>,
    figure: RunDynamicsFigure,
    sessionEnd: Instant,
): List<Pair<Instant, Double>> =
    minutes.sortedBy { it.minuteStart }.mapNotNull { minute ->
        val middle = minute.minuteStart.plusSeconds(30).let { if (it.isAfter(sessionEnd)) sessionEnd else it }
        figure.minute(minute)?.let { middle to it }
    }
