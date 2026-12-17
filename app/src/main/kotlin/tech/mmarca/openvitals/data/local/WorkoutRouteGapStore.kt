package tech.mmarca.openvitals.data.local

import android.content.Context
import android.content.SharedPreferences
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.time.Instant
import java.util.WeakHashMap
import kotlinx.coroutines.CancellationException
import tech.mmarca.healthcalculations.model.ExerciseData
import tech.mmarca.healthcalculations.model.ExerciseRoutePoint
import tech.mmarca.healthcalculations.model.ExerciseRouteStatus
import tech.mmarca.openvitals.core.geo.RouteGap
import tech.mmarca.openvitals.core.geo.WorkoutRouteGapChoice
import tech.mmarca.openvitals.core.geo.WorkoutRouteGapRecovery
import tech.mmarca.openvitals.core.geo.WorkoutRouteGapUnconfirmed
import tech.mmarca.openvitals.core.geo.routeGapBreakIndexes
import tech.mmarca.openvitals.core.geo.routeGapsAt

/** Owned Health Connect client ID -> adjacent sample times. No coordinates, paths or pause times. */
internal class WorkoutRouteGapStore(context: Context) {
    private val preferences by lazy { context.getSharedPreferences("workout_route_gaps", Context.MODE_PRIVATE) }
    private val lock by lazy { synchronized(guards) { guards.getOrPut(preferences) { Guard() } } }
    private val pendingWrites get() = lock.pendingWrites

    fun gapsFor(workout: ExerciseData): List<RouteGap> {
        if (!workout.isOwnEntry) return emptyList()
        val gaps = workout.clientRecordId?.let(::archivedGaps).orEmpty()
        if (workout.route.status != ExerciseRouteStatus.DATA || gaps.isEmpty()) return emptyList()
        return checkNotNull(workout.route.points.sortedBy { it.time }.matchingGaps(gaps)) {
            "Saved route boundaries do not match the route."
        }
    }

    /** Ordinary reads can omit route-derived data without dropping the workout itself. */
    fun gapsForOrNull(workout: ExerciseData): List<RouteGap>? = try {
        gapsFor(workout)
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: IllegalStateException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    } catch (_: ClassCastException) {
        null
    }

    internal fun archivedGaps(clientId: String): List<RouteGap> = synchronized(lock) {
        check(clientId !in lock.updating && !preferences.contains(routeUpdateKey(clientId))) { UnconfirmedUpdate }
        check(clientId !in pendingWrites) { "Workout route boundaries were not committed." }
        preferences.getString(clientId, null)?.let { encoded ->
            require(encoded.isNotEmpty())
            encoded.decodeGaps()
        }.orEmpty()
    }

    /** The immediate push can run inside an edit, before its proposed sidecar is committed. */
    internal fun gapsForPush(clientId: String): List<RouteGap> = synchronized(lock) {
        if (clientId in lock.updating && preferences.contains(routeUpdateKey(clientId))) {
            checkNotNull(recoveryGaps(routeUpdateKey(clientId))) { UnconfirmedUpdate }
        } else if (clientId in lock.updating) emptyList() else archivedGaps(clientId)
    }

    private fun String.decodeGaps(): List<RouteGap> {
        if (isEmpty()) return emptyList()
        require(length <= MaxEncodedGapChars)
        return lineSequence().map { line ->
            val separator = line.indexOf('/')
            require(line.length <= MaxEncodedGapRowChars && separator > 0 && separator < line.lastIndex)
            val before = runCatching { Instant.parse(line.substring(0, separator)) }.getOrNull()
            val after = runCatching { Instant.parse(line.substring(separator + 1)) }.getOrNull()
            require(before != null && after != null) { "Invalid workout route boundaries." }
            RouteGap(before, after)
        }.toList().also { it.requireOrdered() }
    }

    private fun List<ExerciseRoutePoint>.matchingGaps(gaps: List<RouteGap>): List<RouteGap>? {
        val indexes = routeGapBreakIndexes(gaps)
        return if (indexes.size == gaps.size) routeGapsAt(indexes) else null
    }

