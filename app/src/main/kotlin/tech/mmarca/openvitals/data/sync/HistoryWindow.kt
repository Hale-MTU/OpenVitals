package tech.mmarca.openvitals.data.sync

import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.Record
import java.time.LocalDate
import java.time.ZoneId
import kotlin.reflect.KClass

/** How far back the derived writers (step distance, BMR estimate) reach and purge. */
internal const val HistoryLookbackDays = 730L

internal fun LocalDate.dayStart(): java.time.Instant =
    atStartOfDay(ZoneId.systemDefault()).toInstant()

internal fun LocalDate.dayEndExclusive(): java.time.Instant =
    plusDays(1).atStartOfDay(ZoneId.systemDefault()).toInstant()

internal fun readPermission(recordType: KClass<out Record>): String =
    HealthPermission.getReadPermission(recordType)
