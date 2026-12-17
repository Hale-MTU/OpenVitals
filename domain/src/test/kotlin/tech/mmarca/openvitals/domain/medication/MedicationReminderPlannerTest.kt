package tech.mmarca.openvitals.domain.medication

import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.random.Random
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.at
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.day
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.medication
import tech.mmarca.openvitals.domain.medication.MedicationTestPlans.plan

/**
 * What the reminders do at a given moment. Each test plays a phone: it asks the planner, keeps
 * the states it writes, and asks again later, as the alarms would.
 */
class MedicationReminderPlannerTest {

    private val madrid = ZoneId.of("Europe/Madrid")
    private val metformin = plan(medication = medication("met").copy(name = "Metformin"))
    private val statin = plan(ScheduleRule.Daily, at("08:00", quantity = 2.0), medication = medication("stat").copy(name = "Atorvastatin"))

    /** A phone's memory of what it did, and the dose log. Reminders were turned on at [since], by Madrid's clock. */
    private inner class Phone(
        private val plans: List<MedicationPlan>,
        var zone: ZoneId = madrid,
        val settings: ReminderSettings = ReminderSettings(),
        since: String = "2026-03-10T00:00",
    ) {
        private val watchingSince = instant(since)
        val states = linkedMapOf<Pair<String, String>, ReminderSlotState>()
        val logs = mutableListOf<DoseLog>()
        val alerts = mutableListOf<String>()

        fun at(local: String): ReminderPlan = at(ZonedDateTime.of(java.time.LocalDateTime.parse(local), zone).toInstant())

        fun at(now: Instant): ReminderPlan {
            val plan = MedicationReminderPlanner.plan(plans, logs, states.values.toList(), now, zone, watchingSince, settings)
            plan.writes.forEach { states[it.medicationId to it.slot] = it }
            alerts += plan.prompts.filter { it.alert }.map { it.slot.key }
            return plan
        }

        fun take(medicationId: String, slot: String, status: DoseStatus = DoseStatus.TAKEN) {
            logs.removeAll { it.medicationId == medicationId && it.slot == slot }
            logs += DoseLog(medicationId, slot, LocalDate.parse(slot.take(10)), status, updatedAt = Instant.EPOCH)
        }

        fun snooze(slot: String, now: String) {
            val instant = ZonedDateTime.of(java.time.LocalDateTime.parse(now), zone).toInstant()
            MedicationReminderPlanner.snoozed(states.values.filter { it.slot == slot }, instant, settings).forEach { states[it.medicationId to it.slot] = it }
        }
    }

    private fun instant(local: String, zone: ZoneId = madrid): Instant = ZonedDateTime.of(java.time.LocalDateTime.parse(local), zone).toInstant()

    @Test
    fun `before a dose is due nothing shows, and the next look is when it comes due`() {
        val plan = Phone(listOf(metformin)).at("2026-03-10T07:00")

        assertThat(plan.prompts).isEmpty()
        assertThat(plan.writes).isEmpty()
        assertThat(plan.nextEventAt).isEqualTo(instant("2026-03-10T08:00"))
    }

    @Test
    fun `a dose that comes due is announced once, with the medications due together in one prompt`() {
        val phone = Phone(listOf(metformin, statin))

        val first = phone.at("2026-03-10T08:00")
        val again = phone.at("2026-03-10T08:05")

        assertThat(first.prompts.single().slot.key).isEqualTo("2026-03-10T08:00")
        assertThat(first.prompts.single().doses).containsExactly(ReminderDose("stat", "Atorvastatin", 2.0), ReminderDose("met", "Metformin", 1.0)).inOrder()
        assertThat(first.prompts.single().alert).isTrue()
        assertThat(first.writes.map { it.notifiedAt }.distinct()).containsExactly(instant("2026-03-10T08:00"))
        // Still on screen, and silent: it has said its piece.
        assertThat(again.prompts.single().alert).isFalse()
        assertThat(again.writes).isEmpty()
        assertThat(phone.alerts).containsExactly("2026-03-10T08:00")
    }

    @Test
    fun `a dose not logged is announced once more after half an hour, and then no more`() {
        val phone = Phone(listOf(metformin))
        val first = phone.at("2026-03-10T08:00")

        val followUp = phone.at("2026-03-10T08:30")
        val later = phone.at("2026-03-10T09:15")

        assertThat(first.nextEventAt).isEqualTo(instant("2026-03-10T08:30"))
        assertThat(followUp.prompts.single().alert).isTrue()
        assertThat(later.prompts.single().alert).isFalse()
        assertThat(later.nextEventAt).isEqualTo(instant("2026-03-10T20:00"))
        assertThat(phone.alerts).hasSize(2)
    }

