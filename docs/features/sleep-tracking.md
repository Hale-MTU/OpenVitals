# Sleep Tracking

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/sleep`, `features/manualentry/sleep`, `healthconnect/SleepEntryStore.kt`, `data/repository/SleepRepository.kt`, `data/repository/SleepNoteRepositoryImpl.kt`.
> **Navigation:** `Screen.Sleep`, `Screen.SleepDetail`, `Screen.SleepEntry`, `Screen.SleepEntryEdit`, widget `SLEEP`, `ManualEntryWidgetId.SLEEP`.
> **Related:** [Feature map](feature-map.md), [Sleep score and recovery](sleep-score-and-recovery.md), [Statistics](statistics.md).

The sleep feature owns the main period-based sleep detail screen and individual sleep-session detail route.

## What It Shows

Sleep can show:

- Sleep sessions for the selected period.
- Day summaries and period summaries.
- Sleep stage timelines where Health Connect stage data is available.
- Duration, efficiency, score, continuity, goal progress, and recovery context.
- Session lists and session details.
- The user's note on a night or a session.
- Previous-period comparisons, baselines, confidence, and source labels.

## Detail Pattern

Sleep follows the canonical period-detail model:

- Day, week, month, and year ranges.
- Selected anchor date.
- Previous/next navigation and calendar selection.
- Pull to refresh.
- Day-specific content when a daily summary is available.
- Week/month/year content when sessions exist in the selected period.
- Reorderable sections.

The sleep session detail route is separate from the period overview and focuses on one session's timing, stages, and source context.

## One Night From Two Apps

Two apps often record the same night, such as a phone sleep app and a watch's app. Sessions from different apps are the same night when the overlap covers 85% of the shorter one, and only one of them is shown. A session spanning under three quarters of the other's time in bed is part of the night, such as an estimate a watch app wrote before the night was over, and gives way however many stages it holds. Between two sessions that each cover the night, the more detailed one is shown: stages first, then its length. The choice is made in health-calculations (`mergeSleepSessions`). Health Connect's own data source priority cannot be read by apps, so it plays no part ([#436](https://github.com/Hale-MTU/OpenVitals/issues/436)).

## Sleep Entered By Hand

The Sleep tile in Add entry logs a night or a nap no device tracked ([#463](https://github.com/Hale-MTU/OpenVitals/issues/463)). The form asks for the day of waking up, when sleep began and when it ended, and shows the length with both dates before saving. A start later on the clock than the end is on the day before. Sleep that ends in the future is not saved.

The entry is a Health Connect sleep session without stages, so all of it counts as sleep. With no awake time to count, the quality part of the [sleep score](sleep-score-and-recovery.md) is full and the score follows the length, as for any session without stages. When another app recorded the same night, the rule above picks the one that is shown.

An entry can be edited and deleted from its session's screen, under **Entries**. Entries less than an hour apart are shown as one night; the card lists each. The same holds for other sessions OpenVitals wrote without stages, such as a CSV import's. Sessions with stages and other apps' sessions are read-only. When an edit moves the start, the user's note on the session moves with it.

A grid the user has rearranged does not gain the tile by itself; it is under the widgets that can be added.

## Notes

A night on the Day view and a session on its own screen have a **Your note** card: a sleep diary, for what might have shaped the night (late caffeine, stress, a warm room). The form takes the note as one text of up to 1,000 characters; saving an empty text, or Delete, removes it. The lists of sessions show a note's first lines under its session, so a bad night says why when going back through a week or a month.

Health Connect lets an app change only the records it wrote, and most sleep comes from a watch's app, so a note cannot go into the session's own `notes`. The app keeps it in Room (`sleep_notes`), filed under the start of the session it was written on, and shows it on whichever session or night covers that instant. That holds when the segments of a night are joined under a new id, when a session from one app is chosen over an overlapping one from another, and on another phone, where each record has another id. When two notes fall in one session, as when segments with a note each are joined, they show as one text, and the next save keeps that text as one note.

Notes travel with Sync with another phone and with a backup, in the Sleep category, for the sessions in the chosen range; the newer edit wins. They are never shared with other apps, and never reach a widget, a notification or a report. The session details card still shows the notes the recording app wrote, read-only.

## Related Features

- [`sleep-score-and-recovery.md`](sleep-score-and-recovery.md): sleep score, sleep efficiency, recovery details, and confidence.
- [`caffeine-aware-sleep-insights.md`](../proposals/caffeine-aware-sleep-insights.md): current standalone caffeine feature and planned direct sleep integration.
