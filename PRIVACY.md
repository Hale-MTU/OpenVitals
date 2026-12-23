# OpenVitals Privacy Policy

Last updated: December 16, 2026

OpenVitals is a local-first Android app for viewing health and fitness data from Health Connect.

This policy applies to the OpenVitals Android app published under the package name `tech.mmarca.openvitals` by Mittetulundusühing Hale (MTÜ Hale), a non-profit association registered in Estonia, registry code 80677610.

Privacy contact: hello@hale.ngo

## Summary

OpenVitals is designed to keep health data on your device.

- No account is required.
- No health data is uploaded to OpenVitals servers. There are none.
- The app has no internet permission. Android itself stops it from using the network.
- No ads are shown.
- No analytics SDKs are included.
- No health data is sold. OpenVitals itself sends none to anyone. Another app on your phone can read it only if you switch sharing on and allow that app (see "Sharing With Other Apps").
- OpenVitals reads Health Connect data only after you grant the relevant Android permissions.
- OpenVitals writes to Health Connect only through something you start or switch on: saving an entry, recording an activity, running an import, adding a medical record, syncing from another phone, or the distance backfill setting.
- Data leaves OpenVitals only over Bluetooth, to a second phone you paired yourself, in a file you choose to export or share, or to another app on your phone that you allowed to read it.
- On the phone, OpenVitals shares your body profile with OpenWatch and receives your watch's state, its heart rate and your runs' dynamics from it, if you have OpenWatch (see "OpenWatch On The Same Phone").

## Data OpenVitals Accesses

If you grant permission, OpenVitals may access the following data from Health Connect:

- Activity data, including steps, distance, exercise sessions, exercise routes, floors climbed, elevation gained, speed, power, cadence, active calories burned, and total calories burned.
- Sleep data, including sleep sessions, duration, and sleep stages.
- Heart and recovery data, including heart rate, resting heart rate, and heart rate variability.
- Body data, including weight, height, body fat, lean body mass, bone mass, body water mass, and basal metabolic rate.
- Nutrition and hydration data, including hydration, meals, calories, and macronutrients.
- Mindfulness session data, when supported by Health Connect on your device.
- Vitals data, including blood pressure, oxygen saturation, respiratory rate, body temperature, skin temperature, blood glucose, and VO2 max.
- Optional cycle tracking data, including menstruation, ovulation tests, cervical mucus, basal body temperature, intermenstrual bleeding, and sexual activity. This access is grouped as a sensitive Health Connect permission category and is used only after you grant those permissions.
- Medical records, on Android 14 and newer where Health Connect offers them: vaccines, allergies, conditions, medications, lab results, procedures, visits, vital signs, pregnancy, social history, personal details, and practitioner details. Each category has its own permission. See "Medical Records".

OpenVitals only accesses the categories you choose to grant in Health Connect.

Outside Health Connect, and only for the features you use, OpenVitals may also access:

- Your location, while you record an activity with GPS. See "Activity Recording".
- Bluetooth, to reach a second phone.
- Files you pick: an Apple Health export, a CSV file, a route or workout file, an offline map pack, an elevation tile, a medical records file.
- The camera, only while you scan the QR code of a health card. See "Medical Records".

## How Data Is Used

OpenVitals uses granted Health Connect data to show dashboards, charts, summaries, lists, details, home screen widgets and reports. It also derives figures on the device from that data, such as readiness, Body Energy, sleep scores and caffeine estimates.

The one-tap onboarding option can request write permissions up front. A granted write permission is used only by the actions listed in the summary. If a needed write permission has not been granted yet, the app asks for it before it writes, so Health Connect remains the source of truth.

If you enable hydration, mindfulness or cycle reminders, OpenVitals uses locally stored reminder preferences and granted Health Connect data to decide when to show an on-device reminder. Cycle reminders use a neutral wording unless you choose otherwise. Reminder notifications are generated locally on your device and are not sent to a server.

The app does not use health data for advertising, profiling, credit decisions, insurance decisions, employment decisions, or any purpose unrelated to showing your health data back to you.

## What OpenVitals Writes To Health Connect

- Entries you log or edit: activities, hydration and drinks, nutrition, body measurements, vitals, mindfulness sessions, cycle entries, workout plans.
- Activities you record in the app, with their route and sensor samples.
- Records from an import you run: an Apple Health export, a CSV file, a route or workout file.
- Records received from another phone, when you run a phone-to-phone sync on both phones.
- Medical records you import or type in. See "Medical Records".
- A nutrition record for each dose you mark as taken of a medication you gave nutrients to, such as the vitamin D in a vitamin tablet, under the medication's name. Taking the dose back or skipping it deletes the record. Apps you allow to read nutrition in Health Connect can see these records.
- One distance record per day derived from your steps and stride length, if you switch on distance backfill. Switching it off removes them.

