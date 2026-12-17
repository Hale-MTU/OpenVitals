# Home Screen Widgets

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/homewidgets`.
> **Navigation:** Android launcher widget configuration activities; dashboard widgets in `DashboardWidgetId`.
> **Related:** [Feature map](feature-map.md), [Health Connect metrics dashboard](health-connect-metrics-dashboard.md), [Daily readiness](daily-readiness.md).

OpenVitals provides Android home screen widgets for quick health summaries and fast beverage logging.

## Widget Types

- Daily Readiness.
- Body Energy.
- Today Vitals.
- Configurable metric summary widgets.
- Quick beverage logging, in a full-size and a 1x1 one-tap variant.
- Cycle.
- Medications.
- Start activity, a 1x1 shortcut.

Metric widgets are configured when the widget is added. They show selected OpenVitals dashboard metrics without turning the launcher widget into a second dashboard screen.

## Cycle Widget

The cycle widget shows the recorded cycle day, the estimated next period range (or why there is none), and whether today has a log, with a button that opens today's day log. It never shows notes, symptoms, mood, or energy. A hide button swaps the data for a neutral line; the data stays in the widget and shows again at once. Hiding limits casual glances; it does not remove previews the launcher has already cached.

The widget keeps dates, not text, and counts the cycle day when it draws, and a one-off refresh at local midnight redraws every placed widget, so the day never lags. It refreshes after every cycle save, delete, exclusion, backfill or settings change, and at the same triggers as the other Health Connect-backed widgets. The configurable metric widget no longer offers the cycle; a tile placed earlier keeps working and shows the same cycle day and estimate.

## Medications Widget

The medications widget shows one figure for today: the doses that came due with nothing said of them, else the time of the next dose, else how many were taken. Made taller, it adds a line for each time of the day with how it stands: taken, skipped, not logged or upcoming. A dose due before its medication was added shows only once it is logged. A tap opens the medications screen, where a dose is logged; the widget logs nothing itself.

It shows no medication names. A home screen is seen by whoever is near the phone, and the times are enough for the person who takes them.

The widget keeps counts by time of day, not standings, and works out what is late and what is still ahead when it draws. It is redrawn when a medication or a dose changes, whoever changed it (a screen, a reminder's button, a sync), at local midnight, and at the half-hourly refresh every widget has. Between those it can be up to half an hour behind the clock: a dose that came due ten minutes ago may still read as upcoming. Its data is the app's own, so it needs no Health Connect grant and is drawn even where Health Connect is not available.

## Quick Beverage Logging

The quick beverage widget can be configured for a saved drink choice. It is meant for repeated entries such as water, coffee, tea, or another frequently used beverage. The 1x1 variant is the same thing at launcher-icon size, for a drink logged often enough to deserve its own spot.

When a beverage is logged, OpenVitals writes the supported hydration, caffeine, and nutrition values through the same explicit entry flow boundaries used inside the app.

## Start Activity

The Start activity widget is one tap target, an icon and "Start workout", at launcher-icon size. A tap opens the recording setup the dashboard's Start workout opens, without the dashboard in between; with a recording already running, it opens that recording. It shows no data, so it is never refreshed and does not keep the background refresh scheduled (`StaticHomeWidgetReceivers`). Like the other widgets it draws on the dark widget background.

## Data Source

Widgets read from Health Connect-backed repositories and local derived calculations. Health Connect remains the source of truth for health records, while local preferences store widget configuration and display choices.

## Refresh Behavior

A widget is not bound to its refresh interval alone:

- **When it is placed**, it is drawn from the local copy of Health Connect at once. This needs no background-read grant once the copy holds the whole history; while the copy is still filling and the grant is missing, the tile waits for the app to be opened.
- **While the app is in use**, every placed widget is redrawn when the app comes to the front, which a tap on a widget also does, and each time the copy takes something new from Health Connect. So a tile and the screen behind it show the same number.
- **While the app is closed**, the widgets are redrawn at the interval chosen in Settings and at local midnight.

Widgets refresh from the same app-local data paths used by the dashboard and detail screens. If permissions are missing, data is unavailable, or Health Connect cannot be reached, widgets show a limited state instead of inventing values.

## Privacy

Home widgets stay on device. OpenVitals does not upload widget data to an OpenVitals server.
