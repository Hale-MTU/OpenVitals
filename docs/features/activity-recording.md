# Recording Of Activity

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/manualentry/activity`, `features/manualentry/activity/recording`, `features/activity`, `features/activity/autoexport`.
> **Navigation:** `Screen.ActivityEntry`, `Screen.ActivityEntryEdit`, `ManualEntryWidgetId.ACTIVITY`.
> **Related:** [Feature map](feature-map.md), [Activity and training plans](activity-training-plans.md), [Bluetooth LE sensors](ble-sensors.md), [GPX/KML/KMZ/TCX route import](route-file-import.md).

OpenVitals can record activities locally, review the result, and then save the activity to Health Connect.

## Automatic workout export

In **Settings → Activities → Automatic workout export**, choose a writable folder in Android’s device or SD card storage, choose a format, then turn on **Export after saving**. It is off by default. OpenVitals writes an unencrypted file to the folder you picked; use a folder whose contents you’re comfortable sharing with anyone who has access to it. Use a dedicated folder that other apps do not write to. Android cannot distinguish a newly created empty file from an empty replacement placed at the same path before OpenVitals opens it. Cloud document providers are not supported for unattended delivery.

- **FIT, TCX, or CSV without a GPS route** omit GPS coordinates. Depending on the format, the file may still contain workout times, metrics and samples, or the title and notes.
- **FIT with a GPS route, GPX, KML, or KMZ** contain GPS coordinates. GPX, KML, and KMZ are route files. If the recording has no GPS route, OpenVitals skips the export and shows why rather than switching formats. Automatic KMZ export never includes marker photos. To include them, export the saved workout manually and choose **Include photos**.

For route formats, you can turn on [endpoint privacy](route-file-import.md#export) after any pending exports are delivered or cleared. It applies to future exports and does not change the saved workout.

Only new OpenVitals recordings that save successfully are exported. Discarded drafts, failed saves, edits, manual entries, imports, and sessions from other apps are not exported. Changing the folder or format applies to new saves only. Turning export off clears private pending copies without deleting any files in the chosen folder. Set it up again on a new device; consent, folder access, and pending exports are not transferred.

Check the same settings card for pending files and failures. If access was lost, select the original folder again, then tap **Retry export**. OpenVitals creates a new file and verifies its name and contents. Once creation may have started, a retry only checks for a complete copy at that name. It does not rewrite the file or make another copy.

The file is visible while it is being written. A failed or interrupted export can leave an incomplete file with the usual extension, such as `.fit`. OpenVitals does not remove it. Check the folder for a usable copy before exporting manually from the saved workout details, and remove only files you recognize. Private pending copies are limited to eight files and 64 MiB total (16 MiB per file). A storage failure or interruption does not remove the saved workout. If the app stops while handing off a finished save to automatic export, recovery does not queue a second export to a possibly different folder or format. If no usable file was created, export manually from the saved workout details.

## GPS Activity

GPS recording is for route-backed activities such as walking, running, or cycling. The recording flow can track location points, distance, elevation, moving time, pauses, and route preview data. When the activity is finished, the user reviews the draft before saving it to Health Connect.

The recording flow supports:

- Start, pause, resume, finish, and discard.
- A persistent recording notification.
- A configurable recording dashboard.
- Focus mode for a cleaner in-recording view.
- A high-contrast outdoor mode for better readability in bright conditions.
- Keep-screen-on support when enabled.
- Offline route maps when map packs have been imported.
- Post-activity speed, cadence and power charts when compatible samples are available.

### What A GPS Activity Stores

Besides the session and its route, a GPS activity stores what other apps chart a workout over time with:

- Its distance in one record a minute, each holding what the route covered in that minute, scaled to the distance saved. Without a route the distance is one record for the session.
- Its speed along the route, one sample a second, with zero where the user stood still. A gap of more than 10 seconds between fixes is read as a stop, as auto-idle reads it. This is only written when no sensor measured speed, and only with the Health Connect grant to write speed; without that grant the activity is saved without it. A workout longer than six hours is sampled less often.

Health Sync builds the activity it sends to Intervals.icu from these. With one distance record for the whole session and no speed, it put the whole distance in the first minute, so Intervals.icu showed a speed spike, then zero, and about one minute of moving time ([#444](https://github.com/Hale-MTU/OpenVitals/issues/444)). Activities saved before the fix keep the old records.

## Marker photos

During a GPS recording, add a marker as usual, then tap its photo button. **Choose photo** opens Android’s photo picker without library-wide access. **Take photo** opens the system camera and may ask for camera access. Cancel either one without changing the marker or its current photo.

After saving, open **Analysis → Markers** to see photos offline. To add, replace, or remove a photo on an existing marker, open **Edit** on a workout you own and save the edit. Removing a photo keeps its marker, note, and location. Inaccessible photos show **Photo unavailable**; you can replace or remove the attachment. Read-only workouts cannot be changed.

OpenVitals keeps one private JPEG per marker and up to 12 marker photos per workout. It accepts images up to 16 MiB, 12,000 pixels on either side, and 48 megapixels. The private copy is at most 1,600 pixels on its longest side and 512 KiB. The copy contains the image pixels, not the original file name, EXIF metadata, or location tags. Visible details in the picture can still identify a place.

Attached copies survive recording recovery. They are not written to Health Connect or sent by Health Connect sync. Removing a saved attachment or deleting its workout removes the private copy once no other marker refers to it. Abandoned drafts and interrupted captures are cleaned up on a later app launch into the activity screens after the files are a day old. Your original gallery photo is never modified. To move a route with its marker photos, [export it as KMZ](route-file-import.md#export).

## Repetition Activity

Repetition-oriented flows support activities such as strength training, push-ups, pull-ups, rope skipping, treadmill steps, and similar workouts where counts, sets, or repetition stats matter more than a GPS route.

Depending on the activity and available sensors, OpenVitals can show repetition counts, set details, rest timing, heart-rate context, and review data before saving.

## Sensor Support

OpenVitals has experimental Bluetooth LE support for paired heart-rate, cycling cadence, cycling power, and footpod devices during recording. Bluetooth and notification permissions are requested only where Android requires them.

## Recording Without GPS

A GPS-capable activity such as a run or a ride can be recorded with GPS switched off from the setup screen. No location permission is requested and no fix is waited for. The session becomes a timed recording with duration and heart rate.

The barometer and the step detector keep running, because neither needs a position, so elevation gain and steps are still recorded. Distance can be typed into the form when saving. What is lost is only what genuinely comes from location: the map, automatic distance, pace, and splits.

## A Goal For The Recording

The setup screen offers a goal before a start, outside a plan run, a recovery test or a recording on the watch: one row of kinds with none picked, as on the watch's goal screen, and under the picked kind its numbers as steppers: a time (moving time, in steps of 5 minutes); with GPS a distance (by the kilometre) or a distance in a time; intervals (hard, easy and rounds); staying in heart rate zone 2 or 3; and, where the body profile has a weight, an energy goal (kcal above rest, in steps of 50). `RecordingGoalKind` holds each kind's numbers, steps and bounds. A stepper held down steps faster and faster. A kind keeps what it was last set to while the setup is open; a zone always takes its bounds from the current profile. The ids are the watch's (`time:1800`, `pace:5000:1500`), so both devices name a goal alike. A kind that is not offered (a distance with GPS switched off) gives no goal, and is picked again once it is back, and a start that fails keeps the goal for the next try.

While recording, the screen shows how much of the goal is done, an interval's phase and the time left in it, and a pace goal's lead on its plan or its lag. `RecordingGoalCoach` looks at the goal once a second: a vibration and, with voice announcements on, a spoken cue when the goal is met; two pulses as a hard part begins and one long one as an easy part does; three short pulses or one long one after 15 seconds above or below the zone, once until the heart rate is back inside. Intervals run on elapsed time less the user's own pauses, so an easy part goes on while the runner stands, which auto-idle would not count. A distance in a time is met only if the distance came within the time. The energy so far is worked out as the saved workout's estimate is (`estimateWorkoutEnergy` with the time-weighted mean of the heart rate the sensors recorded, the distance and the profile) and kept with the recording, as is the moment the goal was met, so a recording restored after the process died keeps both.

The zones are the bounds the workout's detail uses: the user's own limits when set, else the profile's basis with the year's observed maximum and the day's measured resting rate.

The saved workout's notes end with the goal in the watch's words, "Goal 30 min, reached" or "not reached". A zone goal's note has no verdict ("Goal stay in zone 2"): the detail shows the share of the time in the zone instead.

## Guided Heart-Rate Recovery Test

With a connected Bluetooth LE heart-rate sensor, a timed recording can run as a guided heart-rate recovery test:

1. Warm up, for a configurable time that defaults to three minutes.
2. Go hard, until an optional target heart rate is reached or the effort is ended by hand.
3. Stop, and stay still while the app measures how quickly the heart rate falls.

Each phase change is announced with a bell, a spoken cue, and a vibration. The cues are part of the protocol, so they are not optional.

The moment the effort stopped is saved to Health Connect as a rest segment running to the end of the session, which is how the measurement is found again later. That mark is not kept in the crash-recovery draft: the heart-rate samples exist only in memory, so a recording restored after a crash comes back as an ordinary one rather than claiming a measurement with no data behind it.

## Elevation Noise Filtering

GPS vertical readings are noisy, and adding up every small rise between points inflates elevation gain badly. OpenVitals instead smooths the route and requires a real change before it counts, so the reported gain matches the climbing that actually happened.

How big a change has to be depends on how sure the phone is of each fix. Indoors, under trees, or beside tall structures the altitude can be tens of meters off while the position still looks usable, so a point needs a change at least as large as its own reported error, and a fix less certain than 20 m does not count towards the climb at all. Routes without vertical accuracy, such as imported GPX files, use the fixed threshold.

Barometer readings were already filtered and are preferred when the device has one. A reading outside the range of real air pressure, or one implying a jump of more than 50 m between two readings, is treated as a sensor fault: it re-anchors the filter instead of counting as climb. The same filter is applied to imported route files, so a recorded and an imported version of the same outing agree.

The climb shown for each split, on the recording screen and in a saved activity's splits, comes from the same filtered route, so the splits add up to the total. A climb is counted a few seconds after it happens, so a split boundary in the middle of a climb can move a few meters of it into the next split.

When elevation tiles are imported and correction is on, a finished recording takes its altitudes from the tiles and its gain is recomputed from them, the same way an imported file is. The live figure on the recording screen is still the sensor's; the corrected one appears on the review form. See [Elevation correction](elevation-correction.md).

## Entry Point

Recording starts from the activity **start hub** (`ActivityStartHub`, the first screen of `Screen.ActivityEntry`) via *Record activity*; the dashboard's Start opens recording setup directly (`mode=record`), and so does the Start activity home screen widget. With a recording already running, either one shows that recording instead of a second setup. "Choose another method" on the setup and recording screens returns to the hub. A finished recording lands in the manual form for review, as before.

## Guided Plan Run

A repetition recording can carry a workout plan (`ActivityRecordingState.planSteps` / `planStepIndex`, built by `WorkoutPlanStepMapping.toPlanRunSteps`). Each step is an exercise with a reps or seconds goal and a rest after it; rep steps complete when the count reaches the goal (sensor or ±), timed steps on a deadline job, rests through the existing rest timer with the step's own rest seconds. Sensors are re-registered per step for the exercise being counted, and steps nothing can sense are manual. The notification carries the step and a Done / Skip rest action. Entry: `Screen.ActivityEntry.createRoute(mode = record, planId = …)`. See [Activity and training plans](activity-training-plans.md).

## Recording on the watch (OpenLink `RECORD`)

When OpenWatch reports a connected watch that can record the chosen exercise type (`OpenLinkDevice.supportsRecording` and `exerciseTypes`), the start screen offers *Record on <watch>*. With it on, Start does not use `ActivityRecordingController`: `OpenWatchRecordedWorkout` sends an `OpenLinkRecordingRequest` in `RECORD` mode, the watch records, and OpenWatch writes the workout to Health Connect. OpenVitals writes nothing for it: one recorder, one session.

`WatchWorkoutScreen` shows where the workout stands (from `onRecordingStateChanged`, so a press on the wrist shows here), pauses, resumes and finishes it, and shows the summary OpenWatch sends with `STOPPED` (zone times, TRIMP, heart rate recovery; a fuller second `STOPPED` replaces the first). The session id is kept so the card comes back after the app restarts: a repeated start is answered with the workout's state. The workout appears in the activity list once OpenWatch has synced it to Health Connect. Needs an OpenWatch that supports `RECORD` (OpenWatch with the recorded-workout host).
