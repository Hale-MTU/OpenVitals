package tech.mmarca.openvitals.features.reports.pdf

import com.google.common.truth.Truth.assertThat
import java.time.LocalDate
import org.junit.Test
import tech.mmarca.openvitals.domain.medication.PeriodCounts
import tech.mmarca.openvitals.domain.model.ReportMedicationRow
import tech.mmarca.openvitals.domain.model.ReportMedicationSection
import tech.mmarca.openvitals.features.medications.MedicationTestData.plan

/** The medications section's layout: a table of those in use, a table of those ended, or one line for none. */
class ReportPdfMedicationItemsTest {
    private val labels = ReportPdfMedicationLabels(
        title = "Medications",
        scope = "Scope",
        none = "None in this range",
        inUse = "Your medications",
        ended = "Archived",
        schedule = "Schedule",
        until = "Taking until",
        taken = "Taken",
        skipped = "Skipped",
        notLogged = "Not logged",
        name = { it.medication.name },
        scheduleWords = { "words for ${it.medication.id}" },
        date = { "on $it" },
    )

    private fun items(section: ReportMedicationSection) = medicationItems(
        section = section,
        labels = labels,
        titleItem = LayoutItem(ReportBlock.MetricTitle(labels.title), 10f),
        notice = { LayoutItem(ReportBlock.Notice(it), 10f) },
        headerHeight = 8f,
        rowHeight = 8f,
    ).map { it.block }

    private val metformin = ReportMedicationRow(plan("met", "Metformin"), lastDay = null, counts = PeriodCounts(taken = 5, skipped = 1, notLogged = 2))
    private val amoxicillin = ReportMedicationRow(plan("amo", "Amoxicillin"), lastDay = LocalDate.of(2026, 3, 9), counts = PeriodCounts(taken = 14))

    @Test
    fun `a medication in use shows how it is taken, and one ended its last day, each with its three counts`() {
        val blocks = items(ReportMedicationSection(inUse = listOf(metformin), ended = listOf(amoxicillin)))

        assertThat(blocks.take(2)).containsExactly(ReportBlock.MetricTitle("Medications"), ReportBlock.Notice("Scope")).inOrder()
        assertThat(blocks.filterIsInstance<ReportBlock.TableHeader>().map { it.cells }).containsExactly(
            listOf("Your medications", "Schedule", "Taken", "Skipped", "Not logged"),
            listOf("Archived", "Taking until", "Taken", "Skipped", "Not logged"),
        ).inOrder()
        assertThat(blocks.filterIsInstance<ReportBlock.TableRow>().map { it.cells }).containsExactly(
            listOf("Metformin", "words for met", "5", "1", "2"),
            listOf("Amoxicillin", "on 2026-03-09", "14", "0", "0"),
        ).inOrder()
    }

    @Test
    fun `with none ended there is one table, and a schedule that has no words is a dash`() {
        val blocks = items(ReportMedicationSection(inUse = listOf(metformin), ended = emptyList()))
        val wordless = medicationItems(
            ReportMedicationSection(listOf(metformin), emptyList()),
            labels.copy(scheduleWords = { "" }),
            LayoutItem(ReportBlock.MetricTitle("t"), 10f),
            { LayoutItem(ReportBlock.Notice(it), 10f) },
            8f,
            8f,
        ).map { it.block }

        assertThat(blocks.filterIsInstance<ReportBlock.TableHeader>()).hasSize(1)
        assertThat(wordless.filterIsInstance<ReportBlock.TableRow>().single().cells[1]).isEqualTo("–")
    }

    @Test
    fun `a range with no medication says so in one line`() {
        val blocks = items(ReportMedicationSection(emptyList(), emptyList()))

        assertThat(blocks).containsExactly(ReportBlock.MetricTitle("Medications"), ReportBlock.Notice("Scope"), ReportBlock.StatusLine("None in this range")).inOrder()
    }
}
