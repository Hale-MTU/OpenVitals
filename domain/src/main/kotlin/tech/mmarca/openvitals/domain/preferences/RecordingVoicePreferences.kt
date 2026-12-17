package tech.mmarca.openvitals.domain.preferences

enum class RecordingVoiceField {
    ACTIVE_TIME, DISTANCE, AVERAGE_SPEED, CURRENT_LAP, CURRENT_PACE, AVERAGE_PACE, HEART_RATE, AVERAGE_HEART_RATE, POWER,
    LAP_PACE, LAP_HEART_RATE, LAP_POWER, SPLIT_PACE, SPLIT_HEART_RATE, SPLIT_POWER,
    STEPS, REPETITIONS, AVERAGE_REPETITION_RATE, INDOOR_CYCLING_CADENCE,
}

data class RecordingVoicePreferences(
    val systemOutputAllowed: Boolean = false,
    val ratePercent: Int = 100,
    val fields: Set<RecordingVoiceField> = DefaultFields,
    val freeRunPace: RecordingPaceBounds? = null,
) {
    fun normalized() = copy(ratePercent = ratePercent.takeIf { it in Rates } ?: 100)

    companion object {
        val Rates = listOf(75, 100, 125)
        val DefaultFields = setOf(
            RecordingVoiceField.ACTIVE_TIME, RecordingVoiceField.DISTANCE,
            RecordingVoiceField.AVERAGE_SPEED, RecordingVoiceField.CURRENT_LAP,
        )
    }
}

data class RecordingPaceBounds private constructor(
    val fastSeconds: Int,
    val slowSeconds: Int,
    val unit: UnitSystem,
) {
    val metersPerUnit: Double get() = if (unit == UnitSystem.IMPERIAL) 1_609.344 else 1_000.0

    companion object {
        fun create(fast: Int, slow: Int, unit: UnitSystem): RecordingPaceBounds? =
            if (fast in 120..1_799 && slow in (fast + 1)..1_800) RecordingPaceBounds(fast, slow, unit) else null
    }
}
