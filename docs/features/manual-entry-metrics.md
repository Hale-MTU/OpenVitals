# Manual Entry Of Metrics

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/manualentry` and child packages for activity, hydration, food, nutrition, body, vitals, mindfulness, sleep, and the phone sensor measurement (`phonesensor`).
> **Navigation:** `Screen.ManualEntry` and manual entry routes; widgets in `ManualEntryWidgetId`.
> **Related:** [Feature map](feature-map.md), [Permissions](../app/permissions.md), [Beverage logging and caffeine](beverage-logging-and-caffeine.md), [Food logging](food-logging.md).

Manual entry flows let the user write explicit records to Health Connect. OpenVitals does not keep a separate health database for these records.

## Weight

Weight is a core manual metric flow. The user enters a value and saves it to Health Connect. OpenVitals-created weight entries can later be edited or deleted when the app has the required write permission. Weight data also feeds body detail screens, BMI, body composition context, and statistics.

## Supported Manual Entries

OpenVitals supports explicit logging for:

- Beverages/hydration, including drink/container choices, custom amounts, caffeine-aware presets, and selected nutrition defaults.
- Foods from a catalog the user builds: each food has a name, an amount, a category and nutrients; a logged portion scales the nutrients and is saved as a Health Connect nutrition record.
- Nutrition totals typed in directly: energy, protein, total fat and total carbohydrate on one form, plus any other nutrient Health Connect stores (fiber, sugar, fats, vitamins, minerals) added from a chooser. One save writes one Health Connect nutrition record; blank fields are left out, and the date and time can be set back to log earlier days. Caffeine is not offered, because it is logged as a drink. Amounts do not change with the unit system, matching the nutrition screens: energy in kcal, the macros in grams, and vitamins and minerals in the mg or µg a nutrition label uses. These records are not drinks, so the beverage screens skip them.
- Activity sessions, optionally with routes, distance, elevation, calories, repetitions, title, and notes.
- Mindfulness sessions through a timer or manual duration.
- Sleep, for a night or a nap no device tracked: the day of waking up, when sleep began and when it ended. It has no stages. See [Sleep tracking](sleep-tracking.md#sleep-entered-by-hand).
- Body measurements such as weight, height, and body fat.
- Vitals such as blood pressure, SpO2, respiratory rate, and body temperature.
- A heart rate and SpO2 spot check with the phone's own sensor, on supported phones. See [Measuring with the phone's sensor](#measuring-with-the-phones-sensor).

## Measuring With The Phone's Sensor

Some phones have an optical heart rate and SpO2 sensor. On supported phones the manual entry screen shows a **Measure with phone sensor** card above the tiles; other phones never see it, even if they have such a sensor. The only supported phone today is the Infinix Note 60 Pro (`Infinix X6878`). It is a card, not a tile, so saved tile orders are untouched.

`SupportedPhones` lists the supported phones by `Build.MODEL` (case and separators do not matter). Each entry holds what is specific to the phone: the sensor's string type, where each value sits in its events and what its states mean (`OximetryEventLayout`), and how long a measurement takes (`OximetryTiming`). The sensors are the makers' own, with no public contract, so a phone is added only after its events were recorded on the device, with `adb shell dumpsys sensorservice` while the maker's app measures, and with a test on those events.

On the Infinix Note 60 Pro the screen finds the sensor the way the phone maker's own health app does: the first sensor whose string type is `android.sensor.oximetry`, at the normal rate, with no runtime permission. Recorded on an Infinix Note 60 Pro, the sensor sends about six events a second while registered. SpO2 is at index 0, heart rate at 1, a finger-on flag at 2 (1 while a finger covers it), heart rate locked at 3, and the algorithm state at 4 (1 measuring, 4 done). In the done events of phones that measure them, stress is at 7 and an HRV at 8. Neither is read: Health Connect stores HRV as RMSSD only, and nothing shows yet that this one is RMSSD rather than SDNN or a score of the maker's. The maker's documentation, or a comparison with RMSSD from a chest strap's beat intervals, would settle it; then `hrvIndex` is set for the phone and its HRV write access is asked for. Heart rate is live a few seconds in; SpO2 stays 0 until the algorithm is done, about 30 seconds after the finger goes on, matching the phone's `ro.odm.tr_sensor.hr_spo2.timeoutmillis` of 30.

So measuring starts when a finger is on the sensor, shows the live heart rate, and ends with the sensor's first done event that has a heart rate (30–220 bpm) and an SpO2 (70–100%), which are the result. A done event counts only once the sensor was seen measuring a finger since the start or since it began over, so values left from an earlier measurement are never saved as new. The progress bar paces itself to 30 seconds and waits short of full until the result. A finger lifted for 5 seconds starts over, and so does the sensor entering liveness state 2 once measuring has started. No finger within 60 seconds, or no result within 60 seconds of the finger, ends in a prompt to try again. An event with fewer values still counts, with what it lacks read as absent. In debug builds the screen also shows how many events arrived and the last one's raw values, so a layout can be checked on the phone. A measurement's end logs only the event count and how many values each carried. The display stays on while a measurement runs, since nobody touches it. The sensor is off whenever no measurement is running and when the screen leaves the foreground; rotating the phone does not stop a measurement.

The user saves the result. One write stores a one-sample heart rate record and an SpO2 record, and an HRV (RMSSD) record for a phone whose HRV is read, when it gave one (1–200 ms) and HRV may be written. All are at the measurement's instant, recorded actively by the phone (with its maker and model), with client ids keyed on that instant. Saving needs heart rate and SpO2 write access. The heart rate has no entry of its own to delete: deleting the SpO2 entry deletes it too, also after the SpO2 was edited.

## Permission Handling

Write permissions can be granted during onboarding or requested when an entry flow needs them. The dashboard remains read-only even if write permissions have already been granted.

## External Records

Records created by other apps stay read-only in OpenVitals. OpenVitals checks ownership before allowing edits or deletes of records it created.

Editing an activity follows the same line. The edit form is filled with the steps, distance, elevation and calories that OpenVitals itself stored for that session, never with the total across apps or a calorie estimate. A save replaces only the totals the user changed. A total the user left alone keeps its stored value, including one the form does not show for that activity type, such as the steps of a run imported from a watch. The stored heart rate, power, cadence and speed series are kept too.

## Calorie Estimate For A Workout

A recorded or imported workout that measured no calories gets an estimate in the form, which the user can change before saving. It is never made without a weight in the body profile: the form then names the missing profile fields (sex, birth year, weight, height), without a link, so the draft is not left. The Body Energy screen, where the body profile's weight drives the step drain, names the same fields with a button to the body profile.

- **From the heart rate**, when the session has one and the body profile has sex and birth year: Keytel et al., "Prediction of energy expenditure from heart rate monitoring during submaximal exercise", J Sports Sci 23(3):289–297 (2005), doi:10.1080/02640410470001730089, the model without VO2max. The coefficients were read in Keytel's PhD thesis (University of Cape Town, 2004), chapter 4. It is used only while the mean heart rate is between 57 % and 90 % of the maximum (the profile's, or the age-predicted one), the range the equation was derived on; that limit is this project's rule.
- **From the activity**, otherwise: the MET value of the 2024 Adult Compendium of Physical Activities (Herrmann et al., J Sport Health Sci 13(1):6–12, 2024, doi:10.1016/j.jshs.2023.10.010). `insights/CompendiumMet.kt` in health-calculations keeps the Compendium code beside each Health Connect exercise type; a type with no matching activity gets no estimate.
- **The resting share** is the body profile's basal metabolic rate (Mifflin-St Jeor) for the session's length, or 1 MET when the profile cannot give one. Active calories are the gross estimate minus that share.
- **From the distance on foot**, for a walk or run without a usable heart rate: ACSM's metabolic equations for level walking and running (ACSM's Guidelines for Exercise Testing and Prescription, 10th ed., 2018, Table 6.3), whose horizontal parts are 0.1 and 0.2 ml O2 per kg per metre, about 0.49 and 0.98 kcal per kg per km at the table's 4.9 kcal per litre. Margaria et al. 1963 (doi:10.1152/jappl.1963.18.2.367) found the same order for running, independent of speed. Only at the pace the table names: walking at 50 to 100 m/min, running above 134 m/min; otherwise the Compendium MET is used. Ascent is not counted.