    fun recoveryOptions(workout: ExerciseData): WorkoutRouteGapRecovery? = synchronized(lock) {
        if (workout.clientRecordId in lock.updating) return@synchronized null
        recoveryEvidence(workout)?.first
    }

    suspend fun confirmRecovery(
        expected: WorkoutRouteGapRecovery,
        choice: WorkoutRouteGapChoice,
        readCurrent: suspend () -> ExerciseData,
    ) {
        val clientId = expected.clientId
        synchronized(lock) {
            check(lock.updating.add(clientId)) { "Workout route update is already in progress." }
        }
        try {
            val current = readCurrent()
            synchronized(lock) {
                val (options, choices) = checkNotNull(recoveryEvidence(current)) { UnconfirmedUpdate }
                check(options == expected && choice in choices) { "Workout route changed. Review the breaks again." }
                commitGaps(mapOf(clientId to choices.getValue(choice).encode()))
            }
        } finally {
            synchronized(lock) { lock.updating -= clientId }
        }
    }

    private fun recoveryEvidence(workout: ExerciseData): Pair<WorkoutRouteGapRecovery, Map<WorkoutRouteGapChoice, List<RouteGap>>>? {
        val clientId = workout.clientRecordId ?: return null
        if (!workout.isOwnEntry || workout.route.status == ExerciseRouteStatus.CONSENT_REQUIRED) return null
        val updateKey = routeUpdateKey(clientId)
        if (!preferences.contains(updateKey) && clientId !in pendingWrites) return null
        val points = workout.route.points.sortedBy { it.time }
        val previous = recoveryGaps(clientId)
        val attempted = recoveryGaps(updateKey)
        val choices = buildMap {
            previous?.takeIf { it.isNotEmpty() }?.let { points.matchingGaps(it) }?.let { put(WorkoutRouteGapChoice.PREVIOUS, it) }
            attempted?.takeIf { it.isNotEmpty() }?.let { points.matchingGaps(it) }?.let { put(WorkoutRouteGapChoice.ATTEMPTED, it) }
            if (isEmpty() || attempted?.isEmpty() == true || (attempted != null && !preferences.contains(clientId))) {
                put(WorkoutRouteGapChoice.WITHOUT_SAVED_BREAKS, emptyList())
            }
        }
        val token = workout.recoveryToken(points, choices)
        return WorkoutRouteGapRecovery(workout.id, clientId, choices.keys.toList(), token) to choices
    }

