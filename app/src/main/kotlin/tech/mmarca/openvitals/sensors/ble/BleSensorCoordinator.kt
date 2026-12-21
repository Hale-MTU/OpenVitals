package tech.mmarca.openvitals.sensors.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Context
import android.os.Handler
import android.os.HandlerThread
import android.os.Build
import android.os.ParcelUuid
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.time.Duration
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlin.coroutines.resume
import tech.mmarca.openvitals.data.repository.BleDeviceRepository
import tech.mmarca.openvitals.domain.model.BleConnectionStatus
import tech.mmarca.openvitals.domain.model.BleDeviceConnectionStatus
import tech.mmarca.openvitals.domain.model.BleDiscoveredDevice
import tech.mmarca.openvitals.domain.model.BleRecordingMetrics
import tech.mmarca.openvitals.domain.model.BleRecordingSampleBuffer
import tech.mmarca.openvitals.domain.model.BleSensorCapability
import tech.mmarca.openvitals.domain.model.BleSensorDevice

@Singleton
class BleSensorCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val deviceRepository: BleDeviceRepository,
) {
    private val bleThread = HandlerThread("OpenVitalsBle").apply { start() }
    private val bleHandler = Handler(bleThread.looper)
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter? = bluetoothManager.adapter

    /**
     * Guards everything below it. The app calls in from the main thread and from the
     * recording service, while the sensors call back on [bleThread] and iterate the same
     * maps. Unguarded, a reconnect during a notification threw
     * ConcurrentModificationException, or dropped samples written on the other thread.
     */
    private val stateLock = Any()
    private val connections = linkedMapOf<String, BleGattConnection>()
    private val capabilityOwners = mutableMapOf<BleSensorCapability, BleSensorDevice>()
    private var sampleBuffer = BleRecordingSampleBuffer()
    private var recordingActive = false

    /**
     * Heart rate from outside Bluetooth GATT: a watch streaming through OpenWatch, or earbuds
     * OpenWatch reads back from Health Connect (openwatch/OpenWatchLink). Used only while no
     * strap gives heart rate, so a strap the user added always wins.
     */
    private val externalHeartRates = ExternalHeartRates()

    /**
     * Running cadence from outside Bluetooth GATT, steps a minute: a band showing the phone's
     * workout through OpenWatch. Used only while no foot pod gives cadence.
     */
    private var externalCadence: Pair<Long, Instant>? = null

    /** Addresses of the sensors the phone forgot. Each connects once [connectScanCallback] sees it. */
    private val awaitingScan = mutableSetOf<String>()
    private var connectScanCallback: ScanCallback? = null

    // A fast scan drains the battery, and Android mutes any scan after 30 minutes.
    // So the scan drops to low power, and starts over before Android mutes it.
    private val connectScanRestart = Runnable {
        synchronized(stateLock) { restartConnectScan(ScanSettings.SCAN_MODE_LOW_POWER) }
    }

    private val _metrics = MutableStateFlow(BleRecordingMetrics())
    val metrics: StateFlow<BleRecordingMetrics> = _metrics.asStateFlow()

    private val _discoveredDevices = MutableStateFlow<List<BleDiscoveredDevice>>(emptyList())
    val discoveredDevices: StateFlow<List<BleDiscoveredDevice>> = _discoveredDevices.asStateFlow()

    private var scanCallback: ScanCallback? = null
    private val scanResults = ConcurrentHashMap<String, BleDiscoveredDevice>()

    private var metricsTimeoutTickerScheduled = false
    private val metricsTimeoutTicker = object : Runnable {
        override fun run() = synchronized(stateLock) {
            metricsTimeoutTickerScheduled = false
            if (!hasMetricsToAge()) return
            // Refresh displayed metrics only; samples are recorded on BLE notifications.
            // An external source's reading ages out here too: none may come after its last.
            publishMetrics(recordSamples = false)
            scheduleMetricsTimeoutTicker()
        }
    }

    /** Whether a recording would try to connect to a sensor. */
    fun hasSavedSensors(): Boolean = deviceRepository.resolveCapabilityAssignments().isNotEmpty()

    fun currentSampleBuffer(): BleRecordingSampleBuffer = synchronized(stateLock) { sampleBuffer }

    private fun assignments(capabilities: Set<BleSensorCapability>): Map<BleSensorCapability, BleSensorDevice> =
        deviceRepository.resolveCapabilityAssignments().filterKeys { it in capabilities }

    /** [capabilities] is what the workout reads. A strength session skips the bike sensors. */
    fun startRecording(capabilities: Set<BleSensorCapability>) = synchronized(stateLock) {
        recordingActive = true
        sampleBuffer = BleRecordingSampleBuffer()
        if (connections.isEmpty() || capabilityOwners.toMap() != assignments(capabilities)) {
            refreshConnections(capabilities)
        } else {
            publishMetrics(recordSamples = true)
            scheduleMetricsTimeoutTicker()
        }
    }

    /**
     * A heart-rate reading from an external source at [at], [stored] when it is in Health Connect
     * already. Recorded into the session's samples when no strap gives heart rate, and a stored
     * one only while no source that streams as it measures is fresh; a stored sample is kept as
     * such, counted in the workout's figures and not written again. Shown with the source as a
     * sensor.
     */
    fun acceptExternalHeartRate(
        sourceId: String,
        displayName: String,
        bpm: Long,
        at: Instant,
        stored: Boolean = false,
    ) = synchronized(stateLock) {
        val now = Instant.now()
        val recordable = externalHeartRates.accept(ExternalHeartRate(sourceId, displayName, bpm, at, stored), now)
        _metrics.value = collectMetrics(now)
        scheduleMetricsTimeoutTicker()
        if (!recordingActive || !recordable) return@synchronized
        if (connectionForCapability(BleSensorCapability.HEART_RATE)?.heartRateAggregator?.current(now) != null) return@synchronized
        sampleBuffer = sampleBuffer.withHeartRateSample(at, bpm, stored)
    }

    /**
     * A running cadence, steps a minute, from an external source at [at]: recorded as the
     * recording's cadence when no foot pod gives one, as the heart rate is.
     */
    fun acceptExternalCadence(stepsPerMinute: Long, at: Instant) = synchronized(stateLock) {
        externalCadence = stepsPerMinute to at
        val now = Instant.now()
        _metrics.value = collectMetrics(now)
        scheduleMetricsTimeoutTicker()
        if (recordingActive && connectionForCapability(BleSensorCapability.RUNNING_SPEED_CADENCE)?.runningAggregator?.current(now) == null) {
            sampleBuffer = sampleBuffer.withStepsCadenceSample(at, stepsPerMinute)
        }
    }

    /** The external sources went away (their session ended): drop their heart rate and cadence from the metrics. */
    fun clearExternalHeartRate() = synchronized(stateLock) {
        if (externalHeartRates.isEmpty() && externalCadence == null) return@synchronized
        externalHeartRates.clear()
        externalCadence = null
        _metrics.value = collectMetrics()
    }

    fun stopRecording(): BleRecordingSampleBuffer = synchronized(stateLock) {
        recordingActive = false
        externalHeartRates.clear()
        externalCadence = null
        disconnectAll()
        val buffer = sampleBuffer.trimmed()
        sampleBuffer = BleRecordingSampleBuffer()
        _metrics.value = BleRecordingMetrics()
        buffer
    }

    fun refreshConnections(capabilities: Set<BleSensorCapability>) = synchronized(stateLock) {
        disconnectAll()
        capabilityOwners.clear()
        assignments(capabilities).forEach { (capability, device) ->
            capabilityOwners[capability] = device
        }
        val grouped = capabilityOwners.entries.groupBy({ it.value.address }, { it.key })
        grouped.forEach { (address, capabilities) ->
            val device = capabilityOwners.values.first { it.address == address }
            val connection = BleGattConnection(
                context = context,
                deviceId = device.id,
                displayName = device.displayName,
                address = address,
                capabilities = capabilities.toSet(),
                wheelCircumferenceMm = device.wheelCircumferenceMm,
                listener = connectionListener,
                callbackHandler = bleHandler,
            )
            connections[address] = connection
            if (connection.isBonded()) {
                connection.connect()
            } else {
                connection.awaitScan()
                awaitingScan += address
            }
        }
        startConnectScan(ScanSettings.SCAN_MODE_LOW_LATENCY)
        publishMetrics()
        scheduleMetricsTimeoutTicker()
    }

    fun disconnectAll() = synchronized(stateLock) {
        stopMetricsTimeoutTicker()
        stopConnectScan()
        awaitingScan.clear()
        connections.values.forEach { it.disconnect() }
        connections.clear()
        capabilityOwners.clear()
        publishMetrics()
    }

    /**
     * Scans for the sensors in [awaitingScan]. The device in a scan result carries the
     * address type, so its connect gets through where a connect by address does not.
     * Without a scan the sensors connect by address, as before.
     */
    @SuppressLint("MissingPermission")
    private fun startConnectScan(scanMode: Int) {
        if (awaitingScan.isEmpty()) return
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                connectScanned(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { connectScanned(it) }
            }

            override fun onScanFailed(errorCode: Int) {
                Log.w(TAG, "Sensor scan failed: $errorCode")
                synchronized(stateLock) {
                    if (connectScanCallback !== this) return@synchronized
                    stopConnectScan()
                    if (errorCode == ScanCallback.SCAN_FAILED_SCANNING_TOO_FREQUENTLY) {
                        // Android allows five scan starts per 30 seconds. A sensor that
                        // drops and returns in a loop uses them up. Wait the window out.
                        bleHandler.postDelayed(connectScanRestart, CONNECT_SCAN_RETRY_MS)
                    } else {
                        connectAwaitingByAddress()
                    }
                }
            }
        }
        val scanner = bluetoothAdapter?.bluetoothLeScanner
        val started = scanner != null && hasBluetoothScanPermission(context) && runCatching {
            scanner.startScan(
                awaitingScan.map { ScanFilter.Builder().setDeviceAddress(it).build() },
                ScanSettings.Builder().setScanMode(scanMode).build(),
                callback,
            )
        }.onFailure { Log.w(TAG, "Sensor scan refused: ${it.message}") }.isSuccess
        if (!started) {
            connectAwaitingByAddress()
            return
        }
        connectScanCallback = callback
        val restartDelayMs = if (scanMode == ScanSettings.SCAN_MODE_LOW_LATENCY) {
            CONNECT_SCAN_FAST_MS
        } else {
            CONNECT_SCAN_RESTART_MS
        }
        bleHandler.postDelayed(connectScanRestart, restartDelayMs)
    }

    private fun restartConnectScan(scanMode: Int) {
        stopConnectScan()
        startConnectScan(scanMode)
    }

    @SuppressLint("MissingPermission")
    private fun stopConnectScan() {
        bleHandler.removeCallbacks(connectScanRestart)
        connectScanCallback?.let { callback ->
            runCatching { bluetoothAdapter?.bluetoothLeScanner?.stopScan(callback) }
        }
        connectScanCallback = null
    }

    private fun connectScanned(result: ScanResult) {
        synchronized(stateLock) {
            val device = result.device ?: return
            val address = device.address.uppercase()
            if (!awaitingScan.remove(address)) return
            connections[address]?.connect(device)
            if (awaitingScan.isEmpty()) stopConnectScan()
        }
    }

    private fun connectAwaitingByAddress() {
        awaitingScan.forEach { connections[it]?.connect() }
        awaitingScan.clear()
    }

    @SuppressLint("MissingPermission")
    fun startScan(showAllDevices: Boolean = false) {
        stopScan()
        scanResults.clear()
        publishScanResults()
        val adapter = bluetoothAdapter ?: return
        if (!adapter.isEnabled) return

        val filters = if (showAllDevices) {
            emptyList()
        } else {
            BleUuids.SCAN_SERVICE_UUIDS.map { serviceUuid ->
                ScanFilter.Builder()
                    .setServiceUuid(ParcelUuid(serviceUuid))
                    .build()
            }
        }
        val callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                addScanResult(result)
            }

            override fun onBatchScanResults(results: MutableList<ScanResult>) {
                results.forEach { addScanResult(it) }
            }
        }
        scanCallback = callback
        try {
            adapter.bluetoothLeScanner?.startScan(
                filters,
                ScanSettings.Builder()
                    .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                    .build(),
                callback,
            )
        } catch (error: SecurityException) {
            // A revoked grant must not crash the add-device flow.
            Log.w(TAG, "BLE scan refused: ${error.message}")
            scanCallback = null
            return
        }
        // A car, a CPAP or a mesh radio is paired too: only a paired sensor joins the list, unless
        // every device is shown.
        bondedDevices().forEach { device ->
            val capabilities = BleUuids.capabilitiesForServices(device.cachedServiceUuids())
            if (!showAllDevices && capabilities.isEmpty()) return@forEach
            scanResults.putIfAbsent(
                device.address.uppercase(),
                BleDiscoveredDevice(
                    address = device.address.uppercase(),
                    name = device.name,
                    rssi = null,
                    suggestedCapabilities = capabilities,
                ),
            )
        }
        publishScanResults()
    }

    /** The services the phone cached for a paired device, none when it cached nothing. */
    @SuppressLint("MissingPermission")
    private fun BluetoothDevice.cachedServiceUuids(): List<java.util.UUID> =
        try {
            uuids?.map { it.uuid }.orEmpty()
        } catch (error: SecurityException) {
            Log.w(TAG, "Paired device services refused: ${error.message}")
            emptyList()
        }

    @SuppressLint("MissingPermission")
    fun stopScan() {
        scanCallback?.let { callback ->
            bluetoothAdapter?.bluetoothLeScanner?.stopScan(callback)
        }
        scanCallback = null
    }

    @SuppressLint("MissingPermission")
    suspend fun discoverCapabilities(address: String): Set<BleSensorCapability> =
        withContext(Dispatchers.IO) {
            suspendCancellableCoroutine { continuation ->
                val adapter = bluetoothAdapter
                if (adapter == null || !adapter.isEnabled) {
                    continuation.resume(emptySet())
                    return@suspendCancellableCoroutine
                }
                val device = runCatching { adapter.getRemoteDevice(address) }.getOrNull()
                if (device == null) {
                    continuation.resume(emptySet())
                    return@suspendCancellableCoroutine
                }

                val discovered = mutableSetOf<BleSensorCapability>()
                var gatt: BluetoothGatt? = null
                var finished = false
                var timeoutRunnable: Runnable? = null

                fun complete(result: Set<BleSensorCapability>) {
                    if (finished || !continuation.isActive) return
                    finished = true
                    timeoutRunnable?.let { bleHandler.removeCallbacks(it) }
                    runCatching { gatt?.close() }
                    gatt = null
                    continuation.resume(result)
                }

                timeoutRunnable = Runnable { complete(discovered.toSet()) }

                continuation.invokeOnCancellation {
                    finished = true
                    timeoutRunnable?.let { bleHandler.removeCallbacks(it) }
                    runCatching { gatt?.disconnect() }
                    runCatching { gatt?.close() }
                    gatt = null
                }

                gatt = device.connectGatt(
                    context,
                    false,
                    object : BluetoothGattCallback() {
                        @SuppressLint("MissingPermission")
                        override fun onConnectionStateChange(
                            gatt: BluetoothGatt,
                            status: Int,
                            newState: Int,
                        ) {
                            when (newState) {
                                BluetoothProfile.STATE_CONNECTED -> gatt.discoverServices()
                                BluetoothProfile.STATE_DISCONNECTED -> complete(discovered.toSet())
                            }
                        }

                        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
                            if (status == BluetoothGatt.GATT_SUCCESS) {
                                gatt.services.forEach { service ->
                                    discovered.addAll(BleUuids.capabilitiesForService(service.uuid))
                                }
                            }
                            runCatching { gatt.disconnect() }
                        }
                    },
                    BluetoothDevice.TRANSPORT_LE,
                    BluetoothDevice.PHY_LE_1M,
                    bleHandler,
                )
                bleHandler.postDelayed(timeoutRunnable!!, CAPABILITY_DISCOVERY_TIMEOUT_MS)
            }
        }

    @SuppressLint("MissingPermission")
    private fun bondedDevices(): List<BluetoothDevice> =
        try {
            bluetoothAdapter?.bondedDevices?.filter {
                it.type == BluetoothDevice.DEVICE_TYPE_LE ||
                    it.type == BluetoothDevice.DEVICE_TYPE_DUAL
            }.orEmpty()
        } catch (error: SecurityException) {
            Log.w(TAG, "Bonded devices refused: ${error.message}")
            emptyList()
        }

    @SuppressLint("MissingPermission")
    private fun addScanResult(result: ScanResult) {
        val device = result.device ?: return
        val address = device.address.uppercase()
        val advertisedUuids = result.scanRecord?.serviceUuids?.map { it.uuid }.orEmpty()
        val serviceCapabilities = BleUuids.capabilitiesForServices(advertisedUuids)
        scanResults.compute(address) { _, existing -> BleDiscoveredDevice(
            address = address,
            name = device.name ?: existing?.name,
            rssi = result.rssi,
            suggestedCapabilities = (existing?.suggestedCapabilities.orEmpty() + serviceCapabilities).toSet(),
        ) }
        publishScanResults()
    }

    private fun publishScanResults() {
        _discoveredDevices.value = scanResults.values.sortedWith(
            compareByDescending<BleDiscoveredDevice> { it.rssi ?: Int.MIN_VALUE }
                .thenBy { it.displayLabel() },
        )
    }

    private val connectionListener = object : BleConnectionListener {
        override fun onConnectionStatusChanged(status: BleConnectionStatus) = synchronized(stateLock) {
            publishMetrics()
            scheduleMetricsTimeoutTicker()
        }

        override fun onMetricsUpdated() = synchronized(stateLock) {
            publishMetrics(recordSamples = true)
            scheduleMetricsTimeoutTicker()
        }

        override fun onBatteryLevelChanged(deviceId: String, batteryPercent: Int) = synchronized(stateLock) {
            deviceRepository.updateBatteryLevel(deviceId, batteryPercent)
            publishMetrics()
            scheduleMetricsTimeoutTicker()
        }

        override fun onConnectionLost(address: String) = synchronized(stateLock) {
            if (address !in connections) return
            awaitingScan += address
            restartConnectScan(ScanSettings.SCAN_MODE_LOW_LATENCY)
        }
    }

    private fun collectMetrics(now: Instant = Instant.now()): BleRecordingMetrics {
        val statuses = connections.map { (address, connection) ->
            val device = capabilityOwners.values.firstOrNull { it.address == address }
            BleDeviceConnectionStatus(
                deviceId = device?.id.orEmpty(),
                displayName = device?.displayName ?: address,
                address = address,
                status = connection.connectionStatus,
                capabilities = capabilityOwners.filterValues { it.address == address }.keys,
                batteryPercent = connection.batteryPercent ?: device?.batteryPercent,
            )
        }
        val hrConnection = connectionForCapability(BleSensorCapability.HEART_RATE)
        val externalBpm = externalHeartRates.shown(now)?.bpm
        val allStatuses = statuses + externalHeartRates.all.map { external ->
            BleDeviceConnectionStatus(
                deviceId = external.sourceId,
                displayName = external.displayName,
                address = external.sourceId,
                status = if (external.isFresh(now)) BleConnectionStatus.CONNECTED else BleConnectionStatus.RECONNECTING,
                capabilities = setOf(BleSensorCapability.HEART_RATE),
            )
        }
        val cadenceConnection = connectionForCapability(BleSensorCapability.CYCLING_CADENCE)
            ?: connectionForCapability(BleSensorCapability.CYCLING_POWER)
        val powerConnection = connectionForCapability(BleSensorCapability.CYCLING_POWER)
        val speedConnection = connectionForCapability(BleSensorCapability.CYCLING_SPEED_DISTANCE)
        val runningConnection = connectionForCapability(BleSensorCapability.RUNNING_SPEED_CADENCE)
        val running = runningConnection?.runningAggregator?.current(now)
        return BleRecordingMetrics(
            heartRateBpm = hrConnection?.heartRateAggregator?.current(now) ?: externalBpm,
            heartRateNoSignal = hrConnection?.heartRateNoSignal == true && externalBpm == null,
            cyclingCadenceRpm = cadenceConnection?.cyclingCadenceAggregator?.current(now),
            powerWatts = powerConnection?.powerAggregator?.current(now),
            cyclingSpeedMetersPerSecond = speedConnection?.cyclingSpeedAggregator?.current(now),
            cyclingDistanceMeters = speedConnection?.cyclingSpeedAggregator?.distanceMeters,
            runningSpeedMetersPerSecond = running?.first,
            runningCadenceRpm = running?.second
                ?: externalCadence?.takeIf { Duration.between(it.second, now) <= ExternalCadenceMaxAge }?.first,
            deviceStatuses = allStatuses,
        )
    }

    private fun appendSamples(now: Instant, metrics: BleRecordingMetrics) {
        var next = sampleBuffer
        // A strap's only: the metrics' heart rate may be an external source's, which
        // acceptExternalHeartRate records at its own time, and a stored one marked as such.
        connectionForCapability(BleSensorCapability.HEART_RATE)?.heartRateAggregator?.current(now)
            ?.let { next = next.withHeartRateSample(now, it) }
        metrics.powerWatts?.let { next = next.withPowerSample(now, it) }
        metrics.cyclingCadenceRpm?.let { next = next.withCyclingCadenceSample(now, it) }
        metrics.cyclingSpeedMetersPerSecond?.let {
            next = next.withSpeedSample(now, it, isRunning = false)
        }
        metrics.runningSpeedMetersPerSecond?.let {
            next = next.withSpeedSample(now, it, isRunning = true)
        }
        metrics.runningCadenceRpm?.let {
            next = next.withStepsCadenceSample(now, it)
        }
        sampleBuffer = next
    }

    private fun connectionForCapability(capability: BleSensorCapability): BleGattConnection? {
        val device = capabilityOwners[capability] ?: return null
        return connections[device.address]
    }

    private fun publishMetrics(
        now: Instant = Instant.now(),
        recordSamples: Boolean = false,
    ) {
        val metrics = collectMetrics(now)
        _metrics.value = metrics
        if (recordSamples && recordingActive) {
            appendSamples(now, metrics)
        }
    }

    /** A sensor connected, or an external source's reading held, whose value goes stale with no new reading. */
    private fun hasMetricsToAge(): Boolean =
        connections.isNotEmpty() || !externalHeartRates.isEmpty() || externalCadence != null

    private fun scheduleMetricsTimeoutTicker() {
        if (!hasMetricsToAge() || metricsTimeoutTickerScheduled) return
        metricsTimeoutTickerScheduled = true
        bleHandler.postDelayed(metricsTimeoutTicker, METRICS_TIMEOUT_PUBLISH_INTERVAL_MS)
    }

    private fun stopMetricsTimeoutTicker() {
        metricsTimeoutTickerScheduled = false
        bleHandler.removeCallbacks(metricsTimeoutTicker)
    }

    private fun BleDiscoveredDevice.displayLabel(): String =
        name?.ifBlank { address } ?: address

    companion object {
        private const val TAG = "BleSensorCoordinator"
        private const val CAPABILITY_DISCOVERY_TIMEOUT_MS = 8_000L
        private const val METRICS_TIMEOUT_PUBLISH_INTERVAL_MS = 1_000L
        private const val CONNECT_SCAN_FAST_MS = 30_000L
        private const val CONNECT_SCAN_RESTART_MS = 20 * 60_000L
        private const val CONNECT_SCAN_RETRY_MS = 30_000L

        /** A band streams about once a second; past this its cadence is no longer the wearer's. */
        private val ExternalCadenceMaxAge: Duration = Duration.ofSeconds(10)
    }
}
