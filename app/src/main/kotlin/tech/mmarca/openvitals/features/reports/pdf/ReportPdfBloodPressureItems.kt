package tech.mmarca.openvitals.features.reports.pdf

import tech.mmarca.openvitals.domain.model.ReportBloodPressureDetail
import tech.mmarca.openvitals.domain.model.ReportMetric
import tech.mmarca.openvitals.domain.model.ReportMetricSummary

private const val EmptyCell = "\u2013"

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

    val readingColumns = listOf(0.32f, 0.19f, 0.25f, 0.24f)
    val readingsHeader = listOf(labels.bpDateTime, labels.tableValue, labels.bpTimeOfDay, labels.bpPosition)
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
                cells = listOf(
                    values.readingTime(reading.time),
                    values.bloodPressure(reading.systolicMmHg.toDouble(), reading.diastolicMmHg.toDouble()),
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
