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

    /** The ids of the medications whose reminders are off on this phone. */
    var remindersOff: Set<String>

    /** When each medication's reminders were last turned back on, for those that ever were. */
    var remindersBackOn: Map<String, Instant>
}
