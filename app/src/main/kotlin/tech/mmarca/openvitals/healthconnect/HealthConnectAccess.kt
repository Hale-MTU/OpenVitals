package tech.mmarca.openvitals.healthconnect

import android.content.Context
import androidx.health.connect.client.HealthConnectClient
import dagger.hilt.android.qualifiers.ApplicationContext
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.AppForegroundGate
import tech.mmarca.openvitals.core.performance.HealthDataWriteEpoch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * The one holder of the Health Connect client and of what stands in front of it: the reader
 * support (permits, pacer, backoff, tally), the permission service and the availability service.
 *
 * [HealthConnectManager] builds its readers on [readerSupport]. Anything that must reach Health
 * Connect itself, whatever the readers are given to read from, takes [source].
 */
@Singleton
class HealthConnectAccess @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val syncGate: HealthConnectSyncGate,
    mindfulnessGate: MindfulnessIntegrationGate,
    private val foregroundGate: AppForegroundGate,
    private val writeEpoch: HealthDataWriteEpoch,
) {
    private val diagnostics = HealthConnectDiagnostics(context)

    internal val availabilityService = HealthConnectAvailabilityService(
        context = context,
        diagnostics = diagnostics,
        foregroundEpoch = { foregroundGate.foregroundEpoch },
    )

    internal val permissionService = HealthConnectPermissionService(
        context = context,
        clientProvider = ::source,
        availabilityService = availabilityService,
        diagnostics = diagnostics,
        mindfulnessIntegrationEnabled = { mindfulnessGate.isEnabled },
        foregroundEpoch = { foregroundGate.foregroundEpoch },
    )

    internal val readerSupport = HealthConnectReaderSupport(
        clientProvider = ::source,
        sourceProvider = ::source,
        diagnostics = diagnostics,
        rateLimitMessage = { retryAfterMillis ->
            context.getString(
                R.string.message_health_connect_rate_limited,
                retryAfterMinutes(retryAfterMillis),
            )
        },
        syncEnabled = { syncGate.isEnabled },
    )

    /** Built once: below Android 14 `getOrCreate` makes a new service-backed client on every call. */
    @Volatile
    private var cachedSource: HealthConnectClient? = null

    /** Health Connect itself. Every write through it bumps the write epoch. */
    internal fun source(): HealthConnectClient =
        cachedSource
            ?: WriteCountingHealthConnectClient(HealthConnectClient.getOrCreate(context), writeEpoch::bump)
                .also { cachedSource = it }
}
