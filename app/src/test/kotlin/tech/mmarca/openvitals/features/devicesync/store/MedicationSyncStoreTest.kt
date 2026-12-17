package tech.mmarca.openvitals.features.devicesync.store

import android.util.Log
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import tech.mmarca.openvitals.data.local.medication.FakeMedicationDao
import tech.mmarca.openvitals.data.repository.MedicationRepositoryImpl
import tech.mmarca.openvitals.domain.medication.DoseLog
import tech.mmarca.openvitals.domain.medication.DoseStatus
import tech.mmarca.openvitals.domain.medication.DoseTime
import tech.mmarca.openvitals.domain.medication.MedicationCoding
import tech.mmarca.openvitals.domain.medication.MedicationForm
import tech.mmarca.openvitals.domain.medication.MedicationOrigin
import tech.mmarca.openvitals.domain.medication.MedicationPlan
import tech.mmarca.openvitals.domain.medication.MedicationStrength
import tech.mmarca.openvitals.domain.medication.MedicationSupply
import tech.mmarca.openvitals.domain.medication.ScheduleRule
import tech.mmarca.openvitals.domain.medication.ScheduleVersion
import tech.mmarca.openvitals.domain.model.NutritionNutrient
import tech.mmarca.openvitals.features.devicesync.protocol.SYNC_NONCE_BYTES
import tech.mmarca.openvitals.features.devicesync.protocol.SyncItem
import tech.mmarca.openvitals.features.devicesync.protocol.SyncPipe
import tech.mmarca.openvitals.features.devicesync.protocol.SyncReport
import tech.mmarca.openvitals.features.devicesync.protocol.SyncRole
import tech.mmarca.openvitals.features.devicesync.protocol.SyncSession
import tech.mmarca.openvitals.features.devicesync.protocol.SyncSessionConfig
import tech.mmarca.openvitals.features.devicesync.protocol.SyncTypeSummary
import tech.mmarca.openvitals.features.medications.MedicationTestData.Created
import tech.mmarca.openvitals.features.medications.MedicationTestData.Now
import tech.mmarca.openvitals.features.medications.MedicationTestData.Today
import tech.mmarca.openvitals.features.medications.MedicationTestData.Zone
import tech.mmarca.openvitals.features.medications.MedicationTestData.at
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan
import tech.mmarca.openvitals.util.MainDispatcherRule

