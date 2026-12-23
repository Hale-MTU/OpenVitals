# Offline Maps Support

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/activity/maps`, `features/manualentry/activity/recording`, `features/settings`.
> **Navigation:** activity recording and route preview flows; settings import controls.
> **Related:** [Feature map](feature-map.md), [Add offline maps](../how-to/offline-maps.md), [GPX/KML/KMZ route import](route-file-import.md), [Elevation correction](elevation-correction.md).

Offline maps let activity routes render without app-level internet access.

For detailed download, import, and troubleshooting steps, see [Add offline maps](../how-to/offline-maps.md).

## Map Pack Import

Map packs are imported from Settings, or handed over by [OpenBridge](https://github.com/Hale-MTU/OpenBridge), which downloads Mapsforge maps and their elevation tiles on the phone (Settings, Activities, Offline maps, **Download with OpenBridge**). A hand-off is imported only after you confirm it, and a newer download of the same region replaces the older map. OpenVitals supports:

- PMTiles packs compatible with the app's offline map renderer.
- Mapsforge `.map` or `.maps` packs.

Large imports can continue in the background and show progress through a notification.

An import copies the picked file into the app, so the map takes its space twice until the file it came from is deleted. The card offers **Delete the original file** after an import, for a file in the phone's own storage that is still the size of the copy, as long as the imported map is there. Leaving the file is fine too. It is not offered for a file in a cloud drive, on an SD card or on a USB stick, also one the system's Downloads view lists, nor after the app was closed, since the picker's permission to delete ends there. A file that changed since the import is left alone, and the card says that it was not deleted. A map from OpenBridge needs no such step: OpenBridge's copy is deleted by the import.

## Where Maps Are Used

Imported offline maps can be used for:

- Activity recording map views.
- Saved activity route previews.
- Imported route previews before saving.

The map view can recenter on the route or current recording position when available.

## Local Storage

Imported map packs stay local on the device. They are app support data, not Health Connect records. Removing an imported pack removes the local map source without deleting Health Connect activities.
