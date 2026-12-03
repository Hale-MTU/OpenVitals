package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant

/** The stored medication values that are this phone's own. No medication, schedule or dose is ever stored here. */
interface MedicationPreferences {
    /** The notice shows on the first open of the medications screen, and never again once dismissed. */
    var betaNoticeSeen: Boolean

    /** Off until the user turns reminders on, which is also when the notification permission is asked for. */
    var remindersEnabled: Boolean

    /**
     * When reminders were last turned on. A dose that came due before it was never theirs to
     * announce, so it is neither prompted nor counted as late. Null while they have never been on.
     */
    var remindersSince: Instant?

    /** Whether a dose not logged is announced once more, half an hour after the first time. */
    var followUpEnabled: Boolean

    /**
     * The country whose medicine register the editor suggests names from, as a lowercase ISO code.
     * Null until the user picks: the phone's own country is then used. [NoCatalog] turns suggestions off.
     */
    var catalogCountry: String?

    companion object {
        const val NoCatalog = "none"
    }
}