/** Medications and their dose log between two phones: the newer edit wins, and a deletion and an undo travel. */
class MedicationSyncStoreTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val phoneA by lazy { MedicationRepositoryImpl(FakeMedicationDao(), mainDispatcherRule.dispatcherProvider) }
    private val phoneB by lazy { MedicationRepositoryImpl(FakeMedicationDao(), mainDispatcherRule.dispatcherProvider) }
    private val metformin = plan("met", "Metformin")
    private val later: Instant = Created.plusSeconds(3600)

    private class Side(val report: SyncReport) {
        fun of(type: String): SyncTypeSummary = report.typeSummaries.firstOrNull { it.recordType == type } ?: SyncTypeSummary(type)
    }

    @Before
    fun setUp() {
        mockkStatic(Log::class)
        every { Log.w(any(), any<String>()) } returns 0
    }

    @After
    fun tearDown() {
        unmockkStatic(Log::class)
    }

    private fun store(repository: MedicationRepositoryImpl, firstDay: LocalDate = Today.minusDays(30)) =
        MedicationSyncStore(repository, firstDay.atStartOfDay(Zone).toInstant(), Now.toInstant(), Zone)

    private fun config(role: SyncRole) = SyncSessionConfig(
        role = role,
        confirmCode = { true },
        deviceName = role.name,
        supportedTypes = MedicationSyncTypes.all,
        nonce = ByteArray(SYNC_NONCE_BYTES) { if (role == SyncRole.HOST) 0x11 else 0x22 },
        handshakeTimeoutMillis = 5_000,
        confirmTimeoutMillis = 5_000,
        batchTimeoutMillis = 5_000,
        batchSize = 2,
    )

    /** One real session between the phones, over an in-memory link. */
    private suspend fun CoroutineScope.sync(firstDayB: LocalDate = Today.minusDays(30)): Pair<Side, Side> {
        val (pipeA, pipeB) = SyncPipe.create()
        val reports = awaitAll(
            async { SyncSession(transport = pipeA, store = store(phoneA), config = config(SyncRole.HOST)).run() },
            async { SyncSession(transport = pipeB, store = store(phoneB, firstDayB), config = config(SyncRole.GUEST)).run() },
        )
        assertThat(reports.map { it.completed }).containsExactly(true, true)
        return Side(reports[0]) to Side(reports[1])
    }

    private fun dose(slot: String, status: DoseStatus, updatedAt: Instant = Created, date: LocalDate = Today, medicationId: String = "met") =
        DoseLog(medicationId, slot, date, status, updatedAt, quantity = 1.0.takeIf { status == DoseStatus.TAKEN })

    @Test
    fun `a medication and its doses reach a phone that had none, and a second sync adds nothing`() = runTest {
        phoneA.save(metformin)
        phoneA.log(dose("2026-03-10T08:00", DoseStatus.TAKEN))

        val (_, first) = sync()
        val (_, second) = sync()

        assertThat(phoneB.plan("met")).isEqualTo(metformin)
        assertThat(phoneB.doses(Today, Today).map { it.slot to it.status }).containsExactly("2026-03-10T08:00" to DoseStatus.TAKEN)
        assertThat(first.of(MedicationSyncTypes.MEDICATION).imported).isEqualTo(1)
        assertThat(first.of(MedicationSyncTypes.DOSE).imported).isEqualTo(1)
        assertThat(second.of(MedicationSyncTypes.MEDICATION).let { it.imported to it.duplicateSkipped }).isEqualTo(0 to 1)
        assertThat(second.of(MedicationSyncTypes.DOSE).let { it.imported to it.duplicateSkipped }).isEqualTo(0 to 1)
    }

    @Test
    fun `the newer edit of a medication wins on both phones, and the older copy is neither added nor refused`() = runTest {
        phoneA.save(metformin)
        val renamed = metformin.copy(medication = metformin.medication.copy(name = "Metformin 850", updatedAt = later))
        phoneB.save(renamed)

        val (a, b) = sync()

        assertThat(phoneA.plan("met")).isEqualTo(renamed)
        assertThat(phoneB.plan("met")).isEqualTo(renamed)
        assertThat(a.of(MedicationSyncTypes.MEDICATION).imported).isEqualTo(1)
        assertThat(b.of(MedicationSyncTypes.MEDICATION).let { listOf(it.received, it.imported, it.duplicateSkipped, it.refused) }).containsExactly(1, 0, 0, 0).inOrder()
    }

    @Test
    fun `a deleted medication is deleted on the other phone too, with its doses, and does not come back`() = runTest {
        phoneA.save(metformin)
        phoneB.save(metformin)
        phoneB.log(dose("2026-03-10T08:00", DoseStatus.TAKEN))
        phoneA.delete("met", later)

        sync()
        sync()

        assertThat(phoneA.plans()).isEmpty()
        assertThat(phoneB.plans()).isEmpty()
        assertThat(phoneB.doses(Today, Today)).isEmpty()
        assertThat(phoneB.plansWithDeleted().single().medication.deletedAt).isEqualTo(later)
        // The mark says nothing of what it was.
        assertThat(phoneB.plansWithDeleted().single().medication.name).isEmpty()
    }

    @Test
    fun `a medication edited after it was deleted elsewhere comes back, since the newer edit wins`() = runTest {
        phoneA.save(metformin)
        phoneA.delete("met", later)
        val edited = metformin.copy(medication = metformin.medication.copy(note = "Still taking it", updatedAt = later.plusSeconds(60)))
        phoneB.save(edited)

        sync()

        assertThat(phoneA.plan("met")).isEqualTo(edited)
        assertThat(phoneB.plan("met")).isEqualTo(edited)
    }

    @Test
    fun `an undone dose travels as a log taken back, and an older word does not replace a newer one`() = runTest {
        phoneA.save(metformin)
        phoneB.save(metformin)
        phoneA.log(dose("2026-03-10T08:00", DoseStatus.TAKEN))
        phoneB.log(dose("2026-03-10T08:00", DoseStatus.CLEARED, updatedAt = later))

        sync()

        assertThat(phoneA.doses(Today, Today).single().status).isEqualTo(DoseStatus.CLEARED)
        assertThat(phoneB.doses(Today, Today).single().status).isEqualTo(DoseStatus.CLEARED)
    }

    @Test
    fun `a dose before the dates chosen is refused, and one of a medication deleted here is not written`() = runTest {
        phoneA.save(metformin)
        phoneA.save(plan("ator", "Atorvastatin"))
        phoneA.log(dose("2026-02-20T08:00", DoseStatus.TAKEN, date = LocalDate.of(2026, 2, 20)))
        phoneA.log(dose("2026-03-10T08:00", DoseStatus.TAKEN, medicationId = "ator"))
        phoneB.save(plan("ator", "Atorvastatin"))
        phoneB.delete("ator", later)

        val (_, b) = sync(firstDayB = Today.minusDays(7))

        assertThat(phoneB.doses(LocalDate.of(2026, 1, 1), Today)).isEmpty()
        assertThat(b.of(MedicationSyncTypes.DOSE).let { listOf(it.received, it.imported, it.refused) }).containsExactly(2, 0, 1).inOrder()
        assertThat(phoneA.plan("ator")).isNull()
    }

    @Test
    fun `the same edit is the same key on both phones, and another edit is another key`() = runTest {
        phoneA.save(metformin)
        phoneB.save(metformin)

        val keysA = store(phoneA).readKeys(MedicationSyncTypes.all.toSet()).toList()
        phoneB.save(metformin.copy(medication = metformin.medication.copy(updatedAt = later)))

        assertThat(keysA).containsExactly(medicationKey(metformin.medication))
        assertThat(store(phoneB).readKeys(MedicationSyncTypes.all.toSet()).toList()).containsNoneIn(keysA)
        assertThat(keysA.single()).startsWith("sync_")
    }

    @Test
    fun `a medication with every kind of schedule and a dose log read back as they were sent`() {
        val start = LocalDate.of(2026, 1, 1)
        fun version(month: Int, rule: ScheduleRule, vararg times: DoseTime, quantity: Double? = null) = ScheduleVersion(
            effectiveFrom = LocalDateTime.of(2026, month, 1, 0, 0),
            rule = rule,
            times = times.toList(),
            effectiveTo = LocalDateTime.of(2026, month + 1, 1, 0, 0),
            asNeededQuantity = quantity,
        )
        val full = MedicationPlan(
            metformin.medication.copy(
                nickname = "Met",
                form = MedicationForm.CAPSULE,
                strength = MedicationStrength(850.0, "mg"),
                activeIngredient = "Metformin hydrochloride",
                codings = listOf(MedicationCoding("http://www.whocc.no/atc", "A10BA02", "metformin"), MedicationCoding(null, "655292")),
                note = "With food",
                color = "teal",
                endDate = LocalDate.of(2026, 12, 31),
                archivedAt = later,
                origin = MedicationOrigin("https://clinic.example/fhir", "MedicationRequest", "rx-1"),
                nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025, NutritionNutrient.CALCIUM to 0.5),
                supply = MedicationSupply(28.0, later, remindAt = 7.0),
            ),
            listOf(
                version(1, ScheduleRule.Daily, at("08:00"), at("20:00", 2.0)),
                version(2, ScheduleRule.Weekdays(setOf(DayOfWeek.MONDAY, DayOfWeek.SUNDAY)), at("09:00", 0.5)),
                version(3, ScheduleRule.EveryNDays(3, start), at("09:00")),
                version(4, ScheduleRule.Cyclic(21, 7, start), at("09:00")),
                version(5, ScheduleRule.AsNeeded, quantity = 2.0),
            ),
        )
        val taken = DoseLog("met", "2026-03-10T08:00", Today, DoseStatus.TAKEN, later, quantity = 0.5, takenAt = later, zoneOffsetSeconds = 3600)

        assertThat(MedicationSyncCodec.decodePlan(MedicationSyncCodec.encode(full))).isEqualTo(full)
        assertThat(MedicationSyncCodec.decodeDose(MedicationSyncCodec.encode(taken))).isEqualTo(taken)
        assertThat(MedicationSyncCodec.decodeDose(MedicationSyncCodec.encode(dose("x-1", DoseStatus.CLEARED)))).isEqualTo(dose("x-1", DoseStatus.CLEARED))
    }

    @Test
    fun `a medication with a schedule this build cannot read is left alone whole, and so is what is not a medication`() = runTest {
        fun sent(change: (String) -> String) = change(MedicationSyncCodec.encode(plan("met", "Metformin", ScheduleRule.EveryNDays(3, Today), at("09:00"))).toString(Charsets.UTF_8))
            .toByteArray(Charsets.UTF_8)
        val unknownKind = sent { it.replace("EVERY_N_DAYS", "EVERY_FULL_MOON") }
        val noInterval = sent { it.replace("\"interval\":3", "\"interval\":0") }
        val noAmount = sent { it.replace("\"quantity\":1.0", "\"quantity\":0.0") }
        val unknownForm = sent { it.replace("TABLET", "LOZENGE") }
        val unknownStatus = MedicationSyncCodec.encode(dose("s", DoseStatus.TAKEN)).toString(Charsets.UTF_8).replace("TAKEN", "DOUBLED").toByteArray(Charsets.UTF_8)

        assertThat(listOf(unknownKind, noInterval, noAmount, "not json".toByteArray()).map(MedicationSyncCodec::decodePlan)).containsExactly(null, null, null, null)
        assertThat(MedicationSyncCodec.decodePlan(unknownForm)?.medication?.form).isEqualTo(MedicationForm.OTHER)
        assertThat(MedicationSyncCodec.decodeDose(unknownStatus)).isNull()
        // The store lets them through to the write, which skips them: nothing lands and nothing is said to have.
        val store = store(phoneB)
        val items = listOf(SyncItem("k1", MedicationSyncTypes.MEDICATION, unknownKind), SyncItem("k2", MedicationSyncTypes.DOSE, unknownStatus))
        assertThat(items.map(store::accepts)).containsExactly(true, true)
        assertThat(store.writeItems(items)).isEmpty()
        assertThat(phoneB.plansWithDeleted()).isEmpty()
        assertThat(store.accepts(SyncItem("k3", "StepsRecord", ByteArray(0)))).isFalse()
    }

    @Test
    fun `an edit from a build that knows no nutrients keeps what this phone holds, and one that does replaces it`() = runTest {
        val vitaminD = plan("d3", "Vitamin D3")
            .let { it.copy(medication = it.medication.copy(nutrients = mapOf(NutritionNutrient.VITAMIN_D to 0.000025))) }
        phoneB.save(vitaminD)
        fun edit(name: String, updatedAt: Instant, nutrients: Map<NutritionNutrient, Double>) =
            vitaminD.copy(medication = vitaminD.medication.copy(name = name, updatedAt = updatedAt, nutrients = nutrients))
        val fromOldBuild = MedicationSyncCodec.encode(edit("Vitamin D3 1000 IU", later, emptyMap())).toString(Charsets.UTF_8)
            .replace(""","nutrients":{}""", "")
            .toByteArray(Charsets.UTF_8)
        val fromNewBuild = MedicationSyncCodec.encode(edit("Vitamin D3 2000 IU", later.plusSeconds(60), mapOf(NutritionNutrient.VITAMIN_D to 0.00005)))

        store(phoneB).writeItems(listOf(SyncItem("k1", MedicationSyncTypes.MEDICATION, fromOldBuild)))
        val afterOld = phoneB.plan("d3")?.medication
        store(phoneB).writeItems(listOf(SyncItem("k2", MedicationSyncTypes.MEDICATION, fromNewBuild)))
        val afterNew = phoneB.plan("d3")?.medication

        assertThat(MedicationSyncCodec.carriesNutrients(fromOldBuild)).isFalse()
        assertThat(afterOld?.name to afterOld?.nutrients).isEqualTo("Vitamin D3 1000 IU" to mapOf(NutritionNutrient.VITAMIN_D to 0.000025))
        assertThat(afterNew?.name to afterNew?.nutrients).isEqualTo("Vitamin D3 2000 IU" to mapOf(NutritionNutrient.VITAMIN_D to 0.00005))
    }

    @Test
    fun `an edit from a build that counts no supply keeps the count here, and one that stopped counting ends it`() = runTest {
        val counted = metformin.copy(medication = metformin.medication.copy(supply = MedicationSupply(28.0, later, remindAt = 7.0)))
        phoneB.save(counted)
        fun edit(updatedAt: Instant) = MedicationSyncCodec.encode(counted.copy(medication = counted.medication.copy(updatedAt = updatedAt, supply = null)))
        val fromOldBuild = edit(later).toString(Charsets.UTF_8).replace(""","supply":{}""", "").toByteArray(Charsets.UTF_8)

        store(phoneB).writeItems(listOf(SyncItem("k1", MedicationSyncTypes.MEDICATION, fromOldBuild)))
        val afterOld = phoneB.plan("met")?.medication
        store(phoneB).writeItems(listOf(SyncItem("k2", MedicationSyncTypes.MEDICATION, edit(later.plusSeconds(60)))))
        val afterNew = phoneB.plan("met")?.medication

        assertThat(afterOld?.updatedAt to afterOld?.supply).isEqualTo(later to counted.medication.supply)
        assertThat(afterNew?.updatedAt to afterNew?.supply).isEqualTo(later.plusSeconds(60) to null)
    }
}
