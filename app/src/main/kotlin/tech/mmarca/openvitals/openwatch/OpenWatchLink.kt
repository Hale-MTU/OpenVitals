package tech.mmarca.openvitals.openwatch

import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Instant
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import tech.mmarca.openlink.OpenLink
import tech.mmarca.openlink.OpenLinkDeviceKind
import tech.mmarca.openlink.OpenLinkEcgRecording
import tech.mmarca.openlink.OpenLinkLiveSubscription
import tech.mmarca.openlink.OpenLinkRecordingPhase
import tech.mmarca.openlink.OpenLinkRecordingProgress
import tech.mmarca.openlink.OpenLinkRecordingRequest
import tech.mmarca.openlink.OpenLinkSampleType
import tech.mmarca.openlink.client.OpenLinkClient
import tech.mmarca.openlink.client.OpenLinkStatus
import tech.mmarca.openvitals.BuildConfig
import tech.mmarca.openvitals.R
import tech.mmarca.openvitals.core.performance.AppForegroundGate
import tech.mmarca.openvitals.data.repository.contract.BodyProfilePreferences
import tech.mmarca.openvitals.data.repository.contract.RunDynamicsRepository
import tech.mmarca.openvitals.domain.model.sensorCapabilitiesForExercise
import tech.mmarca.openvitals.features.manualentry.activity.recording.ActivityRecordingController

/**
 * OpenVitals' side of OpenLink, the control channel to OpenWatch (openlink/docs/spec.md).
 * Health data still comes through Health Connect; this carries the rest:
 *
 * - the body profile, both ways, last writer wins;
 * - the daily water goal, both ways, the later change winning, and the units, from here only
 *   ([OpenWatchSharedSettings]);
 * - the elevation tiles imported here, to OpenWatch only, while altitude correction is on
 *   ([OpenWatchElevationTiles]);
 * - the paired watches for the dashboard tile, and "sync now";
 * - the runs' dynamics a watch worked out, read on connecting and when OpenWatch tells of a
 *   workout's write, kept in [RunDynamicsRepository];
 * - the ECGs a Wear OS watch recorded, with their traces, read only when a report includes them
 *   and never kept here ([ecgRecordings]);
 * - while an activity records, a session that keeps the watch streaming, and the live
 *   readings of every device OpenWatch has that the workout reads (a watch's or a strap's heart
 *   rate, a bike's power, cadence, speed and wheel distance, a foot pod's speed and cadence)
 *   into the recording ([OpenWatchSensors]); while the setup screen shows a workout's sensors,
 *   the same readings with no session. A heart rate in Health Connect already (a strap's, which
 *   OpenWatch writes; earbuds', read back) is counted and not written again
 *   ([tech.mmarca.openlink.OpenLinkDevice.storedLiveSampleTypes]).
 *
 * Bound while the app is in the foreground or a recording runs, never otherwise, so
 * OpenWatch is not kept alive for nothing.
 */