Records OpenVitals wrote can be edited or deleted in the app. Records written by other apps are read-only.

## Medical Records

On Android 14 and newer, where Health Connect offers medical records, OpenVitals can show, import and export them. Health Connect stores them in the FHIR format. OpenVitals asks for these permissions only inside its Medical records area, never together with other permissions, and each category has its own permission.

- **Viewing.** Records are shown as Health Connect holds them. OpenVitals does not interpret them. It flags a lab value as high or low only when the lab did.
- **Importing.** You pick a file: a FHIR file, a CDA document, an Apple Health or Estonian health portal export, or a SMART Health Card. The file is read on the device, and its records are written to Health Connect. Records in an older format are converted on the device first. A health card's signature is not checked, because that needs the internet, and its records say so.
- **Scanning a health card.** You can scan a card's QR code with the camera. OpenVitals asks for the camera only when you tap Scan. Each picture is read on the device and then dropped. None is saved or sent. Before it writes, OpenVitals compares the person named in the file with the records already on the phone, and asks you to confirm when they differ. The import report counts what was written, held back or refused, by record type and reason. It holds none of your records' content, no names and no file names.
- **Entering.** Vaccines, allergies, medications and conditions you type in are written to Health Connect. The nutrients you give a medication are written with it, as the ingredients of a medication record.
- **Exporting.** An export is a FHIR file created on the device. It leaves the phone only if you save or share it.
- **Saved documents.** When you import a file, you can choose to keep a copy of it. The choice starts off every time. A kept copy stays in the app's private storage and is not backed up. It can hold more than the records taken from it, such as names, identifiers and notes. Opening it hands it to a viewer app on your phone. Deleting a document does not delete its records, and deleting records does not delete the document.
- **Phone-to-phone sync.** When you select medical records in Sync with another phone, all your medical records are copied to the other phone, whatever range you choose. Saved documents are copied only when you also choose Files, and only those the other phone does not hold.

OpenVitals can delete only the medical records it wrote. Records from other apps stay read-only.

## Activity Recording

While you record an activity, OpenVitals uses location to build the route, motion sensors to count steps, and the heart rate, power, speed and cadence of the devices you paired in OpenWatch (see "OpenWatch On The Same Phone"). A notification shows that a recording is running. The recording is kept in the app's private storage until you save it to Health Connect or discard it. If you switch on the CoMaps integration, OpenVitals reads turn guidance from the CoMaps app on your phone to show it during the recording and, if you choose, keeps it with the activity on the device.

## OpenWatch On The Same Phone

If OpenWatch, the companion app that pairs watches and scales, is installed, OpenVitals
talks to it on the phone through OpenLink, an interface that works only inside the phone.
Nothing travels over a network. OpenWatch lists OpenVitals under its Connected apps, where
any part of this can be switched off.

- Your body profile (birth year, sex, height, weight, resting and maximum heart rate) is
  kept the same in both apps, so you enter it once. The more recent change wins.
- Your daily water goal, once you set one, is kept the same in both apps the same way, so
  OpenWatch can show it on your watch.
