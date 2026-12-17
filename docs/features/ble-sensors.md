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

## Sensor Settings

Settings can show saved sensor devices, connection status, and battery information when available.

## Permissions And Timeouts

OpenVitals requests Bluetooth and notification permissions only where Android requires them. During recording, stale sensor values are timed out so old readings do not continue to appear as live data.

## AirPods Pro 3 via LibrePods

Start heart rate measurement in LibrePods and allow it to write to Health
Connect. For a phone run, turn on **LibrePods** in recording setup. This needs
Android 14 extension 7 or later and a compatible LibrePods installation.
Grant read access to heart rate. Background access is optional and keeps the
display working when OpenVitals isn't on screen.

The Stats and Focus views prefer a fresh BLE or OpenWatch reading. If neither
is available, OpenVitals checks Health Connect at most once every 15 seconds
for a LibrePods measurement less than 20 seconds old. A pause clears the
display. After you resume, only new readings count.

The switch applies to this run. OpenVitals doesn't control the earbuds or copy
these readings into the recording. LibrePods owns the original Health Connect
records, which can still appear in the saved workout's timeline.

## Privacy

Sensor data is used locally for recording and review. Saved activity data is written through Health Connect only when the user chooses to save the recording.
