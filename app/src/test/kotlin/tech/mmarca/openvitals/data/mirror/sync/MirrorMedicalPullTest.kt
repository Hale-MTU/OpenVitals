package tech.mmarca.openvitals.data.mirror.sync

import android.util.Log
import com.google.common.truth.Truth.assertThat
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import tech.mmarca.openvitals.data.mirror.openMirrorTestDatabase
import tech.mmarca.openvitals.data.mirror.read.MirrorMedicalRecordsClient
import tech.mmarca.openvitals.domain.model.MedicalCategory
import tech.mmarca.openvitals.healthconnect.FakeMedicalRecordsClient
import tech.mmarca.openvitals.healthconnect.HealthConnectDiagnostics
import tech.mmarca.openvitals.healthconnect.HealthConnectRateLimitBackoff
import tech.mmarca.openvitals.healthconnect.HealthConnectReaderSupport
import tech.mmarca.openvitals.healthconnect.MedicalRecordsClient

class MirrorMedicalPullTest {

    private val database = openMirrorTestDatabase()
    private val access = MirrorTestAccess()
    private val source = FakeMedicalRecordsClient(packageName = access.ownPackage)
    private val support = HealthConnectReaderSupport(
        clientProvider = { error("no record reads here") },
        diagnostics = mockk<HealthConnectDiagnostics> { every { summary() } returns "test" },
        rateLimitMessage = { "rate limited" },
        pacingGapMillis = 0L,
    )
    private val pull = MirrorMedicalPull(database, support, source, access)
    private val mirror = MirrorMedicalRecordsClient(source, database) { pull.isCovered() }

    private val vaccine = """{"resourceType":"Immunization","id":"i1","status":"completed","vaccineCode":{"text":"Tetanus"},""" +
        """"patient":{"reference":"Patient/p1"},"occurrenceDateTime":"2021-05-01"}"""
    private val allergy = """{"resourceType":"AllergyIntolerance","id":"a1","code":{"text":"Penicillin"},"patient":{"reference":"Patient/p1"}}"""
    private val patient = """{"resourceType":"Patient","id":"p1","name":[{"given":["Ana"],"family":"Silva"}],"birthDate":"1990-04-02"}"""

    @Before
    fun setUp() {
        HealthConnectRateLimitBackoff.resetForTest()
        mockkStatic(Log::class)
        every { Log.d(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>()) } returns 0
        every { Log.w(any(), any<String>(), any()) } returns 0
        every { Log.e(any(), any<String>(), any()) } returns 0
    }

    @After
    fun tearDown() {
        database.close()
        unmockkStatic(Log::class)
    }

    private suspend fun everything(client: MedicalRecordsClient, category: MedicalCategory) =
        buildList {
            var token: String? = null
            do {
                val page = client.readPage(category, emptySet(), 1, token)
                addAll(page.records)
                token = page.nextPageToken
            } while (token != null)
        }

    private suspend fun assertSameAsSource() {
        assertThat(mirror.dataSources(emptyList())).containsExactlyElementsIn(source.dataSources(emptyList()))
        for (category in MedicalCategory.entries) {
            assertThat(everything(mirror, category)).containsExactlyElementsIn(everything(source, category))
        }
    }

    @Test
    fun `before the first pull reads go to Health Connect, after it they come from the copy`() = runTest {
        val clinic = source.createDataSource("https://clinic.example/fhir", "Clinic", "4.0.1")
        source.upsert(clinic.id, "4.0.1", listOf(patient, vaccine, allergy))

        assertThat(pull.isCovered()).isFalse()
        assertThat(everything(mirror, MedicalCategory.VACCINES)).hasSize(1)

        pull.pull()
        source.calls.clear()

        assertSameAsSource()
        val calls = source.calls.toList()
        assertThat(calls.filter { it != "dataSources" && it != "readPage" }).isEmpty()
    }

    @Test
    fun `a page of the copy says how many follow`() = runTest {
        val clinic = source.createDataSource("https://clinic.example/fhir", "Clinic", "4.0.1")
        source.upsert(clinic.id, "4.0.1", listOf(vaccine, vaccine.replace("\"i1\"", "\"i2\""), vaccine.replace("\"i1\"", "\"i3\"")))
        pull.pull()

        val first = mirror.readPage(MedicalCategory.VACCINES, emptySet(), 2, null)

        assertThat(first.records).hasSize(2)
        assertThat(first.remainingCount).isEqualTo(1)
        assertThat(mirror.readPage(MedicalCategory.VACCINES, emptySet(), 2, first.nextPageToken).records).hasSize(1)
    }

    @Test
    fun `a write through the copy reaches Health Connect and the copy at once`() = runTest {
        val clinic = mirror.createDataSource("https://clinic.example/fhir", "Clinic", "4.0.1")
        pull.pull()

        mirror.upsert(clinic.id, "4.0.1", listOf(vaccine))
        assertSameAsSource()

        val ref = everything(mirror, MedicalCategory.VACCINES).single().ref
        mirror.delete(listOf(ref))
        assertSameAsSource()

        mirror.deleteDataSource(clinic.id)
        assertSameAsSource()
    }

    @Test
    fun `a source deleted in Health Connect leaves the copy with its records`() = runTest {
        val clinic = source.createDataSource("https://clinic.example/fhir", "Clinic", "4.0.1")
        source.upsert(clinic.id, "4.0.1", listOf(vaccine))
        pull.pull()

        source.deleteDataSource(clinic.id)
        pull.pull()

        assertSameAsSource()
        assertThat(everything(mirror, MedicalCategory.VACCINES)).isEmpty()
    }

    @Test
    fun `without the write grant only the categories the app may read are copied`() = runTest {
        val own = source.createDataSource("https://clinic.example/fhir", "Clinic", "4.0.1")
        source.upsert(own.id, "4.0.1", listOf(vaccine, allergy))

        pull.pull()
        assertThat(everything(mirror, MedicalCategory.VACCINES)).hasSize(1)

        // The write grant reads the app's own records in every category; without it, the read grants decide.
        access.medicalWrite = false
        access.medicalReadable = setOf(MedicalCategory.ALLERGIES)
        pull.pull()

        assertThat(everything(mirror, MedicalCategory.VACCINES)).isEmpty()
        assertThat(everything(mirror, MedicalCategory.ALLERGIES)).hasSize(1)
    }

    @Test
    fun `medical records gone from this Health Connect leave the copy`() = runTest {
        val clinic = source.createDataSource("https://clinic.example/fhir", "Clinic", "4.0.1")
        source.upsert(clinic.id, "4.0.1", listOf(vaccine))
        pull.pull()

        access.medical = false
        pull.pull()

        assertThat(pull.isCovered()).isFalse()
        assertThat(database.medicalDao().sources()).isEmpty()
    }

    @Test
    fun `without any medical grant nothing is asked, and reads go to Health Connect for its refusal`() = runTest {
        access.medicalReadable = emptySet()
        access.medicalWrite = false
        source.calls.clear()

        pull.pull()

        assertThat(source.calls).isEmpty()
        assertThat(pull.isCovered()).isFalse()
    }
}
