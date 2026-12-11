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
- Data confidence and source labels.
- Hydration reminder configuration.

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

The daily hydration goal is set with a stepper in Settings, Nutrition, in the app's unit system. It drives goal progress, streaks, and the point at which hydration reminders pause for the day. A goal of 0 L is no goal: the readiness calculation charges no hydration factor against it, and reminders do not pause on it — they keep firing while enabled. Physiological stress reads logged hydration itself, not the goal, so it is unchanged by this.

With OpenWatch installed, a positive goal set here crosses over OpenLink and shows on the watch, and a positive goal set there comes back here, the later change winning (`openwatch/OpenWatchSharedSettings`). The default of 2 L never crosses. A chosen 0 L crosses only as cleared, never as a 0 value: the released `goal.water_ml` key takes 100–10 000 ml, so a 0 value cannot cross today and would be dropped by `valid()` on either side. Chosen before any goal has crossed, 0 is stamped when chosen and sent as cleared, so an older OpenWatch goal does not overwrite it; chosen right after OpenWatch cleared the goal, it carries the clear's stamp instead. Chosen after a positive goal, it clears that goal on the watch the same way. A goal cleared in OpenWatch resets this app's goal to the 2.0 L default, as before. Code here also maps a raw 0 delivered straight to it to a chosen 0, but that path is unreachable under the current key range and is only defense in depth.

Settings, OpenWatch has a card for the three drink sizes a Garmin watch's hydration widget offers, shown while OpenWatch shares settings with OpenVitals. They are typed in the hydration unit and kept in whole milliliters, 1 to 5 000 each (`data/repository/WatchDrinkSizesStore`). Saved sizes go to OpenWatch, which gives them to the watch when it next asks, at its next sync; removing them goes too. Sizes never chosen do not cross, and without sizes from here OpenWatch leaves the ones set on the watch or in Garmin Connect alone. They are separate from the drink presets, which are per drink type and stay on the phone.

## Reminders

Hydration reminders are local notification reminders. The feature stores reminder preferences locally, checks notification permission on supported Android versions, and does not create Health Connect records when reminders fire.

A reminder carries one-tap add buttons for recently used container sizes, so a drink can be logged without opening the app. Logging a drink re-anchors the countdown to that drink. See [Reminders](reminders.md).

## Related Features

- [`beverage-logging-and-caffeine.md`](beverage-logging-and-caffeine.md): drink logging, hydration multipliers, caffeine, and nutrition defaults.
- [`reminders.md`](reminders.md): shared reminder behavior for hydration and mindfulness.
