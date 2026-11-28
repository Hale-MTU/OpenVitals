# Metric Detail Customization

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/dashboard`, `features/manualentry`, `core/period`, preference-backed widget ordering.
> **Navigation:** Dashboard widget customization, manual entry widget customization, metric detail section editing.
> **Related:** [Feature map](feature-map.md), [Health Connect metrics dashboard](health-connect-metrics-dashboard.md), [Settings and preferences](settings-and-preferences.md).

OpenVitals lets users customize the order and visibility of dashboard widgets, manual entry widgets, and metric detail sections.

## Dashboard Widgets

Dashboard widgets can be reordered or removed so the most useful summaries stay prominent. Hidden widgets can be added back from the dashboard customization flow.

Each widget also has a size. In edit mode the button at a widget's top start corner opens a sheet that shows the widget at every size it can take: small (one column, one row), tall (one column, two rows), wide (two columns, one row) and large (two columns, two rows). A widget with a goal draws its progress ring when it is two rows tall and the compact tile otherwise. A widget resized in the top block stays there and the others move to make room; a removed widget comes back at its default size.

Steps, beverages and sleep show more at the wide and large sizes: a chart beside the figure (the day's steps against the goal, the last seven days of beverages, the night's sleep stages) and, where there is room, what is left to the goal, distance and active calories, or the time in each sleep stage. With a large font a tile shows fewer of these lines rather than smaller text.

Widget customization changes local display preferences only. It does not delete Health Connect records.

## Metric Detail Sections

Metric detail screens can expose reorderable sections such as charts, statistics, entries, guidance, confidence, comparisons, and interpretation cards.

The goal is to keep period-based metric screens consistent while allowing each user to put the most relevant cards first.

## Manual Entry Widgets

The manual entry screen has configurable entry widgets for supported write flows such as hydration, activity, carbohydrates, mindfulness, body measurements, and vitals.

## Stored Preferences

Customization is stored locally. Unknown or obsolete saved IDs are ignored so older preferences do not break newer app versions.

## Boundaries

Customization affects navigation and display order. Health Connect remains the source of truth for health records.
