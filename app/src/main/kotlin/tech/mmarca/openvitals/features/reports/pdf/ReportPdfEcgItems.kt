package tech.mmarca.openvitals.features.reports.pdf

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import java.time.Instant
import tech.mmarca.openvitals.domain.model.ReportEcgRecording
import tech.mmarca.openvitals.domain.model.ReportEcgSection

/** The ECG section's strings, resolved before the writer runs. */
data class ReportPdfEcgLabels(
    val title: String,
    /** Says what the strips are and are not: one lead from a watch, a description, no finding. */
    val scope: String,
    val none: String,
    /** A recording's line: its time, heart rate and rhythm in words. */
    val heading: (Instant, Int?, String?) -> String,
)

/**
 * ECG paper: 25 mm a second on a 1 mm grid with a bold line every 5 mm. A PDF point is 1/72 inch,
 * so a printout at 100 % measures true in time. The height is relative, not a voltage: the trace
 * comes flattened with a typical beat at 1.2 of its units, drawn 10 mm to the unit, and a recording
 * whose largest swing would leave its row is drawn smaller ([rowFit]).
 */
internal object EcgPaper {
    const val POINTS_PER_MM = 72f / 25.4f
    const val MM_PER_SECOND = 25f
    const val MM_PER_MILLIVOLT = 10f

    /** Six seconds a row: 150 mm, within the page's 182 mm. */
    const val SECONDS_PER_ROW = 6

    /** Three units a row, the baseline at its middle: 30 mm. */
    const val MILLIVOLTS_PER_ROW = 3f

    const val ROW_WIDTH = SECONDS_PER_ROW * MM_PER_SECOND * POINTS_PER_MM
    const val ROW_HEIGHT = MILLIVOLTS_PER_ROW * MM_PER_MILLIVOLT * POINTS_PER_MM
    const val ROW_GAP = 4f
    const val LAST_ROW_GAP = 14f
}

/**
 * The ECG section: what the strips are, then each recording with its line and its trace in
 * rows of [EcgPaper.SECONDS_PER_ROW]. A recording's line stays with its first row.
 */
internal fun ecgItems(
    section: ReportEcgSection,
    labels: ReportPdfEcgLabels,
    titleItem: LayoutItem,
    notice: (String) -> LayoutItem,
    lineItem: (String) -> LayoutItem,
): List<LayoutItem> {
    val items = mutableListOf(titleItem, notice(labels.scope))
    if (section.recordings.isEmpty()) {
        items += lineItem(labels.none)
        return items
    }
    for (recording in section.recordings) {
        items += lineItem(labels.heading(recording.start, recording.bpm, recording.rhythm)).copy(keepWithNext = true)
        val perRow = EcgPaper.SECONDS_PER_ROW * recording.sampleRateHz
        val rows = (recording.microvolts.size + perRow - 1) / perRow
        val fit = recording.rowFit()
        for (row in 0 until rows) {
            val gap = if (row == rows - 1) EcgPaper.LAST_ROW_GAP else EcgPaper.ROW_GAP
            items += LayoutItem(ReportBlock.EcgStrip(recording, row * perRow, perRow, fit), EcgPaper.ROW_HEIGHT + gap)
        }
    }
    return items
}

/**
 * The share of its height a recording is drawn at, so its largest swing, an extra beat taller
 * than the rest among them, stays inside the row instead of being cut flat at the edge. The
 * whole recording shares it, so its beats keep their sizes to each other. 1 when it fits.
 */
internal fun ReportEcgRecording.rowFit(): Float {
    var largest = 0
    for (v in microvolts) {
        if (v != ReportEcgRecording.MISSING_SAMPLE) largest = maxOf(largest, kotlin.math.abs(v.toInt()))
    }
    // Half a row from the baseline, less a little for the stroke's width.
    val room = EcgPaper.MILLIVOLTS_PER_ROW / 2 * 1_000f * ROW_FILL
    return if (largest > room) room / largest else 1f
}

private const val ROW_FILL = 0.95f

/** The paper's and the trace's ink; an object, so the paints are made when a strip is first drawn. */
private object EcgInk {
    val gridMinor = Paint().apply {
        color = Color.rgb(0xF4, 0xC7, 0xC3)
        strokeWidth = 0.3f
    }
    val gridMajor = Paint(gridMinor).apply {
        color = Color.rgb(0xE5, 0x8E, 0x86)
        strokeWidth = 0.7f
    }
    val trace = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(0x1A, 0x1A, 0x1A)
        strokeWidth = 0.8f
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
    }
}

/** One row of a trace on its paper, its top left at ([x], [y]). A missing sample leaves a gap. */
internal fun drawEcgStrip(canvas: Canvas, block: ReportBlock.EcgStrip, x: Float, y: Float) {
    val mm = EcgPaper.POINTS_PER_MM
    val columns = (EcgPaper.SECONDS_PER_ROW * EcgPaper.MM_PER_SECOND).toInt()
    val lines = (EcgPaper.MILLIVOLTS_PER_ROW * EcgPaper.MM_PER_MILLIVOLT).toInt()
    for (i in 0..columns) {
        canvas.drawLine(x + i * mm, y, x + i * mm, y + EcgPaper.ROW_HEIGHT, if (i % 5 == 0) EcgInk.gridMajor else EcgInk.gridMinor)
    }
    for (j in 0..lines) {
        // Bold lines every 5 mm, counted from the baseline at the middle.
        val major = (j - lines / 2) % 5 == 0
        canvas.drawLine(x, y + j * mm, x + EcgPaper.ROW_WIDTH, y + j * mm, if (major) EcgInk.gridMajor else EcgInk.gridMinor)
    }
    val samples = block.recording.microvolts
    val rate = block.recording.sampleRateHz
    val pointsPerSample = EcgPaper.MM_PER_SECOND * mm / rate
    val pointsPerMicrovolt = EcgPaper.MM_PER_MILLIVOLT * mm / 1_000f * block.fit
    val baseline = y + EcgPaper.ROW_HEIGHT / 2
    val path = Path()
    var drawing = false
    for (i in block.from until minOf(block.from + block.count, samples.size)) {
        val v = samples[i]
        if (v == ReportEcgRecording.MISSING_SAMPLE) {
            drawing = false
            continue
        }
        val px = x + (i - block.from) * pointsPerSample
        val py = (baseline - v * pointsPerMicrovolt).coerceIn(y, y + EcgPaper.ROW_HEIGHT)
        if (drawing) path.lineTo(px, py) else path.moveTo(px, py)
        drawing = true
    }
    canvas.drawPath(path, EcgInk.trace)
}