- Your choice of units (metric, imperial, or as your phone's region measures) goes to
  OpenWatch, which shows its screens the same way.
- The elevation tiles you imported, while "Correct altitude from tiles" is on, are handed to
  OpenWatch, which keeps a copy and corrects the altitude a Garmin watch recorded with them.
  The tiles are public terrain data; they say which regions you have tiles for, nothing else.
  Switching the correction off, or deleting a tile, removes it from OpenWatch too.
- OpenVitals shows the watch OpenWatch syncs on its dashboard (name, battery, last sync)
  and can ask OpenWatch to sync it.
- Your runs' dynamics, which OpenWatch works out from a Wear OS watch's motion sensors
  (cadence, step-time variation, estimated ground contact and flight time, the impact at the
  wrist, arm swing and carriage, and the difference between the two feet, a row per minute),
  are read from OpenWatch for the last 90 days and kept on the phone, so a run's detail shows
  them beside your usual ones. Switching this off in OpenWatch stops new ones coming; what was
  kept stays until you clear the app's data.
- The ECGs you recorded on a Wear OS watch, with their traces, heart rate and the watch's
  description of the rhythm, are read from OpenWatch only while you build a report that
  includes them, and only into that report's PDF. OpenVitals keeps none of them, and needs
  OpenWatch's separate ECG permission for it.
- While you record an activity, OpenVitals asks OpenWatch to keep the watch streaming and
  receives the readings the workout uses from the devices paired there: the heart rate of a
  watch, a band or a heart rate strap, a bike's power, cadence, speed and wheel distance, and a
  foot pod's or a Huawei band's speed and cadence. They are recorded with the activity; a
  strap's heart rate, which OpenWatch writes to Health Connect itself, is not written again.
  The stream stops when the recording ends. While the recording's setup screen is open, the
  same readings come so it can show what is connected; none of them is kept.
  It also tells OpenWatch, about once a second, where the recording stands: the time, the
  distance, the speed, the climb and, with a calorie goal, the calories, so a Huawei band that
  can display a phone's workout shows it. OpenWatch keeps none of it.

## Phone-To-Phone Sync

Sync copies Health Connect records from one phone to another over a paired Bluetooth link. When the categories are selected on both phones, it also copies what OpenVitals keeps itself: the cycle journal, your notes on sleep, the medications you track with their schedules and dose log, the drinks and foods you created, and the markers and navigation samples kept with a workout; and, only when you choose Files, the medical documents you kept, offline map packs and elevation tiles. Before any record moves, both phones show the same six-digit code, and you confirm on both that they match. That tells you no other device sits in between. The records are then encrypted between the two phones with a key made for that one sync, on top of Bluetooth's own encryption. You choose how far back to sync and which categories to send. Medical records always sync in full. No server or account is involved. Each phone keeps a plain-text report of its last sync in the app's private storage. If a sync stops, the reason in it is masked like any error text.

## Imports, Exports And Reports

An Apple Health export you pick is copied into the app's private storage and analysed there before you choose what to import. The copy is removed after a successful import, when the analysis fails, or when you pick another export. A copy you never came back to is removed when the app next starts, once it is a day old.

Exports (routes, workouts, reports, CSV files) and import reports are created on the device and leave it only if you save or share them. If you turn on the export of new recordings in Settings, each workout you record on this phone is also saved as a file in the folder you picked for it, until you turn it off. The file is not encrypted, and holds your locations if you picked a format with the GPS route. An import report holds counts, record types, units and reasons, and the importer's log with its error text masked. It holds no record's value or time, no names, no file names and no file locations. The workouts an Apple Health import brought in without their route are listed on the import card and kept in the app's private storage, never in the report.

## Data Sharing

OpenVitals does not sell or rent your health data, and it sends none to any third party itself: it has no internet access to send it with.

## Sharing With Other Apps

OpenVitals can let another app on your phone read your data. This is off until you turn on Settings, Share with other apps.

- **You choose the app and the data.** The data is split into 11 groups: activity, workouts, workout routes, sleep, heart, vitals, body, nutrition, recovery, cycle and sexual activity. An app must ask Android for each group, and Android shows you its own Allow or Deny dialog for each one. You can change each answer later in Android's settings for that app.
- **What an allowed app can read** is the data of the groups you allowed: the Health Connect records OpenVitals may read, the values OpenVitals works out from them (such as the sleep score), and what OpenVitals stores itself for that group (such as Body Energy, and the cycle journal without its notes). Your notes on sleep are never shared. An app allowed to read workouts can also get a workout as a FIT file, with its route only if you allowed workout routes too. Medical records are never shared.
- **Reading only.** Another app cannot change or delete anything in OpenVitals.
- **OpenVitals keeps a list** of the apps that asked and when each last asked, on your phone, so the settings screen can show it. You can remove an app from the list.
- **What the other app does with the data is up to that app.** OpenVitals stays offline, but an app you allow can send what it reads elsewhere. Its own privacy policy applies. OpenBridge, Hale's own app for this, sends nothing until you connect a service and tell it to send.
- **To stop**, turn the switch off, or deny the group in Android's settings for that app. Both take effect at once.

OpenVitals does not include advertising SDKs or analytics SDKs.

## Local Storage

Health Connect remains the source of truth for the health data it has a record type for. OpenVitals also keeps, in its private storage on your device:

- App preferences, such as units, language, theme, widget order, goals, reminder settings, timer settings, your body profile, paired device settings, acknowledged permission prompts, and the cycle tracking contexts and age band you declare.
- A local database with your drink catalog, the Body Energy timeline, and the cycle journal: the pain, mood, energy, symptoms, notes, pregnancy-test results, temperature disturbances and cervical sensation you log per day, and the cycles you exclude from estimates. Health Connect has no record type for these. It also holds the list of medical documents you chose to keep. The journal stays until you delete a day's entry, delete the journal in Settings, or clear the app's data. It moves to another phone only through Sync with another phone, when the cycle category is selected on both phones.
- A local copy of the health records OpenVitals reads from Health Connect, medical records included, so screens open without waiting on Health Connect. It holds the records of the data types you allow OpenVitals to read, as Health Connect gave them, and nothing Health Connect did not give, apart from your heart rate added up by the minute from those records so long ranges open fast. While you pause Health Connect in OpenVitals, the copy is not updated and the app keeps showing what it holds. It is filled and kept up to date from Health Connect. When you take back read access to a data type, the copy of other apps' records of that type is removed. The copy is not part of a phone transfer: a new phone builds its own from Health Connect.
- Your runs' dynamics read from OpenWatch, a row per minute of a run (see "OpenWatch On The Same Phone"). Health Connect has no record type for these. They stay until you clear the app's data.
- The notes you write on a night or a sleep session, each with the time the session started. Health Connect lets an app change only the records it wrote, so a note on sleep another app recorded cannot go into that record, and OpenVitals keeps every note itself. A note stays until you delete it or clear the app's data.
- The medications you track: each medication with the name, form, strength, colour, dates, note and nutrients you gave it, how much of it you have left when you count it, every version of its schedule, each dose you marked as taken or skipped, and which reminders were shown. Health Connect has no record type for these. On Android 14 and newer, where Health Connect offers medical records, a medication you track is also written there as a medication record. The medications, their schedules and doses move to another phone only through Sync with another phone, when medications are selected on both phones; which reminders were shown stays on this phone. Deleting a medication deletes its doses, and its medical record when OpenVitals wrote one. The nutrition records its doses wrote stay in Health Connect, as nutrition you took.
- Files: a recording in progress or not yet saved, a staged Apple Health export, offline map packs and elevation tiles you imported, medical documents you chose to keep, the last sync report, the last Apple Health import report, and the last crash report.

If reminders are enabled, Android may restore the local reminder schedule after a device restart. OpenVitals uses the notification permission for reminders, active recording notifications and sync notifications.

OpenVitals opts out of Android's cloud backup. When you move to a new phone,
Android can copy the app's data across. Recordings in progress and drafts
you haven't saved stay on the original phone, along with crash, import and
sync reports and the local copy of Health Connect.
The shipping app manifest removes inherited Android network permissions,
including `INTERNET`.

## Diagnostics

OpenVitals sends no crash reports by itself. After a crash it keeps one report on the phone: the device model, the app version and the error trace, with numbers, dates, addresses and identifiers in the error text masked. In debug and nightly builds it also holds the app's log at the crash, with device addresses, identifiers, file locations, dates and error details masked; a release build holds no log. Report an issue puts it into an email draft together with the app's current log, masked the same way, and nothing is sent unless you press send. Once the report has gone into an email, a copy or a file it is deleted, and it is not kept past seven days either way. Debug and nightly builds can also export the app's log when you ask for it, with device addresses, identifiers, file locations, dates and error details masked. Release builds cannot. Reports the app copies are marked sensitive, so Android keeps them out of the copy preview.

## Data Retention And Deletion

Health data in Health Connect is controlled by your device and Health Connect settings. Records OpenVitals wrote there stay after you uninstall the app. You can delete them in the app before that, or from Health Connect's own settings at any time.

You can revoke OpenVitals permissions at any time from Android Settings or Health Connect settings. After permissions are revoked, OpenVitals can no longer access the revoked data, and its local copy of other apps' records of a revoked type is removed. Summaries it cached earlier stay on the device until you clear them.

You can delete all local OpenVitals data by clearing the app's storage in Android settings or uninstalling the app.

## Security

OpenVitals relies on Android and Health Connect permission controls to protect access to health data. Its local data sits in app-private storage, which other apps cannot read. An app you allowed under "Sharing With Other Apps" is given the data it asks for by OpenVitals; it gets no access to that storage. You can also require your device unlock to open the app.

Because OpenVitals works locally and does not upload health data, there is no OpenVitals cloud account or cloud health-data store.

## Children

OpenVitals is not directed to children and is not designed for child-directed use.

## Changes To This Policy

This privacy policy may be updated when OpenVitals changes how it accesses, uses, stores, or shares data. The "Last updated" date above will be changed when this policy is updated.

## Contact

For privacy questions, contact:

hello@hale.ngo
