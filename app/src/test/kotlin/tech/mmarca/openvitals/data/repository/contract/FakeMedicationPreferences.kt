package tech.mmarca.openvitals.data.repository.contract

import java.time.Instant

/** The medication values this phone stores, in memory. */
class FakeMedicationPreferences(
    override var betaNoticeSeen: Boolean = false,
    override var remindersEnabled: Boolean = false,
    override var remindersSince: Instant? = null,
    override var followUpEnabled: Boolean = true,
    override var remindersOff: Set<String> = emptySet(),
    override var remindersBackOn: Map<String, Instant> = emptyMap(),
) : MedicationPreferences
