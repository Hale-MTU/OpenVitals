# Heart And Vitals

> **Status:** Current implemented behavior with a transitional shared loader.
> **Audience:** Users and contributors.
> **Implementation:** `features/heart`, `features/vitals`, `features/manualentry/vitals`, `data/repository/HeartRepository.kt`, `data/repository/VitalsRepository.kt`.
> **Navigation:** `Screen.Metric`, vitals entry routes; heart and vitals dashboard widgets.
> **Related:** [Feature map](feature-map.md), [Manual entry of metrics](manual-entry-metrics.md), [Statistics](statistics.md).

Heart and vitals are related but distinct feature areas.

- `features/heart` owns heart-rate-oriented state, presentation mapping, and route wrappers for average heart rate, resting heart rate, and HRV.
- `features/vitals` owns vitals-facing screens and UI helpers such as blood pressure, SpO2, VO2 max, respiratory rate, body temperature, blood glucose, skin temperature, and the Today Vitals overview.

The current implementation still shares `HeartViewModel` and the heart period loader across heart and vitals routes. That is an intentional transitional boundary: the user-facing vitals UI lives in `features/vitals`, while some loading/state infrastructure remains shared until a deeper split is worth the extra complexity.

## Implemented Metrics

Heart metrics:

- Average heart rate.
- Resting heart rate.
- HRV.

Vitals metrics:

- Blood pressure.
- SpO2.
- VO2 max.
- Respiratory rate.
- Body temperature.
- Blood glucose.
- Skin temperature.

### SpO2

A saturation cannot pass 100 %, so every SpO2 chart's axis stops there
(`SpO2AxisRange`, a `LineAxisRange.PaddedUpTo(100.0)`) instead of padding
past it, and a 100 % reading sits on the top gridline. A reading above 100
keeps the usual padded top, so it stays in view. The health report's SpO2
chart stops at 100 % the same way (`ChartRange.padded(ceiling = 100.0)`).

### Skin Temperature

Health Connect stores skin temperature as a signed *variation* from a baseline
the device set, with the baseline optional and per record, and a record can
span hours with a sample a minute. The screen keeps the two apart:

- Every value is a variation in signed degrees, under "Variation from baseline".
  Nothing reconstructs an absolute temperature.
- Charts are zero-centred (`LineAxisRange.ZeroCentred`) with a dashed zero line.
  The day view draws the records' samples on the day timeline
  (`SkinTemperatureDayChart`); samples travel in `SkinTemperatureEntry.deltas`
  for a day query only.
- Comparisons are signed degrees, never a percent of a delta
  (`ComparisonDisplayStyle.SIGNED_VALUE`), and the personal baseline keeps the
  days below zero (`includeNonPositive`). The deviation tile is "Vs usual average".
- The device baseline has its own tile: the one the period's records share,
  else the newest, flagged; "Not provided by source" when there is none. A
  record without samples is "No variation recorded", never its baseline as a reading.
- The code lives in `features/vitals/SkinTemperatureSections.kt` and
  `SkinTemperatureDayChart.kt`.

## Detail Pattern

Heart and vitals detail screens use the shared metric detail scaffold:

- Day, week, month, and year ranges.
- Selected anchor date.
- Previous/next period navigation.
- Calendar date picking.
- Pull to refresh.
- Intraday charts where sample data is available.
- Period charts, statistics, thresholds, comparisons, data confidence, source labels, and entry lists.
- Reorderable sections.

OpenVitals-created vitals entries can be edited or deleted when the app has write permission and ownership can be verified. External records stay read-only.

## Blood Pressure Categories

The latest reading is named with the categories of one guideline. Settings > Vitals holds the choice: ACC/AHA 2017 (the default), ESH 2023, ESC 2024, or ISH 2020. ACC/AHA counts 130/80 mmHg as high; the other three count 140/90.

- A reading takes the highest category that either number reaches.
- Every guideline flags a reading above 180 systolic or above 120 diastolic.
- The "How it is classified" card on the blood pressure screen names the guideline, lists its thresholds, and links its sources.
- The thresholds are for adult readings taken in a clinic. Home readings often run lower.

## Blood Pressure By Time Of Day

Home blood pressure is read in the morning and in the evening, and the two are compared. Settings > Vitals sets the hours of each: morning from 04:00 to 12:00 and evening from 19:00 to 02:00 unless changed, the hours Omron monitors use for their own morning and evening averages.

- Chips above the blood pressure screen keep all day, morning and evening, morning, or evening. The choice is remembered.
- The chart, the reading count, the latest reading's category, the statistics with their previous-period and baseline comparisons, data confidence and the reading list all follow the chip. When it leaves no reading in the period, the screen says so and the chips stay.
- A "Morning and evening" card under the statistics compares the period's morning average, evening average and the two together, whatever chip is chosen, each with its reading count and the average pulse of the readings saved with one. Only readings entered in OpenVitals carry a pulse.
- A reading is sorted by the phone's clock. A window runs up to, not including, its end; one that ends before it starts passes midnight, and where the two overlap a reading counts as morning. A 01:00 evening reading stays on its own calendar day in the daily chart.
- Meal context is unchanged: it stays on the reading and in the health report.

## Today Vitals

Each heart and vitals dashboard tile opens its own focused metric screen directly - tapping Blood pressure opens the blood pressure detail, not an intermediate overview.

## Data Boundaries

Heart-rate and vitals records are read through feature-facing repository/use-case APIs rather than a global browser. Manual vitals entry lives under `features/manualentry/vitals`; dashboard cards route to focused heart or vitals detail destinations.
