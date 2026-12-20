# Privacy

OpenVitals is designed as a local-first app. The local Android app is intentionally separate from any connected app work.

The formal policy users see is [PRIVACY.md](../../PRIVACY.md). Settings and the re-consent dialog show it in the app, offline, with no browser: the build copies it into each variant's assets (`generate<Variant>PrivacyPolicyAsset` in `app/build.gradle.kts`), so a version shows the policy it shipped with, and `ui/components/PrivacyPolicyDialog` lays out its headings, paragraphs and `- ` lists. This page explains the engineering behind it. Keep the two in step. A change here that touches what is read, stored or sent needs the same change there, with a new "Last updated" date.

The app asks every user to accept the policy again when that date changes. `PreferencesRepository.CURRENT_PRIVACY_POLICY_VERSION` holds the date: change it in the commit that changes the date in `PRIVACY.md`, by hand, since no test compares the two. A typo fix that keeps the date asks nobody again. The re-consent dialog waits while the one-time "moved to OpenWatch" notice is on screen, so the two never stack.

The local app:

- Does not ship app-level internet permission.
- Does not create OpenVitals cloud accounts.
- Does not upload health data to an OpenVitals server.
- Does not include ads.
- Does not include an analytics SDK.
- Reads supported records through Health Connect, and keeps a local copy of what it reads.
- Writes supported records only after an explicit save, import, record, edit, or delete action.

Local app preferences may include onboarding state, acknowledged permission prompts, unit settings, language, theme, widget order, goals, reminders, Body Energy calibration, timer settings, paired device settings, display choices, and the cycle tracking contexts, age band and cycle reminder settings, which live in their own preferences file.

## The Local Copy Of Health Connect

