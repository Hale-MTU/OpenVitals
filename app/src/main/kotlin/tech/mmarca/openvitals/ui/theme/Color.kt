package tech.mmarca.openvitals.ui.theme

import androidx.compose.ui.graphics.Color

// Primary brand
val OpenVitalsBlue = Color(0xFF006E8F)
val OpenVitalsGreen = Color(0xFF2F6F4F)
val OpenVitalsCoral = Color(0xFF9B4438)

val Blue80 = Color(0xFF82D2F2)
val BlueGrey80 = Color(0xFFC6C7D0)
val Teal80 = Color(0xFF80D7BE)

val Blue40 = OpenVitalsBlue
val BlueGrey40 = Color(0xFF5E5F68)
val Teal40 = OpenVitalsGreen

/**
 * Metric accent colours from the design system, contrast-audited: every
 * one clears WCAG 3:1 on the page and on a card, light and dark. Never
 * brighten one without re-measuring. Data only, never interactive chrome,
 * and small text only through [accentTextColor].
 */
val StepsColor = Color(0xFF3F9A63)
val DistanceColor = Color(0xFF3B7DD8)
val SleepColor = Color(0xFF7364DF)
val HeartColor = Color(0xFFD2497B)
val VitalsColor = Color(0xFFCB4B43)
val WeightColor = Color(0xFFBE7A2C)
val CaloriesColor = Color(0xFFDD5F3E)
val HydrationColor = Color(0xFF2993C5)
val NutritionColor = Color(0xFF589947)
val WorkoutColor = Color(0xFF1F999A)
val BodyFatColor = Color(0xFF90705A)
val FloorsColor = Color(0xFFA6861D)
val ActiveCaloriesColor = Color(0xFFDB6936)
val ElevationColor = Color(0xFF6E9440)
val WheelchairPushesColor = Color(0xFF2E8C7F)
val MindfulnessColor = Color(0xFF8A6E9C)
val CycleColor = Color(0xFFBE5C85)

// Measurements and nutrients that have no dashboard accent of their own. Same floor.
val OxygenColor = Color(0xFF00897B)
val RespiratoryColor = Color(0xFF5189E7)
val TemperatureColor = Color(0xFFEA5D2F)
val Vo2MaxColor = Color(0xFF8761CD)
val GlucoseColor = Color(0xFF9D6A4F)
val ProteinColor = Vo2MaxColor
val CarbohydratesColor = Color(0xFF0F9B90)
val FatColor = Color(0xFFB7800B)
val VitaminsColor = Color(0xFF5E7CE2)
val MineralsColor = Color(0xFF8E6F64)
val OtherNutrientsColor = OxygenColor

// Sleep stages. One lightness, so hue tells them apart; every chart labels them too.
val SleepAwakeColor = Color(0xFFCC6B8D)
val SleepLightColor = Color(0xFF638BCC)
val SleepDeepColor = Color(0xFF8E63CE)
val SleepRemColor = Color(0xFF2F97A8)
val SleepAwakeInBedColor = Color(0xFFC07392)
val SleepUnstagedColor = Color(0xFF628AD5)
val SleepOutOfBedColor = Color(0xFFB37A91)
val SleepUnknownStageColor = Color(0xFF7A8D97)

// Cycle phases reuse audited accents, so they clear 3:1 on both surfaces. Menstrual is CycleColor.
val FollicularPhaseColor = StepsColor
val OvulatoryPhaseColor = FloorsColor
val LutealPhaseColor = SleepColor

/** Medical records borrow the distance blue: a calm, clinical accent with its contrast already checked. */
val MedicalRecordsColor = DistanceColor

// Surface variants
val SurfaceDark = Color(0xFF1A1C1E)
val SurfaceContainerDark = Color(0xFF2B2D30)

// Activity recording outdoor (sunlight) readability
val RecordingOutdoorAccent = Color(0xFFFFB300)
val RecordingOutdoorLightAccent = Color(0xFFC24100)
val RecordingOutdoorAccentMuted = Color(0xFFFF8F00)
val RecordingOutdoorBackground = Color(0xFF000000)
val RecordingOutdoorSurface = Color(0xFF121212)
