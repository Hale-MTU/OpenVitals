# Sensors Through OpenWatch

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `openwatch/OpenWatchSensors`, `openwatch/OpenWatchLink`, `features/manualentry/activity/recording`.
> **Navigation:** `Screen.ActivityEntry`.
> **Related:** [Feature map](feature-map.md), [Recording of activity](activity-recording.md), [Permissions](../app/permissions.md).

OpenVitals connects to no sensor itself. Heart rate straps, a bike's speed, cadence and power sensors, running foot pods and watches pair in [OpenWatch](https://github.com/Hale-MTU/OpenWatch), and a recording here takes their readings over OpenLink. Until 2.24 OpenVitals had its own Bluetooth sensor list (Settings → Sensors); an install that had sensors there is told once that they moved, and the list is deleted.

## What A Recording Reads

What the workout reads decides what OpenVitals asks OpenWatch for (`sensorCapabilitiesForExercise`):

- Every workout: heart rate.
- A ride (`cyclingExercises`): power, crank cadence, wheel speed and the distance the wheel turns.
- A workout on foot (`stepBasedExercises`): speed and steps a minute from a foot pod, or the cadence of a Huawei band that shows the workout.

OpenWatch follows only the devices whose readings fit the workout, so a run leaves a power meter alone. The setup screen asks for the same readings while it is open, with no recording session, so its sensor card and the heart-rate recovery switch show what is connected before the start.

## Sources

Each figure is the newest reading of one source at most 10 seconds old; of two sources of one figure, the one that sent it first keeps it while it stays fresh (`OpenWatchSensors`). The wheel's distance comes as steps that OpenVitals adds up, and counts only while the recording runs. A figure no source renews leaves the screen, and its source shows as reconnecting.

Heart rate goes by source (`openwatch/LiveHeartRates`): a chest strap first (OpenLink device kind `SENSOR`), then a source that streams as it measures, such as a watch, then AirPods or Beats through LibrePods, whose heart rate LibrePods writes and OpenWatch reads back about every ten seconds. Those come late, so they count as live for 25 seconds rather than 10.

A strap's heart rate and the earbuds' are in Health Connect already (OpenLink's `storedLiveSampleTypes`): OpenWatch writes the strap's a minute at a time, LibrePods the earbuds'. They are shown, and counted in the workout's figures (the mean, the recovery), but not written again: a saved workout's heart rate record leaves them out (`BleRecordingSampleBuffer.heartRateSamplesToWrite`). Every other reading is written with the workout: power, cadence, speed and steps cadence as their Health Connect series.

## Privacy

The readings come from OpenWatch only while a recording runs or the setup screen is open, are kept in memory until the recording is saved or discarded, and reach Health Connect only when the user saves the workout. OpenVitals asks for no Bluetooth grant for them; Bluetooth is phone-to-phone sync's alone.
