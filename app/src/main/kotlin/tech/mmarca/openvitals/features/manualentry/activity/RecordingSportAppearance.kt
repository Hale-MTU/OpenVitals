package tech.mmarca.openvitals.features.manualentry.activity

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.automirrored.outlined.DirectionsRun
import androidx.compose.material.icons.automirrored.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.FitnessCenter
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.RecordingSportColor
import tech.mmarca.openvitals.domain.preferences.RecordingSportIcon

@Composable
internal fun ActivityEntryType.sportLabel(): String = customSport?.title ?: stringResource(labelRes)

internal val RecordingSportIcon.vector
    get() = when (this) {
        RecordingSportIcon.RUN -> Icons.AutoMirrored.Outlined.DirectionsRun
        RecordingSportIcon.BIKE -> Icons.AutoMirrored.Outlined.DirectionsBike
        RecordingSportIcon.WALK -> Icons.AutoMirrored.Outlined.DirectionsWalk
        RecordingSportIcon.FITNESS -> Icons.Outlined.FitnessCenter
    }

internal val RecordingSportIcon.labelRes
    get() = when (this) {
        RecordingSportIcon.RUN -> R.string.exercise_type_running
        RecordingSportIcon.BIKE -> R.string.exercise_type_biking
        RecordingSportIcon.WALK -> R.string.exercise_type_walking
        RecordingSportIcon.FITNESS -> R.string.exercise_type_strength_training
    }

@Composable
internal fun RecordingSportColor.tint() = with(MaterialTheme.colorScheme) {
    when (this@tint) {
        RecordingSportColor.PRIMARY -> primary
        RecordingSportColor.SECONDARY -> secondary
        RecordingSportColor.TERTIARY -> tertiary
    }
}
