package tech.mmarca.openvitals.features.medications.reminders

/** The reminder switches a screen needs, without the controller's Context. */
interface MedicationReminderSettings {
    fun enabled(): Boolean

    fun followUp(): Boolean

    /** Turning reminders on starts the watch from this moment: nothing that came due before it is announced or counted. */
    fun setEnabled(enabled: Boolean)

    fun setFollowUp(enabled: Boolean)

    /** Plans the alarms again from what is stored. */
    fun applyStored()

    /**
     * How many reminders of the last seven days arrived more than a quarter of an hour late, or
     * not at all. It is the one thing the app can tell the user about how this phone delivers them.
     */
    suspend fun lateOrMissedLastWeek(): Int
}
