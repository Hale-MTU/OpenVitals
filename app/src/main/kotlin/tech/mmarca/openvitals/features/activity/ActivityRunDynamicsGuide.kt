package tech.mmarca.openvitals.features.activity

import androidx.annotation.StringRes
import kotlin.math.max
import tech.mmarca.healthcalculations.insights.DynamicsMinute
import tech.mmarca.healthcalculations.insights.DynamicsSummary
import java.time.Instant
import tech.mmarca.openvitals.R

/**
 * Each figure of a run's dynamics, with what the card shows of it: its name, its unit, the guide
 * range recreational runners are usually told to aim for (null where there is no such norm and
 * only the usual run is a reference), the least its chart's value axis spans, and the advice
 * under it.
 *
 * The guide ranges are rules of thumb from running research, not norms for one runner: cadence
 * from the 160–180 most recreational runners run at and the 5–10 % rise that lowers the load on
 * knee and hip (Heiderscheit et al., 2011); ground contact from the 200–300 ms of recreational
 * runners (wrist estimates, so a range rather than a target); step time variability and the
 * left/right balances from the few per cent of a steady, even gait.
 */
internal enum class RunDynamicsFigure(
    @param:StringRes val label: Int,
    @param:StringRes val guide: Int,
    val format: String,
    val unit: String,
    val target: ClosedFloatingPointRange<Double>?,
    private val scale: ClosedFloatingPointRange<Double>,
    val value: (DynamicsSummary) -> Double?,
    val minute: (DynamicsMinute) -> Double?,
) {
    CADENCE(R.string.activity_run_dynamics_cadence, R.string.activity_run_dynamics_guide_cadence, "%.0f", "spm", 160.0..185.0, 140.0..200.0, { it.cadenceSpm }, { it.cadenceSpm }),
    CONTACT(R.string.activity_run_dynamics_contact, R.string.activity_run_dynamics_guide_contact, "%.0f", "ms", 200.0..300.0, 150.0..350.0, { it.contactMs }, { it.contactMs }),
    FLIGHT(R.string.activity_run_dynamics_flight, R.string.activity_run_dynamics_guide_flight, "%.0f", "ms", null, 0.0..200.0, { it.flightMs }, { it.flightMs }),
    STEP_VARIABILITY(R.string.activity_run_dynamics_step_variability, R.string.activity_run_dynamics_guide_variability, "%.1f", "%", 0.0..4.0, 0.0..10.0, { it.stepTimeCvPercent }, { it.stepTimeCvPercent }),
    IMPACT(R.string.activity_run_dynamics_impact, R.string.activity_run_dynamics_guide_impact, "%.1f", "g", null, 1.0..6.0, { it.impactG }, { it.impactG }),
    SWING(R.string.activity_run_dynamics_swing, R.string.activity_run_dynamics_guide_swing, "%.0f", "°", null, 0.0..120.0, { it.swingDeg }, { it.swingDeg }),
    FOREARM(R.string.activity_run_dynamics_forearm, R.string.activity_run_dynamics_guide_forearm, "%.0f", "°", null, -45.0..90.0, { it.forearmTiltDeg }, { it.forearmTiltDeg }),
    IMPACT_BALANCE(R.string.activity_run_dynamics_impact_balance, R.string.activity_run_dynamics_guide_impact_balance, "%.1f", "%", 0.0..5.0, 0.0..15.0, { it.impactAsymmetryPercent }, { it.impactAsymmetryPercent }),
    CONTACT_BALANCE(R.string.activity_run_dynamics_contact_balance, R.string.activity_run_dynamics_guide_contact_balance, "%.1f", "%", 0.0..5.0, 0.0..15.0, { it.contactAsymmetryPercent }, { it.contactAsymmetryPercent }),
    ;

    /** True inside [target], false outside it, null where there is no guide range. */
    fun withinTarget(value: Double): Boolean? = target?.contains(value)

    /**
     * The chart's value axis: [values] and the guide range, with a margin of a tenth of the
     * figure's scale on each side, never below zero for a figure that cannot go below it. The
     * scale alone when there is nothing to show.
     */
    fun axisRange(values: List<Double>): ClosedFloatingPointRange<Double> {
        val shown = values + listOfNotNull(target?.start, target?.endInclusive)
        val low = shown.minOrNull() ?: return scale
        val high = shown.maxOrNull() ?: return scale
        val margin = (scale.endInclusive - scale.start) / 10
        val floor = if (scale.start >= 0.0) 0.0 else Double.NEGATIVE_INFINITY
        return max(floor, low - margin)..(high + margin)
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
