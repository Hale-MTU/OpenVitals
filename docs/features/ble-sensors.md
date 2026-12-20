# Bluetooth LE Sensors

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/settings`, `features/manualentry/activity/recording`.
> **Navigation:** `Screen.SettingsSensors`, `Screen.ActivityEntry`.
> **Related:** [Feature map](feature-map.md), [Recording of activity](activity-recording.md), [Permissions](../app/permissions.md).

OpenVitals has experimental Bluetooth LE support for activity recording.

A sensor streams while an activity is recorded. A watch that broadcasts its heart rate over Bluetooth LE is a sensor like any other here; syncing what a watch recorded afterwards is the separate [OpenWatch](https://github.com/Hale-MTU/OpenWatch) app's job.

## Supported Recording Signals

Supported sensor families can include:

- Heart rate.
- Cycling cadence.
- Cycling power.
- Footpod-style movement data.

Sensor availability depends on the device, Android permissions, and the Bluetooth sensor's advertised services.

## Where Sensors Are Used

BLE sensors are used during activity recording and repetition-oriented training when compatible data is available. Heart-rate sensors can enrich GPS recordings, strength training, and repetition training summaries.

## Heart Rate From OpenWatch

While an activity records, OpenWatch keeps the watches it pairs streaming over OpenLink, and their heart rate comes in as a sensor (`openwatch/OpenWatchLink`, `BleSensorCoordinator.acceptExternalHeartRate`). A strap added here always wins. Among OpenWatch's sources (`sensors/ble/ExternalHeartRates`), one that streams as it measures wins over one whose readings are in Health Connect already: AirPods or Beats through LibrePods, whose heart rate LibrePods writes and OpenWatch reads back about every ten seconds (OpenLink's `storedLiveSampleTypes`). Those come late, so they count as live for 25 seconds rather than 10. Past that, with or without a strap connected, the source shows as reconnecting and its reading leaves the screen. They are shown, and counted in the workout's figures (the mean, the recovery), but not written again: a saved workout's heart rate record leaves them out (`BleRecordingSampleBuffer.heartRateSamplesToWrite`), and the workout's heart rate in Health Connect is LibrePods' records. OpenWatch sends them only to an app that may read heart rate in Health Connect itself.

## Sensor Settings

Settings can show saved sensor devices, connection status, and battery information when available.

## Permissions And Timeouts

OpenVitals requests Bluetooth and notification permissions only where Android requires them. During recording, stale sensor values are timed out so old readings do not continue to appear as live data.

## Privacy

Sensor data is used locally for recording and review. Saved activity data is written through Health Connect only when the user chooses to save the recording.
