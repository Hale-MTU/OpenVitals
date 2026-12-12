# Daily Readiness

> **Status:** Current implemented behavior.
> **Audience:** Users and contributors.
> **Implementation:** `features/readiness`, `features/bodyenergy`, `insights` in health-calculations.
> **Navigation:** `Screen.DailyReadiness`, `Screen.BodyEnergyDetails`, `Screen.TrainingReadinessDetails`, `Screen.StressDetails`.
> **Related:** [Feature map](feature-map.md), [Body Energy](body-energy.md), [Sleep score and recovery](sleep-score-and-recovery.md).

Daily Readiness is a local wellness view that summarizes how ready the user may be for the day based on available Health Connect signals.

## What It Includes

- Daily Readiness score.
- Body Energy.
- Training Readiness.
- HRV status.
- Intensity minutes.
- Physiological stress.
- Recommended activity, activity to avoid, alternatives, and adaptive goal context.

## How It Works

OpenVitals combines available sleep, heart, activity, HRV, and stress-related signals using local rules. The screen explains which signals were available and how missing data affected confidence.

## Hydration

A day well behind the hydration goal (under 35%) lowers the readiness score and Body Energy's readiness figure, and a day with little or nothing drunk raises the stress estimate. That only holds for someone who logs what they drink:

- Without the Health Connect grant to read hydration, it is left out.
- With nothing logged on the day or in the 6 days before it, it is left out: a day with nothing logged is not read as a dehydrated day.
- **Count hydration** in Settings, Recovery, on by default, leaves it out when turned off.

Left out, hydration neither lowers the score nor counts as an available signal (`domain/model/DashboardData.toDaySignals`). The calculation itself is unchanged; it already leaves out a signal that was not read ([#440](https://github.com/Hale-MTU/OpenVitals/issues/440)).

## Navigation

Daily Readiness is day-based. Users can move between days, open the calendar, and refresh data from Health Connect.

## Caveat

Daily Readiness is not medical advice. It is a local, rule-based estimate intended for general wellness context.
