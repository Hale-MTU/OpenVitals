package tech.mmarca.openvitals.features.medications.reminders

/** The reminder switches a screen needs, without the controller's Context. */
interface MedicationReminderSettings {
    fun enabled(): Boolean

    fun followUp(): Boolean

    /** Turning reminders on starts the watch from this moment: nothing that came due before it is announced or counted. */
    fun setEnabled(enabled: Boolean)

    fun setFollowUp(enabled: Boolean)

    /** The medications whose reminders are off on this phone, while reminders as a whole may be on. */
    fun mutedMedications(): Set<String>

    /** Turns one medication's reminders on or off. Turned back on, they watch from this moment, as reminders do when turned on. */
    fun setMedicationReminders(medicationId: String, on: Boolean)

    /** Plans the alarms again from what is stored. */
    fun applyStored()

    /**
     * How many reminders of the last seven days arrived more than a quarter of an hour late, or
     * not at all. It is the one thing the app can tell the user about how this phone delivers them.
     */
    suspend fun lateOrMissedLastWeek(): Int
}
