package tech.mmarca.openvitals.features.manualentry.activity.recording

import androidx.compose.foundation.shape.CircleShape
import tech.mmarca.openvitals.ui.components.OpenVitalsSurface

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Looper
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.MyLocation
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import java.time.Instant
import kotlinx.coroutines.delay
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.domain.preferences.ActivityRecordingPreferences
import tech.mmarca.openvitals.ui.theme.WorkoutColor

internal data class PreRecordingGpsFixState(
    val hasPrecisePermission: Boolean,
    val gpsProviderEnabled: Boolean,
    val latestLocation: Location?,
    val fixQuality: ActivityGpsFixQuality?,
) {
    val latestPreciseFix: Location?
        get() = latestLocation?.takeIf {
            hasPrecisePermission && gpsProviderEnabled && fixQuality?.isPrecise == true
        }
}

@SuppressLint("MissingPermission")
@Composable
internal fun rememberPreRecordingGpsFixState(
    enabled: Boolean,
    requiredAccuracyMeters: Int = ActivityRecordingPreferences.DefaultRequiredGpsAccuracyMeters,
): PreRecordingGpsFixState {
    val context = LocalContext.current
    val hasPrecisePermission = hasActivityRecordingPreciseLocationPermission(context)
    var latestLocation by remember { mutableStateOf<Location?>(null) }
    var gpsProviderEnabled by remember {
        mutableStateOf(context.isGpsProviderEnabled())
    }
    var now by remember { mutableStateOf(Instant.now()) }

    LaunchedEffect(context, enabled, hasPrecisePermission) {
        while (enabled) {
            now = Instant.now()
            if (hasPrecisePermission) {
                gpsProviderEnabled = context.isGpsProviderEnabled()
            }
            delay(1_000L)
        }
    }

    DisposableEffect(context, enabled, hasPrecisePermission, gpsProviderEnabled) {
        if (!enabled || !hasPrecisePermission || !gpsProviderEnabled) {
            onDispose { }
        } else {
            val locationManager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
            val listener = object : LocationListener {
                override fun onLocationChanged(location: Location) {
                    latestLocation = Location(location)
                }

                override fun onProviderDisabled(provider: String) {
                    if (provider == LocationManager.GPS_PROVIDER) {
                        gpsProviderEnabled = false
                    }
                }

                override fun onProviderEnabled(provider: String) {
                    if (provider == LocationManager.GPS_PROVIDER) {
                        gpsProviderEnabled = true
                    }
                }
            }

            runCatching {
                locationManager.requestLocationUpdates(
                    LocationManager.GPS_PROVIDER,
                    PreRecordingGpsIntervalMillis,
                    PreRecordingGpsDistanceMeters,
                    listener,
                    Looper.getMainLooper(),
                )
                locationManager.getLastKnownLocation(LocationManager.GPS_PROVIDER)
                    ?.let { latestLocation = Location(it) }
            }.onFailure {
                gpsProviderEnabled = false
            }

            onDispose {
                runCatching {
                    locationManager.removeUpdates(listener)
                }
            }
        }
    }

    val fixQuality = latestLocation?.activityGpsFixQuality(now = now, requiredAccuracyMeters = requiredAccuracyMeters.toDouble())
    return PreRecordingGpsFixState(
        hasPrecisePermission = hasPrecisePermission,
        gpsProviderEnabled = gpsProviderEnabled,
        latestLocation = latestLocation,
        fixQuality = fixQuality,
    )
}

@Composable
internal fun PreRecordingGpsFixStatus(
    state: PreRecordingGpsFixState,
    modifier: Modifier = Modifier,
) {
    val isReady = state.latestPreciseFix != null
    val statusColor = if (isReady) {
        WorkoutColor
    } else {
        MaterialTheme.colorScheme.error
    }
    val statusDescription = stringResource(
        if (isReady) {
            R.string.activity_entry_recording_gps_fix
        } else {
            R.string.activity_entry_recording_gps_waiting
        },
    )

    OpenVitalsSurface(
        containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        shape = CircleShape,
        modifier = modifier,
        contentPadding = androidx.compose.foundation.layout.PaddingValues(10.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.MyLocation,
            contentDescription = statusDescription,
            tint = statusColor,
            modifier = Modifier.size(24.dp),
        )
    }
}

internal fun activityRecordingLocationPermissions(): Array<String> =
    arrayOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.ACCESS_COARSE_LOCATION,
    )

internal fun hasActivityRecordingPreciseLocationPermission(context: Context): Boolean =
    ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.ACCESS_FINE_LOCATION,
    ) == PackageManager.PERMISSION_GRANTED

internal fun hasActivityRecordingNotificationPermission(context: Context): Boolean =
    ActivityRecordingController.hasNotificationPermission(context)

internal fun Context.isGpsProviderEnabled(): Boolean =
    runCatching {
        (getSystemService(Context.LOCATION_SERVICE) as LocationManager)
            .isProviderEnabled(LocationManager.GPS_PROVIDER)
    }.getOrDefault(false)

internal const val PreRecordingGpsIntervalMillis = 1_000L
internal const val PreRecordingGpsDistanceMeters = 0f
