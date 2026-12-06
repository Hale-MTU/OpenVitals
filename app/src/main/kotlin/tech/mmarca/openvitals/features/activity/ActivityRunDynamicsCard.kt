package tech.mmarca.openvitals.features.activity

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalLocale
import androidx.compose.ui.res.stringResource
import java.util.Locale
import kotlin.math.abs
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.ui.components.DetailRow
import tech.mmarca.openvitals.ui.components.DetailSectionCard

/**
 * The run's dynamics from the watch's motion sensors, each figure with the usual one of the runs
 * before it beside it. Contact and flight time are estimates from the wrist, not a foot pod's.
 */
@Composable
internal fun ActivityRunDynamicsCard(dynamics: ActivityRunDynamics, modifier: Modifier = Modifier) {
    val run = dynamics.summary
    val usual = dynamics.usual
    DetailSectionCard(title = stringResource(R.string.activity_run_dynamics_title), modifier = modifier) {
        Text(
            text = if (usual != null) {
                stringResource(R.string.activity_run_dynamics_usual, dynamics.usualRuns)
            } else {
                stringResource(R.string.activity_run_dynamics_no_usual)
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        DynamicsRow(R.string.activity_run_dynamics_cadence, run.cadenceSpm, usual?.cadenceSpm, "%.0f", "spm")
        DynamicsRow(R.string.activity_run_dynamics_contact, run.contactMs, usual?.contactMs, "%.0f", "ms")
        DynamicsRow(R.string.activity_run_dynamics_flight, run.flightMs, usual?.flightMs, "%.0f", "ms")
        DynamicsRow(R.string.activity_run_dynamics_step_variability, run.stepTimeCvPercent, usual?.stepTimeCvPercent, "%.1f", "%")
        DynamicsRow(R.string.activity_run_dynamics_impact, run.impactG, usual?.impactG, "%.1f", "g")
        DynamicsRow(R.string.activity_run_dynamics_swing, run.swingDeg, usual?.swingDeg, "%.0f", "°")
        DynamicsRow(R.string.activity_run_dynamics_forearm, run.forearmTiltDeg, usual?.forearmTiltDeg, "%.0f", "°")
        DynamicsRow(R.string.activity_run_dynamics_impact_balance, run.impactAsymmetryPercent, usual?.impactAsymmetryPercent, "%.1f", "%")
        DynamicsRow(R.string.activity_run_dynamics_contact_balance, run.contactAsymmetryPercent, usual?.contactAsymmetryPercent, "%.1f", "%")
        Text(
            text = stringResource(R.string.activity_run_dynamics_note),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun DynamicsRow(label: Int, value: Double?, usual: Double?, format: String, unit: String) {
    if (value == null) return
    DetailRow(stringResource(label), runDynamicsValue(value, usual, format, unit, LocalLocale.current.platformLocale))
}

/** "244 ms (usual 251)", or just the value without a usual one. */
internal fun runDynamicsValue(value: Double, usual: Double?, format: String, unit: String, locale: Locale): String {
    val shown = String.format(locale, format, value) + if (unit == "°" || unit == "%") unit else " $unit"
    if (usual == null) return shown
    val usualShown = String.format(locale, format, usual)
    // Signed zero ("-0") reads as a change where there is none.
    return "$shown (Ø ${if (abs(usual) < 1e-9) "0" else usualShown})"
}
