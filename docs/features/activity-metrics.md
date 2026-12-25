# Activity Metrics

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/activity`, `data/repository/ActivityRepository.kt`.
> **Navigation:** `Screen.Metric`; widgets `STEPS`, `DISTANCE`, `CALORIES_OUT`, `ACTIVE_CALORIES`, `FLOORS`, `ELEVATION`, `WHEELCHAIR_PUSHES`.
> **Related:** [Feature map](feature-map.md), [Statistics](statistics.md), [Recording of activity](activity-recording.md).

The activity feature owns period-based detail screens for movement metrics and workout sessions. It is separate from activity recording: recording and manual activity entry create records, while these screens read and explain existing Health Connect data.

## Implemented Metrics

Activity metric detail screens currently cover:

- Steps.
- Distance.
- Calories burned.
- Active calories.
- Floors.
- Elevation.
- Wheelchair pushes.

The workout/session area also covers activity lists, activity detail, route preview/export, routeless workout export (TCX/CSV/FIT), heart-rate charts for workouts, activity summaries, and cardio-load context. Every record of a FIT export carries the distance so far: along the route when it is saved with the route, otherwise what the exported speeds add up to, so a reader such as Golden Cheetah does not take the speed as covering no ground. A pause adds none of it: the FIT timer stops and starts again there, and the timer time is the moving time, beside the elapsed time of the whole session. The CSV export imports back through the CSV importer, one workout a row; see [CSV import](csv-import.md#openvitals-workout-export).

On a saved workout, choose **Explore route** on the route card. Drag along the chart to see the matching point on the map, elapsed time and distance along the route. The chart uses elevation when at least half the fixes have it, then tries recorded speed with the same rule. Otherwise it shows distance and lists any available elevation or speed at the selected point. A break in the route adds no distance, and elapsed time counts moving time, as the other session charts do: a pause takes none of the chart. The view uses the data already on the screen and works without a map pack; its map keeps a tile cache of its own, because the route card's map stays open under it.

**Trim start or end**, at the bottom of a workout's export card, saves or shares only part of the workout, for a recording that ran on into the drive home or started too early. The saved workout does not change, and nothing is written to Health Connect, so it works for a workout from any app. Pick the two ends with the slider, or in 5-second steps, and see the route, time, distance, pace or speed, average heart rate and climb of what is left. The slider counts moving time, as the session charts do, so an end you move never lands inside a pause.

- Every figure is worked out again from the route and samples left. The distance is the route's, or what the speeds add up to without a route; a workout with neither gets none. It can differ a little from the recorded distance.
- Steps, calories, floors, wheelchair pushes and notes are left out, as they are known only for the whole workout. TCX requires calories, so it says 0 there, as for any workout without them.
- A pause or a gap in the route stays one: it adds no distance and no climb, and GPX and KMZ break the line there. The climb goes through one altitude filter across them, so stops do not lower it.
- The file name ends in `-trimmed` (`-trimmed-route` for a FIT with the route), so it does not replace the full export.

## One Workout, Two Writers

Health Connect does not merge workouts. Two watches worn on one walk, or a watch and its vendor app, each file their own session, and the activity statistics would add both. OpenVitals folds such sessions into one before anything counts them: two sessions whose spans overlap by at least 85 percent and whose starts and ends lie within 15 minutes of each other are the same workout, and the one carrying more (a route, a distance, a heart rate, an OpenVitals entry over another app's) is kept. Two different apps may call the same outing different things, a walk on one wrist and a hike on the other, so between sources the exercise type is not compared. Within one source two overlapping sessions of different types are two deliberate records and are both kept.

Steps and distance through the day are not touched by this: Health Connect itself keeps one app's data where several apps overlap, in the order its Data sources and priority setting lists them. That order ranks apps, not devices, so two devices syncing through the same app still add up there.

## Workout Distance

A workout's distance is the sum of the Health Connect distance records inside the session. When there are none, the route's length fills in.

Some apps save a GPS route but a distance estimated from steps, which can be half the real one. The **Distance from GPS routes** setting under Activities, off by default, makes a workout with a route take the route's length instead. Pace, speed, splits, the activity statistics, exports and the PDF report follow it. Workouts without a route keep their recorded distance. Routes written by other apps are readable only with the Exercise routes permission, which Health Connect grants in its own settings. The edit form still shows only the distance OpenVitals wrote.

## Detail Pattern

Activity metric screens follow the shared period-detail model:

- Day, week, month, and year ranges.
- Selected anchor date.
- Previous/next period navigation.
- Calendar selection.
- Pull to refresh.
- Period charts and selected-day entry views where available.
- Statistics, comparisons, baselines, confidence, and source context.
- Reorderable metric detail sections.

The feature uses `ActivityRepository` through activity ViewModels. New activity metric work should keep metric-specific charts and rows in `features/activity` and use the shared period scaffold instead of adding a new screen shell.

## Related Features

- [`activity-recording.md`](activity-recording.md): GPS/repetition recording before saving to Health Connect.
- [`activity-training-plans.md`](activity-training-plans.md): planned workouts and activity setup defaults.
- [`route-file-import.md`](route-file-import.md): GPX/KML/KMZ route import review.
- [`fit-files-import.md`](fit-files-import.md): FIT activity, course, and workout import from Settings Data Importers.
- [`offline-maps-support.md`](offline-maps-support.md): local map packs for route display.
- [`non-health-connect-metrics-dashboard.md`](non-health-connect-metrics-dashboard.md): cardio load and other derived activity context.

## Heart rate zones

The activity detail places a session's heart rate on five zones and shows the time in each. If the user set their own zone limits (Body Energy calibration, manual zones), those apply. Otherwise the zones are the American College of Sports Medicine's intensity classes (very light, light, moderate, vigorous, near-maximal; Garber et al., Med Sci Sports Exerc 2011, table 4, doi:10.1249/MSS.0b013e318213fefb): with a resting rate, shares of the heart rate reserve (Karvonen: 0, 30, 40, 60, 90 percent), without one shares of the maximum (0, 57, 64, 77, 96 percent). The maximum is the one entered in the body profile, else the year's observed maximum up to the workout where it is believable against a resting rate, else the age-predicted one (Tanaka, Gulati for women); the resting rate is the one entered, else the measured night resting rate of the workout's day. A zone goal set before a recording uses the same bounds. Without own limits and without either there is no card. A reading counts until the next one, but not across a gap of over 60 seconds (an app choice).

`HeartRateZones` and `HeartRateZoneBasis` in `:domain` hold the bounds and the choice of basis; without own limits they are the same as OpenWatch's, so one heart rate falls in the same zone in both apps. Body Energy keeps its own zone estimate for the activity drain (it splits vigorous at 75 percent, a split without a source) and does not use these.

## A workout's detail

A workout's detail opens on its headline figures as tiles (distance, a pace for a run or a walk and a speed for a ride, the mean heart rate, the energy) and then, under the cards below, the full metrics as a grid of three. That grid and the session details (package, IDs, the raw note) are folded: a tap on the title opens them. The activity list's rows carry the same figures under the date.

- **Training figures** shows what a watch adds to the headline figures. The VO2 max is the reading closest to the workout's end, from its start to 30 minutes after it; one written after a later workout began is left to that workout. The rest is read from the plain sentences OpenWatch writes into the workout's notes: highest heart rate, TRIMP, estimated power, stride, the fastest kilometre, the second half against the first, decoupling and sweat loss. A figure the note lacks is left out, and the decoupling is shown only where the halves' pace is within 3 percent of the workout's, as below. Units follow the settings.
- **Against your usual** compares the workout with the mean of the latest eight workouts of its type in the 90 days before it whose size, the distance or else the duration, is within 70 to 140 percent of its own; with fewer than three there is no card. It loads after the screen opens: the sessions of the window are read alone, and only the latest sixteen of the type are read in full, the way the open workout is. Speed is better when higher. A heart rate is judged only against the speed: lower at no lower speed is better, higher at no higher speed is worse, and anything else is left unjudged. A change under 2 percent is "as usual".
- **What this workout says** lists up to five plain observations, each with something to try. For a run, the pacing comes from the library's `RunAnalyzer` (second half against the first, aerobic decoupling, the spread of the splits' speeds, the fastest split) on four or more whole splits of like length: estimated splits and device laps of unequal length (an interval session) give none. The decoupling is shown only where the halves' pace is within 3 percent, since otherwise it is the pace that moved. The zones, a step rate under 160 for a run, an impact imbalance over 5 percent from OpenWatch's run dynamics, and the comparison (faster at no higher heart rate, slower at a higher one) add theirs. Thresholds are app choices.
- **Goal** reads a goal sentence from the workout's notes, as OpenWatch's watch and the phone's recording write it ("Goal 30 min, reached"). A zone goal shows the share of the time in that zone instead of a verdict.
- **Splits** read pace first, the fastest split highlighted and its bar the longest, with each split's time, heart rate and climb. Device laps are the splits' rows, so the laps card is left out where they are shown.

The activity type statistics show each type's share of the period's time, and, with four or more workouts of a type that have a speed, whether the later half of them was faster or slower than the earlier half.
