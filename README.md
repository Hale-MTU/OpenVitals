<p align="center">
    <img width="160" alt="OpenVitals logo" src="docs/images/readme-logo.png">
</p>

# OpenVitals

<p align="center">
    <a href="https://liberapay.com/hale.mtu/donate"><img alt="Liberapay receiving" src="https://img.shields.io/liberapay/receives/hale.mtu.svg?logo=liberapay"></a>
    <a href="https://liberapay.com/hale.mtu/donate"><img alt="Liberapay patrons" src="https://img.shields.io/liberapay/patrons/hale.mtu.svg?logo=liberapay"></a>
</p>

Privacy-first Health Connect dashboard, activity tracker, and manual entry app for Android.

OpenVitals reads from Health Connect and gives you one place to review the data already there, add your own records, record activities, import existing data, and work with recovery and readiness metrics locally.

The dashboard is read-only by default. Writes to Health Connect happen only through actions you start or enable, such as saving, recording, importing or syncing data.

No OpenVitals account is required, and the app has no `INTERNET` permission. OpenVitals is open source under AGPL-3.0-or-later.

## Install

| Channel | Link |
| --- | --- |
| Google Play | [Install or join testing](https://play.google.com/store/apps/details?id=tech.mmarca.openvitals) |
| F-Droid | [Install from F-Droid](https://f-droid.org/en/packages/tech.mmarca.openvitals/) |
| GitHub releases | [Download signed release and debug APKs](https://github.com/Hale-MTU/OpenVitals/releases) |
| Source | [Build it yourself](#build-from-source) |

## What you can do with OpenVitals

- Review most metrics by day, week, month or year, with charts, history, source information and period statistics. Charts also expose summaries and navigation to screen readers.
- Open screens without waiting on Health Connect: OpenVitals keeps a local copy of what it may read and reads that, so a rate limit does not empty a screen, and what you save or import reaches Health Connect as fast as it takes it.
- Track medications: schedules, a reminder switch for each, a day of doses logged with one tap each, a dose log with counts and charts, the nutrients a unit holds, which each dose taken adds to nutrition, how many units are left at home and when to buy more, names from public medicine registers as you type, a dashboard tile and a home-screen widget, and a record in medical records on Android 14 and newer.
- Log by hand: drinks and hydration, food and nutrition, activities of every Health Connect exercise type, mindfulness, a night of sleep or a nap, cycle records, a body analysis scale's whole weigh-in (weight, body fat, lean mass, body water, bone mass and BMR) in one form, height, blood pressure with the pulse the monitor shows, compared morning against evening, SpO2, respiratory rate, body temperature, HRV, blood glucose, VO2 max, and every kind of medical record Health Connect holds. Records with a matching Health Connect type are written there; some cycle-journal data stays local because Health Connect has no record type for it.
- Record activities with GPS, offline maps (downloaded on the phone with OpenBridge, or imported) and the sensors paired in OpenWatch, toward a goal if you set one, such as a pace range or intervals. A GPS walk, run or ride can pause and resume by itself. Routes and workouts can also be imported, and guided workout plans can be run from the phone. A workout's detail compares it with your usual ones and says what it shows, with a tip each.
- Take workouts along as files (FIT, GPX, KMZ, TCX or CSV): one, many at once or each new recording, into a folder you choose. A single export can be trimmed to the part you want and leave out where the route starts and ends. A saved route can be explored on a map with a linked chart.
- Read recovery views derived on the phone: Daily Readiness, Body Energy and Training Readiness, together with HRV status, physiological stress, adaptive goals and explanation screens based on the data available.
- Bring in Apple Health exports, CSV files of measurements, blood pressure readings, a sleep app's nights, meals, a list of foods to log from or the app's own workout exports, a cycle history exported by drip, route and workout files, and medical records as FHIR files, alone or in a zip, the older DSTU2 format included.
- Generate PDF health reports fully on-device, with charts, statistics and sections for supported health data, and the ECGs a Wear OS watch recorded with OpenWatch.
- Track your cycle with a local day journal, estimates that count from a recorded LH test, temperature rise or mucus peak, reminders, pill tracking, a declared hormonal method, backup and a home-screen widget alongside the records kept in Health Connect. The night skin temperature and the overnight pulse, HRV and breathing a watch or ring records are drawn by cycle day, with the studies behind them, as information only.
- Keep a note on a night of sleep, in OpenVitals and out of Health Connect.
- Arrange the dashboard: reorder, hide and size its tiles, small, tall, wide or large, with charts for steps, beverages and sleep at the wider sizes.
- Put widgets on the home screen for readiness, Body Energy, vitals, selected metrics, medications, the cycle, quick beverage logging and starting a workout in one tap. On Android 15 and newer the widget picker shows each one as it looks.
- Set every reminder in one place: medications, hydration, mindfulness, the cycle and planned visits, under Settings, Reminders.
- Back up everything to one password-encrypted file you keep, settings included if you choose, and restore it on this phone or a new one; a restore adds only what is missing.
- Let an app you choose, such as [OpenBridge](https://github.com/Hale-MTU/OpenBridge), read your data, one kind at a time, or download offline maps for it, while OpenVitals itself stays offline.
- Keep the app to yourself: an app lock with the phone's own unlock, and a switch that blocks screenshots.
- Choose metric or imperial units and the first day of the week, and pick the app language from nineteen, Korean and Brazilian Portuguese the newest, or follow the system.

For the detailed feature inventory, see the [feature guide](https://hale.ngo/docs/openvitals/app/features/).

## Screenshots

<div>
    <img width="23%" alt="OpenVitals dashboard" src="docs/images/readme-dashboard.png">
    <img width="23%" alt="OpenVitals onboarding" src="docs/images/onboarding.png">
    <img width="23%" alt="OpenVitals settings" src="docs/images/settings.png">
    <img width="23%" alt="Daily Readiness detail" src="docs/images/dailyReadiness.png">
    <img width="23%" alt="Body Energy detail" src="docs/images/bodyEnergy.png">
    <img width="23%" alt="Activity detail" src="docs/images/activityDetail.png">
    <img width="23%" alt="Activity recording" src="docs/images/activityRecording.png">
    <img width="23%" alt="Beverage entry" src="docs/images/beverageEntry.png">
</div>

## Devices and integrations

Watch and device support (Garmin and Wear OS watches, Huawei bands, the Xiaomi S400 scale, Omron blood pressure monitors, AirPods through LibrePods) lives in the separate [OpenWatch](https://github.com/Hale-MTU/OpenWatch) app, which writes what those devices record to Health Connect for OpenVitals to read. With both installed, the two apps talk on the phone over [OpenLink](https://github.com/Hale-MTU/OpenLink): they keep one body profile and the daily water goal, OpenWatch shows its screens in the units OpenVitals uses, the dashboard shows your watch with its battery, last sync and a sync button, an activity recording can use the heart rate of a watch, a Huawei band or AirPods through LibrePods, a Huawei band shows a run, walk or ride recorded on the phone as it goes, and a run recorded on a Wear OS watch shows the running dynamics the watch worked out. OpenVitals also hands OpenWatch your imported elevation tiles, to correct a Garmin watch's or a Huawei band's altitudes, and the quick drink sizes of a Garmin watch's hydration widget. Settings, OpenWatch says where the connection stands.

### Other apps

With [Share with other apps](https://hale.ngo/docs/openvitals/features/data-sharing/) turned on, an app you choose can read OpenVitals data, never write it. Each of eleven data groups, such as sleep, heart or cycle, is its own Android permission, allowed per app in Android's dialog. An app gets the Health Connect records and the figures OpenVitals works out itself, such as Body Energy, the sleep score and a workout's FIT file. It is off until you turn it on.

### Sensors

Activity recording takes [the sensors paired in OpenWatch](https://hale.ngo/docs/openvitals/features/ble-sensors/): heart rate from a strap or a watch, a bike's power, speed and cadence, a foot pod's speed and cadence. Wheel-sensor distance can be used on rides without GPS. OpenVitals connects to no sensor itself.

A heart rate from OpenWatch can also be used during strength training and for the [heart-rate recovery test](https://hale.ngo/docs/openvitals/features/heart-rate-recovery/).

### CoMaps

While [CoMaps](https://hale.ngo/docs/openvitals/features/comaps-navigation-context/) is navigating, OpenVitals can show its turn guidance on the offline activity map during a recording, and optionally save the guidance with the activity on-device.

### Sync with another phone

OpenVitals can [copy selected Health Connect records](https://hale.ngo/docs/openvitals/features/device-sync/) between two nearby phones over Bluetooth. If the cycle category is selected, its local journal, excluded cycles and declared cycle context are carried with it too. Medications and their dose log, the drinks and foods you created and a workout's markers travel as well, and, when chosen, files: kept medical documents, offline maps and elevation tiles.

Both phones show the same six-digit code before anything is transferred. The records are then encrypted for that sync session.

You choose the time range and data categories to copy. Medical records are an exception: when selected, they sync in full regardless of the chosen range.

Re-running a sync does not create duplicate records. An Overwrite existing records option writes the other phone's records again under OpenVitals, for records Health Connect lists but leaves out of its totals, as after a backup restore or a phone transfer.

### Backup

OpenVitals can save everything a phone sync carries, and its own settings, to [one password-encrypted file](https://hale.ngo/docs/openvitals/features/backup/) in a place you choose: the phone, a card or a USB drive. The file is made on the phone and needs no account or cloud provider.

Restoring shows what the file holds before anything is written, then adds what the phone does not have. Nothing is deleted, and restoring twice adds nothing twice. The password cannot be recovered.

## Current coverage

OpenVitals currently has screens or data handling for:

- Activity and workouts
- Sleep and recovery
- Heart and vitals
- Body measurements
- Nutrition, hydration and caffeine
- Mindfulness
- Cycle tracking
- Goals
- Achievements
- Medical records

<details>
<summary>What is covered in each area</summary>

- **Activity and workouts:** steps, distance, active and total calories, floors, elevation, wheelchair pushes, exercise sessions, routes, cardio load, speed, power and cadence where available.
- **Sleep and recovery:** sleep sessions and stages, sleep score, sleep efficiency, OpenVitals-derived Daily Readiness, Body Energy and Training Readiness, HRV status, intensity minutes and physiological stress.
- **Heart and vitals:** heart rate, resting heart rate, HRV, blood pressure, SpO2, respiratory rate, body temperature, skin temperature as a variation from the device's baseline, blood glucose and VO2 max. Some of these are view-only in the manual-entry UI.
- **Body:** weight, height, BMI, body fat, lean body mass, BMR, bone mass, body water and Fat-Free Mass Index (FFMI) where the required measurements are available.
- **Nutrition, hydration and caffeine:** drinks, hydration, meals, calories, macros, caffeine and the additional Health Connect nutrients present in the data.
- **Mindfulness:** session history, totals, goals and timer/manual logging where the installed Health Connect provider supports mindfulness records.
- **Cycle tracking:** periods and flow, ovulation tests, cervical mucus, basal body temperature, intermenstrual bleeding and sexual activity. The local journal also keeps data that Health Connect has no record type for, such as pain, mood, energy, desire, the cervix, symptoms and notes.
- **Medications:** the medications you take, their schedules and reminders, and a log of each dose, kept in OpenVitals on every Android version.
- **Goals:** configurable daily goals for supported activity metrics, workout minutes, hydration, sleep, nutrition and mindfulness.
- **Achievements:** badges and progress for daily steps, lifetime distance, floors and other supported achievement categories.
- **Medical records (beta):** the Health Connect medical-record categories available on Android 14 and newer with a recent Health Connect module. Records can be imported, typed in by hand and exported, and a visit holds the time it is booked for, shows its doctor's phone, email and booking link, and can plan a follow-up or repeat, with a reminder to book it. They are shown as stored; OpenVitals does not interpret their clinical meaning. The area is still in development, so review what you import.

</details>

A fuller breakdown of what can be viewed, entered, edited, imported or exported is in the [feature guide](https://hale.ngo/docs/openvitals/app/features/).

## Privacy

- No account and no OpenVitals server receiving health data.
- No ads or analytics SDKs.
- The shipping app has no Android `INTERNET` permission.
- No Google Play Services dependency is required for app functionality.
- OpenVitals opts out of Android cloud backup.
- Health Connect remains the source of truth wherever it has a record type.
- The dashboard is read-only by default; writes happen only through actions you explicitly start or enable.
- Bluetooth is used for sensors and phone-to-phone sync. Data sent over Bluetooth goes only to devices or phones you pair or use with those features.
- Files are exported or shared only when you choose to do so.
- Other apps read OpenVitals data only after you turn on Share with other apps and allow each kind of data to each app in Android's dialog. OpenVitals still sends nothing over the internet, but an app you allow can.

Health Connect access is split into categories rather than requested as one block:

- **Activity & sleep:** used by the dashboard.
- **Heart & recovery, Body, Activity extras, Nutrition & hydration, Mindfulness, and Vitals:** optional categories.
- **Cycle tracking:** separate sensitive access that can be granted or skipped explicitly.
- **Medical records:** kept separate from the other Health Connect permissions and requested only when you enter the Medical records area.
- **Manual-entry write access:** available during one-tap setup or requested when an entry flow needs it.

Permissions can be changed later in Settings.

OpenVitals does keep some app-only data locally where Health Connect cannot represent it, as well as caches and files used by features you enable.

<details>
<summary>Local data</summary>

This includes things such as:

- a local copy of the Health Connect records OpenVitals may read, medical records included, with heart rate added up by the minute; it is not part of a transfer to a new phone, which builds its own;
- Body Energy history;
- the medications you track, their schedules and dose log;
- food and drink catalogues;
- the parts of the cycle journal that Health Connect cannot store, along with cycle exclusions and pill intakes;
- metadata used by device sync;
- recordings not yet saved, staged Apple Health imports, imported offline maps and elevation tiles;
- medical documents you explicitly choose to keep;
- the last phone-to-phone sync report, the last Apple Health import report and the last crash report, each holding counts, types and reasons rather than your values.

These are stored in app-private storage on the device. Some local data can leave that storage only through an action you explicitly start; for example, cycle-journal data can be copied to another phone when the cycle category is selected in phone-to-phone sync.

</details>

See the [privacy policy](https://hale.ngo/docs/openvitals/app/privacy/) for the full text; the app shows the policy it shipped with under Settings, offline.

## Platform requirements

- Android only
- `minSdk 26`
- `compileSdk 37`
- `targetSdk 36`
- JDK 17 / Java 17 toolchain
- Health Connect required

Health Connect platform notes:

- On Android 14 and newer, Health Connect is part of the system
- On Android 13 and older, the Health Connect app must be installed separately
- Health Connect is not supported in work profiles
- Mindfulness sessions require a Health Connect provider version that supports `FEATURE_MINDFULNESS_SESSION`
- The app uses `androidx.health.connect:connect-client` 1.2.0-alpha06 so AndroidX maps newer activity, mindfulness, and aggregation APIs to the current platform permissions

## Documentation

The user documentation lives at [hale.ngo/docs](https://hale.ngo/docs/):

- [Install](https://hale.ngo/docs/openvitals/app/install/), [getting started](https://hale.ngo/docs/openvitals/app/getting-started/), [Health Connect setup](https://hale.ngo/docs/openvitals/app/health-connect/), [permissions](https://hale.ngo/docs/openvitals/app/permissions/), [privacy](https://hale.ngo/docs/openvitals/app/privacy/) and [FAQ](https://hale.ngo/docs/openvitals/app/faq/)
- [Feature guide](https://hale.ngo/docs/openvitals/features/): one page per feature, grouped by what you do with the app
- [Feature map](https://hale.ngo/docs/openvitals/features/feature-map/): map from features to routes, widgets, and packages
- [How-to guides](https://hale.ngo/docs/openvitals/how-to/): step-by-step workflows such as offline maps and elevation tiles
- [Build from source](https://hale.ngo/docs/openvitals/developers/build/) and [contributing](https://hale.ngo/docs/openvitals/developers/contributing/)
- [Support](https://hale.ngo/docs/openvitals/support/)

Engineering docs stay in this repository:

- [`docs/engineering/architecture.md`](docs/engineering/architecture.md): current architecture and target direction
- [`docs/engineering/development.md`](docs/engineering/development.md): local build, verification, CI, and Windows cleanup notes
- [`docs/engineering/feature-playbook.md`](docs/engineering/feature-playbook.md): checklist for adding a new metric feature
- [`AGENTS.md`](AGENTS.md): implementation guidance for future coding agents

## Help Improve It

OpenVitals is still early. Useful feedback is specific: device model, Android version, Health Connect provider version, which permissions were granted, and what screen or workflow failed.

- Try the latest beta from Google Play or GitHub releases
- Report bugs and feature requests on [GitHub issues](https://github.com/Hale-MTU/OpenVitals/issues)
- Translate OpenVitals in your language on [Codeberg Translate](https://translate.codeberg.org/projects/openvitals/mobile-app/)
- Ask questions and discuss support on [OpenVitals Zulip](http://openvitals.zulipchat.com/)
- Star or follow the project on [GitHub](https://github.com/Hale-MTU/OpenVitals)
- Share screenshots or notes from real Health Connect setups, especially route recording and manual entry flows
- Support ongoing development on [Liberapay](https://liberapay.com/hale.mtu/donate)

## Build from source

1. Install a recent Android Studio with Android SDK 37.0 and JDK 17 support.
2. Clone this repository.
3. Open the project in Android Studio, or build from the command line.

In a complete checkout:

```bash
./gradlew :app:assembleDebug
```

To run the same basic checks used by CI:

```bash
./gradlew verifyCi
git diff --check
```

To install on a connected device or emulator:

```bash
./gradlew :app:installDebug
```

<details>
<summary>Windows: cleaning fails with a locked lint cache</summary>

On Windows, Gradle or Android Studio can occasionally keep lint cache jars open under `app/build`. If cleaning fails with a locked `lint-cache` jar, stop Gradle daemons first:

```powershell
.\gradlew.bat --stop
Get-CimInstance Win32_Process |
  Where-Object { $_.CommandLine -like '*org.gradle.launcher.daemon.bootstrap.GradleDaemon*' } |
  ForEach-Object { Stop-Process -Id $_.ProcessId -Force }
Remove-Item -LiteralPath app/build -Recurse -Force
```

</details>

More local development notes are in [`docs/engineering/development.md`](docs/engineering/development.md).

After launching the app:

1. Complete onboarding
2. Use one-tap setup to grant all requestable Health Connect permissions, or grant Activity & sleep first and then choose individual categories
3. Grant Cycle tracking only if you want period, ovulation, cervical mucus, and basal temperature data shown
4. Use Dashboard for read-only summaries and Add entry for explicit Health Connect logging

## Architecture at a glance

The repository has two Gradle modules: `:app` is the phone app and `:domain` holds its pure Kotlin models and calculations.

The phone app uses:

- Jetpack Compose, Material 3 and Navigation Compose for the UI;
- `ViewModel`, coroutines and `StateFlow` for screen state;
- Hilt for dependency injection;
- the AndroidX Health Connect client behind `HealthConnectManager` and feature-specific repositories;
- Room for derived caches and data Health Connect cannot represent. Health Connect remains the source of truth for record types it supports;
- WorkManager for Apple Health imports and offline-map imports.

Watch and scale support is not in this repository: it lives in [OpenWatch](https://github.com/Hale-MTU/OpenWatch), a separate app that writes to Health Connect.

A recording's sensors come from OpenWatch over OpenLink (`openwatch/OpenWatchSensors`).

Phone-to-phone Health Connect sync lives under `features/devicesync/` and uses Bluetooth Classic RFCOMM. The encrypted backup file lives under `features/backup/` and reads and writes through the same stores. The CoMaps provider lives under `comaps/` and reads guidance through Android's `ContentResolver`.

See the [architecture documentation](docs/engineering/architecture.md) for the current structure and development direction.

## Project layout

- [`app/`](app): Android phone app module
- [`domain/`](domain): pure Kotlin module with the app-local models, period math and insight calculations
- [`app/src/main/kotlin/tech/mmarca/openvitals/features/`](app/src/main/kotlin/tech/mmarca/openvitals/features): feature screens, state, and ViewModels
- [`app/src/main/kotlin/tech/mmarca/openvitals/data/repository/`](app/src/main/kotlin/tech/mmarca/openvitals/data/repository): repositories over Health Connect reads and preferences
- [`app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/`](app/src/main/kotlin/tech/mmarca/openvitals/healthconnect): Health Connect readers, writers and the permission shell
- [`app/src/main/kotlin/tech/mmarca/openvitals/core/`](app/src/main/kotlin/tech/mmarca/openvitals/core): app-local period, performance, and presentation primitives
- [`app/src/main/kotlin/tech/mmarca/openvitals/domain/`](app/src/main/kotlin/tech/mmarca/openvitals/domain): app-local models, insight calculations, and preference enums
- [`app/src/main/kotlin/tech/mmarca/openvitals/ui/components/`](app/src/main/kotlin/tech/mmarca/openvitals/ui/components): shared UI scaffolding and navigation components
- [`docs/`](docs): app guide, feature guide, engineering docs, how-to guides, proposals, reference material, and release notes

## License

OpenVitals is licensed under the [`GNU Affero General Public License v3.0 or later`](LICENSE).
Project thanks are listed in [`THANKS.md`](THANKS.md), and third-party asset notices are listed in [`THIRD_PARTY_NOTICES.md`](THIRD_PARTY_NOTICES.md).