    @Test
    fun `with follow-ups off a dose is announced once`() {
        val phone = Phone(listOf(metformin), settings = ReminderSettings(followUp = false))

        val first = phone.at("2026-03-10T08:00")
        phone.at("2026-03-10T08:45")

        assertThat(first.nextEventAt).isEqualTo(instant("2026-03-10T20:00"))
        assertThat(phone.alerts).hasSize(1)
    }

    @Test
    fun `a logged dose leaves the prompt, and the others due with it stay without a new sound`() {
        val phone = Phone(listOf(metformin, statin))
        phone.at("2026-03-10T08:00")

        phone.take("met", "2026-03-10T08:00")
        val one = phone.at("2026-03-10T08:02")
        phone.take("stat", "2026-03-10T08:00", DoseStatus.SKIPPED)
        val none = phone.at("2026-03-10T08:03")

        assertThat(one.prompts.single().doses.map { it.medicationId }).containsExactly("stat")
        assertThat(one.prompts.single().alert).isFalse()
        assertThat(none.prompts).isEmpty()
        assertThat(none.nextEventAt).isEqualTo(instant("2026-03-10T20:00"))
    }

    @Test
    fun `a log taken back does not bring the sound back`() {
        val phone = Phone(listOf(metformin))
        phone.at("2026-03-10T08:00")
        phone.take("met", "2026-03-10T08:00")
        phone.at("2026-03-10T08:05")

        phone.take("met", "2026-03-10T08:00", DoseStatus.CLEARED)
        val after = phone.at("2026-03-10T08:10")

        assertThat(after.prompts.single().alert).isFalse()
        assertThat(phone.alerts).hasSize(1)
    }

    @Test
    fun `a snooze hides the prompt and brings it back once with a sound, and no follow-up comes after`() {
        val phone = Phone(listOf(metformin))
        phone.at("2026-03-10T08:00")

        phone.snooze("2026-03-10T08:00", now = "2026-03-10T08:01")
        val hidden = phone.at("2026-03-10T08:05")
        val back = phone.at("2026-03-10T08:11")
        val later = phone.at("2026-03-10T08:45")

        assertThat(hidden.prompts).isEmpty()
        assertThat(hidden.nextEventAt).isEqualTo(instant("2026-03-10T08:11"))
        assertThat(back.prompts.single().alert).isTrue()
        assertThat(later.prompts.single().alert).isFalse()
        assertThat(phone.alerts).hasSize(2)
    }

    @Test
    fun `a follow-up or a snooze held back until the next day says nothing of yesterday's dose`() {
        val once = plan(ScheduleRule.Daily, at("08:00"), medication = medication("once"))
        val followUp = Phone(listOf(once))
        val snoozed = Phone(listOf(once))
        followUp.at("2026-03-10T08:00")
        snoozed.at("2026-03-10T08:00")
        snoozed.snooze("2026-03-10T08:00", now = "2026-03-10T08:01")

        // The phone was off since, and starts an hour before today's dose.
        val plans = listOf(followUp, snoozed).map { it.at("2026-03-11T07:00") }

        plans.forEach { plan ->
            assertThat(plan.prompts).isEmpty()
            assertThat(plan.nextEventAt).isEqualTo(instant("2026-03-11T08:00"))
        }
        assertThat(followUp.alerts + snoozed.alerts).containsExactly("2026-03-10T08:00", "2026-03-10T08:00")
    }

    @Test
    fun `a follow-up held back sounds while the dose is still worth it, and after a late first alert it has its half hour`() {
        val heldBack = Phone(listOf(metformin))
        heldBack.at("2026-03-10T08:00")
        val lateFirst = Phone(listOf(metformin))
        lateFirst.at("2026-03-10T11:50")

        assertThat(heldBack.at("2026-03-10T11:59").prompts.single().alert).isTrue()
        assertThat(lateFirst.at("2026-03-10T12:20").prompts.single().alert).isTrue()
    }

