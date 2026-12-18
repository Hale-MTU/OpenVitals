# Elevation Correction

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/activity/elevation`, `features/manualentry/activity/routeimport`, `features/manualentry/activity/ActivityEntryViewModel.kt`, `core/geo`, `features/settings`.
> **Navigation:** Settings, Activities, Elevation correction.
> **Related:** [Feature map](feature-map.md), [Add elevation tiles](../how-to/elevation-tiles.md), [GPX/KML/KMZ/TCX route import](route-file-import.md), [FIT files import](fit-files-import.md), [Offline maps support](offline-maps-support.md).

A barometric altimeter drifts with the weather, sweat, and age; a watch or phone without one reports noisy GPS altitude. Both inflate elevation gain. Elevation correction replaces the altitude of every point in an imported or recorded route with the height from a digital elevation model (DEM) tile stored on the phone, then recomputes the gain from that profile.

For where to get tiles and how to import them, see [Add elevation tiles](../how-to/elevation-tiles.md).

## What Gets Corrected

Correction runs when a file is imported: GPX, TCX, KML, KMZ, and FIT files from Settings, Data Importers and Activity Entry, and a folder of FIT files. All of these go through one importer, so they cannot differ.

It also runs when a GPS recording on the phone is finished. The route the review form shows, and the elevation gain saved with the activity, come from the tile. The figure shown while recording is still the phone's own barometer or GPS reading; see [Recording of activity](activity-recording.md).

Activities already saved in Health Connect are never rewritten. Only new imports and new recordings are corrected.

## Watch Activities From OpenWatch

Watches are paired with [OpenWatch](https://github.com/Hale-MTU/OpenWatch), which writes their activities to Health Connect itself, so OpenVitals cannot correct them afterwards: a Health Connect record belongs to the app that wrote it. Instead OpenVitals hands its tiles to OpenWatch, over the link between the two apps on the phone, and OpenWatch corrects the activities a Garmin watch records before it writes them, by the same coverage rule as below.

- The tiles are shared while Correct altitude from tiles is on. Switch it off and OpenWatch drops its copy and stops correcting, so the one switch decides for both apps.
- OpenWatch keeps its own copy of each tile, because a watch syncs while OpenVitals is closed. The tiles therefore take their space twice: about 3 MB for a 3 arc-second tile, 26 MB for a 1 arc-second one.
- Tiles reach OpenWatch when OpenVitals is next open. Import a tile, replace it or delete it here, and OpenWatch follows.
- OpenWatch lists the permission under Connected apps, OpenVitals, and shows how many tiles it holds in its Settings. Take the permission back there and its copy is deleted.
- A Wear OS watch's workout is not corrected: its ascent comes from the watch's all-day barometer readings, not from the route.

Both apps need a version that has this. Settings, OpenWatch in OpenVitals then lists "Give OpenWatch your elevation tiles" among what OpenWatch allows.

## Coverage And Skip Rule

A route is corrected only when every one of its points falls inside an imported tile and none of them lands on a void sample. If a single point is uncovered, the whole file keeps the altitudes it came with, and the import log says so. A profile half from the DEM and half from a drifting sensor would be worse than either.

When correction applies, the file's own ascent total is replaced too, since it came from the sensor that drifted. Distance, timing, heart rate, cadence, and speed are untouched. Elevation gain is computed from the corrected profile with the same smoothing filter a recording uses.

## Tiles

Tiles are SRTM-style `.hgt` files, one per one-degree cell, named by the cell's south-west corner:

| Grid | Samples | File size |
| --- | --- | --- |
| 3 arc-second (about 90 m) | 1201 x 1201 | 2,884,802 bytes |
| 1 arc-second (about 30 m) | 3601 x 3601 | 25,934,402 bytes |

`N45E007.hgt` covers 45 to 46 N and 7 to 8 E. A `.zip` holding one `.hgt` can be imported as is. A file that is neither size is refused.

Altitude at a position is interpolated from the four nearest grid samples.

## Nothing Is Downloaded

The app declares no internet permission. Tiles are obtained on a computer and imported with the system file picker, the same way offline map packs are, or handed over by [OpenBridge](https://github.com/Hale-MTU/OpenBridge) with a map it downloaded, once you confirm.

## Local Storage

Imported tiles stay on the device as app support data, not Health Connect records. Deleting a tile removes only that file; activities imported while it was present keep their corrected values. The toggle in Settings switches correction off without deleting tiles.
