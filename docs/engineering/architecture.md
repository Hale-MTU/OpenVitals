# Architecture

## Purpose

This document describes the architecture of OpenVitals as it exists today, plus the direction new work should follow.

The repo now has one Android app module for the local app. The goal is to keep boundaries clear enough that new metrics can be added without copying screen scaffolding, period math, or Health Connect plumbing everywhere, while keeping code app-local until there is a concrete need for a new module.

## Current Snapshot

- App namespace: `tech.mmarca.openvitals`
- Project shape: two Gradle modules. The phone app is `:app`, under `app/`; `:domain` holds the app-local pure code the app depends on (see [Module `:domain`](#module-domain)). The rest of this document is about `:app` unless it says otherwise; package names are the same across `:app` and `:domain`. Watch and scale support is a separate app, [OpenWatch](https://github.com/Hale-MTU/OpenWatch), which writes to Health Connect; the two share no code
- Dependency wiring: Hilt in `:app`, rooted at [`OpenVitalsApp`](../../app/src/main/kotlin/tech/mmarca/openvitals/OpenVitalsApp.kt); modules are `di/AppModule.kt`, `di/RepositoryModule.kt`, `di/PreferencesModule.kt`, and `di/RemindersModule.kt`
- UI stack: Jetpack Compose + Material 3 app shell + Navigation Compose + `ViewModel` + coroutines/`StateFlow`
- Health data backend: Health Connect AndroidX client, wrapped by [`HealthConnectManager`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/HealthConnectManager.kt)
- App-local domain code: pure models, insight calculations, and preference enums under [`domain`](../../domain/src/main/kotlin/tech/mmarca/openvitals/domain), in the `:domain` module
- Shared period shell: in place and used by all metric detail/list screens
- Feature repositories: in place for activity, sleep, heart, body, body energy, caffeine, hydration, nutrition, mindfulness, cycle, and vitals
- Dashboard: still a dedicated day-based summary screen, not a period-detail screen
- Manual entry: separate from the dashboard and writes explicit user-entered records directly to Health Connect
- Room is at schema version 29. It holds the tables Health Connect cannot represent (`synced_record_origins`, the drink and food catalogs, the cycle journal, cycle exclusions, pill intakes, the index of kept medical documents, the reminders to book planned visits and how often visits repeat, tracked medications with their schedules, what a unit of each holds, how much of it is left, and the dose log, the runs' dynamics OpenWatch hands over OpenLink, and the notes written on sleep sessions); Health Connect remains the source of truth for everything it has a record type for
- WorkManager is used for user-started Apple Health imports, offline map imports, and the home widget refresh
- Phone-to-phone Health Connect sync lives under [`features/devicesync`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/devicesync) and runs over Bluetooth Classic RFCOMM
- A one-time Flutter-to-Kotlin data migrator lives under [`data/migration`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/migration) and runs from `OpenVitalsApp.onCreate()`

Most importantly, body and entry/session browsing now live in metric-owned detail screens. The former global Browse destination is no longer part of the app architecture.

### Top-Level Package Map

| Package | Owns |
|---|---|
| `comaps/` | the CoMaps navigation provider: the `ContentResolver` source and the guidance feed |
| `core/` | app-wide primitives: `presentation`, `performance`, `diagnostics`, `reminders` (what every reminder shares: the broadcasts that plan its alarms again, and the notification-permission check) in `:app`; `period`, `geo` (the offline elevation tiles), `fit`, `export` (share staging), `privacy` (masking text that leaves the app) in `:domain` |
| `data/` | `local` (Room), `mirror` (the local copy of Health Connect: its record format in `codec`, its database in `db`, the client that answers reads from it in `read`, the engine that fills it in `sync`, Health Connect's totals kept in `aggregate`), `repository` (feature-facing repositories + `contract` interfaces), `sync` (history/backfill services), `migration` (one-time Flutter import) |
| `di/` | `AppModule`, `RepositoryModule`, `PreferencesModule`, `RemindersModule` |
| `domain/` | pure code: `model`, `insights` (the drink catalogs), `preferences`, `dashboard` (the aggregator), `report` (report roll-ups), `medical` (FHIR parsing, id repair, source grouping, the patient check, record summaries, the export bundle) in `:domain`; `query` and `usecase`, which reach into the repositories, in `:app` |
| `features/` | one package per user-facing feature area |
| `healthconnect/` | the Health Connect integration boundary: manager, per-area readers, permission/UX services |
| `navigation/` | routes and graph registration |
| `openwatch/` | the OpenLink client to OpenWatch (the `openlink/` submodule, a composite build): the body profile and the daily water goal both ways, and the unit system and the watch's three quick drink sizes one way (`OpenWatchSharedSettings`), the imported elevation tiles one way while altitude correction is on (`OpenWatchElevationTiles`: every tile named by cell, size and import time, the files OpenWatch lacks handed over as read-only descriptors, an empty set while the switch is off), the dashboard watch tile and its sync, a recording session that keeps the watch streaming, and its live heart rate into `sensors/ble` |
| `sensors/ble/` | live BLE sensor streaming during activity recording |
| `sharing/` | the read-only data sharing API other apps query: `DataSharingProvider`, the switch and access log, `contract` (groups, URIs, columns, the metric catalog) and `source` (the reads behind each table) |
| `ui/` | shared components, charts, theme |

## Architectural Principles

### 1. Feature-first code organization

New product work should live under `features/<feature>/`.

Each feature owns:

- screen composables
- screen `UiState`
- screen `ViewModel`
- feature-specific charts, cards, rows, and formatting

Shared code should only move out of a feature when it is clearly reused by multiple screens.

### 2. Shared shell, feature-owned visuals

The app now has a real shared shell for period-based screens:

- pull to refresh
- range selector
- period navigator
- date picker
- shared loading/error framing

That shell belongs in shared UI.

The actual metric presentation stays feature-local:

- steps charts
- sleep session timeline and stage bars
- heart trend/timeline cards
- workout rows
- weight/body composition cards

We do not want a universal chart abstraction that hides metric meaning.

### 3. Period-driven detail screens

The canonical interaction model for metric screens is:

- `Day / Week / Month / Year`
- selected anchor date
- previous/next navigation
- direct calendar selection
- forward navigation capped at the current period
- last selected range remembered independently per detail/list screen

This pattern is implemented today by app-local period primitives in `core/period` and shell components in `ui/components`.

### 4. ViewModels own screen state and orchestration

Screens stay thin. ViewModels are responsible for:

- selected range/date state
- triggering loads and refreshes
- combining repository calls
- exposing UI-ready state

Screens should mostly collect state, wire callbacks, and render sections.

### 5. Repositories are feature-facing and permission-aware

Health Connect specifics stay below the feature layer.

Repository methods should answer feature questions such as:

- load workouts for a period
- load sleep sessions for a period
- load heart summaries for a period
- load body entries for a period

They should not keep growing into one large grab-bag repository with screen-specific overloads.

### 6. Keep abstractions proportional

The current app does not need:

- a reducer/effect architecture
- a multi-module split

It did not need a copy of Health Connect either, and for a long time had none. That changed: a cold dashboard load is some seventy Health Connect calls, each one can be refused, and no amount of narrowing made a year view fast. The app is moving onto one local copy of everything it may read, described under [Health Connect mirror](#health-connect-mirror). There is one copy. Do not add a second, and do not add a cache of anything the copy holds.

The Room caches that predate it are gone. The vitals daily cache, kept because seven vitals types have no Health Connect aggregate, went once those reads came from the copy (migration 20 → 21). `heart_rate_days`, each day's time-weighted heart rate, went once the copy kept heart rate by the minute (migration 21 → 22): the day means of a whole range are one query there.
Every metric reads the copy, through one reader function per metric and shape.

### 7. Keep module boundaries proportional

Package boundaries come first; a module is a build-time decision, not a tidying one. There is one extraction, `:domain`, the app-local pure code, because lint and the unit tests of one 215k-line module ran on one thread for ten minutes: a module with no dependency on the rest of the app gets its own lint and test tasks, which run beside the app's and stay cached while only the app changes. A module is extracted when two apps need the same code, or when a layer that nothing below it depends on is large enough to shorten the gate. Prefer package boundaries first:

- app-local domain models and calculations in `domain` (the `:domain` module)
- period primitives in `core/period` (also `:domain`)
- app-only resources, navigation, Hilt wiring, and local policy in `:app`

## Logical Layers In The Current App

These are logical layers inside the local app module.

### App shell

Responsibilities:

- app startup
- Hilt application/component setup
- theme setup
- route registration
- adaptive top app bar, navigation suite, and global action shell

Current files:

- [`OpenVitalsApp.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/OpenVitalsApp.kt)
- [`MainActivity.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/MainActivity.kt)
- [`di/AppModule.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/di/AppModule.kt)
- [`navigation/AppNavigation.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/navigation/AppNavigation.kt)
- [`navigation/Screen.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/navigation/Screen.kt)
- [`ui/components/OpenVitalsAdaptiveScaffold.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/OpenVitalsAdaptiveScaffold.kt)

Notes:

- `OpenVitalsApp` owns the Hilt application component and locale bootstrap.
- `MainActivity` owns the onboarding-complete preference and chooses the start destination.
- `AppNavigation` owns route registration and top-level destination selection; route composables obtain `@HiltViewModel` instances through `hiltViewModel()`.
- `OpenVitalsAdaptiveScaffold` owns the Material 3 top app bar, `NavigationSuiteScaffold`, and contextual Add action.

### Data access

Responsibilities:

- Health Connect availability checks
- permission queries
- record reads and aggregate reads
- explicit manual-entry writes to Health Connect
- mapping Health Connect responses into app models
- feature-facing repository APIs

Current files:

- [`healthconnect/HealthConnectManager.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/HealthConnectManager.kt)
- [`data/repository/HealthRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/HealthRepository.kt)
- [`data/repository/ActivityRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/ActivityRepository.kt)
- [`data/repository/SleepRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/SleepRepository.kt)
- [`data/repository/HeartRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/HeartRepository.kt)
- [`data/repository/BodyRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/BodyRepository.kt)
- [`data/repository/HydrationRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/HydrationRepository.kt)
- [`data/repository/NutritionRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/NutritionRepository.kt)
- [`data/repository/MindfulnessRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/MindfulnessRepository.kt)
- [`data/repository/CycleRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/CycleRepository.kt)
- [`data/repository/VitalsRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/VitalsRepository.kt)
- [`data/repository/PreferencesRepository.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/PreferencesRepository.kt)
- feature-oriented model files under [`domain/model`](../../domain/src/main/kotlin/tech/mmarca/openvitals/domain/model)

Current boundary shape:

- `HealthConnectManager` is the low-level integration wrapper. It talks to the AndroidX client, performs reads, writes explicit manual entries, and maps results into app models.
- `HealthConnectAccess` holds the client and what stands in front of it: `HealthConnectReaderSupport`, the permission service and the availability service. The manager builds its readers on that support. `source()` is Health Connect itself, for the callers that must not be handed anything else (the permission service, the pull that fills the local copy, the outbox that empties it). Phone-to-phone sync reads the copy.
- A reader does not call the client's aggregate methods. It asks `support.aggregates()` ([`HealthAggregates.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/HealthAggregates.kt)), which answers in the app's own `AggregateValues`. `HealthConnectLayeringTest` fails a reader that builds an aggregate request itself.
- `HealthRepository` is now intentionally narrow: Health Connect availability and permission state. Dashboard loading is `DashboardDataLoader`, behind `LoadDashboardDayUseCase`.
- Feature repositories are thin, permission-aware facades over `HealthConnectManager`.
- Manual entry ViewModels use the same feature repositories for writes, so write permission and write behavior stay below the UI route.
- `healthconnect` depends on app-local domain models; repositories depend on `healthconnect` and `domain`. The readers, writers and mappers import nothing from `data.repository`. Five permission and gate classes do: they read `PreferencesRepository`, and one reads the `HealthRepository` contract. `HealthConnectLayeringTest` lists them and fails on a sixth.

This is a meaningful improvement over the earlier centralized repository approach. New feature reads should follow the feature-repository pattern, not expand `HealthRepository`.

Some repositories are now split into a `data/repository/contract/` interface and an implementation, bound in `di/RepositoryModule.kt`. Use that split when a repository is a seam another subsystem writes through, not by default.

### Local storage

[`OpenVitalsDatabase`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/local/OpenVitalsDatabase.kt) is at `VERSION = 28`, with migrations declared in its companion object and listed once, in `ALL_MIGRATIONS`, which the database builder takes. The statements that create its tables, a function per table, are in [`OpenVitalsDatabaseTables.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/local/OpenVitalsDatabaseTables.kt). Room exports the schema of each version to [`app/schemas`](../../app/schemas); the files are committed.

To change the schema: raise `VERSION`, write the migration, add it to `ALL_MIGRATIONS`, build once, and commit the new schema file. `OpenVitalsDatabaseSchemaTest` fails until all of that is done: it replays every migration's statements and compares the tables they leave with the exported schema. It can do that on the JVM because the migrations only create, drop and rename tables; to change a table's columns, build it again under another name, copy the rows and rename it, as 22 → 23 does for `beverages`. A migration that moves rows gets a test in `OpenVitalsDatabaseSqlTest`, which runs it on the desktop SQLite and compares the tables it leaves with the ones Room builds.

| Table | Package | Purpose |
|---|---|---|
| `beverages`, `beverage_nutrients` | `data/local/beverage` | user and preloaded beverage catalog and each drink's nutrients, one row per nutrient as for foods; `updated_at_millis`, added in 19 → 20, says which phone's edit is newer when two phones sync it. Up to 22 the table held eleven nutrients as columns and dropped the rest; 22 → 23 moves them into `beverage_nutrients` |
| `body_energy_days`, `body_energy_buckets` | `data/local/bodyenergy` | the Body Energy chain, moved off SharedPreferences in migration 4 → 5 |
| `vitals_sync_cursors` | `data/local/bodyenergy` | one row: where the Body Energy chain has reached. The table once also held the vitals daily cache's change tokens, beside `vitals_daily_aggregates`; migration 20 → 21 drops that table and those rows |
| `synced_record_origins` | `data/local/syncorigin` | the source app of each record received from another phone, added in migration 6 → 7 |
| `foods`, `food_nutrients` | `data/local/food` | the user's food catalog and each food's nutrients, added in migration 11 → 12 (a food's `updated_at_millis` in 19 → 20, as for drinks); a logged portion is a Health Connect nutrition record, not a row |
| `cycle_journal_entries`, `cycle_exclusions` | `data/local/cycle` | the cycle day log Health Connect has no record type for (pain, mood, energy, desire, symptoms, notes, pregnancy test, temperature disturbances, cervical sensation, cervix opening, firmness and position) and the cycles kept out of the estimate, added in migration 12 → 13; the cervix and desire columns in 16 → 17 |
| `pill_intakes` | `data/local/cycle` | the days the contraceptive pill was marked as taken; the scheme itself is a cycle preference, added in migration 13 → 14 |
| `medical_documents`, `medical_document_records` | `data/local/medical` | the files kept from medical imports, stored under `files/medical_documents`, and the Health Connect records each one gave; a file is data Health Connect cannot hold, and the records stay in Health Connect. Added in migration 14 → 15 |
| `visit_reminders` | `data/local/medical` | the reminder to book each planned visit and how often a visit repeats: the visit's id in the manual source, how long before the visit the reminder comes, the day that is, the repeat in months, when it was last set, and when this phone showed it. Health Connect holds the visit (a FHIR Encounter, `planned` while it is ahead) and has no field for either; the table holds nothing of the visit itself. Once a repeating visit's day is over, `PlanRepeatingVisitsUseCase` writes the next one, under an id derived from the first so two phones write one record, and moves the row to it; it runs when the app comes to the foreground, as it reads and writes medical records. A row with neither a reminder nor a repeat is emptied, not deleted, so a sync does not bring it back, and `notified_at_millis` never leaves the phone. Added in migration 23 → 24; `repeat_months` in 25 → 26 |
| `medications`, `medication_schedules`, `medication_schedule_times`, `medication_doses`, `medication_reminder_slots` | `data/local/medication` | the medications the user tracks: each one, every version of its schedule (an edit adds a version, so a past day keeps the doses that were due on it), the times of day of each version, what was said of each dose (taken, skipped, or taken back), and what this phone did about each reminder. Health Connect has no record for a schedule, refuses the FHIR type a dose log would be, and holds medical records only from Android 14. `medications.nutrients` is a JSON object of what one unit holds, by nutrient, in grams or kcal; a dose marked as taken on this phone writes them to Health Connect as one nutrition record, times its units, under a client id of its own per dose (`openvitals_medication_<id>_<slot>`, so the drink screens skip it), and a dose taken back or skipped deletes it (`domain/medication/MedicationNutrition.kt`, `features/medications/MedicationDoseNutrition.kt`). A deleted medication keeps an emptied row so a sync does not bring it back; the reminder table never leaves the phone. Added in migration 18 → 19; `nutrients` in 27 → 28 |
| `run_dynamics_minutes` | `data/local/rundynamics` | a run's dynamics a minute each (cadence, step-time variability, estimated ground contact and flight, wrist impact, arm swing and carriage, left/right balance), worked out by OpenWatch from a watch's motion sensors and read over OpenLink (`getRunDynamics`); Health Connect has no record type for them. Joined to an exercise session by its start. Added in migration 24 → 25 |
| `sleep_notes` | `data/local/sleep` | the notes written on sleep sessions, filed under the start of the session each was written on. Health Connect lets an app change only its own records, and most sleep comes from a watch's app, so a note cannot go into the session's own notes. A note belongs to whichever session the app shows over its anchor, which holds when segments of a night are joined under a new id, when sessions are deduplicated across apps, and on another phone, where each record has another id; the rules are in `domain/model/SleepNote.kt`. A removed note is emptied, not deleted, so a sync does not bring it back. Added in migration 26 → 27 |

Three tables the device layer owned (`garmin_wellness_samples`, added in 5 → 6; `garmin_sleep_minutes`, 9 → 10; `scale_weigh_ins`, 15 → 16) left with that layer: `MIGRATION_17_18` drops all three. Their data lives in OpenWatch now.

#### Workout marker photos

[`ActivityMarkerRepository`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/repository/ActivityMarkerRepository.kt) owns marker links in the existing `activity_marker_metadata` preferences and checks live/finished recorder links before deleting media. `ActivityRecordingMarker.id` belongs to the marker, scoped to its workout; `photoId` is a nullable, opaque local UUID. The saved and recording marker codecs both accept legacy eight-field rows; the optional ninth field holds only that UUID. Photos are immutable JPEGs under `filesDir/activity_marker_photos/<uuid>.jpg`. This directory has no `FileProvider` mapping. The system camera gets access only to one distinct file under `cacheDir/marker_photo_capture/`.

- **KMZ:** `writeActivityRouteKmz(workout, points, output, markers, readPhoto = readPhoto)` writes `doc.kml`; the default reader includes no media. Opt in before supplying retained bytes. The placemark stores `openvitals-marker-v1` in `ExtendedData/Data` and can link `openvitals-marker-photo` to `marker-photos/<lowercase-uuid>.jpg`. The parser resolves only that exact form within the same ZIP, never an absolute path, a URI, or a network resource. The importer re-encodes matched images and rebinds them to local IDs. The import limits are 15 MiB compressed, 32 MiB expanded, 512 ZIP entries, 1,000 markers and 12 photo attachments. Each retained JPEG is at most 512 KiB and 1,600 pixels on either side; picker/camera inputs are capped at 16 MiB, 12,000 pixels per side and 48 megapixels.

#### Workout route gaps

GPX `trkseg` and KML/KMZ `gx:Track` legs are discontinuities in GPS coverage, not evidence that a person paused. OpenVitals round-trips recorded pauses separately as `ov:pause` elements (`https://openvitals.app/xml/route/1`) in GPX track `extensions` or the KML route placemark’s `ExtendedData`. Only those explicit, validated intervals become Health Connect `PAUSE` segments. Empty legs are ignored, single-point legs are kept, and multi-leg files whose sample times collapse or go backward at Health Connect’s millisecond resolution are rejected rather than joined or retimed.

[`WorkoutRouteGapStore`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/local/WorkoutRouteGapStore.kt) is app-local structural workout metadata, keyed by the **owned Health Connect client record ID**. It holds ordered `RouteGap(before, after)` timestamp pairs whose samples are adjacent on the flat route, never coordinate copies, provider row IDs, or URI/filesystem paths. Inserts stage the pairs before writing the workout. Size-limit retries thin only within legs, retain boundary samples and singleton legs, and fail if the protected samples still do not fit. Edits publish the new pairs (or clear them for a gap-free replacement) only after Health Connect acknowledges the route update. The pending entry keeps the bounded attempted pairs separately from the previous ones. An unconfirmed edit withholds the route and its derived metrics, not the workout. From detail or edit, the user can explicitly choose previous or attempted pairs that match the live owned route, or confirm that it should be used without saved breaks when no matching set remains. The confirmation re-reads the route and changes only the local sidecar. Deletion clears the pairs in local cleanup, which can retry without repeating the Health Connect delete. Other Health Connect consumers, or an export format that cannot represent legs, may draw across the gap.


### Health Connect mirror

[`HealthMirrorDatabase`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/db/HealthMirrorDatabase.kt) is a second Room database, `health_mirror.db`, at version 2: the local copy of Health Connect. Its migrations are in its companion object (`ALL_MIGRATIONS`), its schemas under `app/schemas`, and `HealthMirrorDatabaseMigrationTest` opens each older version's schema with this one. It is apart from `OpenVitalsDatabase` because it can be rebuilt from Health Connect, because it is large and nothing should open it before something reads a record, and because its schema follows Health Connect's types, not the app's features. `data_extraction_rules.xml` keeps the file out of a transfer to a new phone, where the ids and change tokens in it would mean nothing; `LocalAppManifestPolicyTest` holds that. It is not encrypted by the app: it sits in the app's private storage under Android's file encryption, as Health Connect's own store does.

**State of the work.** The copy is live. `HealthConnectAccess` hands the readers `MirrorHealthConnectClient`, `MirrorAggregates` and `MirrorMedicalRecordsClient`. `MirrorSync` holds the one pull engine; `MirrorSyncTriggers` pulls each time the app comes to the foreground (passes in a row while the history is still being copied, up to twenty) and schedules `MirrorSyncWorker` hourly, a plain periodic `CoroutineWorker` with the battery-not-low constraint. A pull that brought something new emits `MirrorSync.dataChanged`, and the dashboard, the Sleep screen, a sleep session's screen and Body Energy read their day again. It also marks `HealthDataChangeTime`, as each write of the app's does: a Body Energy day of today or still settling that was computed before that moment is computed again when it is next read, whoever reads it (a tile, a widget, the screen), instead of waiting out its 15 minutes or its day. Writes go to the copy first and to Health Connect through the outbox (below). Code that reads in the background (widgets, reminders, Body Energy, the sharing provider) keeps its `readsOtherAppsDataNow()` gate: without the background-read grant the app does not use Health Connect data in the background, the copy included.

**Writes go to the copy first.** Every write the readers make, entry forms, edits, deletes and importers alike, reaches Health Connect through the readers' client, which is the copy's. `MirrorHealthConnectClient` stores it as a pending row (`sync_state`) in one transaction and returns at once with the record's id; then [`MirrorOutbox`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/sync/MirrorOutbox.kt) gives Health Connect what it can take straight away. In the usual case a save lands in Health Connect as quickly as before; while Health Connect refuses, the backoff runs, or a write grant is missing, the record waits in the copy, is shown by every screen, and is given later.

- **Ids.** A record has one id wherever it is read from: Health Connect's. A save that Health Connect takes at once returns that id. A record saved while Health Connect could not be reached gets an id of its own; when it is taken, its row is known by Health Connect's id and the first one stays in `local_id`, so an id handed out before still finds it. A workout written here that names a plan written here is given to Health Connect with the plan's Health Connect id, and waits until the plan has one.
- **Client ids.** A record written without a client id is given `openvitals_local_<id>`, so offering it twice writes it once. A record with the client id of one this app wrote before replaces it only with a higher version, as Health Connect does; an equal or lower version is the record already there, which keeps imports idempotent before anything reaches Health Connect.
- **Two verbs.** A pending row with a client id is inserted (Health Connect's upsert); one without, an edit of a record whose client id Health Connect dropped, is updated by its Health Connect id. A deletion leaves the copy at once and waits in `mirror_tombstones`.
- **Errors.** The outbox writes through `HealthConnectReaderSupport.withWriteGuard`: the tally and the one backoff, which writes now arm and respect. A rate limit stops the push and leaves the rest pending. A missing write grant marks the rows `PushError.Permission`; a record Health Connect will not take, after the refused batch is split in halves down to that record and its route is thinned (`OversizedRouteShrinker`), `PushError.Refused`. Halving also fits a batch under Health Connect's per-call size cap ("Records chunk size exceeded the max chunk limit") in a few calls. Those are offered again once per foreground visit, not on every write.
- **Pulls respect it.** A record the app deleted and Health Connect has not been told of stays out of the copy, a change waiting to be given is not overwritten, a record the copy holds keeps the id the app knows it by, and the change log's copy of a record written here takes its row's place. Rebuild keeps what is still waiting.
- **Importers.** The Apple Health, CSV, route and FIT importers, phone-to-phone sync and the derived BMR and step-distance writers all write through the same client, so they are queued like a form. An import stores its records in the copy as fast as it reads them; what Health Connect takes during the import goes at once, and the rest is pushed after it, round after round (`MirrorSync.push`) until the queue is empty or Health Connect stops taking. An import report's count is what was saved in OpenVitals; the Settings card shows what still waits. An importer has no rate-limit handling of its own: a save never reaches Health Connect itself, so it never sees a refusal. The importers still write in batches, because each save also pushes what waits, and a push per record would be a Health Connect call per record.
- **Not queued.** Medical records are written straight to Health Connect and copied after: Health Connect gives a data source its id, and every later write needs it. A write of a type the copy does not know goes straight through too. While Health Connect is paused in the app, writes are refused as before.

**Settings.** [`HealthMirrorCard`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/settings/HealthMirrorCard.kt), under the Health Connect switch, shows when the copy was last brought level, whether the history is still being copied (or, once it is whole and nothing waits to be saved, that everything is synced), how many records it holds and its size on disk, and that it is not updated while Health Connect is paused. It offers the two grants the copy depends on where this Health Connect offers them and they are missing: background read, which keeps it level while the app is closed, and history, which lets it reach past thirty days. It also shows how many writes are waiting for Health Connect, asks for the write grants the waiting ones need, and offers to discard what Health Connect refused. "Rebuild from Health Connect" forgets the copy (`MirrorPullEngine.reset`), keeps what is waiting, and fills it again.

**A read tries the copy first.** `HealthConnectReaderSupport` is built with `localFirst`. A guarded read runs first under `LocalOnlyReads` ([`HealthConnectLocalReads.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/HealthConnectLocalReads.kt)): no permit, no pacing, no backoff, no tally. Where the copy cannot answer, the code about to call Health Connect throws `NeedsHealthConnectException`, and the read runs again under the full guard. So a read the copy answers is never skipped for a refusal, never waits on the permits, and is not counted as a Health Connect call; and while Health Connect is paused in the app, the screens keep showing the copy. A read the copy cannot fully answer (its type still being copied) that Health Connect then refuses, or that the backoff skips, takes what the copy does hold under `PartialCopyReads`, marked degraded, instead of an empty fallback: a drink saved during a refusal stays on screen. A `runCatching` inside a guarded read must let `isNeedsHealthConnect()` through, as it lets a rate limit through. No write may sit inside a guarded read: the first attempt would make it, and the second would make it again. `MirrorReaderParityTest` reads the real export through the readers from Health Connect and from a filled copy, and checks they agree, that the second read makes no call, and that a refusal and a pause change nothing.

**Totals are Health Connect's.** A total is not a sum of the copy's records: Health Connect drops what one app duplicates of another by the priority set in its settings, which apps cannot read, shares a record across the buckets it spans, and adds a basal baseline to total calories. So [`MirrorAggregates`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/aggregate/MirrorAggregates.kt), a `HealthAggregates`, keeps Health Connect's answers bucket by bucket. A request is cut into the buckets Health Connect would answer with; the fresh ones come from the table, the rest are asked as one contiguous request and kept, empty buckets included. A bucket goes stale when a record of a type behind it changes in its span (the pull engine and the app's own writes report every change, for a moved record both the span it left and the one it has now, and a new weight, height or BMR every later day's total calories), when it was asked while an edit or a deletion of such a record waited in the outbox (Health Connect still counted the record as it was), when it was open when asked (today, up to "now") and such a record comes after it, when it holds today's total calories and a pull has run (their basal part grows with the clock, with no record behind it), or after a week, for an app-priority change Health Connect logs nowhere. A zone or sleep-window change asks for other buckets, so nothing goes stale for it; rows not asked for in sixty days are dropped. While Health Connect cannot be asked (the backoff runs, or it just refused), a kept bucket answers stale or not, and the read is marked degraded so the dashboard asks again when the backoff ends. A metric of an unknown type is passed through every time. A day's total is asked to midnight, today's too (`wholeDayRange`): Health Connect gives a range only its share of a record that runs past it, and some apps keep today in one all-day record.

**Heart rate's statistics are the copy's.** Health Connect applies no app priority to heart rate's average, lowest, highest and count: every app's samples count. So [`MirrorHeartRateMinutes`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/aggregate/MirrorHeartRateMinutes.kt) keeps heart rate by the minute (`mirror_heart_rate_minutes`) and answers those four metrics, for a span or for buckets of whole minutes, without asking Health Connect; the minutes at a span's cut edges are read from the records, and the average is cut to a whole bpm. A change to heart rate records marks its minutes in `mirror_heart_rate_dirty`, in the change's own transaction (`recordsChanged`, and `recordsCopied` for a step of the history); they are built again from the records a day at a time, newest first, after each pull and while the app is in front, or by a read that needs at most two days of them. A span still waiting, or not copied that far back, is asked of Health Connect and kept like any total. `MirrorHeartRateMinutesTest` compares the answers with every sample's at whole and cut minutes.

**Medical records** are copied too. [`MirrorMedicalRecordsClient`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/read/MirrorMedicalRecordsClient.kt) is the app's `MedicalRecordsClient` over the copy once it has been filled; a write goes to Health Connect and what it returns is copied at once. They have no change log: [`MirrorMedicalPull`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/sync/MirrorMedicalPull.kt), run at the end of every pull, lists the data sources (one call) and reads again only a source whose last-update time moved, or has none, or that a write through the app touched. Everything is read again weekly and whenever the medical grants change. It copies the app's own sources in every category while it holds the write grant, and any source in the categories it may read.

**Filling it.** [`MirrorPullEngine`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/sync/MirrorPullEngine.kt) is the only code that reads Health Connect to fill the copy. A pull reads nothing while Health Connect is paused, while the backoff runs, or while a read would see this app's records only (`readsOtherAppsDataNow()`), since a pull then would delete every other app's records. Otherwise it:

1. forgets what may no longer be read: other apps' records of a type whose grant was taken back, keeping the app's own;
2. reads each group's change log to its end (`MirrorTypeGroup`: one changes token per permission area, so taking back one grant re-issues one token). A new token is asked for before the old one is read out, so nothing falls between them. A page of the log lists upserts and deletions apart, without their order: an id in both was deleted and written again (an app replacing a record under its client id), and the record stays. An expired token, or an old one that cannot be read out, sends its types back to be copied again;
3. reads again the workouts whose route was held back (`readWithheldRoutes`). Health Connect shows another app's route only to an app on screen that holds the route grant, whatever the background-read grant says, so a pull in the background, or before the grant, stores the workout as "consent required", and the change log does not name it again. `mirror_meta`'s `routes_withheld_from` holds the start of the earliest one, or `none`; without the entry the whole copy is looked through once. The re-read takes a window of sessions a call, newest first, and the workout's screen loads again when `dataChanged` says a route came;
4. copies history newest first, one step per type in turn, so every type has its recent days before any goes deep. A step is saved whole in one transaction: its records, the removal of rows in its span Health Connect no longer returns, and the type's new reach. That removal is what makes a copy redone after an expired token right again;
5. once every type is whole, looks for records the change log never named ([`MirrorCopyCheck`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/sync/MirrorCopyCheck.kt)). Health Connect's own "Import data", and the restore on a new phone, can write records without logging a change, and no app is told. A round starts daily with the newest window of every type, and once a month goes on through the whole history, twenty windows a pull (a copy just made whole counts as one). One that finds a record missing goes on through the whole history too, at the pace of the first copy and pull after pull while the app is in front. It only adds: it never changes or removes a record the copy holds, so a read that sees less (no history grant, a route held back) costs nothing. A record written since the pull began is left to the change log. Its place is in `mirror_meta` (`check_round`, `check_started_millis`, `check_whole_started_millis`), and a refusal ends the check, not the pull.

It reads through `withHealthConnectOrThrow`: one permit, the pacer, the tally, the one backoff, and no attempt at the copy first (`withLoggingOrThrow` makes one, and a pull run as that attempt reached Health Connect unguarded). A refusal arms the backoff, is tried once more after it, then ends the pull and keeps what it saved. Transactions use Room's connection API (`HealthMirrorDatabase.inTransaction`), not `withTransaction`, which needs the main looper.

**Reads.** [`MirrorHealthConnectClient`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/read/MirrorHealthConnectClient.kt) is Health Connect as the readers see it: a `HealthConnectClient` that answers `readRecords` and `readRecord` from the copy and passes everything else to Health Connect. A read is answered from the copy only when the copy of its type reaches back far enough (`mirror_type_state`); otherwise the whole read, every page, goes to Health Connect, so a result never mixes the two. It keeps Health Connect's rules: the start-time range, a local-time range on the local start, the origin filter, the order, the page size. Its page tokens start with `mirror:`. `MirrorHealthConnectClientTest` reads every type of the real export from both and compares them.

| Table | Purpose |
|---|---|
| `mirror_records` | one row per Health Connect record, of any of the 41 types: the type as a number, when it is, the metadata Health Connect put on it, and its values as bytes |
| `mirror_type_state` | how far back the copy of each record type reaches, and whether it holds the whole type |
| `mirror_change_tokens` | the Health Connect changes token of each group of types: the place in the change log the copy has read up to |
| `mirror_meta` | a few named facts about the copy as a whole |
| `mirror_medical_sources`, `mirror_medical_resources` | the medical data sources and each FHIR resource as Health Connect holds it |
| `mirror_tombstones` | records deleted in the app that Health Connect has not been told of yet |
| `mirror_aggregate_buckets` | Health Connect's own answers to aggregate requests, one row per bucket, kept until a record behind them changes |
| `mirror_heart_rate_minutes`, `mirror_heart_rate_dirty` | heart rate by the minute and app (count, sum, lowest, highest), built from the heart rate records, and the spans of minutes waiting to be built again; added in version 2 |

**One table, not one per type.** A row's columns are what every record has and what the copy searches on. The values are in `payload`, written by [`MirrorRecordCodec`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/mirror/codec/MirrorRecordCodec.kt), which gives back a record equal to the one Health Connect returned. A table per type would be 41 entities, a mapper each way for each, and a migration whenever Health Connect adds a field. `MirrorRecordCodecTest` fails when a library upgrade adds a field or a goal the codec does not carry, and `MirrorRecordType.code` is the stored type number: it never changes and is never reused.

**A record is rebuilt whole.** The library's Kotlin API cannot build a record with its id, its writing app and its last-modified time together, nor a route that needs consent. [`HealthRecordInternals`](../../app/src/main/java/tech/mmarca/openvitals/healthconnect/HealthRecordInternals.java) is the one Java file that calls the constructors that can; they are `internal` in Kotlin, which is public to Java. It also builds the responses a client answers with (`ReadRecordsResponse`, `ReadRecordResponse`, `InsertRecordsResponse`) and reads `AggregateMetric.metricKey`, all restricted to the library; lint's `RestrictedApi` is suppressed on those methods and nowhere else for them. A library upgrade that changes one fails that file at compile time. Nothing else may call them.

**A range matches on the start time**, as Health Connect's does, and `(type, start_millis)` is the index. Times are whole milliseconds. The DAO's SQL must run on the SQLite of Android 8 (3.18): no `ON CONFLICT ... DO UPDATE`, no window functions, no `RETURNING`, and at most 500 values bound to one `IN (...)`.

**Tests run the real SQL.** The JVM tests carry the desktop build of the SQLite Room uses (`androidx.sqlite:sqlite-bundled-jvm`, test classpath only), so `openMirrorTestDatabase()` opens the real schema in memory and a DAO test runs its own queries. Use it for any test of this database.

### Startup and the one-time Flutter migration

[`data/migration`](../../app/src/main/kotlin/tech/mmarca/openvitals/data/migration) holds a one-shot importer that brings Flutter-era user data forward. The Kotlin build installs over the Flutter build with the same `applicationId` and certificate, so the app's private directory survives the swap, and the Kotlin-era files still sitting in it are about a month stale. The migrator therefore overwrites them with the Flutter values on its guarded first run.

It is deliberately split into two phases around `super.onCreate()` in [`OpenVitalsApp`](../../app/src/main/kotlin/tech/mmarca/openvitals/OpenVitalsApp.kt). This ordering is load-bearing, not stylistic:

1. **Preferences, before `super.onCreate()`.** `@HiltAndroidApp` member-injects the `Application` *during* `super.onCreate()`, and `PreferencesRepository` eagerly snapshots its `SharedPreferences` into `StateFlow`s at construction. Any preference write that lands after that point is invisible to the running app. So `FlutterDataMigrator` is constructed by hand rather than injected, and every preference write goes through raw `SharedPreferences` with `commit()` rather than through a repository that may not exist yet.
2. **Database import, after `super.onCreate()`.** The database phase needs the Hilt-provided Room singleton, which cannot exist before the Hilt component does. Room singletons are created lazily on first request, and no `Activity` can exist yet, so resolving `OpenVitalsDatabase` through `FlutterMigrationEntryPoint` immediately after `super.onCreate()` is both possible and safe.

`migrateIfNeeded()` returns whether a migration is in flight; only then does `onCreate` call `importDatabaseAndFinish(...)`. The migrator never throws, sets its one-shot flag regardless of per-step failures so a failing migration cannot retry on every launch, never deletes a Flutter file, and no-ops on a fresh install after a single file stat.

If you add a new preference or store that must survive the migration, add it to phase 1. Do not move phase 1 work behind Hilt.

### Shared UI / presentation

Responsibilities:

- reusable shell components
- period selection primitives
- date navigation UI
- loading/error primitives
- dashboard/detail card building blocks

Current files:

- [`ui/components/MetricDetailScaffold.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/MetricDetailScaffold.kt)
- [`ui/components/PeriodNavigator.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/PeriodNavigator.kt)
- [`ui/components/DateNavigation.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/DateNavigation.kt)
- [`ui/components/MetricCard.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/MetricCard.kt)
- [`ui/components/LoadingState.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/LoadingState.kt)
- [`ui/components/PullToRefreshBox.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/PullToRefreshBox.kt)
- [`ui/components/PermissionCallout.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/PermissionCallout.kt)

Important current detail:

- `TimeRange`, `DatePeriod`, `PeriodLoadQuery`, `PeriodWindows`, `PeriodSelectionDriver`, and period formatting helpers live in `core/period`
- `PeriodRangePreferenceKey` lives in `core/period`; `PreferencesRepository` persists the last selected `TimeRange` per detail/list screen
- `PeriodNavigator` remains a UI component in `ui/components`

### Feature layer

Responsibilities:

- feature contracts (`UiState`, actions, derived display fields)
- screen-specific orchestration
- feature-specific cards/charts/lists
- feature-specific display language

Current feature packages:

- [`features/achievements`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/achievements)
- [`features/onboarding`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/onboarding)
- [`features/dashboard`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/dashboard)
- [`features/activity`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/activity)
- [`features/sleep`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/sleep)
- [`features/heart`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/heart)
- [`features/vitals`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/vitals)
- [`features/backup`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/backup)
- [`features/body`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/body)
- [`features/bodyenergy`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/bodyenergy)
- [`features/caffeine`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/caffeine)
- [`features/cycle`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/cycle)
- [`features/devicesync`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/devicesync)
- [`features/homewidgets`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/homewidgets)
- [`features/hydration`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/hydration)
- [`features/imports/applehealth`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/imports/applehealth)
- [`features/imports/csv`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/imports/csv)
- [`features/manualentry`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry)
- [`features/mindfulness`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/mindfulness)
- [`features/nutrition`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/nutrition)
- [`features/readiness`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/readiness)
- [`features/recovery`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/recovery)
- [`features/settings`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/settings)
- [`features/workoutplans`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/workoutplans) — plan list/builder; `WorkoutPlanStepMapping.kt` is the one seam between Health Connect plans and the activity form's step rows

Three of these are not metric features and follow their own shape: `features/devicesync` is a phone-to-phone sync wizard, `features/backup` writes and reads an encrypted backup file through the same stores, and `features/imports/*` are import workflows.

One practical note: `features/activity` currently contains two screen families:

- concrete metric entry screens such as `StepsScreen`, `DistanceScreen`, `CaloriesOutScreen`, `ActiveCaloriesScreen`, `FloorsScreen`, and `ElevationScreen`
- `ActivitiesScreen` for workout sessions

That is a reasonable local compromise today because these screens share `ActivityRepository`, but route-facing composables should stay metric-specific. Shared renderers inside a feature package are acceptable when they only remove local duplication and do not make the user-facing detail screen show several metrics at once.

Two implemented features intentionally do not follow the canonical period-detail interaction:

- `features/caffeine` is a caffeine-specific analytics and setup experience with custom ranges, active-caffeine modeling, timing guidance, and beverage/nutrition context.
- `features/bodyenergy` is a selected-day derived wellness detail, not a `Day / Week / Month / Year` metric screen.

### Cross-metric insights

Cross-metric insight calculations should live in health-calculations' `insights` package (see [health-calculations](#health-calculations)), even when the card is rendered by one feature. The feature ViewModel or use case can load the secondary signal, and the presentation mapper can attach the resulting insight to the feature display state.

This keeps metric UI declarative: composables render precomputed insight models and do not own thresholds, correlation rules, or score adjustments. Missing secondary data should remain neutral. For example, planned caffeine-aware sleep insights should attach caffeine signals to sleep presentation state only after the domain signal and mapper are implemented; missing caffeine records must not reduce sleep scores. Today, caffeine timing guidance lives in the standalone caffeine feature.

## Shared FIT Decoding

[`core/fit/FitDecoder.kt`](../../domain/src/main/kotlin/tech/mmarca/openvitals/core/fit/FitDecoder.kt), in `:domain`, is the one FIT decoder in the app. It was extracted from the route importer's private decoder once a second consumer appeared.

It is a generic container walk and nothing more: it reads the FIT header, definition and data messages, compressed timestamps and developer fields, and returns `FitMessage` values keyed by global message number. It has no message allowlist and no semantics.

Interpretation lives with the consumer: [`features/manualentry/activity/routeimport/FitRouteParser.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/activity/routeimport/FitRouteParser.kt) interprets activity, course, and workout files, and the nightly HRV readings a FIT wellness file carries for `features/imports/garmin/FitHrvImportService`. A second FIT consumer should follow the same split: reuse `FitDecoder`, own its interpretation.

## Module `:domain`

The app-local code that nothing in the rest of the phone app sits below, in `domain/`: the packages `domain/model`, `domain/insights` (the drink catalogs), `domain/preferences`, `domain/dashboard`, `domain/report`, `domain/medical` and `domain/medication` (a tracked medication, its schedule versions, and which doses they make due), and the primitives `core/period`, `core/fit`, `core/geo`, `core/export` and `core/privacy`. Package names are unchanged, so an import does not say which module a class is in. `:app` depends on it. The calculations it held moved to [health-calculations](#health-calculations), which it takes as an `api` dependency.

It is an Android library, not plain Kotlin: a few files use Health Connect record constants (`ExerciseTypeNames`, `PlannedExerciseSteps`) and the platform's locale data (`SystemUnitSystemProvider`, `AppLanguage`), and Android lint then still checks it. It has the app's build types (`ci`, `nightly`), so the app's `ci` variant takes the module's `ci` variant and the module's tests and lint run on that one compile. Nothing in it is injected: it holds no Hilt module, and its classes are constructed by the app's repositories and the app's `di/` modules.

Its test fixtures (`testFixtures`) hold the FHIR, C-CDA and SMART Health Card fixtures that both its own tests and the app's import tests use, and the privacy sentinels (`PrivacySentinels`) that tests of crash drafts, logs and reports seed and look for, with the FHIR sample files under `domain/src/testFixtures/resources/fhir/`. Its tests and lint are part of the phone gate (`verifyCiUnitTest` depends on `:domain:testCiUnitTest`, `verifyCiLint` on `:domain:lintCi`), its lockfile is `domain/gradle.lockfile`, and the ratchet tests and the `runBlocking` allow-list cover its files under the same package-relative paths as the app's.

The module exists for the build: the app's lint and tests no longer cover these lines, and a change elsewhere leaves this module's compile, lint and test results in the build cache. What does not belong here: anything with an inbound dependency from `data/`, `healthconnect/` or `features/` (`domain/query` and `domain/usecase` stay in `:app` for that reason), resources, and Hilt wiring.

## health-calculations

The health calculations OpenVitals and OpenWatch share live in their own repository, [Hale-MTU/health-calculations](https://github.com/Hale-MTU/health-calculations), taken in as the git submodule `health-calculations/` and a composite build (`includeBuild("health-calculations")` in `settings.gradle.kts`), the way `openlink/` is. `:domain` depends on it with `api`, so `:app` sees it too. It is plain Kotlin on the JDK with no dependency, so OpenWatch's watch app and `:wearlink` take the same code.

It holds every calculation that turns health data into a figure, and the models and settings those read: workout and walking energy, basal metabolic rate, maximum heart rate, cardio load, intensity minutes, heart rate recovery, splits and route elevation, body composition, the sleep score and sleep-session merging, Body Energy, daily readiness, physiological stress, the cycle estimates and nightly vitals, caffeine, baselines and comparisons, the averages and the median, and the haversine distance. Its packages keep the last segment of the app's (`domain.insights` became `tech.mmarca.healthcalculations.insights`; also `cycle`, `model`, `preferences`, `stats`, `geo`, and `signal` for the watch's raw sensors), so an import says which side a class is on.

Three seams keep it free of the app:

- Health Connect's exercise and segment types are copied as constants under their Health Connect names (`model/ExerciseSessionRecord.kt`, `model/ExerciseSegment.kt`), so a record's `exerciseType` passes straight in. `ExerciseTypeMirrorTest` in `:domain` checks every value against the real classes, both ways.
- Readiness and stress read `DaySignals`: a day's figures and which of them were read. `DashboardData.toDaySignals()` builds it from the dashboard's aggregate.
- The caffeine calculations sort drinks through a `CaffeineCatalog`. `CaffeineHealthDrinkCatalog` is OpenVitals' answer; the drink data stays in the app.

What stays in the app: Health Connect reads and writes, the screens, their formatting and the period navigation, the drink catalogs, the FIT codec, the offline elevation tiles (`core/geo/HgtTile`), the progress along a route that a workout's distance and speed records and its FIT export are cut from (`core/geo/RouteProgress`) and the sensors an activity reads (`domain/model/ExerciseSensorCapabilities.kt`). A calculation is changed in the library and reaches the app when the submodule moves; it moves in OpenWatch in the same step, so both apps give the same number. The library carries the same file-size and function-length ratchets as the app.

## Phone-To-Phone Sync

[`features/devicesync`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/devicesync) copies Health Connect records between two phones over Bluetooth Classic RFCOMM. It is a feature because it talks to another instance of this app rather than to a peripheral.

Three sub-packages, in dependency order:

- `bluetooth/` — the only Android Bluetooth code. `BluetoothSyncManager` (`@Singleton`) owns discoverability, discovery, the socket, and the transport; `RfcommServer`/`RfcommClient` open the socket on a private app UUID; `RfcommByteChannel` pumps bytes; `BluetoothDiscoveryReceiver` bridges the discovery broadcasts.
- `protocol/` — pure Kotlin over a `SyncByteTransport` seam, so the whole protocol is testable over an in-memory pipe with no Bluetooth. `SyncFrame` is a length-prefixed frame whose `SyncFrameType` ordinal is the wire byte, so the enum is append-only. `SyncMessages` carries `SYNC_PROTOCOL_VERSION` and compact JSON payloads with a gzipped record batch. `SyncPairing` holds the cryptography: an ECDH P-256 exchange with a committed host key, HKDF, six digits the two users compare, and `SyncFrameCipher` (AES-256-GCM, one key per direction, a frame counter as nonce). `SyncSession` is the state machine: handshake, key exchange, code check, negotiate types, then a symmetric bidirectional exchange where both phones run the same code and differ only by `SyncRole`. No record frame is accepted until both users confirmed the code, and every frame after the key exchange except an abort is sealed. Never go back to a typed code proved with a MAC: six digits can be guessed offline from one recorded handshake.
- `store/` — the data side, kept out of the protocol. `SyncRecordCodec` encodes and decodes records and derives the content fingerprint used for dedup; `HealthConnectSyncStore` implements the protocol's `SyncRecordStore` for Health Connect records; `CycleJournalSyncStore` carries the cycle journal from Room; `SleepNoteSyncStore` carries the notes written on sleep sessions from Room, under the start of the session each was written on, the newer edit winning per note and a removed note travelling as its mark, within the chosen range; `MedicalRecordsSyncStore` carries FHIR medical records as export entries and writes them through the medical import pipeline; `VisitReminderSyncStore` carries the reminders to book planned visits from Room, the newer edit winning per visit, and is offered only where medical records are, since a reminder is of no use without its visit; `MedicationSyncStore` carries the tracked medications (whole, with their schedule history and the marks of deleted ones) and the dose log from Room, encoded by `MedicationSyncCodec`, and leaves the newer-edit comparison to one DAO transaction per item (`MedicationDao.mergePlan`, `mergeDose`); `CompositeSyncStore` routes each record type to one of them; `DeviceSyncReportStore` writes the last report as plain text under `filesDir/device_sync/`.

There is no Room table and no DataStore here. What sync persists is Health Connect itself, plus that one report file.

`DeviceSyncForegroundService` is an inert keep-alive: the RFCOMM pumps run in the wizard's ViewModel, and the service exists only to hold the foreground slot for the duration of a transfer. `start()` is best-effort and `stop()` only ever stops its own class, so a sync that never got the slot cannot tear down someone else's service.

## Backup

[`features/backup`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/backup) is phone sync with a file for the other phone. It owns the file and the screen and no data access of its own.

- `DeviceSyncStores` (in `features/devicesync`) builds the session's `SyncRecordStore`s: one per data home behind a `CompositeSyncStore`. The sync wizard and the backup both ask it, so a new kind of data is added once and both carry it. It also answers which types this phone may read (what a backup can hold) and which it may read and write (what a sync exchanges and a restore takes).
- `SettingsBackupStore` is the one store the backup adds: the app's settings, one item per preference, from the files `BackupSettings` lists with the keys each holds back. It is composed beside the sync's stores in `BackupViewModel` and is not in `DeviceSyncStores`, so a phone sync never carries settings. A new preference file whose settings should be backed up is one line in `BackupSettings`.
- `BackupContainer.kt` is the file, plain Kotlin over a stream: a clear header naming the key derivation (PBKDF2-HMAC-SHA256, salt, rounds) and the nonce prefix, then AES-256-GCM chunks whose nonce is the prefix, the chunk's index and its kind, each bound to the header. The first chunk is the manifest, record chunks are `SyncBatch`es, the last closes the file with its totals. `BackupFormat.ContainerVersion` moves only when that layout does; new record types and manifest fields do not move it.
- `BackupArchive.kt` is the two directions. `exportBackup` reads the stores as a sync's sender does. `readBackupContents` reads a whole file and writes nothing, so the preview is shown only for a file known to be good. `restoreBackup` takes batches as a sync's receiver does: a key this phone holds is skipped, the rest is written, so a restore merges.
- `BackupViewModel` runs both in its own scope: leaving the screen stops the work, and an export that stops deletes its file through `BackupDocuments`, the seam over the system file picker's URIs. `BackupForegroundService` is an inert keep-alive like the sync's: it holds the foreground slot while a file is written, checked or restored, and nothing starts while a recording holds it. The password lives in the ViewModel only between opening a file and restoring it; it is never in `BackupUiState`, a log line or the saved state.

There is no Room table and no DataStore here, and nothing is cached: a backup is read from the file each time. See [Backup](../features/backup.md) for the format and the behaviour.

## Screen Families

### Dashboard

The dashboard is intentionally different from the period-based detail screens.

It is:

- a daily snapshot
- navigated by day only
- powered by one aggregated `DashboardData` object
- the main entry point into feature screens

Current files:

- [`features/dashboard/DashboardViewModel.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/dashboard/DashboardViewModel.kt)
- [`features/dashboard/DashboardScreen.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/dashboard/DashboardScreen.kt)

Shared pieces it uses:

- `PullToRefreshBox`
- `DayNavigator`
- `HealthDatePickerDialog`
- `MetricCard`
- `PermissionCallout`

The dashboard should stay summary-first. It should not become a second copy of detail-screen logic.

#### Tile sizes and layout

The grid is two columns: a top block of two rows, then pages of three rows the user swipes through. Each tile has a `DashboardWidgetSize` (`domain/preferences`): `SMALL` 1x1, `TALL` 1x2, `WIDE` 2x1 or `LARGE` 2x2. `DashboardWidgetSizes.kt` holds the per-tile rules: `defaultSize()` (the steps and weekly cardio load rings are tall, the rest small) and `allowedSizes()`. The two cardio load ids are one metric in two looks and share the sizes out, the ring taking the two-row ones and the pill the one-row ones.

The size is the variant. A tile two rows tall draws the goal ring when it has progress to show; any other tile draws the pill. There is no separate style.

One function decides where tiles go: `dashboardGridSections` in [`domain/dashboard/DashboardGridPacking.kt`](../../domain/src/main/kotlin/tech/mmarca/openvitals/domain/dashboard/DashboardGridPacking.kt). It places each tile in the first cell, row by row, where it fits, passes over a tile that fits nowhere in the section being filled, and returns each section in reading order. The screen draws a section with a staggered grid, which puts a tile in the shortest column; given the tiles in reading order it lands on the packer's cells, and `DashboardGridPackingTest` checks that for every sequence of sizes up to six tiles. Do not lay tiles out from the saved order, and do not add a second packer.

Because a small tile can sit above a wide one it follows in the saved list, edits work on the order the screen draws. [`DashboardLayoutEditing.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/dashboard/DashboardLayoutEditing.kt) holds them: a move, a resize, an add and a remove each return the next `DashboardLayout`, or the same one when the screen would not change. A tile the user resizes in the top block, or drops into it, stays there: it moves up to the nearest slot that keeps it, and the others make room.

The user picks a size in edit mode: the button at a tile's start corner, or its "Change widget size" accessibility action, opens `DashboardWidgetSizeSheet`, which draws the tile itself at each size it allows.

#### Chart tiles

Steps, beverages and sleep draw a chart at the two-column sizes: the day's running step total against the goal, seven days of beverage bars, the night's stages on a clock. `DashboardRichWidgetSpecs.kt` swaps the look in over the plain spec, and `DashboardChartTile` lays it out: the figure and its lines on one side, the chart on the other, with lines left out from the end when the tile is short or the font large. The charts in `DashboardTileCharts.kt` and `features/sleep/SleepTileHypnogram.kt` have no axes, zoom or touch; the detail screens are where values are read.

The steps and beverage charts need a series the small tile does not read, so it is asked for only when it will be drawn. `DashboardQuery.tileDetails` names the series (`DashboardTileDetail`), the ViewModel sets it for a tile placed at a chart size or open in the size sheet, and `DashboardTileDetailLoader` reads it beside the day's figures in the pass that reads the tile's metric. One pass means one loading state and one refused state: a series Health Connect refuses marks the tile like any other read, and `DashboardRateLimitRecovery` asks for the tile again. `DashboardData.stepsProgress` and `hydrationWeek` follow their metric through `mergeLoaded`, so a pass that did not ask for a series drops the old one. Sleep needs nothing extra: its tile already loads the night with its stages.

`DashboardTileDetailMapper` turns a series into what the tile draws, on the dispatcher the display is built on. A tile with nothing to chart (loading, no data, a night logged without stages, a refused read) has no detail and draws its plain look at that size. Add a chart to another tile by adding its detail there and its look in `DashboardRichWidgetSpecs.kt`; do not read a series from a composable or start a second load pass for it.

Dashboard metric cards route to metric-specific detail destinations. Metrics that share a repository can still reuse the same feature package and ViewModel, but navigation should call concrete metric screen entry points such as `ProteinScreen` or `RestingHeartRateScreen`, not a public screen with a metric parameter. The rendered detail view should focus on the selected metric instead of showing every related metric in one grouped screen. There is no global records browser or fixed dashboard browse action; entry and session lists belong behind the relevant metric card/detail screen.

### Manual entry

Manual entry is a separate screen family from the dashboard. It is the only app area that should initiate *user-entered* Health Connect writes. The Add entry picker is reached through contextual create actions on the dashboard and supported metric screens, not as a primary browsing destination.

The other write paths are all imports or transfers rather than typed entry: `features/imports/applehealth`, `features/imports/csv`, `features/imports/garmin` (the HRV of a FIT wellness file) and `features/devicesync`. They share one write door, `AppleHealthImportRepository.insertImportedRecords`, so deterministic `clientRecordId` upserts behave identically across them. The workouts of the app's own CSV export are the one import that takes another door: `features/imports/csv/CsvWorkoutWriter.kt` writes them through `ActivityRepository.writeActivityEntries`, as the route and FIT bulk import do, so they land as the app's own activities with the session's totals and series beside them. Medical records (FHIR) are the exception. They have no `clientRecordId`, so they are written through `healthconnect/MedicalRecordsWriter`, where a record's data source, type and id make a rewrite an update.

Current files:

- [`features/manualentry/ManualEntryScreen.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/ManualEntryScreen.kt)
- [`features/manualentry/ManualEntryViewModel.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/ManualEntryViewModel.kt)
- [`features/manualentry/activity`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/activity)
- [`features/manualentry/activity/recording`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/activity/recording)
- [`features/manualentry/activity/routeimport`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/activity/routeimport)
- [`features/manualentry/hydration`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/hydration)
- [`features/manualentry/food`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/food)
- [`features/manualentry/nutrition`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/nutrition)
- [`features/manualentry/body`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/body)
- [`features/manualentry/vitals`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/vitals)
- [`features/manualentry/mindfulness`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/mindfulness)
- [`features/manualentry/sleep`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/sleep)

The current manual entry widgets cover hydration, food from a catalog the user builds, carbohydrate totals, activity sessions with manual entry, existing plans, or GPS recording, activity file review launched from Settings Data Importers for GPX/KML/KMZ, TCX, and FIT files, mindfulness, sleep, body composition, height, blood pressure, SpO2, respiratory rate, body temperature, HRV, blood glucose, and VO2 max. Body composition is one form for what a body analysis scale shows: weight, body fat, lean mass, body water, bone mass, and BMR. The filled values are written in one `insertRecords` call with one time, so a weigh-in is saved whole or not at all; body water may be typed as a percentage, which becomes a mass of the weight on the same form, never of an older one. Each value stays its own record afterwards, so the Body screens edit and delete it alone, through the same form showing that one field. The daily BMR estimate is written by its own pass and is not offered for editing. Blood glucose is typed in mmol/L or mg/dL, starting from the unit setting, and carries Health Connect's relation to meal, meal, and sample; VO2 max carries how it was measured. Health Connect's constants for those fields are mirrored in `GlucoseRecordValues` and `Vo2MaxRecordValues`, and `EntryWritePathsTest` checks the mirrors against the library. Every vitals type maps to and from its record in `healthconnect/VitalsRecordMapping.kt`. A blood pressure reading can carry the pulse the monitor showed: it is written as a one-sample `HeartRateRecord` at the reading's time whose `clientRecordId` derives from the reading's with its tokens stripped (`bpPulseClientRecordId`), so an edit of the reading rewrites it, clearing the field deletes it, and deleting the reading deletes it too. The value is also encoded on the reading's own `clientRecordId` as a `_bppulse-<bpm>` token beside the `_bpctx-` meal context, which is what lets a list of readings and the edit form show it without a heart rate read. Saving a pulse needs heart rate write access on top of blood pressure; a reading without one never asks for it. A sleep entry is a span without stages: the form asks for the day of waking up and two times, and `SleepEntryTimes` works out the day sleep began. [`SleepEntryStore`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/SleepEntryStore.kt) writes it, and lets only OpenVitals' own sessions without stages be edited, because a new span would leave stages outside it. Sessions close together are shown as one night under a joined id, so the session's screen lists the entries behind it, each with its edit and delete; an edit takes the note filed at the old start along (`sleepNoteMove`). Widget order is customizable in the same spirit as the dashboard, but the dashboard remains read-only.

Write permissions can be requested during one-tap onboarding or lazily from Add entry and the specific metric entry route. The dashboard remains read-only. Each write goes directly to Health Connect; OpenVitals keeps only local UI preferences such as widget order and mindfulness timer/background-sound settings.

### Period-based detail/list screens

The aligned detail/list screens are:

- steps/activity
- activities
- sleep
- heart
- body
- hydration
- nutrition
- mindfulness
- cycle
- vitals

They all use [`MetricDetailScaffold`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/MetricDetailScaffold.kt) as the shared shell.

The scaffold currently owns:

- pull to refresh
- time range selector
- period navigator
- date picker
- shared error block
- `headerItems` slot
- `content: LazyListScope.(DatePeriod) -> Unit` slot

This is the main reusable architectural frame for metric work in the app today.

### Permission surfaces

Onboarding and Settings are not metric screens, but they are important architectural surfaces because they centralize Health Connect availability and permission management.

Current files:

- [`features/onboarding`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/onboarding)
- [`features/settings`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/settings)

For availability and permission state these screens should keep using `HealthRepository`, not feature repositories.

Settings is one route per section, and each section builds only its own ViewModel: `DisplaySettingsViewModel`, `ActivitiesSettingsViewModel` (recording, offline maps, elevation tiles), `NutritionSettingsViewModel`, `BodySettingsViewModel` (shared by Body profile and Recovery, because the profile, the zones and the night window all feed the Body Energy chain), `DataImportViewModel`, and the bespoke Sync with another phone screen. `SettingsViewModel` keeps only the root, Health Connect, Vitals and Diagnostics: availability, permissions, and a few switches. A new section gets its own ViewModel and screen; do not grow `SettingsViewModel`.

### Health Connect screen shell

Health Connect-backed screens (dashboard, metric detail, readiness, manual entry, imports) should wrap content with the shared shell:

- [`HealthConnectFeature`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/HealthConnectFeature.kt) maps destinations to permission sets
- [`HealthConnectScreenUxCoordinator`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/HealthConnectScreenUxCoordinator.kt) loads sync/access/contextual-prompt state
- [`WithHealthConnectFeatureScreen`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/HealthConnectPermissionLauncher.kt) composes access gate, sync banner, contextual promotion, and permission launcher

Metric detail screens pass `syncPaused` from the shell state into `MetricDetailScaffold` and set `showInlineSyncBanner = false` to avoid duplicate banners.

## Cross-Cutting Rules

These five rules hold app-wide. Breaking one is not a local decision.

### 1. Exactly one foreground service at a time

The app treats the Android foreground slot as effectively single. Activity recording, the Apple Health import, a phone-to-phone sync and a backup contend for it, and the app does not run them concurrently:

- [`ActivityRecordingService`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/manualentry/activity/recording/ActivityRecordingService.kt) — `location|health|connectedDevice`.
- [`DeviceSyncForegroundService`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/devicesync/DeviceSyncForegroundService.kt) — `connectedDevice`.
- [`BackupForegroundService`](../../app/src/main/kotlin/tech/mmarca/openvitals/features/backup/BackupForegroundService.kt) — `dataSync`.
- WorkManager's `SystemForegroundService` — `dataSync`, used by the Apple Health and offline map import workers.

The contention is resolved by refusing, not by queueing: the sync wizard and the backup screen report `RECORDING_ACTIVE` while a recording is live. A new long-running workflow must either reuse one of these or state which one it excludes. No service starts without a tap: the scheduled workers (the home widget refresh) are plain `CoroutineWorker`s, never expedited or foreground ones, because work the user did not start must not be able to take the single slot, and it has no business posting a notification about itself.

Live BLE sensor streaming during activity recording lives in `sensors/ble`; it runs while the recording holds the slot and takes none of its own.

### 2. Health Connect reads and record mapping stay behind `healthconnect/*HealthReader`

The per-area readers in [`healthconnect`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect) — `ActivityHealthReader`, `SleepHealthReader`, `HeartHealthReader`, `BodyHealthReader`, `VitalsHealthReader`, `HydrationHealthReader`, `NutritionHealthReader`, `MindfulnessHealthReader`, `CycleHealthReader`, `MedicalRecordsHealthReader` — own the record types, the reads, and the mapping into app models. The medical reader and `MedicalRecordsWriter` reach Health Connect through `MedicalRecordsClient`, because the Jetpack medical classes build platform objects in their constructors and a JVM test cannot create them. `HealthConnectMedicalRecordsClient` is the only class that touches them. Repositories consume readers; features consume repositories. No feature should call the AndroidX client or hold a raw `Record` in screen state.

Two bounded exceptions exist today and should stay bounded:

- **Constant vocabularies.** Display code may reference Health Connect's constant sets where the app has no reason to mirror them — `ExerciseSessionRecord` exercise types, `ExerciseSegment`, `MealType`, `SexualActivityRecord` protection values. That is naming, not data access.
- **Write and import paths.** Importers and sync legitimately build `Record` instances. Each concentrates that in one place (`features/imports/applehealth`, `features/imports/csv`, `features/imports/garmin`, `features/devicesync/store/SyncRecordCodec.kt`) and writes through `AppleHealthImportRepository.insertImportedRecords`, which is what makes deterministic `clientRecordId` upserts consistent across all of them. Medical records write through `MedicalRecordsWriter` instead, and the CSV importer's workout preset builds `ActivityWriteRequest`s for `ActivityRepository.writeActivityEntries` rather than records.

**A writer reads strictly.** The readers return a fallback (an empty list, a null) when a read fails, is rate limited, or sync is paused. That suits a screen, which wants an empty state. It is wrong for code that saves what it read: a cache rebuild, a derived-record reconcile. Such code wraps its reads in `withStrictHealthConnectReads { ... }` ([`HealthConnectReaderSupport.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/HealthConnectReaderSupport.kt)). Inside it every guarded read throws instead, in child coroutines too, so the pass aborts before it writes. `StepDistanceBackfillService`, `BmrEstimateService` and `BodyEnergyChainSyncService` do this. A new writer must too. So does code that puts what it read into a document the user keeps: `ReportDataLoader` reads strictly, so a rate-limited metric shows as failed in the report and not as "No data in this range". `MedicalRecordsHealthReader` has no fallback at all: every read throws, so a medical screen never shows "no records" for a failed read.

**A refusal is one state for the whole process.** Health Connect's quota is per app and per window, and the standalone Health Connect app (Android 13) is stricter than the platform module. `HealthConnectRateLimitBackoff` ([`HealthConnectRateLimit.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/healthconnect/HealthConnectRateLimit.kt)) holds one deadline for every reader: it climbs 1, 2, 5, 15 minutes when hits keep coming inside half an hour, a hit from a read that was already out when the last one landed is the same burst and moves nothing, and the deadline is a `StateFlow` the dashboard banner counts down from while a tile it cost waits to be read again; a refusal the local copy answered through shows nothing. `HealthConnectReaderSupport` reads the backoff *under* its two-permit semaphore, so a read queued behind a refused one returns its fallback without a call; it also spaces call starts with `HealthConnectCallPacer` (150 ms on the standalone provider, 250 ms on any provider after the first refusal) and tallies every call by operation name in `HealthConnectCallCounters`, which the report email and the diagnostics export print. A screen read marks `HealthConnectReadOutcome` when it is skipped or refused, the way strict reads are marked; the dashboard keeps the tiles whose pass came back degraded, holds them in place rather than sorting them as empty, and `DashboardRateLimitRecovery` reloads them alone once the deadline passes. Below Android 14 the granted set and the feature status are calls into the Health Connect app too: `HealthConnectPermissionService` keeps a good answer for thirty seconds, drops it when a permission request returns or the app comes back to the foreground, and never caches a failure. `HistorySyncScheduler` defers the drains after a load that had reads refused, and `BodyEnergyChainSyncService` walks three days a pass and sits out a refusal. Nothing else may invent a second backoff.

**A long read takes one permit, and a resume does not always read.** A raw heart-rate read of six hours or more pages through a day of samples and holds its permit until it ends; `HealthConnectReaderSupport.withLongReadLogging` lets one such read run at a time, so the heart rate tile and Body Energy cannot hold both permits while every other tile waits. The dashboard reloads on `ON_RESUME` unless `DashboardResumeFreshness` keeps the day on screen: since its last full, clean load the app has written nothing (`HealthDataWriteEpoch`, bumped by the local copy on every record write) and changed no setting (`PreferencesRepository.changeEpoch`), and the load is under fifteen minutes old. A trip to the background no longer counts: what other apps wrote meanwhile comes in with the copy's pull on the return, which reloads the day (`MirrorSync.dataChanged`) when it brings anything, once the load under way has ended if there is one. A pull to refresh always reads.

**A writer checks that it can see other apps' data.** In the background, without the background-read grant, Health Connect answers a read with this app's own records only and raises nothing. `HealthConnectManager.readsOtherAppsDataNow()` is the test: a started Activity, or the grant. Code that saves or shows what it read while no Activity is up (a cache rebuild, a reconcile, a widget refresh) calls it first and skips the pass when it is false. A widget refresh also goes ahead when the local copy holds the whole history (`MirrorSync.historyComplete`), since its reads then never leave the copy; that is what draws a widget placed while the app is closed. While the app is in use, `HomeWidgetAppRefresher` redraws the placed widgets in the process when the app comes to the front and on every `MirrorSync.dataChanged`, one redraw for a burst of asks. A reminder that only needs this app's own entries does not need it.

### 3. A missing permission is a type, not a message

[`Throwable.isPermissionFailure()`](../../app/src/main/kotlin/tech/mmarca/openvitals/core/presentation/ScreenError.kt) is the single predicate for "this failed because a permission is missing". It walks the cause chain looking for `SecurityException`, because Health Connect throws that for an ungranted read or write and repositories throw the same type when they short-circuit a call whose permission they know is missing, often wrapped by a repository or worker.

`ScreenErrorHandler.handle` checks that predicate first and returns `ScreenError.PermissionDenied` before it ever considers `throwable.message`. That matters because the screens turn this case into a grant affordance: `ScreenErrorContent` and `MetricDetailScaffold` render `PermissionDenied` as `HealthConnectPermissionDeniedCallout` rather than red error text. Collapsing it into `ScreenError.Message` would silently downgrade a recoverable state into a dead end.

`AppleHealthImportErrorFormatter.isPermissionDenied` delegates to the same predicate so the import card and the screen error path cannot drift apart. Reuse it; do not pattern-match on exception messages.

### 4. Nothing waits on the main thread

A blocked main thread is an "app isn't responding" dialog. A broadcast receiver has about 10 seconds; a touch has 5.

- **Loads start and publish on Main.** `LoadCoordinator.launch(viewModelScope)` runs there, and `_uiState.value = _uiState.value.copy(...)` is only safe there. Move the heavy part with `withContext`, not the whole load.
- **Health Connect and Room calls are `suspend` and run on `dispatchers.io`.** Mappers that walk samples run on `dispatchers.default`. Inject [`DispatcherProvider`](../../app/src/main/kotlin/tech/mmarca/openvitals/core/performance/DispatcherProvider.kt) with the `= DefaultDispatcherProvider` default so tests can swap it.
- **No `runBlocking` in `app/src/main`.** `NoRunBlockingRatchetTest` holds the allow-list.
- **A receiver never holds a broadcast for a Health Connect read.** `UpdatingHomeWidgetReceiver` lets Glance redraw from stored state and hands the read to `HomeWidgetRefreshScheduler.refreshNow()`. Do not call `goAsync()` in a Glance receiver: Glance already took the pending result, so a second call returns null.
- **A widget tap writes first.** `runQuickBeverageTap` does the write, then the tile update. The label revert runs on `HomeWidgetScope`, after the broadcast ends. Its time budget stops the wait, never the write.
- **Composables `remember` any pass over samples.** A day of 1 Hz heart rate is about 86,000 samples. Sort, min, max and average belong in `remember(samples)` or in the mapper.

When the dialog does appear, Android keeps the trace. `AnrExitInfo` reads it into the report email and the debug log export, with the system's reason masked. On a device: `adb shell dumpsys activity exit-info tech.mmarca.openvitals`.

### 5. Text that leaves the app is structure, not data

Anything the user can copy, save, share or email holds structure only: counts, record types, units, reasons, row and column numbers, class names and stack frames. Never a record's value or time, a name, a file name or location, an address or an identifier. A report the user posts on a public issue must be safe to post.

- **Reports print structure from the start.** The Apple Health, CSV and medical import reports and the sync report never hand a value to a cleaner: a refused record is its type and reason, a cell that could not be read is its shape (`PrivacyRedactor.shapeOf`), a zip's files are their place and extension. A pattern cannot recognise a name, so nothing relies on one to remove it.
- **Error text goes through one redactor.** `core/privacy/PrivacyRedactor` (in `:domain`) masks an exception message: addresses, identifiers, file locations, dates and every number but a position ("line 3", "row 7"). `maskThrowable` rebuilds a stack trace from the throwable, so a message's later lines never appear. Use `describe`/`maskThrowable` wherever an exception's text reaches a report, the screen's copy button or a draft.
- **A crash draft carries the masked log.** The saved crash report holds the masked crash and the masked log of the crashed process, is attached for seven days at most, and is deleted once it has gone into an email, a copy or a file. The "Report an issue" draft adds the current process's masked log. The log, there and in the diagnostics log export (debug and nightly builds), keeps every line and tag and masks each through `maskLogcat`; a release build has no log to give and says so.
- **A log line never splices in a value.** Log a count, a class name, or pass the throwable as the last argument; the export masks a throwable's message whole. `LogMessageInterpolationRatchetTest` holds the log calls that splice in an exception message, and its count may only fall.
- **A copy is marked sensitive.** Every clipboard write of a report goes through `sensitiveTextClip` (`core/presentation/SensitiveClipboard.kt`), so Android 13 and later keep it out of the copy preview.
- **The diagnostic files stay on the phone.** `res/xml/data_extraction_rules.xml` leaves `crash_reports/`, `import_reports/` and `device_sync/` out of a transfer to a new phone; `LocalAppManifestPolicyTest` checks it.

Each report and the crash draft have a test that seeds `PrivacySentinels` (the `:domain` test fixtures) and asserts none comes out.

## Canonical Detail Feature Pattern

New metric detail work should follow this shape.

### 1. Define a feature-owned contract

At minimum:

- `UiState`
- selected range
- selected date
- loading state
- feature payload
- error state

Keep derived fields in the state only when they genuinely simplify the UI.

### 2. Reuse the shared period model

Today the shared period model is:

- `TimeRange`, `DatePeriod`, `PeriodLoadQuery`, `PeriodWindows`, and `PeriodSelectionDriver` in `core/period`

The feature should load data against the selected period query rather than inventing custom navigation rules.

### 3. Keep the ViewModel in charge

The ViewModel should:

- update range/date
- clamp future navigation
- compute the active period
- call repositories
- expose UI-ready data

Most current ViewModels already follow this shape.

### 4. Use `MetricDetailScaffold` as the shell

The screen should pass shared shell parameters and provide only feature content.

The content lambda should render:

- `Day` mode content
- `Week / Month / Year` content
- optional list/breakdown sections

When registering a new period-based screen, add a `PeriodRangePreferenceKey` and inject `PeriodPreferences` into the screen ViewModel so the saved range is owned with the rest of the feature state. Persist only range changes; selected dates remain screen state.

### 5. Keep visuals local to the feature

If the feature needs a custom chart, row, or timeline, keep it in the feature package unless another feature genuinely needs the same thing.

## Repository Rules For New Work

### Use `HealthRepository` only for app-level concerns

Keep using `HealthRepository` for:

- availability
- permission contract access
- granted/missing permissions

Do not add new feature-detail data methods there unless the app is in a temporary migration step.

### Add or extend feature repositories for feature data

Follow the current pattern:

- `ActivityRepository`
- `SleepRepository`
- `HeartRepository`
- `BodyRepository`
- `HydrationRepository`
- `NutritionRepository`
- `MindfulnessRepository`
- `CycleRepository`
- `CaffeineRepository`
- `BodyEnergyRepository`
- `VitalsRepository`

Each repository should:

- guard required permissions
- call `HealthConnectManager`
- return app models ready for the ViewModel

Not every repository is a Health Connect facade. `CycleJournalRepository` holds the subjective cycle journal because Health Connect has no type for it, and `BleDeviceRepository`, `PreferencesRepository` and `CyclePreferencesRepository` own app-local device and preference state. Those are the exception. If a new repository is not backed by Health Connect, say in its KDoc why Health Connect cannot own the data.

### Ask for the preferences you use, not the repository

`PreferencesRepository` holds every setting in the app and needs a `Context`, so a ViewModel that injects it cannot be built in a JVM test. Narrow contracts in `data/repository/contract` carve it into the groups screens actually use — `PeriodPreferences`, `DailyGoalPreferences`, `BodyProfilePreferences`, `CalorieDisplayPreferences`, `SleepWindowPreferences`, `NutritionDisplayPreferences`, `HeartThresholdPreferences`, `HydrationGoalPreferences`, `BodyEnergyCalibrationPreferences`, `CaffeineModelPreferences`, `MindfulnessTimerPreferences`, `ActivitySplitPreferences`, `WidgetOrderPreferences`, `RecordingPreferences`, `UnitPreferences`, `OnboardingPreferences`, `HealthConnectPreferences` — and `PreferencesModule` binds each to the repository. `CyclePreferences` is bound to `CyclePreferencesRepository`, a separate store in its own preferences file, because the main repository is at its size ceiling. `DashboardWidgetSizePreferences` is another: `DashboardWidgetSizePreferencesRepository` keeps the dashboard tile sizes as id and size names (`STEPS=WIDE,SLEEP=LARGE`), only for tiles off their default, and the dashboard drops a name it no longer knows. `BloodPressureTimeOfDayPreferences` is bound to `BloodPressureTimeOfDayStore`, a class of its own over the main preferences file: the repository does not grow, and a backup still carries blood pressure's morning and evening hours. The Settings screens and the dashboard read too wide a set to fit one, and take the repository. The reminder controllers need a `Context` for the same reason; `HydrationReminderSettings`, `MindfulnessReminderSettings` and `CycleReminderSettings` are the three-method slice a screen uses, bound in `RemindersModule`.

Inject the contract. The ViewModel then needs one constructor, and its test passes `FakePreferences` instead of mocking a hundred members. A route argument is read from the injected `SavedStateHandle` in that same constructor; a test builds the handle with the real argument, so `activityMetricFromRoute` and its `routeId()` inverse are the contract. Add a contract for a new group rather than widening an existing one.

### Keep queries period-oriented

Prefer APIs shaped like:

- `loadXPeriod(PeriodLoadQuery, featureOptions)`
- feature-specific query/result objects when period windows need current, previous, and baseline data

Keep granular APIs only when they are real detail or entry-list reads rather than compatibility paths for migrated screens. Avoid adding an aggregate browser layer unless product direction explicitly reintroduces one.

## What Should Stay Shared vs Local

### Shared

- period calculation and titles
- period/day navigation components
- date picker dialog
- detail-screen scaffold
- pull-to-refresh wrapper
- loading/error components
- general card primitives like `MetricCard`
- general chips and section headers

### Feature-local

- metric-specific charts
- metric-specific timelines
- metric-specific list rows
- metric-specific summaries
- metric-specific empty-state language when the domain meaning differs

## Known Seams And Next Refactors

These are real seams in the current codebase, but they are not urgent enough to block feature work.

### 1. Some screen files are still too broad

Several feature screens still keep route/content/cards/charts in one file.

Good future targets:

- split route/container composables from chart/card/list sections
- keep feature-specific visuals inside the feature package
- move only reusable shell pieces to `ui/components`

### 2. Derived UI summaries should stay ViewModel-prepared

Hydration, nutrition, heart/vitals, and body now prepare common summary values in state. Continue this pattern when a value requires sorting, grouping, or scanning a list.

### 3. Shared UI primitives are still grouped in broad files

For example, [`MetricCard.kt`](../../app/src/main/kotlin/tech/mmarca/openvitals/ui/components/MetricCard.kt) currently contains:

- `MetricCard`
- `MetricCardPlaceholder`
- `SourceChip`

`SectionHeader` and `TimeRangeSelector` have since moved out into their own files, which is the direction the rest should follow if shared UI keeps growing.

### 4. Background work is narrow and explicit

Room-backed caching in `OpenVitalsDatabase` is intentionally narrow: the beverage catalog. `heart_rate_days` (added in 10 → 11) and the vitals daily cache were dropped once the copy answered what they held. Raw Health Connect records have one place, the [Health Connect mirror](#health-connect-mirror), and no table of `OpenVitalsDatabase` may hold them.
The dashboard and daily readiness read the mirror on every load.
The sync table (`synced_record_origins`) exists because Health Connect has no record type for a record's source phone.

WorkManager is used for the Apple Health import worker and the offline map import worker because those workflows can be long-running and user-visible.
It is also used for one scheduled job, the home widget refresh.

A phone-to-phone sync holds its own coroutine scope, is foreground and user-initiated, and has no background variant. Do not read any of this as a general background-sync layer, and do not design new features as if the mirror were already filled: read its "State of the work" first.

### 5. Do not over-correct into a universal framework

Still avoid:

- a universal chart abstraction
- a giant base ViewModel hierarchy
- premature multi-module refactors
- a full reducer/effect framework for straightforward screens

## Success Criteria

The architecture is working well when:

- a new metric screen can be added without copying shell UI
- Health Connect reads stay below the feature layer
- feature repositories stay narrow and query-oriented
- screens remain thin
- charts remain understandable because metric-specific visuals stay local
- shared extraction happens for scaffolding, not for semantics
- device protocol code stays transport-free and testable without a radio
- a new device integration adds a port implementation, not a second radio-arbitration scheme
