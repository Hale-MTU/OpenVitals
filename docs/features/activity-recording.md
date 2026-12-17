# Recording Of Activity

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/manualentry/activity`, `features/manualentry/activity/recording`, `features/activity`.
> **Navigation:** `Screen.ActivityEntry`, `Screen.ActivityEntryEdit`, `ManualEntryWidgetId.ACTIVITY`.
> **Related:** [Feature map](feature-map.md), [Activity and training plans](activity-training-plans.md), [Bluetooth LE sensors](ble-sensors.md), [GPX/KML/KMZ/TCX route import](route-file-import.md).

OpenVitals can record activities locally, review the result, and then save the activity to Health Connect.

## GPS Activity

GPS recording is for route-backed activities such as walking, running, or cycling. The recording flow can track location points, distance, elevation, moving time, pauses, and route preview data. A fresh fix from before you tap **Start** can show your position, but only fixes captured during the workout go into its route. When the activity is finished, the user reviews the draft before saving it to Health Connect.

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

## GPS start and inactivity finish

In **Settings → Activities → Activity recording**, choose a **GPS start mode** for ordinary phone GPS workouts. **Start manually** is the default. You can also wait for a fresh GPS fix, enter a **Custom countdown** of 1–120 whole seconds, or wait for several seconds of confirmed movement. Tap the start button in setup to arm the recorder. After the countdown reaches zero, the recorder shows that it is waiting for GPS and has up to two minutes to get a new precise fix. GPS-ready and movement modes expire two minutes after arming instead.

The foreground recording service checks location, so the wait can continue if you leave the screen. Cancel from the recorder or the unlocked notification during the countdown or the GPS wait. The countdown uses elapsed time, not the phone’s wall clock. No workout time, points, or sensor samples from before the trigger are added, and an armed start is not restored after process death. Existing 5-, 10-, and 30-second settings still work. Guided plans, watch recording, and GPS-free recording keep their own start flows.

**Finish after inactivity** is off by default. Choose 5, 10, 20, or 30 minutes for unguided GPS walks, runs, and rides. It works with or without motion pause: stationary evidence can continue during a motion pause, but not during a manual pause. It requires a route and continuous trustworthy GPS evidence; poor reception, missing fixes, resuming, or restarting the service break that evidence. It does not treat lost GPS as inactivity. The recorder stops and the workout becomes a private review draft. Tap the review notification or reopen the activity recorder to review it, even after restarting the app. You still have to tap **Save** to write to Health Connect. Ending by inactivity does not export or discard the workout.

## Local recording requests and lock-screen status

**Allow local recording requests** is off by default. On an unlocked phone, another local app can request an action by launching OpenVitals' main activity with one of these explicit Intent actions:

| Intent action | What OpenVitals allows |
| --- | --- |
| `tech.mmarca.openvitals.action.REQUEST_RECORDING_START` | After confirmation, open setup for the supported activity name or ID supplied in the string extra `tech.mmarca.openvitals.extra.RECORDING_ACTIVITY_TYPE` (for example `running`). Start still requires its own tap and the normal permissions. |
| `tech.mmarca.openvitals.action.REQUEST_RECORDING_FINISH` | After confirmation for the current workout, end it into review, not Save. |
| `tech.mmarca.openvitals.action.REQUEST_RECORDING_MARKER` | After confirmation, add a default marker at a recent recorded route point in the current GPS workout. No caller-supplied coordinates or text are accepted. |

Requests do not grant background control or return workout data. Local request and lock-screen visibility consent do not travel with a settings backup. A canceled or stale confirmation cannot act, nor can a confirmation for a previous workout. Live discard is available in the recorder's app bar and requires confirmation; the notification no longer discards a workout directly.

**Recorder status on the lock screen** is also off by default. It uses Android's notifications to show only waiting, recording, or paused (subject to your system notification settings). It does not show the dashboard over the lock screen or expose route, heart rate, workout timing, or other workout details there. Unlock to use controls, including OpenVitals' app lock if enabled. Focus mode and keep-screen-on are unchanged; volume buttons keep their normal Android behavior.

## Auto-pause and resume

To use it, open **Settings → Activities → Activity recording** and turn on **Auto-pause and resume** before you start. It is off by default and applies only to new walks, runs, and bike rides recorded with GPS on your phone. For those recordings it replaces **Auto-idle**, which subtracts idle time from moving time but does not pause the recording. Other activities keep their existing behavior.

When GPS confirms you have stopped for the selected **Idle timeout**, OpenVitals pauses the recording. It keeps listening to GPS while paused, so it can resume after a few seconds of confirmed movement. A weak or missing fix cannot trigger a resume. In a tunnel, after Android restarts the service, or when GPS cannot measure your speed reliably, you may need to wait for a better fix or tap **Resume**. GPS stays on during an automatic pause, unlike a manual pause.

Look for **Paused automatically** on the recording screen, in focus mode, or in the notification. Choose **Stay paused** if you do not want movement to resume the workout. A manual pause remains in effect until you tap **Resume**. If Android has stopped the recording service, open OpenVitals and tap **Resume** to restart it; restore precise location and notification access if prompted.

Moving time stops during a pause. OpenVitals starts a new route segment at the first fix after resuming, so it does not add distance between the last point before the pause and the first point after it. The saved workout keeps the pause interval. Its distance splits use recorded laps when available, or labeled estimates when the GPS track has a pause gap.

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

Each phase change sounds a bell and vibrates, even when voice is off. Spoken cues use the same optional system voice and output safeguards as the rest of the phone recorder.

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

## Phone voice cues

In **Settings > Activities**, turn on **Voice announcements** on this phone. Choose time and distance intervals independently, choose a speech rate, and select the fields to read. Regular updates can include active time, distance, moving average speed, lap number, current and moving average running pace, current and average heart rate, and live power. A field without usable data is skipped. Current sensor values must be recent and from the current active leg. Average heart rate uses the recorded samples outside pauses, not a Health Connect query. Time intervals do not count recorder pauses or rests, and overlapping milestones produce one update. Existing idle and manual lap cues remain individually configurable. Guided plans and recovery tests keep their own cues instead of regular updates; a plan step only includes current heart rate if that field was selected.

- **Manual lap fields** use the lap you just marked on a lap cue and the lap in progress on regular updates. Before the first mark, the workout so far is lap 1. Running pace uses recorded GPS distance and time outside recorder pauses. Lap heart rate and power are sample averages for that lap only.
- **Distance split fields** use the last full GPS split at a distance cue, not the current manual lap or the whole workout. Crossing a pause or route break can leave that split without a reliable measurement. Wheel distance can still trigger a regular update, but does not supply GPS split boundaries. No recent or in-segment sample means no corresponding sensor value is spoken.
- **Indoor progress** can include recorded steps or repetitions, average repetitions per active minute (excluding pauses and rests), and recent measured cycling cadence in GPS-free recordings. The recorder does not infer exercise intensity.

**Free-run pace alerts** apply only to unplanned outdoor GPS runs. Save a fastest and slowest pace in minutes and seconds per kilometer or per mile. The stored range keeps the unit in which it was set. A warning needs a pace held outside the range for four seconds on closely spaced, accurate fixes, with a five-percent tolerance (narrower for tight ranges), and warnings are at least 20 seconds apart. An unreliable or interrupted fix cannot carry a warning into a new active leg.

Voice uses an installed offline Android text-to-speech voice for the app language. If there is none, the recorder remains usable without speech. Android controls output and may briefly reroute a phrase already playing when headphones disconnect. OpenVitals cancels active and pending speech once it observes output loss or the Android noisy-route signal. **Resume spoken cues** on the recorder screen explicitly allows future cues; reconnecting or restarting the service alone does not. This is not a headphones-only mode. Leave personal fields off if you need a hard privacy guarantee. The new lap, split and indoor fields are off by default. These selections, other sensitive field choices, and output consent stay on this phone; restoring portable announcement preferences cannot enable them.

## Recording on the watch (OpenLink `RECORD`)

When OpenWatch reports a connected watch that can record the chosen exercise type (`OpenLinkDevice.supportsRecording` and `exerciseTypes`), the start screen offers *Record on <watch>*. With it on, Start does not use `ActivityRecordingController`: `OpenWatchRecordedWorkout` sends an `OpenLinkRecordingRequest` in `RECORD` mode, the watch records, and OpenWatch writes the workout to Health Connect. OpenVitals writes nothing for it: one recorder, one session.

`WatchWorkoutScreen` shows where the workout stands (from `onRecordingStateChanged`, so a press on the wrist shows here), pauses, resumes and finishes it, and shows the summary OpenWatch sends with `STOPPED` (zone times, TRIMP, heart rate recovery; a fuller second `STOPPED` replaces the first). The session id is kept so the card comes back after the app restarts: a repeated start is answered with the workout's state. The workout appears in the activity list once OpenWatch has synced it to Health Connect. Needs an OpenWatch that supports `RECORD` (OpenWatch with the recorded-workout host).
