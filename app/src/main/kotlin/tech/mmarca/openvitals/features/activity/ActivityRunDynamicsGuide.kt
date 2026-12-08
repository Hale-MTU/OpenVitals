package tech.mmarca.openvitals.features.activity

import androidx.annotation.StringRes
import kotlin.math.max
import kotlin.math.min
import tech.mmarca.healthcalculations.insights.DynamicsSummary
import tech.mmarca.openvitals.R

/**
 * Each figure of a run's dynamics, with what the card shows of it: its name, its unit, the guide
 * range recreational runners are usually told to aim for (null where there is no such norm and
 * only the usual run is a reference), the scale its bar spans, and the advice under it.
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
) {
    CADENCE(R.string.activity_run_dynamics_cadence, R.string.activity_run_dynamics_guide_cadence, "%.0f", "spm", 160.0..185.0, 140.0..200.0, { it.cadenceSpm }),
    CONTACT(R.string.activity_run_dynamics_contact, R.string.activity_run_dynamics_guide_contact, "%.0f", "ms", 200.0..300.0, 150.0..350.0, { it.contactMs }),
    FLIGHT(R.string.activity_run_dynamics_flight, R.string.activity_run_dynamics_guide_flight, "%.0f", "ms", null, 0.0..200.0, { it.flightMs }),
    STEP_VARIABILITY(R.string.activity_run_dynamics_step_variability, R.string.activity_run_dynamics_guide_variability, "%.1f", "%", 0.0..4.0, 0.0..10.0, { it.stepTimeCvPercent }),
    IMPACT(R.string.activity_run_dynamics_impact, R.string.activity_run_dynamics_guide_impact, "%.1f", "g", null, 1.0..6.0, { it.impactG }),
    SWING(R.string.activity_run_dynamics_swing, R.string.activity_run_dynamics_guide_swing, "%.0f", "°", null, 0.0..120.0, { it.swingDeg }),
    FOREARM(R.string.activity_run_dynamics_forearm, R.string.activity_run_dynamics_guide_forearm, "%.0f", "°", null, -45.0..90.0, { it.forearmTiltDeg }),
    IMPACT_BALANCE(R.string.activity_run_dynamics_impact_balance, R.string.activity_run_dynamics_guide_impact_balance, "%.1f", "%", 0.0..5.0, 0.0..15.0, { it.impactAsymmetryPercent }),
    CONTACT_BALANCE(R.string.activity_run_dynamics_contact_balance, R.string.activity_run_dynamics_guide_contact_balance, "%.1f", "%", 0.0..5.0, 0.0..15.0, { it.contactAsymmetryPercent }),
    ;

    /** True inside [target], false outside it, null where there is no guide range. */
    fun withinTarget(value: Double): Boolean? = target?.contains(value)

    /** The bar's span: the figure's scale, widened to take in [values] (this run's and the usual one). */
    fun barScale(vararg values: Double?): ClosedFloatingPointRange<Double> {
        val known = values.filterNotNull()
        return min(scale.start, known.minOrNull() ?: scale.start)..max(scale.endInclusive, known.maxOrNull() ?: scale.endInclusive)
    }
}

/** Where [value] sits on [scale], 0 at its start and 1 at its end. */
internal fun fractionOn(scale: ClosedFloatingPointRange<Double>, value: Double): Float {
    val span = scale.endInclusive - scale.start
    return if (span <= 0.0) 0f else ((value - scale.start) / span).toFloat().coerceIn(0f, 1f)
}
