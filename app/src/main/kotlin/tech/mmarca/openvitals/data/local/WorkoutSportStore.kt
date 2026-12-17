package tech.mmarca.openvitals.data.local

import android.content.Context
import android.content.SharedPreferences
import tech.mmarca.openvitals.data.repository.decodeRecordingSport
import tech.mmarca.openvitals.data.repository.encodeSport
import tech.mmarca.openvitals.domain.preferences.RecordingSportSnapshot

/** Snapshots belong to exact owned workout client IDs, never a provider row ID or title. */
internal class WorkoutSportStore(private val prefs: SharedPreferences) {
    constructor(context: Context) : this(context.getSharedPreferences("workout_sport_metadata", Context.MODE_PRIVATE))

    fun read(clientId: String): RecordingSportSnapshot? = synchronized(Lock) {
        val raw = prefs.getString(clientId, null) ?: return@synchronized null
        val (id, value) = raw.split('|', limit = 2)
        checkNotNull(decodeRecordingSport(id, value)) { "Invalid saved sport snapshot" }
    }

    fun storeIfAbsent(clientId: String, sport: RecordingSportSnapshot): Boolean = synchronized(Lock) {
        require(isWorkoutSportClientId(clientId))
        val current = read(clientId)
        if (current != null) return@synchronized current == sport
        check(prefs.edit().putString(clientId, "${sport.id}|${sport.encodeSport()}").commit()) { "Could not save sport snapshot" }
        true
    }

    fun remove(clientId: String): Unit = synchronized(Lock) {
        if (prefs.contains(clientId)) check(prefs.edit().remove(clientId).commit()) { "Could not remove sport snapshot" }
    }

    private companion object { val Lock = Any() }
}

private val SportClientId = Regex("openvitals_activity_-?[0-9]+_(?:native-[a-f0-9]{32}|[a-f0-9]{8}(?:-[a-f0-9]{4}){3}-[a-f0-9]{12})")
internal fun isWorkoutSportClientId(clientId: String): Boolean = SportClientId.matches(clientId)
