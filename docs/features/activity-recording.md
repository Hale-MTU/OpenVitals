# Recording Of Activity

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/manualentry/activity`, `features/manualentry/activity/recording`, `features/activity`.
> **Navigation:** `Screen.ActivityEntry`, `Screen.ActivityEntryEdit`, `ManualEntryWidgetId.ACTIVITY`.
> **Related:** [Feature map](feature-map.md), [Activity and training plans](activity-training-plans.md), [Sensors through OpenWatch](ble-sensors.md), [GPX/KML/KMZ/TCX route import](route-file-import.md).

OpenVitals can record activities locally, review the result, and then save the activity to Health Connect.

## GPS Activity

GPS recording is for route-backed activities such as walking, running, or cycling. The recording flow can track location points, distance, elevation, moving time, pauses, and route preview data. When the activity is finished, the user reviews the draft before saving it to Health Connect. The finished recording is kept until it is saved or discarded, and its save sets the workout's id aside before it writes. A save cut short (the app closed, the markers not stored) and tried again writes the same workout and records, not a second set. Once the workout is in, a retry updates it, and Discard drops only what was not stored yet. A workout deleted in the meantime is not written again. A review left open on one screen while the recording was discarded on another still saves it: the form holds all of it, and Save was tapped last. Leaving the form during a save does not stop it: opening the form again waits for that save.

The recording flow supports:

- Start, pause, resume, finish, and discard.
- A persistent recording notification. When Android hides sensitive lock-screen
  content, it shows only the app name and Recording or Paused. With all content
  visible, the notification keeps its workout details and controls.
- A configurable recording dashboard.
- Focus mode for a cleaner in-recording view.
- A high-contrast outdoor mode for better readability in bright conditions.
- Keep-screen-on support when enabled.
- Offline route maps when map packs have been imported.
- Post-activity speed, cadence and power charts when compatible samples are available.

### Auto-idle

In **Settings > Activities > Activity recording**, choose **Auto-idle**:

- **Off** keeps counting time while you stand still.
- **Moving time** excludes time after the idle timeout without pausing the
  recording. This is the default. Existing settings keep their behavior.
- **Auto-pause and resume** pauses new GPS walks, runs and rides after the
  idle timeout. It keeps GPS on to detect movement. Other GPS workouts, such
  as hikes, count moving time instead. So does a workout with an interval
  goal, whose easy parts run on while you stand. The setting says so.

Moving time is still counted while auto-pause is on, so a phone that never
reports a reliable speed records as with **Moving time**. A pause needs GPS
speed plus its reported error at or under 0.5 m/s for the idle timeout. A
resume needs speed minus its error at or over 0.5 m/s for 3 seconds. Weak
GPS, missing speed accuracy or a gap in fixes clears the evidence.

An automatic resume starts at the first fix that showed the movement. That
fix opens a new route segment, so the stop adds no distance. The fixes taken
while the resume was being confirmed stay on the route, and a wheel sensor's
distance counts from the same fix. Steps count again only once the resume is
confirmed, since GPS is the only phone sensor left on during the pause.

With auto-pause on, **Finish after a long stop** can end a workout that was
never finished. It is off by default; choose 10, 30 or 60 minutes. Once an
automatic pause has lasted that long and a reliable fix still shows you
standing within about 100 m of where you stopped, the workout is finished as
of the start of the pause, or of a lap marked during it. Sensor readings from
the pause are left out. It is not saved: the phone vibrates, a notification
opens the review, and an open recording screen changes to it. Weak or missing
GPS never finishes a workout, and neither does a pause you chose yourself. After
a long stop without GPS, such as indoors, the first reliable fix can finish it.

Tap **Stay paused** to wait for a manual resume. **Resume** always works,
with or without GPS or a location grant. Manual pauses record as they do
with the other choices. Idle and resume voice cues use the existing voice
setting.

### What A GPS Activity Stores

Besides the session and its route, a GPS activity stores what other apps chart a workout over time with:

- Its distance in one record a minute, each holding what the route covered in that minute, scaled to the distance saved. Without a route the distance is one record for the session.
- Its speed along the route, one sample a second, with zero where the user stood still. A gap of more than 10 seconds between fixes is read as a stop, as auto-idle reads it. This is only written when no sensor measured speed, and only with the Health Connect grant to write speed; without that grant the activity is saved without it. A workout longer than six hours is sampled less often.

Health Sync builds the activity it sends to Intervals.icu from these. With one distance record for the whole session and no speed, it put the whole distance in the first minute, so Intervals.icu showed a speed spike, then zero, and about one minute of moving time ([#444](https://github.com/Hale-MTU/OpenVitals/issues/444)). Activities saved before the fix keep the old records.

### Exporting Each Recording

**Settings > Activities > Export new recordings** writes a file each time a workout recorded on this phone is saved. It is off until a folder is picked; turning it off gives the folder access back and leaves the files where they are. The formats are those of the export in Activities, and `WorkoutAutoExportWorker` writes the file the same way, from the saved workout, through `ActivityWorkoutFitFile.write`. It does so right after the save: what a watch or another app syncs later is not in the file, and is in one exported from Activities then. Workouts typed in, imported, edited or recorded on a watch are not exported.

The worker can run after the app was left. In the background Health Connect gives other apps' data only with the background-read grant, and says nothing when it leaves it out, so the worker checks `readsOtherAppsDataNow()` before it reads and `readOtherAppsDataUntilNow()` after, and writes no file without it. The totals it read are then asked again by the next screen that shows the workout. It also gives Health Connect the workout's own records first, since the totals are asked there, and writes no file while some still wait. The card asks for the grants that are missing.

A format with the route skips a recording that has none. A failed export is not tried again: the card shows what came of the last one (no route, no permission, in the background, not read, or not written to the folder), and the workout can be exported from its details. The setting stays on this phone, out of the backup and of a transfer, since the folder access does.

## Repetition Activity

Repetition-oriented flows support activities such as strength training, push-ups, pull-ups, rope skipping, treadmill steps, and similar workouts where counts, sets, or repetition stats matter more than a GPS route.

Depending on the activity and available sensors, OpenVitals can show repetition counts, set details, rest timing, heart-rate context, and review data before saving.

## Sensor Support

A recording takes the heart rate, cycling cadence, power, speed and foot pod readings of the devices paired in OpenWatch ([Sensors through OpenWatch](ble-sensors.md)); OpenVitals connects to no sensor itself and asks for no Bluetooth grant for them. The notification permission is requested only where Android requires it. Start asks for the notification permission before a recording on the phone begins, from the setup screen (the dashboard's Start opens it directly) and from the recording screen: the recording runs as a foreground service, which shows its notification. Allow continues the start. When Android no longer shows its prompt, the app's notification settings open instead. After a refusal the recorder stays idle and offers a Notification settings button; coming back from there keeps the setup as it was and leaves starting to the user.

## Recording Without GPS

A GPS-capable activity such as a run or a ride can be recorded with GPS switched off from the setup screen. No location permission is requested and no fix is waited for. The session becomes a timed recording with duration and heart rate. When the activity counts steps and the physical activity permission is still missing, Start asks for it and the recording starts at the grant, still without GPS, unless a heart rate recovery test is set to come first.

The barometer and the step detector keep running, because neither needs a position, so elevation gain and steps are still recorded. Distance can be typed into the form when saving. What is lost is only what genuinely comes from location: the map, automatic distance, pace, and splits.

## A Goal For The Recording

The setup screen offers a goal before a start, outside a plan run, a recovery test or a recording on the watch: one row of kinds with none picked, as on the watch's goal screen, and under the picked kind its numbers as steppers: a time (moving time, in steps of 5 minutes); with GPS a distance (by the kilometre) or a distance in a time; intervals (hard and easy in steps of 5 seconds, and rounds); staying in heart rate zone 2 or 3; and, where the body profile has a weight, an energy goal (kcal above rest, in steps of 50). `RecordingGoalKind` holds each kind's numbers, steps and bounds. A stepper held down steps faster and faster. A kind keeps what it was last set to while the setup is open; a zone always takes its bounds from the current profile. The ids are the watch's (`time:1800`, `pace:5000:1500`), so both devices name a goal alike. A kind that is not offered (a distance with GPS switched off) gives no goal, and is picked again once it is back, and a start that fails keeps the goal for the next try.

For GPS workouts, **Pace range** sets a fastest and a slowest pace, in minutes
per kilometer or mile. Ten seconds outside the range give one vibration and,
with voice announcements on, a spoken "Slow down" or "Speed up". The next comes
only once the pace was back in the range or crossed it. A pause, weak GPS or more
than 5 seconds without a fix start the ten seconds again. The pace is that of the
last two route points, so with a wide recording interval a cue comes one or two
points later, and points more than a minute apart give no pace. This goal is
the phone's alone: OpenWatch has no such kind.

While recording, the screen shows how much of the goal is done, an interval's phase and the time left in it, and a pace goal's lead on its plan or its lag. `RecordingGoalCoach` looks at the goal once a second: a vibration and, with voice announcements on, a spoken cue when the goal is met; two pulses as a hard part begins and one long one as an easy part does; three short pulses or one long one after 15 seconds above or below the zone, once until the heart rate is back inside. Intervals run on elapsed time less the user's own pauses, so an easy part goes on while the runner stands, which auto-idle would not count. A distance in a time is met only if the distance came within the time. The energy so far is worked out as the saved workout's estimate is (`estimateWorkoutEnergy` with the time-weighted mean of the heart rate the sensors recorded, the distance and the profile) and kept with the recording, as is the moment the goal was met, so a recording restored after the process died keeps both.

The zones are the bounds the workout's detail uses: the user's own limits when set, else the profile's basis with the year's observed maximum and the day's measured resting rate.

The saved workout's notes end with the goal in the watch's words, "Goal 30 min, reached" or "not reached". A zone goal's note has no verdict ("Goal stay in zone 2"): the detail shows the share of the time in the zone instead.

## Guided Heart-Rate Recovery Test

With a heart rate streaming from OpenWatch, a timed recording can run as a guided heart-rate recovery test:

1. Warm up, for a configurable time that defaults to three minutes.
2. Go hard, until an optional target heart rate is reached or the effort is ended by hand.
3. Stop, and stay still while the app measures how quickly the heart rate falls.

Each phase change is announced with a bell, a spoken cue, and a vibration. The cues are part of the protocol, so they are not optional.

The moment the effort stopped is saved to Health Connect as a rest segment running to the end of the session, which is how the measurement is found again later. Only a workout with no other segments than rests and pauses counts as a test, so a guided plan or a set-based workout that ends in a long rest is not one. That mark is not kept in the crash-recovery draft: the heart-rate samples exist only in memory, so a recording restored after a crash comes back as an ordinary one rather than claiming a measurement with no data behind it.

## Elevation Noise Filtering

GPS vertical readings are noisy, and adding up every small rise between points inflates elevation gain badly. OpenVitals instead smooths the route and requires a real change before it counts, so the reported gain matches the climbing that actually happened.

How big a change has to be depends on how sure the phone is of each fix. Indoors, under trees, or beside tall structures the altitude can be tens of meters off while the position still looks usable, so a point needs a change at least as large as its own reported error, and a fix less certain than 20 m does not count towards the climb at all. Routes without vertical accuracy, such as imported GPX files, use the fixed threshold.

Barometer readings were already filtered and are preferred when the device has one. A reading outside the range of real air pressure, or one implying a jump of more than 50 m between two readings, is treated as a sensor fault: it re-anchors the filter instead of counting as climb. The same filter is applied to imported route files, so a recorded and an imported version of the same outing agree.

The climb shown for each split, on the recording screen and in a saved activity's splits, comes from the same filtered route, so the splits add up to the total. A climb is counted a few seconds after it happens, so a split boundary in the middle of a climb can move a few meters of it into the next split.

When elevation tiles are imported and correction is on, a finished recording takes its altitudes from the tiles and its gain is recomputed from them, the same way an imported file is. The live figure on the recording screen is still the sensor's; the corrected one appears on the review form. See [Elevation correction](elevation-correction.md).

## Entry Point

Recording starts from the activity **start hub** (`ActivityStartHub`, the first screen of `Screen.ActivityEntry`) via *Record activity*; the dashboard's Start opens recording setup directly (`mode=record`), and so does the Start activity home screen widget. With a recording already running, either one shows that recording instead of a second setup. A saved workout can be edited while the phone records. "Choose another method" on the setup and recording screens returns to the hub. A finished recording lands in the manual form for review, as before.

## Guided Plan Run

A repetition recording can carry a workout plan (`ActivityRecordingState.planSteps` / `planStepIndex`, built by `WorkoutPlanStepMapping.toPlanRunSteps`). Each step is an exercise with a reps or seconds goal and a rest after it; rep steps complete when the count reaches the goal (sensor or ±), timed steps on a deadline job, rests through the existing rest timer with the step's own rest seconds. The last step has a rest only when the plan keeps it: the cursor is then past the last step while the recording rests, and the plan is complete (`isPlanComplete`) once that rest is over. Sensors are re-registered per step for the exercise being counted, and steps nothing can sense are manual. The notification carries the step and a Done / Skip rest action. Entry: `Screen.ActivityEntry.createRoute(mode = record, planId = …)`.

A plan of timed steps for an activity without sets (running, walking, cycling, HIIT, yoga and the like; `timedActivityType`) runs over that activity's ordinary recording instead: with GPS or without it, route, distance, pace and heart rate as usual. `TimedPlan` lays the same `planSteps` one after the other on the clock an Intervals goal uses, elapsed time less the user's own pauses, so there is no cursor to keep and no Done, Skip or Back; auto-pause stays off, as it does for intervals. The step, the time left in it and the next one show above the recording. `RecordingGoalCoach` watches the clock once a second and gives the guided run's cues at each change. The saved workout has a segment for each step and rest as it ran and for each pause, beside its laps, and an edit keeps them (`recordedSegments`). A step whose exercise Health Connect does not take in that activity, such as squats in a run, is saved as "other workout".

See [Activity and training plans](activity-training-plans.md).

## Recording on the watch (OpenLink `RECORD`)

While an activity records on the phone, OpenVitals asks OpenWatch for the live readings of its devices that the workout reads (a `STREAM` session; see [Sensors through OpenWatch](ble-sensors.md)) and, where OpenWatch speaks OpenLink version 6, tells it once a second and on a pause where the recording stands (`openwatch/OpenWatchRecordingProgress`): the moving time, the distance, the speed now, on average and at most, the ascent and descent (the barometer's where the phone has one), and the calories where a calorie goal works them out. OpenWatch shows them on a Huawei band that displays a phone's workout, with the band's heart rate, steps and cadence; the band's own copy of the workout stays out of Health Connect. The band's cadence comes back over the same live subscription (`CADENCE`) and is the recording's running cadence while no foot pod gave one first (`OpenWatchSensors`), recorded as steps cadence; the band's steps reach Health Connect through OpenWatch's sync, so the recording takes none. The last figures go once more as stopped before the session ends.

When OpenWatch reports a connected watch that can record the chosen exercise type (`OpenLinkDevice.supportsRecording` and `exerciseTypes`), the start screen offers *Record on <watch>*. With it on, Start does not use `ActivityRecordingController`: `OpenWatchRecordedWorkout` sends an `OpenLinkRecordingRequest` in `RECORD` mode, the watch records, and OpenWatch writes the workout to Health Connect. OpenVitals writes nothing for it: one recorder, one session.

`WatchWorkoutScreen` shows where the workout stands (from `onRecordingStateChanged`, so a press on the wrist shows here), pauses, resumes and finishes it, and shows the summary OpenWatch sends with `STOPPED` (zone times, TRIMP, heart rate recovery; a fuller second `STOPPED` replaces the first). The session id is kept so the card comes back after the app restarts: a repeated start is answered with the workout's state. The workout appears in the activity list once OpenWatch has synced it to Health Connect. Needs an OpenWatch that supports `RECORD` (OpenWatch with the recorded-workout host).
