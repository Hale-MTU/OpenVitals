# Reminders

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/hydration/reminders`, `features/mindfulness/reminders`, `features/cycle/reminders`, `features/medications/reminders`, `core/reminders`, `features/settings/reminders`, `ui/components/ReminderLinkRow.kt`, `ui/components/NotificationPermission.kt`.
> **Navigation:** Settings → Reminders (`Screen.SettingsReminders`, `settings/reminders?kind=…`); a Reminders row on the hydration, mindfulness and medications screens and in Settings → Cycle links there.
> **Related:** [Feature map](feature-map.md), [Hydration](hydration.md), [Mindfulness](mindfulness.md), [Cycle tracking](cycle-tracking.md).

OpenVitals reminders are local device notifications for supported wellness workflows.

## Settings → Reminders

Every reminder is set on one screen, Settings → Reminders:

- **What all reminders share**, at the top: a way to allow notifications when they are not allowed, that Android may deliver a reminder some minutes late, that Do Not Disturb silences them unless they are let through, and a link to the app's notification settings.
- **Medications**, once a medication exists: the switch, the follow-up, a switch for each medication with doses due (shown when there is more than one, or one is off), how many reminders of the last week came late or not at all, and the medication channel's own settings.
- **Hydration**: the switch, the interval and the active window.
- **Mindfulness**: the switch and the time.
- **Cycle**: the three cycle reminders and what they may say, and the pill reminder while a pill scheme is kept.
- **Doctor visits**: the planned visits with a reminder still to come, by the day it comes. A visit's reminder is set on the visit; a tap opens it.

Turning a reminder on asks for the notification permission first and turns it on once it is granted. When Android no longer shows its prompt, because the permission was refused for good, the app's notification settings open instead.

The hydration, mindfulness and medications screens, and Settings → Cycle, show one Reminders row that says whether their reminders are on and opens this screen at their section. When notifications are not allowed, or medication reminders came late, the row says so.

## Hydration Reminders

Hydration reminders can use an active time window and interval schedule. They pause after the daily hydration goal is reached and resume on the next day. Saving a hydration entry can automatically hide an active hydration reminder.

The countdown is anchored to the last logged drink rather than to a fixed clock, so logging a drink pushes the next reminder out by a full interval and the user is nudged after a real gap.

The reminder itself shows today's intake against the daily goal with a progress bar. Tapping it opens the app.

## Quick-Add Actions

A hydration reminder carries two one-tap add buttons, so a drink can be logged from the notification without opening the app. The offered volumes are the most recently used container sizes, padded with the last custom amount and then a glass and a bottle, so there are always two valid sizes. Metric volumes are labelled in millilitres; imperial volumes use the app's fluid-ounce formatting.

## Mindfulness Reminders

Mindfulness reminders can help users return to timer or session logging workflows. Reminder settings stay local to the device.

## Cycle Reminders

Cycle reminders are off by default and are configured in Settings → Reminders. Three kinds exist:

- **Daily log** at a chosen time (21:00 by default). It is skipped when the day already has a log.
- **Upcoming range**, 1 to 3 days before the estimated next period range. It exists only while there is an estimate.
- **Late cycle**, 0 to 7 days after the estimated range ends without a new period start.

What the notification shows is a separate choice: **concealed** (a neutral "Reminder" text that reveals nothing, the default), **descriptive** (says why the reminder came, only on an unlocked screen), or **custom** (the user's own title and message). The lock-screen version is always neutral.

The schedule is recomputed after every day-log save, delete, exclusion or backfill and every settings change, so a reminder that no longer applies is cancelled rather than shown late. Turning the reminders on asks for the notification permission first and enables them once it is granted. The estimate is read strictly and only with the background-read grant; without it, or when Health Connect cannot answer, the window and late-cycle alarms already armed stay as they are and are re-planned the next time the app opens, like the other reminders.

## Medication Reminders

Medication reminders are off until turned on in Settings → Reminders, which asks for the notification permission first. A dose that came due before they were turned on is not announced.

- **One notification per time of day.** The medications due at 08:00 share one notification. With one medication it reads its name and amount, with several it lists them. Where the [supply](medications.md#supply) of a medication is counted, it also says how many units are left, and when it is time to buy more.
- **Three buttons:** Taken, Skip, and In 10 minutes. With several medications the first two read All taken and Skip all. A button names the day, the time and the medications its notification showed, so a tap after midnight logs last night's dose, and never a medication added since.
- **One medication can be left out.** Its own switch, in Settings → Reminders or in its editor ("Remind me of each dose"), keeps the others reminded and says nothing of it. The switch is this phone's own, like every reminder switch, and a backup carries it. Turned back on, its reminders watch from then: a dose that came due while it was off is neither announced nor counted as late.
- **A button does not overwrite the app.** Taken and Skip write only where nothing was said of the dose yet.
- **A follow-up, once,** half an hour after the first, when the dose is still not logged. It can be turned off.
- **A snooze** takes the notification away and brings it back ten minutes later, with a sound.
- **Only the latest dose of a medication has a notification.** When the evening dose comes due, a morning one still unanswered goes; it shows in the app as not logged.
- **A late alarm still announces the dose,** worded "Scheduled for 08:00", up to four hours late, and never past half the way to that medication's next dose. Later than that, the dose is only recorded as never announced. A follow-up or the end of a snooze keeps to the same limit, so a phone switched on the next morning does not sound for yesterday's dose.
- **The lock screen** shows that a medication reminder is there and when it was for. It never shows a medication's name.
- **After a restart or an app update** the notifications still worth showing are put back, quietly. Coming back to the app does not bring back one that was swiped away.
- **A reminder on screen is not posted again** unless what it says changes. Both alarms of a dose usually fire together, and a quiet second post takes away the pop-up the first one raised ([issue #430](https://github.com/Hale-MTU/OpenVitals/issues/430)).

No exact-alarm permission is used. The moment to wake at is given to Android twice: once as an alarm allowed while the phone idles, and once as an alarm to be delivered within a ten-minute window. Android may still deliver either late, most of all while saving battery. Settings → Reminders and the medications screen say how many reminders of the last seven days arrived more than fifteen minutes late or not at all, when any did.

What is shown, and when, is decided by `MedicationReminderPlanner` in `domain/medication`, which reads no clock and holds no state, so its rules are tested without a phone. `MedicationReminderController` gathers what it needs, shows what it says, and arms the alarm.

## Surviving Reboots And Clock Changes

Reminders are scheduled as wall-clock alarms, so the schedule is re-armed after:

- A device reboot.
- An app update that replaces the installed package.
- A time zone change.
- A manual or network clock change.

Without the re-arm, an alarm set before the change would fire at the old absolute instant, which is the wrong time of day. Hydration, mindfulness, cycle and medication reminders are restored the same way. A medication dose is known by its day and time on the clock, so after a change of time zone a dose already announced is not announced as new.

## Android Permissions

On Android versions that require it, OpenVitals asks for notification permission before showing reminders. Boot completion permission is used to restore local schedules after reboot or app update.

## Privacy

Reminder preferences are stored locally. Reminders do not upload health data and do not require an OpenVitals account.