    @Test
    fun `an alarm that fires late announces the dose as long as it is worth it, and records it when it is not`() {
        val late = Phone(listOf(metformin))
        val tooLate = Phone(listOf(metformin))

        val shown = late.at("2026-03-10T11:50")
        val silent = tooLate.at("2026-03-10T12:00")

        assertThat(shown.prompts.single().alert).isTrue()
        assertThat(silent.prompts).isEmpty()
        assertThat(tooLate.states.values.single()).isEqualTo(ReminderSlotState("met", "2026-03-10T08:00", instant("2026-03-10T08:00")))
        // Recorded once: the next look writes nothing more for it.
        assertThat(tooLate.at("2026-03-10T12:05").writes).isEmpty()
    }

    @Test
    fun `a dose taken every few hours stops being worth a prompt half way to the next one`() {
        val often = plan(ScheduleRule.Daily, at("08:00"), at("10:00"), at("12:00"))

        assertThat(Phone(listOf(often)).at("2026-03-10T08:59").prompts).hasSize(1)
        assertThat(Phone(listOf(often)).at("2026-03-10T09:00").prompts).isEmpty()
    }

    @Test
    fun `after a night with the phone off the latest dose is announced and the earlier ones are recorded as never announced`() {
        val phone = Phone(listOf(metformin), since = "2026-03-09T00:00")
        phone.at("2026-03-09T07:00")

        val morning = phone.at("2026-03-10T08:10")

        assertThat(morning.prompts.single().slot.key).isEqualTo("2026-03-10T08:00")
        assertThat(phone.states.values.filter { it.notifiedAt == null }.map { it.slot })
            .containsExactly("2026-03-09T08:00", "2026-03-09T20:00")
        assertThat(phone.alerts).containsExactly("2026-03-10T08:00")
        assertThat(MedicationReminderPlanner.lateOrMissed(phone.states.values.toList())).isEqualTo(phone.states.size - 1)
    }

    @Test
    fun `an earlier dose gives way when the next one comes due, so a medication never has two prompts`() {
        val phone = Phone(listOf(metformin))
        phone.at("2026-03-10T08:00")
        phone.snooze("2026-03-10T08:00", now = "2026-03-10T19:55")

        val evening = phone.at("2026-03-10T20:06")

        assertThat(evening.prompts.map { it.slot.key }).containsExactly("2026-03-10T20:00")
    }

    @Test
    fun `flying west does not announce as new a dose already announced, and reminds once when its time comes round again`() {
        val newYork = ZoneId.of("America/New_York")
        val phone = Phone(listOf(metformin), since = "2026-03-10T06:00")
        phone.at("2026-03-10T08:00")

        // 09:00 in Madrid is 04:00 in New York, where 08:00 is still ahead on the clock.
        phone.zone = newYork
        val landed = phone.at(instant("2026-03-10T09:00"))
        val again = phone.at(instant("2026-03-10T08:00", newYork))
        val later = phone.at(instant("2026-03-10T08:20", newYork))

        assertThat(landed.prompts).isEmpty()
        assertThat(landed.nextEventAt).isEqualTo(instant("2026-03-10T08:00", newYork))
        // The one dose, still not logged: its follow-up, not a second first announcement.
        assertThat(again.prompts.single().alert).isTrue()
        assertThat(later.prompts.single().alert).isFalse()
        assertThat(phone.states.getValue("met" to "2026-03-10T08:00").notifiedAt).isEqualTo(instant("2026-03-10T08:00"))
        assertThat(phone.states).hasSize(1)
        assertThat(phone.alerts).containsExactly("2026-03-10T08:00", "2026-03-10T08:00")
    }

    @Test
    fun `flying east over a dose time still announces the dose, late, or records it when it is too late`() {
        val newYork = ZoneId.of("America/New_York")
        val soon = Phone(listOf(metformin), zone = newYork, since = "2026-03-09T12:00")
        val late = Phone(listOf(metformin), zone = newYork, since = "2026-03-09T12:00")
        soon.at(instant("2026-03-10T04:00", newYork))
        late.at(instant("2026-03-10T04:00", newYork))

        // 04:30 in New York is 09:30 in Madrid: 08:00 passed on the clock without ever being now.
        soon.zone = madrid
        val announced = soon.at(instant("2026-03-10T04:30", newYork))
        // 07:30 in New York is 12:30 in Madrid, past the four hours a dose stays worth a prompt.
        late.zone = madrid
        val recorded = late.at(instant("2026-03-10T07:30", newYork))

        assertThat(announced.prompts.single().slot.key).isEqualTo("2026-03-10T08:00")
        assertThat(announced.prompts.single().alert).isTrue()
        assertThat(recorded.prompts).isEmpty()
        assertThat(late.states.getValue("met" to "2026-03-10T08:00").notifiedAt).isNull()
        assertThat(recorded.nextEventAt).isEqualTo(instant("2026-03-10T20:00"))
    }

