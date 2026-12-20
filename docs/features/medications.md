# Medications

> **Status:** Current implemented behavior. Built for [issue #410](https://github.com/Hale-MTU/OpenVitals/issues/410); see [the plan](../proposals/medication-tracking.md) for what was decided and why.
> **Audience:** Users and contributors.
> **Implementation:** `features/medications`, `features/medications/reminders`, `features/medications/MedicationDoseNutrition.kt`, `domain/medication`, `data/local/medication`, `data/repository/MedicationRepositoryImpl.kt`, `data/repository/AssetMedicineCatalog.kt`, `data/repository/MedicineRegisterStore.kt`, `features/devicesync/store/MedicationSyncStore.kt`, `features/reports/ReportMedicationSection.kt`, `features/homewidgets/HomeMedicationsWidget.kt`, `scripts/medicine-catalog`.
> **Navigation:** `Screen.Medications`, `Screen.MedicationDetail`, `Screen.MedicationEditor`; dashboard widget `MEDICATIONS`; Log tile `MEDICATIONS`. Its reminders are set in Settings → Reminders.
> **Related:** [Feature map](feature-map.md), [Reminders](reminders.md), [Medical records](medical-records.md), [Sync with another phone](device-sync.md), [Health report export](health-report-export.md), [Home widgets](home-widgets.md), [Import a medicine register](../how-to/import-medicine-register.md).

OpenVitals tracks the medications a person takes: what each is, when it is taken, a reminder at each dose, and a log of the doses taken and skipped. It gives no medical advice. It does not check a dose, an interaction or a side effect, and nothing is concluded from a medicine's name.

## Where The Data Lives

Medications, schedules and the dose log are kept in the app's own database, not in Health Connect. Health Connect has no record for a schedule, refuses the record a dose log would be, and offers medical records only from Android 14, while a reminder has to work on every phone the app runs on. So the feature needs no Health Connect permission and works where Health Connect does not.

A medication given nutrients is the exception: each dose taken of it is written to Health Connect as a nutrition record. See [Nutrients](#nutrients).

Where the phone has medical records, a tracked medication is also written there as a record, so other apps that read medical records see it. See [The Medical Record](#the-medical-record).

## A Medication

The editor is one form. What the medication is and when it is taken come first; what most medications do without is folded away.

- **Name.** As a name is typed, names from medicine registers are offered; a tap takes the name, its active substance and its codes, and a strength the register gives plainly. **More medicine names**, under them, opens the register import. See [Medicine Names](#medicine-names).
- **Strength** and **form** (tablet, capsule, liquid, drops, inhaler, injection, patch, and others).
- **The schedule** (see [Schedules](#schedules)), and **Remind me of each dose**, this phone's switch for this medication's reminders.
- **More details**, folded until opened, and open from the start when any of them is set: **a name of your own**, shown in place of the register's; **colour**, one of nine, which tints the medication's icon; **first day** and, when known, **last day**, outside which no dose is due; **note**.
- **Count the supply**, optional: how many units are left at home. See [Supply](#supply).
- **Add nutrients**, optional: what one unit of a dose holds, as the label prints it, such as 25 µg of vitamin D in one tablet. See [Nutrients](#nutrients).

A save that is refused says why under each field and scrolls to the first; typing in a field clears what was said of that field alone. Leaving with changes not saved asks first.

## Schedules

Five kinds:

- every day;
- chosen days of the week;
- every N days;
- a cycle of days on and days off, such as 21 and 7;
- as needed, with no times.

A schedule with dose days has one or more times of day, each with its own amount. Times follow the phone's clock.

Tracking starts when a medication is added: a morning dose is not shown as missed on the afternoon the medication was typed in. It is still shown that day, marked **Before you added it**, so a dose taken before the medication was typed in can be logged. Left alone it is neither counted nor reminded of. A change to the schedule applies from the minute it is saved and leaves the past as it was, so the doses that were due before the change are still the ones the old schedule asked for.

## The Day

The medications screen always opens on a day: today, from the dashboard, the Log grid, the widget or a reminder. Week, month and year are a tap away and are not remembered. Adding a medication and the list as a PDF are in the app bar.

- **The day's line** says what was taken, skipped and not logged, and when the next dose is.
- **A Reminders row** says whether reminders are on, or what keeps them from showing, and opens Settings → Reminders.
- **Doses**, one card, grouped by time. Each dose has a round check: a tap marks it taken. A taken dose's check is filled and a skipped one's crossed; a tap on either opens its menu, as the ⋮ beside every dose does. The menu offers **Other time or amount** and **Skip** for an open dose, **Change time or amount** and **Undo** for a taken one, and **Open medication**. **Taken** on today's dose records the moment of the tap. On an earlier day's dose, or on one due before the medication was added, it records the time the dose was due: the tap only says so later.
- A time with more than one open dose offers **Log all as taken** beside it.
- **Log another dose**, at the end of the Doses card, logs a dose of a medication on a schedule that the schedule did not ask for: on a day it has none, or one more on a day it has. With more than one such medication it asks which, then always asks the day, the time and the amount. The day starts on the one shown and can be moved back to the medication's first day, so a dose forgotten yesterday is logged on yesterday; the screen then goes to that day. The dose shows under **Also logged**, counts as taken and against the supply, and changes no reminder.
- **Other time or amount** logs a dose as taken at another time or with another amount, and corrects one already logged. A time still ahead is not accepted. Only a time is asked for, and the day is worked out: last night's dose taken after midnight keeps its day.
- **As needed**: each medication taken as needed has **Log a dose**, as many times as it is taken, and **Other time or amount**, which asks the day as **Log another dose** does. The doses of the day are listed under it, by the time they were taken, each with the same check and menu. On an earlier day, **Log a dose** asks for the time.
- **Also logged**: a dose of a scheduled medication logged for no time the schedule has, such as one from **Log another dose**.
- **Your medications** lists each one with how it is taken, its next dose and what is left, in red when that is little, then **Add medication**. Archived ones fold under one line.
- Earlier days are reached with the date controls, to fix a log.

A dose that came due with nothing said of it reads **Not logged**. Nothing stores a miss: a dose is not logged until it is.

## Week, Month And Year

The longer periods show counts: doses taken, skipped and not logged, in total, by medication and by day, and as stacked bars (one a day, or one a month for a year). They are counts. No share of doses taken is worked out and there is no score.

## Reminders

Off until turned on in Settings → Reminders, which asks for the notification permission first. The medications screen has a Reminders row that says whether they are on and opens that screen. One notification per time of day, with Taken, Skip and In 10 minutes, and a follow-up after 30 minutes when that is on. [Reminders](reminders.md) has the full behaviour, including what Android can do to a reminder.

Each medication with doses due can be left out of the reminders, from its editor or in Settings → Reminders; the others are still reminded of.

Reminders use Android's inexact alarms, so one can arrive some minutes late, most of all while the phone saves battery. The screen says so in a notice on its first open, which stays until it is read and dismissed. Do Not Disturb silences reminders; Settings → Reminders links to the system page where their channel can be let through it.

## A Medication's Page

From the top:

- **Schedule**: the schedule in words, each time with its amount (or the amount of a dose taken as needed), the next dose, and a Reminders row that says whether this phone reminds of it and opens Settings → Reminders. A medication taken as needed has **Log a dose** and **Other time or amount** here; one on a schedule has **Log another dose**, for a dose its schedule did not ask for. Both open on today and take another day in the dialog, from the medication's first day.
- **Supply**, when it is counted: what is left, until when, the number at which it runs low, and **Add a refill**.
- **Last 7 days**: its doses, today first, each with the check and the menu of the day's screen, so a dose is logged or put right from here.
- **Last 30 days**, as counts.
- **What it is**: the register's name, form, strength, substance, first and last day, note.
- Nutrients and the medical record, when there are any.
- **Edit** and **Delete** in the app bar; **Archive**, for a medication no longer taken, which asks first and keeps its history, and **Take up again**. **Delete** removes the medication and its doses. What its doses added to nutrition stays.

A medication with nutrients lists them, a line each in the unit its label uses, and asks for permission to write nutrition when OpenVitals does not have it.

## Nutrients

A vitamin or mineral taken as a medication counts in Nutrition ([issue #445](https://github.com/Hale-MTU/OpenVitals/issues/445)). The editor's Nutrients card uses the same picker as a food or a drink: a nutrient, then its amount in one unit of a dose, in the unit the label prints (µg for vitamin D, mg for magnesium). Vitamin D can also be typed in IU, as many labels print it: 40 IU is 1 µg, so 1000 IU is kept as 25 µg. Vitamins A and E have no IU switch, as their IU weighs differently by form (retinol or beta-carotene, natural or synthetic tocopherol). A medication or a prescription typed in [medical records](medical-records.md#adding-a-record-by-hand) has the same card; **Track this medication** brings its nutrients here.

- **A dose marked as taken** (on the medications screen, or with the reminder's Taken button) writes one Health Connect nutrition record: the nutrients of one unit times the units taken, at the time it was taken, under the medication's name. It counts on the Nutrition screen, in the health report and in other apps that read nutrition, as a logged food does. So the nutrients are not logged a second time there.
- **Changing a dose's time or amount** rewrites its record. **Taking a dose back or skipping it** deletes it. Each dose has its own client id, `openvitals_medication_<id>_<slot>`, which keeps the record off the drink screens.
- **Changing a medication's nutrients** applies to the doses taken from then on. A dose taken before keeps what it wrote, as a logged food keeps its portion.
- **Deleting a medication** leaves the records its doses wrote: they are nutrition taken. Each can still be deleted from the Nutrition screen, like a logged food.
- **No permission, no record.** Without permission to write nutrition the dose is logged and nothing is written; the medication's page offers to grant it. A medication with no nutrients makes no Health Connect call.
- **In medical records.** The medication's record holds them too, as the ingredients of a FHIR Medication of its own that the record points at. See [The Medical Record](#the-medical-record).
- **Another phone.** A dose synced from another phone writes nothing: the record that phone wrote comes over with its Health Connect records, when nutrition is selected. Undoing a dose on one phone does not delete the copy on the other, as with any synced record.

## Supply

How much of a medication is left, so a new box is bought in time ([issue #430](https://github.com/Hale-MTU/OpenVitals/issues/430)). In the editor's Supply card, type how many units are at home, counted as a dose is, and the number at which they are running low. Left blank, nothing is counted.

- **Each dose marked as taken comes off**, by its amount, wherever it was marked: on the screen, on the reminder, or on another phone. Undoing a dose puts its units back. Skipping one takes nothing.
- **The reminder says what is left**, such as "18 left", and at the number chosen or below it, "3 left, time to buy more", which then comes before the time so a collapsed notification does not cut it off. The list of medications and the medication's page say the same. There is no separate notification for it, so a medication taken as needed, which has no reminder, says it on the screens alone.
- **Enough until**, on the medication's page, is the day of the last dose that what is left covers, by the schedule in force. It is left out for a medication taken as needed, when the next dose is not covered, and when a year or the course itself ends first.
- **Add a refill**, on the same page, adds the units of a new box to what is left. To correct the number, edit the medication: a number typed there is a new count from that moment.
- A dose logged late counts by the time it was taken: one from before the units were counted does not come off.

Only the count, its moment and the low number are stored. What is left is worked out each time from the dose log by `MedicationSupply` in `domain/medication`. Over phone sync the supply travels with its medication, and the doses for the dates chosen: if doses since the count are left out of a sync, the other phone shows more units than there are.

## The Medical Record

Where Health Connect offers medical records, a tracked medication is kept there as a FHIR `MedicationStatement` in the source "Entered in OpenVitals". The record has the medication's id, so an edit, an archive and a return update that one record, and deleting the medication deletes it.

- The record says the name, the status (intended, active, completed, stopped), the first and last day, the note, the schedule in words, the times of day, the days of the week, and "as needed".
- A dose is written as an amount only for tablets, capsules and suppositories with a plain strength: the units taken times what one holds.
- A cycle is written in words alone: the record format cannot say days on and days off.
- Nutrients are written as the ingredients of a FHIR Medication with the medication's id, each with its strength per one unit, and the record points at it with `medicationReference`. Deleting the medication deletes both.
- The schedule's history, the supply, the reminders and the dose log stay in the app.

The medication's page shows where this stands: in medical records, missing the write permission (with a way to grant it), waiting until medical records know the owner's name, or failed (with a way to try again). The tracker never waits on the record and never fails with it.

A medication or a prescription in medical records offers **Track this medication**, which opens the editor filled from the record. A record typed in OpenVitals then becomes the medication's own record. A record from another source is never changed; the medication points at it. A tracked record shows **Open in Medications**.

## Medicine Names

The names offered while typing come from public registers of authorised medicines, searched as one list. There is no register to pick. The phone's country only orders the results: its medicines, and those authorised for the whole EU, come before other countries'.

| Register | Covers | Gives |
| --- | --- | --- |
| European Medicines Agency, Article 57 database | 27 countries and the EU-wide authorisations | name, active substance, route |
| France, Base de données publique des médicaments | France | name with strength, form, substances, route, ATC for about half, CIS code |
| Finland, Fimea, Lääkevalmisteiden perusrekisteri | Finland | name, strength, form, substances, ATC, authorisation number |
| Sweden, Läkemedelsverket, Läkemedelsfakta | Sweden | name, strength, form, substances, ATC, NPL id |
| Estonia, Ravimiamet, Ravimiregister | Estonia | name, strength, form, substances, route, ATC, register id |

The lists ship inside the app, which has no network access, so they are as new as the release that carries them. Under the names offered, the editor says which registers they came from and the day each one's data is of. `THIRD_PARTY_NOTICES.md` records each licence.

Spain's register may not be carried by the app: its agency allows a copy for your own use only. It is imported in Settings → Data import → Medicine names, which the editor's **More medicine names** also opens. [Import a medicine register](../how-to/import-medicine-register.md) explains how to download it and import it.

A name is a convenience for typing. Any name can be typed, with or without a register.

## Dashboard, Log And Widget

- **Dashboard tile.** Shown once a medication is in use. Small, it is one figure: the doses not logged today, else the time of the next dose (with "Tomorrow" when it is tomorrow's), else how many were taken. Tall and wide, it also lists today's doses with how each stands, from the first one still open; large, the whole day. The dashboard is inside the app, so the tile names the medications. A tap opens the day; nothing is logged from the tile.
- **Log grid.** A Medications tile opens the screen.
- **Home-screen widget.** Today's doses by time of day and the next one. It shows no medication names and logs nothing; see [Home widgets](home-widgets.md).

## Report And List

The [health report](health-report-export.md) has a Medications option once a medication is tracked: the medications taken in the report's range, how each is taken, and the doses of the range as counts. **Export the list as a PDF**, in the medications screen's app bar, opens the report builder with that option alone, which makes a PDF titled Medications.

## Sync With Another Phone

The sync wizard has a Medications category. A medication travels whole with its schedule history, its nutrients and its supply, a deleted one as a mark, and the dose log for the dates chosen; the later edit wins for each medication and each dose. Reminder switches stay on each phone. See [Sync with another phone](device-sync.md).

## Privacy

- Nothing leaves the phone. The app has no network access.
- Medication data is not offered to other apps through Share with other apps. The record in medical records is Health Connect's, under its own permissions, and so are the nutrition records a medication's doses write: an app allowed to read nutrition in Health Connect sees them, with the medication's name.
- A reminder shows a neutral text on the lock screen and names the medication only on an unlocked phone.
- The home-screen widget shows no names.
- Logs and reports that leave the app hold counts, never a medication's name.

## Not Built

- Interaction warnings, side-effect, pregnancy and lactation notes, and label scan: they need licensed drug knowledge.
- Exact alarms. The permission they need is one the app does not take.
- A prompt when the time zone changes: dose times follow the phone's clock.
- Import of medications from an Apple Health export: no export with medications in it was available to build it from.
- The cycle feature's contraceptive pill is separate and unchanged.
