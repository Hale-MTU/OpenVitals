package tech.mmarca.openvitals.domain.usecase

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Test
import tech.mmarca.openvitals.data.repository.contract.FakeMedicalRecordsRepository
import tech.mmarca.openvitals.data.repository.contract.FakeVisitReminderRepository
import tech.mmarca.openvitals.domain.medical.ManualFhirWriter
import tech.mmarca.openvitals.domain.medical.ManualRecordKind
import tech.mmarca.openvitals.domain.medical.ReminderLeadUnit
import tech.mmarca.openvitals.domain.medical.VisitReminder
import tech.mmarca.openvitals.domain.medical.VisitReminderLead
import tech.mmarca.openvitals.domain.medical.VisitRepeats

/** A repeating visit whose day is over plans the next one, once, on every phone the same. */
class PlanRepeatingVisitsUseCaseTest {

    private val zone = ZoneId.of("Europe/Madrid")
    private val now = Instant.parse("2027-03-11T08:00:00Z")
    private val today = LocalDate.of(2027, 3, 11)
    private val month = VisitReminderLead(1, ReminderLeadUnit.MONTHS)
    private val records = FakeMedicalRecordsRepository()
    private val reminders = FakeVisitReminderRepository()
    private val plan = PlanRepeatingVisitsUseCase(reminders, SaveManualMedicalRecordUseCase(records))

    /** The owner, a doctor and a yearly check-up on [day] at 09:30, seen by [doctor]. */
    private fun seedCheckUp(day: String = "2027-03-10") {
        records.addSource("manual", "Entered in OpenVitals", baseUri = ManualFhirWriter.SourceBaseUri)
        records.add("manual", "Patient", "self", """{"resourceType":"Patient","id":"self","name":[{"family":"Lee"}]}""")
        records.add(
            "manual", "Encounter", "v1",
            """{"resourceType":"Encounter","id":"v1","status":"finished","class":{"code":"AMB"},"type":[{"text":"Annual check-up"}],""" +
                """"period":{"start":"${day}T09:30:00+01:00"},"reasonCode":[{"text":"Yearly"}],""" +
                """"participant":[{"individual":{"reference":"Practitioner/p1","display":"Dr Okafor"}}]}""",
        )
        reminders.stored["v1"] = VisitReminder.of("v1", LocalDate.parse(day), month, Instant.parse("2026-03-10T10:00:00Z"), repeatMonths = 12)
    }

    private fun visit(id: String) = records.records.singleOrNull { it.ref.resourceId == id }
        ?.let { ManualFhirWriter.draftOf(ManualRecordKind.VISIT, Json.parseToJsonElement(it.json).jsonObject, zone) }

    @Test
    fun `the day after a repeating visit, the next one is planned with the same reminder, and the repeat moves to it`() = runTest {
        seedCheckUp()

        val planned = plan(today, now, zone)

        val nextId = VisitRepeats.nextId("v1")
        assertThat(planned).containsExactly(nextId)
        val next = checkNotNull(visit(nextId))
        assertThat(next.status).isEqualTo("planned")
        assertThat(next.date).isEqualTo(LocalDate.of(2028, 3, 10))
        assertThat(next.time).isNull()
        assertThat(next.name).isEqualTo("Annual check-up")
        assertThat(next.detail).isEqualTo("Yearly")
        assertThat(next.doctor?.id).isEqualTo("p1")
        // No twin of the doctor is written: the reference keeps its id.
        assertThat(records.records.count { it.ref.resourceType == "Practitioner" }).isEqualTo(0)
        assertThat(reminders.stored[nextId]).isEqualTo(VisitReminder.of(nextId, LocalDate.of(2028, 3, 10), month, now, repeatMonths = 12))
        assertThat(reminders.stored["v1"]?.isRemoved).isTrue()
    }

    @Test
    fun `nothing is planned on the visit's own day, and a second look plans nothing more`() = runTest {
        seedCheckUp(day = "2027-03-11")

        assertThat(plan(today, now, zone)).isEmpty()

        val nextDay = LocalDate.of(2027, 3, 12)
        assertThat(plan(nextDay, now, zone)).hasSize(1)
        assertThat(plan(nextDay, now, zone)).isEmpty()
        assertThat(records.records.count { it.ref.resourceType == "Encounter" }).isEqualTo(2)
    }

    @Test
    fun `a next visit another phone already planned, and edited, is left as it is`() = runTest {
        seedCheckUp()
        val nextId = VisitRepeats.nextId("v1")
        records.add(
            "manual", "Encounter", nextId,
            """{"resourceType":"Encounter","id":"$nextId","status":"planned","class":{"code":"AMB"},"type":[{"text":"Annual check-up"}],""" +
                """"period":{"start":"2028-03-14T11:00:00+01:00"}}""",
        )
        val edited = VisitReminder.of(nextId, LocalDate.of(2028, 3, 14), VisitReminderLead(2, ReminderLeadUnit.WEEKS), now, repeatMonths = 12)
        reminders.stored[nextId] = edited

        plan(today, now, zone)

        assertThat(visit(nextId)?.date).isEqualTo(LocalDate.of(2028, 3, 14))
        assertThat(reminders.stored[nextId]).isEqualTo(edited)
        assertThat(reminders.stored["v1"]?.isRemoved).isTrue()
    }

    @Test
    fun `a series whose reminder is still ahead is not looked at`() = runTest {
        seedCheckUp()
        // Only a reminder after today's date can hold the series back here: the visit itself is over.
        reminders.stored["v1"] = VisitReminder(
            "v1", month, remindOn = today.plusDays(1), updatedAt = now, repeatMonths = 12,
        )

        assertThat(plan(today, now, zone)).isEmpty()
        assertThat(visit(VisitRepeats.nextId("v1"))).isNull()
    }

    @Test
    fun `a repeat whose visit is gone plans nothing and is kept`() = runTest {
        records.addSource("manual", "Entered in OpenVitals", baseUri = ManualFhirWriter.SourceBaseUri)
        reminders.stored["gone"] = VisitReminder.of("gone", LocalDate.of(2026, 1, 1), lead = null, now = now, repeatMonths = 6)

        assertThat(plan(today, now, zone)).isEmpty()
        assertThat(reminders.stored["gone"]?.repeatMonths).isEqualTo(6)
    }
}
