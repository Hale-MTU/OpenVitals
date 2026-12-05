package tech.mmarca.openvitals.openwatch

import android.content.Context
import android.content.SharedPreferences
import android.os.ParcelFileDescriptor
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import tech.mmarca.openlink.OpenLinkElevationTile
import tech.mmarca.openvitals.data.repository.PreferencesRepository
import tech.mmarca.openvitals.features.activity.elevation.ElevationTile
import tech.mmarca.openvitals.features.activity.elevation.ElevationTileLibraryState
import tech.mmarca.openvitals.features.activity.elevation.ElevationTileRepository

/**
 * The elevation tiles OpenVitals hands OpenWatch over OpenLink (version 4, "Elevation tiles" in
 * openlink/docs/spec.md), so the altitudes a Garmin watch recorded are corrected with the tiles
 * imported here and the user imports them once.
 *
 * Every imported tile is shared while "Correct altitude from tiles" is on, and none while it is
 * off: an empty set has OpenWatch drop its copy, so the one switch decides for both apps. The
 * tiles go one way. OpenWatch keeps its own copy, since a watch syncs with OpenVitals closed;
 * only a tile it lacks is opened and sent, a few per exchange.
 */
@Singleton
class OpenWatchElevationTiles internal constructor(
    private val library: StateFlow<ElevationTileLibraryState>,
    correctionEnabled: Flow<Boolean>,
) {
    @Inject
    constructor(
        @ApplicationContext context: Context,
        tiles: ElevationTileRepository,
        preferences: PreferencesRepository,
    ) : this(
        library = tiles.state,
        // The switch has no flow of its own: read again whenever the preferences file is written.
        correctionEnabled = context.getSharedPreferences(PreferencesRepository.PREFS_FILE, Context.MODE_PRIVATE)
            .writes()
            .onStart { emit(Unit) }
            .map { preferences.elevationCorrectionEnabled },
    )

    /** What to share with OpenWatch: as it stands when collected, and after each change. */
    val offers: Flow<List<OpenLinkElevationTile>> =
        combine(library, correctionEnabled.distinctUntilChanged()) { state, enabled ->
            if (enabled) state.tiles.map { it.toLink() } else emptyList()
        }.distinctUntilChanged()

    /** One of the shared tiles, open for reading; null when it was deleted or replaced meanwhile. */
    fun open(tile: OpenLinkElevationTile): ParcelFileDescriptor? =
        fileOf(tile)?.let { ParcelFileDescriptor.open(it, ParcelFileDescriptor.MODE_READ_ONLY) }

    /** The file [tile] names, as the library holds it now. */
    internal fun fileOf(tile: OpenLinkElevationTile): File? =
        library.value.tiles.firstOrNull { it.toLink().sameFileAs(tile) }?.file?.takeIf { it.isFile }

    /** The cell, the size and the import time: together they say which file this is. */
    private fun ElevationTile.toLink() = OpenLinkElevationTile(
        latitude = key.latitude,
        longitude = key.longitude,
        sizeBytes = sizeBytes,
        modifiedAtMillis = importedAtMillis,
    )
}

/** Emits each time the file is written. The listener is held here: the preferences hold theirs weakly. */
private fun SharedPreferences.writes(): Flow<Unit> = callbackFlow {
    val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> trySend(Unit) }
    registerOnSharedPreferenceChangeListener(listener)
    awaitClose { unregisterOnSharedPreferenceChangeListener(listener) }
}