    private fun recoveryGaps(key: String): List<RouteGap>? = try {
        preferences.getString(key, null)?.decodeGaps()
    } catch (_: ClassCastException) {
        // Older versions staged only a Boolean, so there is no proposed evidence to trust.
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    /** Call off main. Stage boundaries before insert, or clear them after a confirmed deletion. */
    fun store(entries: Map<String, List<RouteGap>>): Unit = synchronized(lock) {
        entries.forEach { (id, gaps) ->
            check(id !in lock.updating && (gaps.isEmpty() || !preferences.contains(routeUpdateKey(id)))) {
                "Workout route update is not confirmed."
            }
        }
        commitGaps(entries.mapValues { (_, gaps) -> gaps.encode() })
    }

    /** Keep the prior payload until the route write is acknowledged. Call off main. */
    suspend fun replaceAfterRouteUpdate(
        clientId: String,
        gaps: List<RouteGap>,
        isRejected: (Exception) -> Boolean,
        write: suspend () -> Unit,
    ) {
        val encoded = gaps.encode()
        val updateKey = routeUpdateKey(clientId)
        val hadUnconfirmedUpdate = synchronized(lock) {
            check(clientId !in lock.updating) { "Workout route update is already in progress." }
            val pending = preferences.contains(updateKey)
            if (pending && recoveryGaps(updateKey) != gaps) throw WorkoutRouteGapUnconfirmed()
            // Keep both interpretations until acknowledgement. An empty proposal is evidence, not absence.
            if (pending || encoded.isNotEmpty() || clientId in pendingWrites || preferences.contains(clientId)) {
                check(preferences.edit().putString(updateKey, encoded).commit()) { "Unable to guard workout route update." }
            }
            lock.updating += clientId
            pending
        }
        try {
            try {
                write()
            } catch (e: Exception) {
                if (preferences.contains(updateKey)) {
                    val rejected = isRejected(e)
                    if (!rejected && e !is CancellationException) throw WorkoutRouteGapUnconfirmed(e)
                    if (rejected && !hadUnconfirmedUpdate) synchronized(lock) {
                        runCatching {
                            check(preferences.edit().remove(updateKey).commit()) { "Unable to clear workout route update guard." }
                        }.onFailure {
                            pendingWrites += clientId
                            e.addSuppressed(it)
                        }
                    }
                }
                throw e
            }
            synchronized(lock) {
                try {
                    commitGaps(mapOf(clientId to encoded))
                } catch (failure: IllegalStateException) {
                    throw WorkoutRouteGapUnconfirmed(failure)
                }
            }
        } finally {
            synchronized(lock) { lock.updating -= clientId }
        }
    }

    private fun commitGaps(encoded: Map<String, String>) {
        val changed = encoded.filter { (id, value) ->
            value.isNotEmpty() || id in pendingWrites || preferences.contains(id) || preferences.contains(routeUpdateKey(id))
        }
        if (changed.isEmpty()) return
        val editor = preferences.edit()
        changed.forEach { (id, value) ->
            if (value.isEmpty()) editor.remove(id) else editor.putString(id, value)
            val updateKey = routeUpdateKey(id)
            if (preferences.contains(updateKey)) editor.remove(updateKey)
        }
        // SharedPreferences can show an unsuccessful commit in memory. Do not export or trust it.
        pendingWrites.addAll(changed.keys)
        check(editor.commit()) { "Unable to save workout route boundaries." }
        pendingWrites.removeAll(changed.keys)
    }

    private fun List<RouteGap>.encode(): String {
        requireOrdered()
        return joinToString("\n") { "${it.before}/${it.after}" }.also { require(it.length <= MaxEncodedGapChars) }
    }

    private fun ExerciseData.recoveryToken(
        points: List<ExerciseRoutePoint>,
        choices: Map<WorkoutRouteGapChoice, List<RouteGap>>,
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        fun add(value: String) {
            digest.update(value.toByteArray(Charsets.UTF_8))
            digest.update(0.toByte())
        }
        add("$startTime/$endTime/$lastModifiedTime/${route.status}")
        choices.forEach { (choice, gaps) ->
            add(choice.name)
            add(gaps.encode())
        }
        val sample = ByteBuffer.allocate(2 * Long.SIZE_BYTES + 5 * Double.SIZE_BYTES)
        points.forEach { point ->
            sample.clear()
            sample.putLong(point.time.epochSecond).putLong(point.time.nano.toLong())
                .putDouble(point.latitude).putDouble(point.longitude).putDouble(point.altitudeMeters ?: Double.NaN)
                .putDouble(point.horizontalAccuracyMeters ?: Double.NaN).putDouble(point.verticalAccuracyMeters ?: Double.NaN)
            digest.update(sample.array())
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun routeUpdateKey(clientId: String) = "pending_route_update/$clientId"

    private fun List<RouteGap>.requireOrdered() {
        require((1 until size).all { this[it - 1].after <= this[it].before })
    }

    private class Guard {
        val updating = mutableSetOf<String>()
        val pendingWrites = mutableSetOf<String>()
    }

    private companion object {
        // All callers of the same named preference store must see pending writes and conflicts.
        val guards = WeakHashMap<SharedPreferences, Guard>()
        const val UnconfirmedUpdate = "Workout route update is not confirmed. Review the route breaks."
        const val MaxEncodedGapRowChars = 80 // Two ISO instants, including extended years and fractional seconds.
        // Larger than the maximum encoded boundaries from a 15 MiB route entry.
        const val MaxEncodedGapChars = 16 * 1024 * 1024
    }
}