    @Test
    fun `a dose that came due before reminders were turned on is neither prompted nor counted as missed`() {
        val phone = Phone(listOf(metformin), since = "2026-03-10T08:30")

        val plan = phone.at("2026-03-10T08:35")

        assertThat(plan.prompts).isEmpty()
        assertThat(plan.writes).isEmpty()
        assertThat(plan.nextEventAt).isEqualTo(instant("2026-03-10T20:00"))
    }

    @Test
    fun `a medication whose reminders are off is left out, and turned back on it watches from then`() {
        fun plan(plans: List<MedicationPlan>, now: String, muted: Set<String> = emptySet(), backOn: Map<String, Instant> = emptyMap()) =
            MedicationReminderPlanner.plan(plans, emptyList(), emptyList(), instant(now), madrid, instant("2026-03-10T00:00"), muted = muted, backOnSince = backOn)

        val mixed = plan(listOf(metformin, statin), "2026-03-10T08:00", muted = setOf("met"))
        val none = plan(listOf(metformin, statin), "2026-03-10T08:00", muted = setOf("met", "stat"))
        // Back on at 09:00: the 08:00 dose that came due while they were off is neither announced nor counted as missed.
        val back = plan(listOf(metformin), "2026-03-10T09:05", backOn = mapOf("met" to instant("2026-03-10T09:00")))

        assertThat(mixed.prompts.single().doses.map { it.medicationId }).containsExactly("stat")
        assertThat(none.prompts).isEmpty()
        assertThat(none.writes).isEmpty()
        assertThat(back.prompts).isEmpty()
        assertThat(back.writes).isEmpty()
        assertThat(back.nextEventAt).isEqualTo(instant("2026-03-10T20:00"))
    }

    @Test
    fun `a dose due before its medication was added is neither prompted nor counted as missed`() {
        val tuesday = day("2026-03-10")
        val added = MedicationPlan(
            medication("met", start = tuesday).copy(name = "Metformin"),
            listOf(firstSchedule(tuesday, ScheduleRule.Daily, listOf(at("08:00"), at("20:00")), now = java.time.LocalDateTime.parse("2026-03-10T09:00"))),
        )

        val plan = Phone(listOf(added)).at("2026-03-10T09:01")

        assertThat(plan.prompts).isEmpty()
        assertThat(plan.writes).isEmpty()
        assertThat(plan.nextEventAt).isEqualTo(instant("2026-03-10T20:00"))
    }

    @Test
    fun `a time the clock skips is announced when it is due, and the look before it wakes for it`() {
        val night = plan(ScheduleRule.Daily, at("02:30"))
        val phone = Phone(listOf(night), since = "2026-03-29T00:00")

        // Spain's clocks go from 02:00 to 03:00 on 2026-03-29. 02:30 is due at 03:30.
        val before = phone.at(instant("2026-03-29T03:10"))
        val due = phone.at(instant("2026-03-29T03:30"))

        assertThat(before.prompts).isEmpty()
        assertThat(before.nextEventAt).isEqualTo(instant("2026-03-29T03:30"))
        assertThat(due.prompts.single().slot.key).isEqualTo("2026-03-29T02:30")
    }

    @Test
    fun `a time the clock passes twice is announced the first time only`() {
        val night = plan(ScheduleRule.Daily, at("02:30"), medication = medication(start = day("2026-10-01")))
        val phone = Phone(listOf(night), since = "2026-10-25T00:00")

        phone.at(Instant.parse("2026-10-25T00:30:00Z"))
        val secondPass = phone.at(Instant.parse("2026-10-25T01:30:00Z"))

        assertThat(secondPass.prompts.single().alert).isTrue()
        // That sound is the follow-up of the one dose, an hour on. There is no second dose.
        assertThat(phone.states).hasSize(1)
        assertThat(phone.alerts.distinct()).containsExactly("2026-10-25T02:30")
    }

