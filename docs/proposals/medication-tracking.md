# Medication Tracking: Design and Status

> **Status:** Plan, 2026-12-03, for [issue #410](https://github.com/Hale-MTU/OpenVitals/issues/410). Steps 1 to 3, the first part of step 4, step 5 and the first part of step 9 are built; the rest are queued in the order given.
> **Related:** [Medical records](../features/medical-records.md) (current behavior), [Reminders](../features/reminders.md), [Feature playbook](../engineering/feature-playbook.md), [Architecture](../engineering/architecture.md).

## Why

A medication in OpenVitals is a medical record: a name, a status, a start date and a line of dosage. That says what a person takes. It does not say when the next dose is due, remind them, or remember whether they took it. Issue #410 asks for that, as Apple Health's Medications does: schedules, reminders, a log of taken and skipped doses, history, and medications taken only when needed.

## Ground rules

- **A late or missing reminder is the worst failure.** The reminder path is checked on real phones before the feature merges, and the feature opens with a notice that Android can delay or drop a reminder.
- **It works on every phone the app supports.** Health Connect's medical records exist from Android 14; the app runs from Android 8. So the medication, its schedule and its dose log live in the app's own database.
- **One medication, not two lists.** Where medical records are available, a tracked medication is also written there as a FHIR MedicationStatement with a structured dosage, and a medication already in the records can be tracked with one tap.
- **Health Connect cannot hold a dose log.** It refuses FHIR MedicationAdministration, so taken and skipped doses stay in Room.
- **What was due is never rewritten.** Editing a schedule starts a new version from that minute. Past days keep the doses that were due on them.
- **"Missed" is derived.** A dose that was due and has no log is "not logged". Nothing stores a miss.
- **Counts, not a score.** History shows taken, skipped and not logged. No adherence percentage, no streak.
- **No drug knowledge is invented.** No interaction warnings, no side-effect texts, no label scan. A name can be picked from a public medicine register; nothing is concluded from it.
- **No network, no new permission.** Reminders use the same inexact alarms as the others. A medicine register reaches the phone inside the app or as a file the user imports.
- **Names stay on the phone.** A log line carries a count, never a medication's name. The lock screen shows a neutral line.
- **The contraceptive pill stays where it is.** The cycle feature's pill plan, its taken days and its reminder are not migrated.

## Decisions

| Question | Decision |
|---|---|
| Where a tracked medication lives | Room, mirrored to medical records where they exist |
| Alarm precision | Inexact only: no `SCHEDULE_EXACT_ALARM`, no `USE_EXACT_ALARM`. The next event is armed twice, with `setAndAllowWhileIdle` for Doze and `setWindow` for the awake case |
| The cycle feature's pill | Left as it is |
| Medicine names | The EMA Article 57 list bundled for every EU country; the national registers with a declared open licence (France, Finland, Sweden, Estonia) bundled beside it; all of them searched as one, with no register to pick; the user's own import of a national register file where the licence does not allow bundling (Spain) |
| How late a reminder may still show | Four hours, never past half the gap to the same medication's next dose |
| When a schedule edit applies | From the minute after now, so a dose due in the minute of the edit stays with the schedule it came due under |
| Time zones | Dose times follow the phone's clock. A keep-or-shift choice on a zone change comes later |
| Reminder switches | Per phone, not synced. A medication that arrives by phone sync has reminders on |
| The data sharing API | Medications stay out, as medical records do |

## Apple Health parity

| Apple Health Medications | OpenVitals | Step |
|---|---|---|
| Name, form, strength, nickname, notes, icon | Same fields | 3, 4 |
| Every day, days of the week, every N days, N days on and M off, as needed | Same five schedules | 2 |
| Several times a day, each with its own amount | Same | 2 |
| Start and end date | Same | 2 |
| Reminder at each dose time, with Taken and Skipped | One notification per dose time, with Taken, Skip and Remind in 10 min | 5 |
| Follow-up reminder after 30 minutes | Same, as a setting | 5 |
| Critical alerts | A separate channel the user may let through Do Not Disturb; Android gives an app no stronger tool | 11+ |
| Log all as taken | Same, on the screen and in the notification | 4, 5 |
| Log with a time, and fix a past day | Same | 4 |
| As-needed log with an amount | Same | 4 |
| Logs chart by day, week, month, year | Taken, skipped and not logged, by period | 4 |
| Archive a medication | Same | 4 |
| Export the list as a PDF | In the health report, and as its own list | 11+ |
| Time zone change prompt | Later; times follow the phone's clock until then | later |
| Home-screen widget | Today's doses | 11+ |
| Log from the watch | The notification's actions, through OpenWatch's notification relay | 5 |
| Medicine search | A register's names, offline | 9, 10 |
| Label scan, interactions, side effects, pregnancy and lactation notes | Not built: they need licensed drug knowledge | none |
| Health Sharing | Phone-to-phone sync of the user's own phones | 8 |

## Data model

Room, version 19, one migration that only creates tables.

| Table | Key | Holds |
|---|---|---|
| `medications` | `id`, a UUID that is also the mirrored record's FHIR id | name, nickname, form, strength, active ingredient, codes, note, icon, start and end date, archive time, the record it was tracked from, edit time, and a deletion mark kept for sync |
| `medication_schedules` | medication, effective from | effective to, kind, days of the week, interval, days on and off, anchor date |
| `medication_schedule_times` | medication, effective from, time | the amount at that time |
| `medication_doses` | medication, slot | the day it counts on, taken, skipped or cleared, amount, when it was taken, edit time |
| `medication_reminder_slots` | medication, slot | this phone's delivery state: due, notified, followed up, snoozed. Never synced |

A slot is the scheduled local date and time of a dose, or a random id for one taken as needed. The notification's button, the screen and a sync from another phone all write the same row, so a dose cannot be logged twice.

## Reminders

One alarm stands for the next thing due across every medication: a dose, a follow-up or a snooze. When it fires, a planner works out what to show from the schedule, the dose log and the delivery state, and arms the next one. The planner is plain Kotlin that takes the time as a parameter, so its rules are tested without a phone:

- A medication never has two prompts open at once.
- A dose that was announced is not announced again after a clock or time zone change.
- An alarm that fires late handles every dose that came due in the meantime.
- The notification is posted before its state is saved. A crash between the two means a second alert, never none.

The plan is rebuilt on boot, after an app update, after a clock or zone change, each time the app comes to the foreground, and after every change to a medication or a dose. The settings show how many reminders in the last seven days arrived more than fifteen minutes late or not at all, which is the only way the app can tell the user that this phone delays them.

## Steps

Each step is its own commit and leaves `./gradlew verifyCi` green. The steps built so far (1 to 5 and the first part of 9) are in one pull request, one commit each.

1. **Medical records say how a medication is taken.** *Done.* A structured dosage, a reason and an end date in the manual form and the writer; an edit merges into the stored dosage instead of replacing it; the record screen shows the dose, how often, the route, the period, the note and a drug's ingredients; the report carries the dosage.
2. **Schedule math** in `domain/medication`. *Done.* What is due between two days, what is due next, how an edit, an archive and a return cut a schedule, what a day shows, and the counts of a period. Tracking starts when a medication is added: with a start date today or earlier, nothing is due before the minute it was added, so a morning dose is not reported as missed by the afternoon it was typed in. A dose due earlier on that day is still shown, as one from before it was added: it can be logged, and left alone it is neither missed, counted nor reminded of (2026-12-17).
3. **The database.** *Done.* The five tables, the migration to version 19, the repository. Nothing reads them yet: no screen and no reminder exists until the next steps.
4. **The screens.** *Built:* the medications screen (a day's doses by time with Taken, Skip, Undo and "Log all as taken", doses taken as needed, and for a week, month or year the counts in total, by medication and by day), a medication's page (schedule, next dose, the last thirty days, archive, take up again, delete), the editor (one form: what it is, then when it is taken), and the first-open notice. They are reached from a Medications row in Settings and a Medications tile in the Log grid. The tile is last in the default grid; a grid the user has arranged keeps its order and offers the tile under its edit button. A dose can be logged as taken at a time and with an amount of the user's choosing, from a clock button beside it, and one already taken corrected the same way; a time still ahead is not accepted, and a time on the clock is read as the day that puts it from six hours before the dose to eighteen after, so last night's dose taken after midnight keeps its day. A week, a month and a year draw the counts as stacked bars, one a day or one a month. A medication can be given one of nine colours, which tints its icon.
5. **Reminders.** *Built, not yet run on a phone.* The planner, the controller, the alarm, the notification with its three buttons, the receivers, and the switches on the medications screen. Two things were added to the plan while building it. Reminders watch from the moment they are turned on, so a dose that came due before is neither announced nor counted as late. And a dose makes a sound at most twice by itself (when due, and the follow-up), plus once each time a snooze the user asked for ends. To check on real phones before this merges: how late a reminder comes with the screen off for one, four and eight hours and with battery saver on; a restart (reminders resume only after the first unlock); an app update while a reminder shows; the notification permission taken away and given back; the channel turned off in system settings; a force stop; a Xiaomi, Samsung or Huawei battery manager; a change of time zone and a manual change of the clock; Taken from the lock screen; and whether the three buttons show on a paired watch.
6. **Release:** the dashboard tile, the feature page. The feature was hidden behind a diagnostics build while it was built; it no longer is. The owner checks every part on a phone before the pull request merges, in place of unhiding it in a later one. *The tile is built.* It shows once a medication is in use, and not before: a dashboard without medications gains no empty tile, and the tile is not in the add tray until then. It says one thing: the doses that came due today with no word, in the colour of something missed; else when the next dose is due; else how many were taken today. It is about now, whichever day the dashboard shows, and reads again when a medication or a dose changes and when the dashboard comes back on screen. A layout saved before the tile existed gains it before medical records. It is not offered as a home-screen widget; that is the widget of step 11.
7. **The mirror** to medical records, and "Track this medication" on a record. *Both are built, not yet checked on a phone.* A tracked medication is written as a `MedicationStatement` with the medication's own id into the source of records entered by hand, after the medication is saved and only while a screen is open; an edit, an archive and a return update that record, and deleting the medication deletes it. The record says the name, the status, the first and last day, the note, the schedule in words, how many times a day at which times, the days of the week, and "as needed". A cycle is said in words alone, since FHIR's timing has no way to say days on and days off. A dose is written as an amount only for tablets, capsules and suppositories with a plain strength (units taken times what one holds). A medication's page shows where it stands: in medical records, missing the write permission, waiting for the owner's name, or failed; on a phone without medical records it says nothing. The tracker never waits on the record and never fails with it. A medication or a prescription in medical records offers "Track this medication", which opens the editor filled with what the record says: the name (from the medicine it points at, when it names none itself), the dates, the code, the days of the week, an interval in days or weeks, the times of day, "as needed", and a dose with a plain unit as the strength. What the record does not say is left as a new medication's form has it, for the user to set; nothing is saved until the form is. A record entered by hand becomes the medication's own record: the medication takes its id, and its dosage as it was worded goes into the note, since the tracker writes that line from then on. A record of another source is never rewritten and gets no twin: the medication points at it by the source's address, the record's type and its id. A tracked record shows "Open in Medications" and its edit button opens the medication, so one thing writes it.
8. **Phone-to-phone sync.** *Built, not yet run between two phones.* A Medications category in the sync wizard, always offered. A medication travels whole with its schedule history, a deleted one as its mark, and the dose log for the dates chosen; the later edit wins per medication and per dose, compared and written in one transaction on the receiving phone; an undone dose travels as a log taken back; a dose whose medication is unknown or deleted on the receiving phone is not written; a medication with a schedule kind the receiving build does not know, or with a number no schedule may have, is left alone whole. No protocol version change: a phone on an older version does not list the two new types, so nothing of them is sent to it and the rest of the sync runs as before. Reminder state and switches stay on each phone. [Sync with another phone](../features/device-sync.md) has the rules a user sees.
9. **The bundled registers** and the reader. *The EMA list is built in.* `scripts/medicine-catalog/build_ema.py` turns the EMA's Article 57 spreadsheet into one file under `assets/medicines`: 96,618 medicines of 31 countries and the EU-wide list, each said once with the countries it is authorised in (6.8 MB of text, about 1.3 MB in the APK), keeping the name, the active substance and the route and leaving out the companies' contact details. There is no register to pick. The editor searches every country at once as a name is typed, so a medicine bought abroad is found, and offers the phone's country's medicines before the rest; a pick fills the name, the substance, and a strength the register gives plainly. The list is read when a name is first typed (about 27 MB in memory, measured on a desktop JVM) and let go of when the form closes. `THIRD_PARTY_NOTICES.md` credits the EMA, and the editor shows the source and the day the data is of under the names it offers. *The French, Finnish, Swedish and Estonian registers are built in too* (`scripts/medicine-catalog/build_national.py`: 14,425, 10,102, 14,807 and 7,820 medicines), each a file of its own beside the EMA's, searched with it and read before it, so a name is offered with its form and strength first. The EMA's list leaves those four countries out, which brings it to 88,745 medicines; together the five files are 135,899 medicines, 11.1 MB of text (about 2.1 MB in the APK). Each licence was read and is recorded in `THIRD_PARTY_NOTICES.md`: Licence Ouverte 1.0 for France, CC BY 4.0 for Finland and for Sweden, CC BY-SA 3.0 for Estonia. Estonia's is share-alike: its file stays under that licence, beside the app's code and not part of it. Sweden's full product register (NPL, CC0) can only be downloaded from Sweden, so the list is built from the public spreadsheet of the same agency. France writes the strength into the name, so a French name carries it and the strength field is left to the user. The editor names, under the names it offers, only the registers those names came from. *Open:* with five files the list in memory grows to about a third more than the 27 MB measured for the EMA's alone; if a slow phone shows it, the fix is to keep the files as bytes and index them, in place of an object for each medicine.
10. **Register import** for Spain. *Built, not yet run on a phone.* The Medicine names card on the medications screen imports `prescripcion.zip` (AEMPS), the one register whose terms forbid passing a copy on. The plan had Estonia here too, believing its register declared no licence; it declares CC BY-SA 3.0 and is bundled in step 9. The zip is read as a stream and kept as a catalog file of the app's own under `filesDir/medicine_catalog`, which the catalog reads before the bundled lists; the EMA's medicines that are only that country's are then left out. The plan had a foreground worker for this. Measured on a desktop, the Spanish zip (195 MB of XML inside) reads in under a second, so the import runs in the store's own scope with no foreground service: it does not contend for the one foreground slot and needs no notification. If a slow phone takes minutes, that is the reason to revisit it. [Import a medicine register](../how-to/import-medicine-register.md) is the user's guide.
11. **And later:** the home-screen widget, the report section and list export, the Do Not Disturb channel, import from Apple Health. *The widget is done, not yet seen on a phone:* a home-screen widget with today's doses by time of day and the next one, without the names of the medications, which opens the medications screen ([Home screen widgets](../features/home-widgets.md)). It logs nothing itself: a tap on a home screen is too easy to make by accident for something that says a medicine was taken. *The report section and the list are done:* the health report has a Medications option once a medication is tracked, and "Export the list as a PDF" on the medications screen opens the builder with only that ticked, which makes a PDF titled Medications ([Health report export](../features/health-report-export.md)). *Do Not Disturb is done:* reminders have had a channel of their own, with the reminder category, since step 5; the reminders card now says that Do Not Disturb silences them and opens the channel's page in the system settings, where the user may let it through. Android gives an app no stronger tool than that.

## Open

- Whether Apple's `export.xml` carries the Medications list and its dose log at all is not confirmed. Step 11 starts by reading the structure of a real export.
- Everything about Doze, reboot and battery managers is a check on a phone, listed with step 5.
