# Offline Maps Support

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/activity/maps`, `features/manualentry/activity/recording`, `features/settings`.
> **Navigation:** activity recording and route preview flows; settings import controls.
> **Related:** [Feature map](feature-map.md), [Add offline maps](../how-to/offline-maps.md), [GPX/KML/KMZ route import](route-file-import.md), [Elevation correction](elevation-correction.md).

Offline maps let activity routes render without app-level internet access.

For detailed download, import, and troubleshooting steps, see [Add offline maps](../how-to/offline-maps.md).

## Map Pack Import

Map packs are imported from Settings. OpenVitals supports:

- PMTiles packs compatible with the app's offline map renderer.
- Mapsforge `.map` or `.maps` packs.

Large imports can continue in the background and show progress through a notification.

## Where Maps Are Used

Imported offline maps can be used for:

- Activity recording map views.
- Saved activity route previews.
- Imported route previews before saving.

The map view can recenter on the route or current recording position when available.

## Local Storage

Imported map packs stay local on the device. They are app support data, not Health Connect records. Removing an imported pack removes the local map source without deleting Health Connect activities.

## Explore a Saved Route

Open a saved workout and find **Route**. Tap the map or the chart to select a
recorded GPS point. You can also use the slider or the previous and next point
buttons. The map highlights the selected point, and the chart and readout show
its elapsed time, cumulative GPS distance, and available measurements.

Choose elapsed time or distance for the chart, and overlay a second available
metric. Each metric has its own labeled value range. The same saved route can
be colored by GPS speed, altitude, or heart rate over either offline map format
or the route-only preview. Gray edges do not have a measurement for that metric.
Laps, markers, and the standalone workout charts still have their own views.

The **Speed histogram** tab under **Analysis** shows time spent in each GPS
speed range when the route has usable GPS intervals. A pause, a known break, or
more than 30 seconds between fixes does not contribute to distance or the
histogram. Time on the chart is elapsed time, including those breaks. Missing
altitude is not zero or filled in. Heart rate uses recorded readings, with
interpolation only between readings from the same source, at most 15 seconds
apart and inside the same continuous route leg. This view does not change the
workout or look up new altitude or heart-rate data.
