package tech.mmarca.openvitals.features.reports.pdf

import com.google.common.truth.Truth.assertThat
import java.time.Instant
import org.junit.Test
import tech.mmarca.openvitals.domain.model.ReportEcgRecording
import tech.mmarca.openvitals.domain.model.ReportEcgSection

/** The ECG section's layout: what the strips are, then each recording's line and its six-second rows. */
class ReportPdfEcgItemsTest {
    private val labels = ReportPdfEcgLabels(
        title = "ECG",
        scope = "Scope",
        none = "None",
        heading = { start, bpm, rhythm -> "$start $bpm $rhythm" },
    )

    private fun items(section: ReportEcgSection) = ecgItems(
        section = section,
        labels = labels,
        titleItem = LayoutItem(ReportBlock.MetricTitle(labels.title), 10f),
        notice = { LayoutItem(ReportBlock.Notice(it), 10f) },
        lineItem = { LayoutItem(ReportBlock.StatusLine(it), 10f) },
    )

    @Test
    fun `half a minute at 500 Hz is five rows, its line kept with the first`() {
        val recording = ReportEcgRecording(Instant.ofEpochSecond(100), 500, ShortArray(15_000), 62, "REGULAR")

        val items = items(ReportEcgSection(listOf(recording)))

        assertThat(items.map { it.block }.take(3)).containsExactly(
            ReportBlock.MetricTitle("ECG"),
            ReportBlock.Notice("Scope"),
            ReportBlock.StatusLine("1970-01-01T00:01:40Z 62 REGULAR"),
        ).inOrder()
        assertThat(items[2].keepWithNext).isTrue()
        val strips = items.drop(3).map { it.block as ReportBlock.EcgStrip }
        assertThat(strips.map { it.from }).containsExactly(0, 3_000, 6_000, 9_000, 12_000).inOrder()
        assertThat(strips.all { it.count == 3_000 }).isTrue()
    }

    @Test
    fun `a row is 150 mm by 30 mm`() {
        assertThat(EcgPaper.ROW_WIDTH / EcgPaper.POINTS_PER_MM).isWithin(0.01f).of(150f)
        assertThat(EcgPaper.ROW_HEIGHT / EcgPaper.POINTS_PER_MM).isWithin(0.01f).of(30f)
        assertThat(EcgPaper.ROW_WIDTH).isAtMost(PdfPageMetrics.ContentWidth)
    }

    @Test
    fun `a recording whose largest swing leaves its row is drawn smaller, all of it alike`() {
        val tall = ReportEcgRecording(Instant.ofEpochSecond(100), 500, ShortArray(3_000) { if (it == 250) 2_850 else if (it == 7) Short.MIN_VALUE else 0 }, 62, null)
        val fits = tall.copy(microvolts = ShortArray(3_000) { if (it == 250) 1_200 else 0 })

        assertThat(tall.rowFit()).isWithin(0.001f).of(0.5f)
        assertThat(fits.rowFit()).isEqualTo(1f)
        val strips = items(ReportEcgSection(listOf(tall))).mapNotNull { it.block as? ReportBlock.EcgStrip }
        assertThat(strips.map { it.fit }.distinct()).containsExactly(tall.rowFit())
    }

    @Test
    fun `no recording is one line`() {
        assertThat(items(ReportEcgSection(emptyList())).map { it.block }.last()).isEqualTo(ReportBlock.StatusLine("None"))
    }
}