    @Test
    fun `a clock set back does not announce a dose as new, and a follow-up still comes`() {
        val phone = Phone(listOf(metformin))
        phone.at("2026-03-10T08:00")

        val setBack = phone.at("2026-03-10T07:50")
        val dueAgain = phone.at("2026-03-10T08:00")
        val followUp = phone.at("2026-03-10T08:31")

        assertThat(setBack.prompts).isEmpty()
        assertThat(dueAgain.prompts.single().alert).isFalse()
        assertThat(followUp.prompts.single().alert).isTrue()
        assertThat(phone.alerts).hasSize(2)
    }

    @Test
    fun `an archived, a deleted and an as-needed medication have no reminders`() {
        val archived = metformin.archived(java.time.LocalDateTime.parse("2026-03-09T12:00"), Instant.EPOCH)
        val deleted = statin.copy(medication = statin.medication.copy(deletedAt = Instant.EPOCH))
        val asNeeded = plan(ScheduleRule.AsNeeded, medication = medication("ibu"))

        val plan = Phone(listOf(archived, deleted, asNeeded)).at("2026-03-10T08:00")

        assertThat(plan.prompts).isEmpty()
        assertThat(plan.writes).isEmpty()
        assertThat(plan.nextEventAt).isNull()
    }

    @Test
    fun `the count of late reminders holds those announced more than a quarter of an hour late, and those never announced`() {
        val due = instant("2026-03-10T08:00")
        val states = listOf(
            ReminderSlotState("a", "s1", due, notifiedAt = due.plusSeconds(60)),
            ReminderSlotState("a", "s2", due, notifiedAt = due.plus(Duration.ofMinutes(15))),
            ReminderSlotState("a", "s3", due, notifiedAt = due.plus(Duration.ofMinutes(16))),
            ReminderSlotState("a", "s4", due),
        )

        assertThat(MedicationReminderPlanner.lateOrMissed(states)).isEqualTo(2)
    }

    @Test
    fun `whenever the alarms fire, no medication has two prompts, a dose makes a sound twice plus once a snooze, and the next look is ahead`() {
        val random = Random(410)
        val plans = listOf(
            metformin,
            statin,
            plan(ScheduleRule.EveryNDays(2, day("2026-03-01")), at("07:30"), at("13:00"), at("22:15"), medication = medication("c")),
            plan(ScheduleRule.Cyclic(3, 2, day("2026-03-01")), at("00:05"), at("23:55"), medication = medication("d")),
        )
        repeat(60) { round ->
            val phone = Phone(plans, since = "2026-03-08T06:00")
            var now = instant("2026-03-08T06:00")
            val alertsBySlot = mutableMapOf<String, Int>()
            val snoozesBySlot = mutableMapOf<String, Int>()
            repeat(150) {
                // Mostly the alarm comes as asked; sometimes minutes or hours late, and sometimes the user acts.
                val plan = phone.at(now)
                plan.prompts.filter { it.alert }.forEach { prompt -> prompt.doses.forEach { dose -> alertsBySlot.merge("${dose.medicationId} ${prompt.slot.key}", 1, Int::plus) } }
                val prompted = plan.prompts.flatMap { prompt -> prompt.doses.map { it.medicationId } }
                assertWithMessage("round $round at $now: two prompts").that(prompted).containsNoDuplicates()
                plan.nextEventAt?.let { assertWithMessage("round $round at $now: next look").that(it.isAfter(now)).isTrue() }
                when (random.nextInt(10)) {
                    0 -> plan.prompts.firstOrNull()?.let { prompt -> prompt.doses.forEach { phone.take(it.medicationId, prompt.slot.key) } }
                    1 -> plan.prompts.firstOrNull()?.let { prompt ->
                        MedicationReminderPlanner.snoozed(phone.states.values.filter { it.slot == prompt.slot.key }, now).forEach {
                            phone.states[it.medicationId to it.slot] = it
                            snoozesBySlot.merge("${it.medicationId} ${it.slot}", 1, Int::plus)
                        }
                    }
                }
                val wake = plan.nextEventAt ?: now.plus(Duration.ofHours(1))
                now = when (random.nextInt(6)) {
                    0 -> wake.plus(Duration.ofMinutes(random.nextLong(1, 600)))
                    1 -> wake.plusSeconds(random.nextLong(1, 900))
                    else -> wake
                }
            }
            // Once when due, once as a follow-up, and once each time a snooze the user asked for ends.
            alertsBySlot.forEach { (slot, count) -> assertWithMessage("round $round: $slot").that(count).isAtMost(2 + (snoozesBySlot[slot] ?: 0)) }
        }
    }
}
