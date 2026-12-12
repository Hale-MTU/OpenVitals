package tech.mmarca.openvitals.features.reports.pdf

import tech.mmarca.openvitals.domain.model.ReportBloodPressureDetail
import tech.mmarca.openvitals.domain.model.ReportMetric
import tech.mmarca.openvitals.domain.model.ReportMetricSummary
import tech.mmarca.openvitals.domain.preferences.BloodPressureTimeFilter

private const val EmptyCell = "\u2013"

/** Blood pressure's morning and evening strings, resolved before the writer runs. */
data class ReportPdfBpTimeLabels(
    /** The window table's first column, e.g. "Morning and evening". */
    val windowsHeader: String,
    /** Each window's name with its hours, e.g. "Morning (04:00 – 12:00)". */
    val windows: Map<BloodPressureTimeFilter, String>,
    val pulse: String,
    /** Which readings the section keeps, when not all of them. */
    val filterLine: String? = null,
)

/**
 * The blood-pressure section past the chart: per-component stats, time-of-day averages, every
 * reading. Lives outside the writer, which is at its size ceiling.
 */
internal fun bloodPressureItems(
    detail: ReportBloodPressureDetail,
    labels: ReportPdfLabels,
    values: ReportValueFormatter,
    statsHeight: Float,
    headerHeight: Float,
    rowHeight: Float,
    noteHeight: Float,
): List<LayoutItem> {
    val metric = ReportMetric.BLOOD_PRESSURE
    val items = mutableListOf<LayoutItem>()
    labels.bpTime?.filterLine?.let { line ->
        items += LayoutItem(block = ReportBlock.StatusLine(line), height = noteHeight, keepWithNext = true)
    }

    fun componentRow(title: String, summary: ReportMetricSummary) =
        LayoutItem(
            block = ReportBlock.StatsRow(
                cells = listOf(
                    ReportBlock.StatsRow.StatCell(labels.statAverage, values.value(metric, summary.average)),
                    ReportBlock.StatsRow.StatCell(labels.statMin, values.value(metric, summary.min)),
                    ReportBlock.StatsRow.StatCell(labels.statMax, values.value(metric, summary.max)),
                    ReportBlock.StatsRow.StatCell(labels.statDays, summary.daysWithData.toString()),
                ),
                title = title,
            ),
            height = statsHeight,
            keepWithNext = true,
        )
    items += componentRow(labels.bpSystolic, detail.systolic)
    items += componentRow(labels.bpDiastolic, detail.diastolic)
    labels.bpTime?.let { items += bloodPressureWindowItems(detail, it, labels, values, headerHeight, rowHeight) }

    val slotColumns = listOf(0.4f, 0.35f, 0.25f)
    items += LayoutItem(
        block = ReportBlock.TableHeader(
            cells = listOf(labels.bpTimeOfDay, labels.statAverage, labels.bpReadings),
            continued = false,
            columnFractions = slotColumns,
        ),
        height = headerHeight,
        keepWithNext = true,
    )
    detail.slotAverages.forEachIndexed { index, slot ->
        val name = slot.context?.let { labels.bpContexts[it] } ?: labels.bpAllReadings
        items += LayoutItem(
            block = ReportBlock.TableRow(
                cells = listOf(
                    name,
                    values.bloodPressure(slot.systolic, slot.diastolic),
                    slot.readings.toString(),
                ),
                striped = index % 2 == 1,
                columnFractions = slotColumns,
            ),
            height = rowHeight + if (index == detail.slotAverages.size - 1) 10f else 0f,
        )
    }

    // A pulse column only when some reading was saved with one.
    val pulseLabel = labels.bpTime?.pulse?.takeIf { detail.readings.any { it.pulseBpm != null } }
    val readingColumns = if (pulseLabel != null) {
        listOf(0.27f, 0.17f, 0.1f, 0.24f, 0.22f)
    } else {
        listOf(0.32f, 0.19f, 0.25f, 0.24f)
    }
    val readingsHeader = listOfNotNull(
        labels.bpDateTime,
        labels.tableValue,
        pulseLabel,
        labels.bpTimeOfDay,
        labels.bpPosition,
    )
    val continuation = LayoutItem(
        block = ReportBlock.TableHeader(readingsHeader, continued = true, columnFractions = readingColumns),
        height = headerHeight,
    )
    items += LayoutItem(
        block = ReportBlock.TableHeader(readingsHeader, continued = false, columnFractions = readingColumns),
        height = headerHeight,
        keepWithNext = true,
    )
    detail.readings.forEachIndexed { index, reading ->
        val contextText = (labels.bpContexts[reading.context] ?: "") +
            if (reading.contextEstimated) " *" else ""
        val positionText = listOfNotNull(
            labels.bpPositions[reading.bodyPosition],
            labels.bpLocations[reading.measurementLocation],
        ).joinToString(" \u00b7 ").ifEmpty { EmptyCell }
        items += LayoutItem(
            block = ReportBlock.TableRow(
                cells = listOfNotNull(
                    values.readingTime(reading.time),
                    values.bloodPressure(reading.systolicMmHg.toDouble(), reading.diastolicMmHg.toDouble()),
                    pulseLabel?.let { reading.pulseBpm?.let { pulse -> values.pulse(pulse.toDouble()) } ?: EmptyCell },
                    contextText,
                    positionText,
                ),
                striped = index % 2 == 1,
                columnFractions = readingColumns,
            ),
            height = rowHeight + if (index == detail.readings.size - 1) 4f else 0f,
            continuationHeader = continuation,
        )
    }
    if (detail.readings.any { it.contextEstimated }) {
        items += LayoutItem(
            block = ReportBlock.StatusLine(labels.bpEstimatedNote),
            height = noteHeight,
        )
    }
    return items
}

/** Morning, evening and the two together: average, average pulse where one was saved, readings. */
private fun bloodPressureWindowItems(
    detail: ReportBloodPressureDetail,
    timeLabels: ReportPdfBpTimeLabels,
    labels: ReportPdfLabels,
    values: ReportValueFormatter,
    headerHeight: Float,
    rowHeight: Float,
): List<LayoutItem> {
    val withPulse = detail.windowAverages.any { it.pulseBpm != null }
    return table(
        header = listOfNotNull(
            timeLabels.windowsHeader,
            labels.statAverage,
            timeLabels.pulse.takeIf { withPulse },
            labels.bpReadings,
        ),
        columns = if (withPulse) listOf(0.4f, 0.25f, 0.15f, 0.2f) else listOf(0.4f, 0.35f, 0.25f),
        rows = detail.windowAverages.map { average ->
            listOfNotNull(
                timeLabels.windows[average.window].orEmpty(),
                values.bloodPressure(average.systolic, average.diastolic),
                if (withPulse) average.pulseBpm?.let { values.pulse(it) } ?: EmptyCell else null,
                average.readings.toString(),
            )
        },
        headerHeight = headerHeight,
        rowHeight = rowHeight,
    )
}

private fun ReportValueFormatter.pulse(bpm: Double): String = value(ReportMetric.AVG_HEART_RATE, bpm)