OpenVitals keeps a copy of the Health Connect records it may read, medical records included, in its own database (`health_mirror.db`), so a screen opens from the phone's storage instead of waiting on Health Connect and its rate limit. The copy holds what Health Connect gave the app and nothing else: the data types the user granted, as far back as Health Connect allows. It is brought level with Health Connect each time the app comes to the foreground, and hourly in the background only while the background-read grant is held; without that grant Health Connect shows a background read this app's own records only, so the app does not pull then. When a read grant is taken back, the copy of other apps' records of that type is removed at the next pull; the app's own stay, as they do in Health Connect. The copy stays in the app's private storage, is not encrypted by the app (Android encrypts the storage itself, as it does Health Connect's), is excluded from cloud backup, and is not part of a transfer to a new phone: the new phone builds its own. While Health Connect is paused in the app, the copy is not updated and the screens keep showing it. See [Health Connect mirror](../engineering/architecture.md#health-connect-mirror).

## No Internet Permission

The manifest removes `INTERNET`, `ACCESS_NETWORK_STATE`, and `ACCESS_WIFI_STATE` from the merged manifest, so no library can quietly reintroduce network access. Android itself then makes network use impossible, which is stronger than a promise not to use it.

Every device feature is built around keeping that true:

- Phone-to-phone sync uses Bluetooth Classic (RFCOMM), not Wi-Fi. A Wi-Fi or TCP transfer would require `INTERNET`; Bluetooth keeps it a direct link between the two phones.
- Offline maps are imported as local map packs; nothing is downloaded.
- Another app gets data only through the on-device sharing provider, never over a socket. See [Sharing With Other Apps](#sharing-with-other-apps).
- Diagnostics and import reports are generated on device and shared only if the user chooses to. They hold structure, not data: counts, record types, reasons and masked error text. See [Text that leaves the app is structure, not data](../engineering/architecture.md#5-text-that-leaves-the-app-is-structure-not-data).

## Paired Devices

Watches and scales are not paired with OpenVitals. The separate [OpenWatch](https://github.com/Hale-MTU/OpenWatch) app syncs them and writes what they record to Health Connect, which OpenVitals then reads like any other source.

With OpenWatch installed, the two apps also talk on the phone through [OpenLink](https://github.com/Hale-MTU/OpenLink), a bound service with no network: the body profile and the daily water goal you set are kept the same in both (the later change wins), OpenWatch shows its screens in OpenVitals' units, the elevation tiles imported here are handed to OpenWatch while altitude correction is on (it keeps a copy and corrects a Garmin watch's altitudes with them), the dashboard shows the watch OpenWatch syncs and can ask for a sync, a run's detail shows the run's dynamics OpenWatch worked out from a Wear OS watch's motion sensors (read for the last 90 days and kept in `run_dynamics_minutes`), a report can include the ECGs a Wear OS watch recorded, read from OpenWatch while the report is built and kept nowhere but in its PDF (`features/reports/ReportEcgLoader`), and during an activity recording OpenWatch streams the watch's heart rate (and a Huawei band's cadence) into it (`openwatch/OpenWatchLink`) while OpenVitals tells it once a second where the recording stands (time, distance, speed, climb, the calories of a calorie goal; `openwatch/OpenWatchRecordingProgress`), for a Huawei band that shows the phone's workout; OpenWatch keeps none of it. OpenWatch decides what OpenVitals may do on its Connected apps screen, from OpenVitals' signing certificate. The link is bound only while OpenVitals is in the foreground or recording. Settings, OpenWatch says where it stands: not installed, waiting for approval, blocked, or connected with the watches it sees, what OpenWatch allows and when the body profile last crossed.

### Phone-To-Phone Sync

### Phone-To-Phone Sync

Sync copies Health Connect records, and when the user chooses Files the kept medical documents, offline maps and elevation tiles, from one phone to another over a paired Bluetooth Classic link. One phone is made discoverable and the other scans for it. The user chooses how far back to sync and which data categories to accept. Before any record moves, the phones agree on a fresh key and both show the same six digits; the user confirms on both that they match, which rules out a device in between. The records then travel encrypted with that key (AES-256-GCM), on top of Bluetooth's own encryption. The key is never stored. No server or account is involved at any point. See [Sync with another phone](../features/device-sync.md).

## Backup

Settings, Backup writes one file to a place the user picks in Android's file picker. It holds what a phone sync carries and, when chosen, the app's settings (not the app lock, pairings or permission state), encrypted with AES-256-GCM under a key made from the user's password (PBKDF2-HMAC-SHA256); nothing in it is readable without the password. The password is not stored or logged, and it cannot be recovered. The file is made on the phone and OpenVitals sends it nowhere. Restoring reads a file the user picks and writes its records into Health Connect and the app's own storage, and its settings into the app's preferences. See [Backup](../features/backup.md).

## Health Connect Records

Health Connect is the source of truth. OpenVitals reads Health Connect records to show dashboard summaries, detail screens, readiness, statistics, achievements, and insights.

Manual entries are saved back to Health Connect only when the user chooses to save them. Supported Apple Health export records are written to Health Connect only when the user imports an export file from Settings. OpenVitals-created records can be edited later; records created by other apps remain read-only.

Apple Health exports are copied into app-private local storage and analyzed there before the user chooses which categories to import. The staged compressed copy is reused for the pending background import, cleared after a successful import or analysis failure, replaced by a newly selected export, and removed with the app's private data. A copy from an analysis the user never finished is removed at the next app start once it is a day old, unless an import is queued or running. Import reports are generated locally when the user runs an import and chooses to copy or download the report. They hold the importer's counts, selected categories, reasons and log, with error text masked, and none of the records' values, times or sources, no file locations and no file names. The workouts imported without their route are listed on the import card and kept in a private file beside the report, never in it. Reports written before this was so are deleted at app start.

## Medical Records

Health Connect stores medical records as FHIR resources, on Android 14 and newer with its medical records feature. See the [proposal](../proposals/medical-records.md) until the feature page exists.

- The 13 medical permissions are asked for in one request, only inside the medical records area, never with fitness permissions. They join `managedPermissions` so a grant is seen, and stay out of every set that onboarding or Settings asks for.
- Records are shown as Health Connect holds them. Nothing is computed from them, and a value is flagged only when the source flagged it.
- Imports and exports are file based. Nothing is fetched from a server. The import report counts what was written, held back or refused by record type and reason, and holds no record's content or id, no file, source or app name and no address.
- A SMART Health Card can also be scanned with the camera. `CAMERA` is asked for only when Scan is tapped; frames are analysed in memory and never stored. A card's signature is not checked, since that needs the issuer's keys from the network, and its records are tagged as not verified.
- Medical records are in the local copy of Health Connect like every other record (see above). Besides that, a saved document is kept: an imported file the user chose to keep, in app-private storage with a Room index, not backed up.
- Phone-to-phone sync carries medical records in full when the category is selected on both phones. Saved documents travel only with the Files category, and only those the other phone lacks.

## Sensitive Data

Cycle tracking uses Health Connect records and is shown only after cycle permissions are granted explicitly. The day log's subjective fields (pain, mood, energy, symptoms, notes, pregnancy-test results, temperature disturbances, cervical sensation), the cycles excluded from estimates, and the declared contexts and age band have no Health Connect record type and live in the app's Room database (`cycle_journal_entries`, `cycle_exclusions`) and its own preferences file. They are handled like the rest of the app's local data: they move between two phones with the cycle category of phone-to-phone sync, and they are deleted from Settings → Cycle or with the app's data.

Workout route previews require manual Health Connect approval in some cases. GPS recording requires location permission because OpenVitals needs location points to build the route. Imported PMTiles or Mapsforge map packs stay local on the device.

## Sharing With Other Apps

Another app on the phone can read OpenVitals data through a read-only content provider ([Share with other apps](../features/data-sharing.md)). Three things must all be true:

- the user turned on Settings, Share with other apps (off by default);
- the app asked Android for a data group, and the user allowed it in Android's own dialog. There are 11 groups, one `dangerous` permission each;
- for Health Connect data, OpenVitals itself may read that data, in the background too.

What the other app does with the data is outside OpenVitals: an allowed app that has internet access can send it elsewhere. The switch says so. [OpenBridge](https://github.com/Hale-MTU/OpenBridge) is Hale's app for that, and the reason OpenVitals needs no socket. Medical records and the cycle journal's notes are never shared. Writes are refused.

The access log (which app asked, for which groups, when) stays in a SharedPreferences file on the phone and is not part of device transfer.

## Permission Details

See [Permissions](permissions.md) for the current permission list and why each group is requested.

See [Local And Connected Editions](local-and-connected-editions.md) for the boundary between the local app and planned connected work.
