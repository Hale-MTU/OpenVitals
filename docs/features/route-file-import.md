# GPX/KML/KMZ/TCX Route Import

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/manualentry/activity/routeimport`, `features/activity`.
> **Navigation:** `Screen.SettingsDataImport`, `Screen.ActivityEntry`.
> **Related:** [Feature map](feature-map.md), [FIT files import](fit-files-import.md), [Offline maps support](offline-maps-support.md), [Elevation correction](elevation-correction.md), [Recording of activity](activity-recording.md).

OpenVitals can import GPX, KML, KMZ, and TCX activity files from Settings, Data Importers, preview one file in Activity Entry, and save supported activities to Health Connect. It can also bulk import multiple route files directly into Health Connect.

The bulk picker also accepts FIT and ZIP. A ZIP imports each supported file in turn, including files in subfolders. The importer does not unpack files to storage or follow nested ZIPs. A file can be up to 15 MiB. A ZIP can contain at most 1,024 entries and expand to at most 48 MiB, including files the importer ignores. A malformed entry can fail while other workouts import. An entry with no times fails, as in a folder import. Choose a ZIP explicitly: picking a folder never opens unrelated ZIP backups. A ZIP picked as a single file must hold exactly one workout; otherwise the error points to the bulk action.

## Supported Formats

- GPX for route tracks and timestamps where present.
- KML and KMZ for route geometry.
- TCX for recorded activities, including indoor ones.

FIT activity, course, and workout files are also imported from Settings, Data Importers. See [FIT files import](fit-files-import.md).

The file's own content decides which parser is used, so a file with the wrong extension still imports correctly.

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

For mass import, the user chooses the bulk action from Settings, Data Importers, selects multiple files, grants route import write permissions if needed, and OpenVitals writes each valid activity directly. The card shows progress plus imported and failed counts.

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

Saved route data can also be exported as GPX or KMZ when the activity has route points available. To export only part of a workout, see **Trim start or end** in [Activity metrics](activity-metrics.md).

**Hide the start and end of the route**, on the export card of a workout, applies to its GPX, KMZ and FIT with the route, saved or shared. The file then has no point within 300 m of where the route starts and ends, also where it comes past again later; GPX and KMZ break the line there. It covers only what is left: it starts with the first point left, its distance is that of the points, with none for a hidden stretch or a pause, a FIT file's timer stands still in both, and it has no samples from a hidden stretch and no calories, since the time or the distance from the real start would say how far away that is. The workout's notes are left out for the same reason: OpenWatch writes figures there that it counted from the start. The hidden area is centered on a grid point near each end and is up to 395 m wider for it, because the points left around a circle would give its center away. What a file can still give away is the grid square of an end, 556 m wide. When a route begins or ends with a jump, such as from a stale fix, both sides of it are hidden. The option is not offered when nothing of the route would be left. The formats without the route, **Trim start or end**, **Open route in map app** and the export from the Activities app bar do not change.

In Activities, the export button in the app bar (**Export workout files**) selects workouts in the current view or all available history; Health Connect limits how far back the history reads. Pick any folder the system picker offers, as for a single export. Each file is named as a single export names it, after the workout's title and start, and a second workout of the same name and minute gets "(2)"; anyone with access to the folder can read the files.

FIT, TCX and CSV omit GPS by default. Choose FIT with a route, GPX or KMZ to include locations; GPX and KMZ break the line where the recording broke it, as a single export does. OpenVitals skips workouts with no readable route in those formats. GPX can also put the tracks in a single ZIP file, named after the time of the export.
