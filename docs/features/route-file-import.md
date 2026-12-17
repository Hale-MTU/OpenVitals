# GPX/KML/KMZ/TCX Route Import

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/manualentry/activity/routeimport`, `features/activity`.
> **Navigation:** `Screen.SettingsDataImport`, `Screen.ActivityEntry`.
> **Related:** [Feature map](feature-map.md), [FIT files import](fit-files-import.md), [Offline maps support](offline-maps-support.md), [Elevation correction](elevation-correction.md), [Recording of activity](activity-recording.md).

OpenVitals can import GPX, KML, KMZ, and TCX activity files from Settings, Data Importers, preview one file in Activity Entry, and save supported activities to Health Connect. It can also bulk import multiple route files directly into Health Connect.

## Supported Formats

- GPX for route tracks and timestamps where present.
- KML and KMZ for route geometry.
- TCX for recorded activities, including indoor ones.

FIT activity, course, and workout files are also imported from Settings, Data Importers. See [FIT files import](fit-files-import.md).

For individually selected files, the importer recognizes common formats by content as well as by extension. The GPX folder and ZIP actions accept GPX files only.

## Indoor And Routeless Files

A route file does not have to contain a route. A treadmill run or an indoor ride is a complete activity that simply has no positions in it, and OpenVitals imports it as one.

- TCX is the format that expresses this best: its laps carry total time, distance, and calories, and its track points carry heart rate, cadence, speed, and power (Garmin's `Watts` extension) with the position optional.
- A GPX whose track points carry timestamps but no coordinates is also accepted. It gives the start, the end, and the duration, plus whatever series the file recorded. Distance stays at zero because the file did not state one, and calories are left for the entry form to estimate.
- A file with neither positions nor timestamps is refused, because there is nothing in it to import.

## Imported Series

Imported activities carry the per-second series the file recorded, not just its geometry:

- Heart rate.
- Cadence.
- Speed.
- Power.

That is what gives an imported activity the same charts a recorded one has, and it is the only content an indoor file has to offer besides its timing.

## Import Flow

The user opens Settings, Data Importers and chooses route file import, or shares a supported file with OpenVitals. OpenVitals then shows the detected activity details before the user decides whether to save.

Another app chooses the file when it shares one, so a shared file is never allowed to cost the user a recording. While a recording runs, the file is refused with a message. When a finished recording is not saved yet, OpenVitals asks first: "Import and discard" or "Keep the recording". Only `content://` links are accepted; a `file://` link could name a file in the app's own storage, and pickers and share sheets never send one.

For mass import, the user chooses the bulk action from Settings, Data Importers, selects multiple files, grants route import write permissions if needed, and OpenVitals writes each valid activity directly. The card shows progress plus imported and failed counts. **Import GPX folder** looks for GPX files in a local folder and its subfolders. **Import GPX ZIP** imports GPX entries from a local ZIP; it does not restore an app backup. The ZIP is checked before any workout is written. It can contain up to 512 entries and 128 MiB of expanded data, with up to 15 MiB per GPX. Unsafe paths, corrupted entries, and archives over the limits are rejected.

The review can include:

- Activity type.
- Title and notes.
- Start and end time.
- Route preview when usable route points are available.
- Distance and elevation.
- Estimated calories where available.

## Saved Data

When saved, OpenVitals writes supported Health Connect exercise session data and related records such as route, distance, elevation, heart rate, cadence, speed, power, active calories, and total calories where permissions and data allow. A file with a route stores its distance and speed over time the way a recorded activity does; see [Recording of activity](activity-recording.md#what-a-gps-activity-stores).

Elevation gain from route points is smoothed before it is saved, using the same filter activity recording uses, so GPS noise does not inflate the figure. See [Recording of activity](activity-recording.md).

When elevation correction is on and imported tiles cover the whole route, the file's altitudes are replaced by tile heights before that smoothing runs. See [Elevation correction](elevation-correction.md).

## Export

From a saved workout, use **Export workout** to save or share GPX, standalone KML, KMZ, or FIT with the GPS route. GPX and KML do not include markers or photos. TCX, CSV, and FIT without a GPS route can also export indoor workouts; depending on the format they can contain health metrics, samples, notes, and timestamps.

From **Activities → Export workout files**, choose workouts from the current view or all available history, a format, and a local destination folder. Availability is limited by Health Connect access, including its history and per-route permissions. Workouts without a readable route are skipped when the format calls for one. The app creates a separate file for each workout or, for GPX, optionally puts those files into one ZIP. Bulk output never includes markers or photos. Finished files are unencrypted. Failed or interrupted writes may leave an incomplete new file, but do not replace existing workout files.

**Share workout image** renders a PNG locally. Choose light or dark and opt in to the workout title and totals, an outline of the route, or both. Review the image before choosing a recipient in Android’s share sheet.

Turn on **Hide within 300 m of route endpoints** before saving, sharing, or opening a route in another app. This removes points near either endpoint, including later visits, and breaks lines where they could cross a hidden area. Only remaining geometry is included: the export omits the original title, notes, timing, totals, samples, markers, and photos. Route-file formats that need timestamps use synthetic ones. FIT uses one remaining continuous section because some FIT viewers draw through gaps. A short route may leave nothing to export. The original workout does not change, and the visible portion can still reveal where you were. The image composer and bulk export each have their own route privacy control.

An OpenVitals KMZ contains the route and text markers. If the workout has marker photos, OpenVitals asks whether to **Include photos** or export **Without photos** before saving or sharing. The route and marker locations are included either way. Photo copies are inside the archive, not links to your gallery. Missing photos are omitted on export. The archive is not encrypted: anyone with a copy can read the route and any photos you include.

Reimport the KMZ to recover its marker names, notes, and locations. A photo must be inside the same archive and linked by an OpenVitals marker. OpenVitals does not follow external links or paths from the file. Missing, damaged, or oversized photos do not stop the route or text markers from importing; a recognized missing attachment shows **Photo unavailable**. Bulk import of the same file does not replace saved marker edits.

The importer accepts route files up to 15 MiB. For KMZ, it also limits expanded data to 32 MiB and 512 entries, with up to 12 marker photos and 1,000 markers. Archived photo copies are limited to 512 KiB each and re-encoded before they are retained.
