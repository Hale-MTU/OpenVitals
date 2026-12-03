package tech.mmarca.openvitals.data.repository.contract

/** The stored medication values that are this phone's own. No medication, schedule or dose is ever stored here. */
interface MedicationPreferences {
    /** The notice shows on the first open of the medications screen, and never again once dismissed. */
    var betaNoticeSeen: Boolean
}