@Singleton
class OpenWatchLink @Inject constructor(
    @ApplicationContext private val context: Context,
    private val foregroundGate: AppForegroundGate,
    private val recording: ActivityRecordingController,
    private val sensors: OpenWatchSensors,
    private val profiles: BodyProfilePreferences,
    private val sharedSettings: OpenWatchSharedSettings,
    private val elevationTiles: OpenWatchElevationTiles,
    private val runDynamics: RunDynamicsRepository,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val stamp = ProfileStamp(prefs.getLong(KEY_PROFILE_AT, 0L), prefs.getString(KEY_PROFILE_SIGNATURE, null))

    /** The release build of OpenWatch if installed, else its debug build. */
    val hostPackage: String = HostPackages.firstOrNull { isInstalled(it) } ?: HostPackages.first()

    private val client = OpenLinkClient(
        context = context,
        hostPackage = hostPackage,
        requestedCapabilities = OpenLink.ALL_CAPABILITIES,
        appVersion = BuildConfig.VERSION_NAME,
        knownHostSigners = context.resources.getStringArray(R.array.openwatch_known_signers).toSet(),
    )

    val status: StateFlow<OpenLinkStatus> = client.status

    val devices = client.devices

    /** What OpenWatch reports for the recording sessions this app opened (version 2: also workouts a watch records). */
    val recordingStates = client.recordingStates

    /** The live figures of the workouts a watch records for this app (contract version 8); no replay, shown, never logged. */
    val recordingMetrics = client.recordingMetrics

    private val _profileSyncedAtMillis = MutableStateFlow(prefs.getLong(KEY_PROFILE_SYNCED_AT, 0L))

    /** When a body profile last went to OpenWatch or came from it; 0 if never. */
    val profileSyncedAtMillis: StateFlow<Long> = _profileSyncedAtMillis.asStateFlow()

    private val _profileUpdatedAtMillis = MutableStateFlow(stamp.updatedAtMillis)

    /** When the shared profile last changed on either side; 0 or 1 for one older than the link. */
    val profileUpdatedAtMillis: StateFlow<Long> = _profileUpdatedAtMillis.asStateFlow()

    /** What Settings, OpenWatch shows: the one status line and, once connected, the details. */
    val summary: StateFlow<OpenWatchLinkSummary> =
        combine(client.status, client.devices, profileSyncedAtMillis) { status, devices, syncedAt ->
            openWatchLinkSummary(status, devices, syncedAt)
        }.distinctUntilChanged().stateIn(scope, SharingStarted.Eagerly, OpenWatchLinkSummary.Connecting)

    /** The dashboard tile, or null for none. */
    val tile: StateFlow<OpenWatchTileDisplay?> = combine(client.status, client.devices, ::openWatchTile)
        .distinctUntilChanged()
        .stateIn(scope, SharingStarted.Eagerly, null)

    private var started = false
    private var session: String? = null
    private var previewSession: String? = null

    /** The last progress sent for [session]: its figures go once more, as stopped, when the recording ends. */
    @Volatile
    private var lastProgress: OpenLinkRecordingProgress? = null

    @Synchronized
    fun start() {
        if (started) return
        started = true
        scope.launch {
            combine(foregroundGate.foregroundFlow, recording.state.map { it.isActive }) { foreground, recording ->
                foreground || recording
            }.distinctUntilChanged().collect { wanted ->
                if (wanted) {
                    client.refresh()
                    client.start()
                } else {
                    client.stop()
                }
            }
        }
        scope.launch {
            profiles.bodyProfileFlow.collect { profile ->
                // A change is stamped now; the profile the app starts with is offered again
                // as it stands, so OpenWatch gets it even if an earlier push never got there.
                val push = synchronized(stamp) {
                    stamp.onLocal(profile, System.currentTimeMillis()).also { saveStamp() } ?: stamp.current(profile)
                }
                push?.let(client::setProfile)
            }
        }
        scope.launch {
            client.hostProfile.filterNotNull().collect { remote ->
                val adopt = synchronized(stamp) { stamp.onRemote(remote).also { saveStamp() } }
                adopt?.let(profiles::setBodyProfile)
            }
        }
        scope.launch { sharedSettings.offers.collect { client.setSettings(it) } }
        scope.launch { client.hostSettings.collect(sharedSettings::onHostSettings) }
        // Every tile is named; the library hands over the files OpenWatch says it lacks.
        scope.launch { elevationTiles.offers.collect { client.setElevationTiles(it, elevationTiles::open) } }
        scope.launch {
            client.profileExchangedAtMillis.filter { it > 0 }.collect { at ->
                _profileSyncedAtMillis.value = at
                prefs.edit { putLong(KEY_PROFILE_SYNCED_AT, at) }
            }
        }
        scope.launch {
            recording.state
                .map { if (it.isActive) RecordingKey(it.startTime, it.exerciseType) else null }
                .distinctUntilChanged()
                .collect(::onRecordingChanged)
        }
        scope.launch { sensors.preview.collect(::onPreviewChanged) }
        scope.launch {
            // Where the recording stands, once a second and at once when it pauses or resumes, for a band
            // that shows the phone's workout; the library sends it only to a host on OpenLink version 6.
            recording.state
                .map { if (it.isActive) it.status else null }
                .distinctUntilChanged()
                .collectLatest { status ->
                    if (status == null) return@collectLatest
                    while (true) {
                        sendProgress()
                        delay(PROGRESS_MILLIS)
                    }
                }
        }
        scope.launch {
            // On each connection, and on each workout OpenWatch tells of: a run's new dynamics come as one.
            merge(
                client.status.filter { it is OpenLinkStatus.Connected }.map { },
                client.dataWritten.filter { EXERCISE_SESSION in it.recordTypes }.map { },
            ).collectLatest { readRunDynamics() }
        }
        scope.launch {
            client.liveBatches.collect { batch ->
                val device = client.devices.value.firstOrNull { it.id == batch.deviceId }
                val name = device?.displayName ?: "OpenWatch"
                // In Health Connect already (a strap's, earbuds'): shown and counted, never written again.
                val stored = device?.storedLiveSampleTypes.orEmpty()
                val strap = device?.kind == STRAP_KIND
                batch.samples.forEach { sample ->
                    sensors.accept(
                        sourceId = SOURCE_PREFIX + batch.deviceId,
                        displayName = name,
                        type = sample.type,
                        value = sample.value,
                        at = Instant.ofEpochMilli(sample.atMillis),
                        stored = sample.type in stored,
                        strap = strap,
                    )
                }
            }
        }
    }

    fun requestSync(deviceId: String) = client.requestSync(deviceId)

    /**
     * Every run OpenWatch holds of the last [RunDynamicsRepository.READ_BACK], not only those after
     * the newest kept: a run that reached OpenWatch late (a second watch, a later sync) or grew
     * comes too. A minute kept before is replaced, so reading one twice costs nothing.
     */
    private suspend fun readRunDynamics() {
        runCatching {
            val runs = client.runDynamics(System.currentTimeMillis() - RunDynamicsRepository.READ_BACK.toMillis())
            runDynamics.store(runs)
            if (runs.isNotEmpty()) Log.i(TAG, "kept ${runs.size} run(s) of dynamics")
        }.onFailure { if (it is CancellationException) throw it else Log.w(TAG, "run dynamics not kept", it) }
    }

    /** Whether OpenWatch lets this app read the ECGs its watches recorded (OpenLink version 5). */
    fun ecgGranted(): Boolean = client.status.value.grantsEcg()

    /** [ecgGranted] as it changes: a grant given or taken back on OpenWatch's Connected apps screen. */
    val ecgGrants: Flow<Boolean> = client.status.map { it.grantsEcg() }.distinctUntilChanged()

    private fun OpenLinkStatus.grantsEcg(): Boolean =
        (this as? OpenLinkStatus.Connected)?.state?.grantedCapabilities?.contains(OpenLink.CAPABILITY_ECG) == true

    /**
     * The ECGs OpenWatch holds that were recorded after [sinceMillis], oldest first, with their
     * traces. Read when a report asks, never kept here. Throws when they could not be read (no
     * grant, no connection, a failed call), so a report never says no ECG was recorded for that.
     */
    suspend fun ecgRecordings(sinceMillis: Long): List<OpenLinkEcgRecording> {
        check(ecgGranted()) { "OpenWatch does not let this app read its ECGs" }
        val recordings = client.ecgRecordings(sinceMillis)
        // The client answers a failed call with an empty list and drops the connection; this tells the two apart.
        check(ecgGranted()) { "The ECGs could not be read from OpenWatch" }
        return recordings
    }

    fun startRecording(request: OpenLinkRecordingRequest) = client.startRecording(request)

    fun pauseRecording(sessionId: String) = client.pauseRecording(sessionId)

    fun resumeRecording(sessionId: String) = client.resumeRecording(sessionId)

    fun stopRecording(sessionId: String) = client.stopRecording(sessionId)

    /** A lap, or the next step of a plan; only for a device that offered [tech.mmarca.openlink.OpenLinkRecordingFeature.LAP]. */
    fun lapRecording(sessionId: String) = client.lapRecording(sessionId)

    /**
     * "Sync now" for the body profile: offers this side's profile again, and the exchange
     * time moves once it is sent. OpenWatch keeps it only if it is newer; a newer one of
     * OpenWatch's came over when the link connected. False when there is nothing to send
     * (no profile entered here yet).
     */
    fun syncProfileNow(): Boolean {
        val push = synchronized(stamp) { stamp.current(profiles.bodyProfile()) } ?: return false
        client.setProfile(push)
        return true
    }

    /**
     * The user chose to connect to the app installed under OpenWatch's name although it is
     * signed with [signerSha256], a key the OpenWatch project does not use (a build of their
     * own, or another store's). The choice holds for that key only.
     */
    fun trustHost(signerSha256: String) = client.trustHost(signerSha256)

    /** Looks for OpenWatch again, for when the user may just have installed or updated it. */
    fun refresh() = client.refresh()

    /**
     * Opens OpenWatch: its consent screen while it waits for an answer about OpenVitals,
     * else its home screen. Call it from a tap: the consent screen opens on the strength of
     * this app being on screen. False if neither could be opened.
     */
    fun open(context: Context): Boolean {
        if (client.openConsent(context)) return true
        val launch = context.packageManager.getLaunchIntentForPackage(hostPackage) ?: return false
        return runCatching { context.startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)); true }.getOrDefault(false)
    }

    private data class RecordingKey(val startTime: Instant?, val exerciseType: Int?)

    private fun sendProgress() {
        val id = session ?: return
        val state = recording.state.value.takeIf { it.isActive } ?: return
        val progress = recordingProgress(id, state, Instant.now())
        lastProgress = progress
        client.setRecordingProgress(progress)
    }

    private fun onRecordingChanged(key: RecordingKey?) {
        session?.let { previous ->
            // The band ends the workout it showed with the recording's last figures, before the session ends.
            lastProgress?.takeIf { it.sessionId == previous }?.let { last ->
                client.setRecordingProgress(last.copy(atMillis = System.currentTimeMillis(), phase = OpenLinkRecordingPhase.STOPPED))
            }
            lastProgress = null
            client.unsubscribeLive(previous)
            client.stopRecording(previous)
            sensors.clearSources()
            session = null
        }
        val startTime = key?.startTime ?: return
        val id = "openvitals-" + startTime.toEpochMilli()
        session = id
        client.startRecording(
            OpenLinkRecordingRequest(sessionId = id, exerciseType = key.exerciseType ?: 0, startedAtMillis = startTime.toEpochMilli()),
        )
        client.subscribeLive(OpenLinkLiveSubscription(sessionId = id, types = workoutSampleTypes(key.exerciseType ?: 0)))
        Log.i(TAG, "asked OpenWatch to stream for a recording")
    }

    /**
     * The setup screen shows the sensors of a workout of [exerciseType] (null: it shows none): the
     * readings come with no session, so nothing records on a watch, until the recording's own.
     */
    @Synchronized
    private fun onPreviewChanged(exerciseType: Int?) {
        previewSession?.let(client::unsubscribeLive)
        previewSession = null
        if (exerciseType == null || session != null) return
        val id = "openvitals-preview-" + System.currentTimeMillis()
        previewSession = id
        client.subscribeLive(OpenLinkLiveSubscription(sessionId = id, types = workoutSampleTypes(exerciseType)))
    }

    /** What a workout of [exerciseType] reads: a heart rate always, a bike's figures on a ride, a run's on foot. */
    private fun workoutSampleTypes(exerciseType: Int): Set<OpenLinkSampleType> =
        liveSampleTypes(sensorCapabilitiesForExercise(exerciseType))

    private fun saveStamp() {
        prefs.edit {
            putLong(KEY_PROFILE_AT, stamp.updatedAtMillis)
            putString(KEY_PROFILE_SIGNATURE, stamp.signature)
        }
        _profileUpdatedAtMillis.value = stamp.updatedAtMillis
    }

    private fun isInstalled(packageName: String): Boolean =
        context.packageManager.queryIntentServices(Intent(OpenLink.ACTION_HOST).setPackage(packageName), 0).isNotEmpty()

    private companion object {
        const val TAG = "OpenWatchLink"
        const val PREFS = "openwatch_link"
        const val KEY_PROFILE_AT = "profile_updated_at"
        const val KEY_PROFILE_SIGNATURE = "profile_signature"
        const val KEY_PROFILE_SYNCED_AT = "profile_synced_at"
        const val SOURCE_PREFIX = "openwatch:"

        /** The kind OpenWatch gives a chest strap, a bike's sensor and a foot pod: a strap's heart rate goes first. */
        val STRAP_KIND = OpenLinkDeviceKind("SENSOR")
        const val PROGRESS_MILLIS = 1_000L

        /** The record type OpenWatch announces a workout's write with, and a run's new dynamics too. */
        const val EXERCISE_SESSION = "ExerciseSession"
        val HostPackages = listOf("tech.mmarca.openwatch", "tech.mmarca.openwatch.debug")
    }
}
