package tech.mmarca.openvitals.features.medications.reminders

/** In-memory stand-in for the reminder controller: keeps the switches, and a late count a test sets. */
class FakeMedicationReminderSettings(
    var on: Boolean = false,
    var followUpOn: Boolean = true,
    var late: Int = 0,
    val muted: MutableSet<String> = mutableSetOf(),
) : MedicationReminderSettings {
    override fun enabled() = on

    override fun followUp() = followUpOn

    override fun setEnabled(enabled: Boolean) {
        on = enabled
    }

    override fun setFollowUp(enabled: Boolean) {
        followUpOn = enabled
    }

    override fun mutedMedications(): Set<String> = muted.toSet()

    override fun setMedicationReminders(medicationId: String, on: Boolean) {
        if (on) muted -= medicationId else muted += medicationId
    }

    override fun applyStored() = Unit

    override suspend fun lateOrMissedLastWeek() = late
}
