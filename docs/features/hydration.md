# Hydration

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/hydration`, `features/hydration/reminders`, `features/manualentry/hydration`, `data/repository/HydrationRepository.kt`.
> **Navigation:** `Screen.Metric`, hydration entry routes, widget `HYDRATION`, `ManualEntryWidgetId.HYDRATION`.
> **Related:** [Feature map](feature-map.md), [Beverage logging and caffeine](beverage-logging-and-caffeine.md), [Reminders](reminders.md).

The hydration feature owns the period-based hydration detail screen and hydration reminder controls.

## What It Shows

Hydration can show:

- Daily hydration totals.
- Period totals and trends.
- Goal progress.
- Previous-period comparison and baseline context.
- Hydration entries, including entries created from beverage logging.
- Nutrition-only drinks: a drink logged in OpenVitals without water, or another app's nutrition record that carries caffeine or a known drink's name. Records OpenVitals imported from Apple Health or synced from another phone count as another app's, so a meal from them never shows as a drink. Foods, typed nutrition totals and CSV rows never do.
- Another app's drink that is both a hydration and a nutrition record shows once, as the hydration record, when both come from the same app with the same start and end. If the app has more drinks than hydration records at that time, all of them stay listed. A nutrition-only drink from another app shows no amount: OpenVitals cannot know that it holds no water.
- Data confidence and source labels.
- A Reminders row that says whether the reminders are on and opens them in Settings → Reminders.

## Detail Pattern

Hydration follows the canonical metric detail model:

- Day, week, month, and year ranges.
- Selected anchor date.
- Previous/next navigation and calendar selection.
- Pull to refresh.
- Reorderable detail sections.
- Selected-day charts and entry history.

OpenVitals-created hydration entries can be edited or deleted from the relevant entry flow. External Health Connect records remain read-only.

## Goal

The daily hydration goal is set with a stepper in Settings, Nutrition, in the app's unit system. It drives goal progress, streaks, and the point at which hydration reminders pause for the day.

The goal also sets when hydration counts as behind in Daily readiness. Someone who does not log what they drink is left out of that by itself after a week with nothing logged, or can turn off **Count hydration** in Settings, Recovery; see [Daily readiness](daily-readiness.md#hydration).

With OpenWatch installed, a goal you set is kept the same in both apps over OpenLink, the later change winning: OpenWatch can show it on the watch, and a goal set there comes back here. The default of 2 L never crosses (`openwatch/OpenWatchSharedSettings`).

Settings, OpenWatch has a card for the three drink sizes a Garmin watch's hydration widget offers, shown while OpenWatch shares settings with OpenVitals. They are typed in the hydration unit and kept in whole milliliters, 1 to 5 000 each (`data/repository/WatchDrinkSizesStore`). Saved sizes go to OpenWatch, which gives them to the watch when it next asks, at its next sync; removing them goes too. Sizes never chosen do not cross, and without sizes from here OpenWatch leaves the ones set on the watch or in Garmin Connect alone. They are separate from the drink presets, which are per drink type and stay on the phone.

## Reminders

Hydration reminders are local notification reminders, set in Settings → Reminders. The feature stores reminder preferences locally, checks notification permission on supported Android versions, and does not create Health Connect records when reminders fire.

A reminder carries one-tap add buttons for recently used container sizes, so a drink can be logged without opening the app. Logging a drink re-anchors the countdown to that drink. See [Reminders](reminders.md).

## Related Features

- [`beverage-logging-and-caffeine.md`](beverage-logging-and-caffeine.md): drink logging, hydration multipliers, caffeine, and nutrition defaults.
- [`reminders.md`](reminders.md): shared reminder behavior for hydration and mindfulness.
