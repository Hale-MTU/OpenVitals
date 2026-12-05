package tech.mmarca.openvitals.data.mirror.aggregate

import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.metadata.DataOrigin
import androidx.health.connect.client.units.Energy
import androidx.health.connect.client.units.Length
import androidx.health.connect.client.units.Mass
import androidx.health.connect.client.units.Power
import androidx.health.connect.client.units.Pressure
import androidx.health.connect.client.units.Temperature
import androidx.health.connect.client.units.Velocity
import androidx.health.connect.client.units.Volume
import tech.mmarca.openvitals.data.mirror.codec.BinaryReader
import tech.mmarca.openvitals.data.mirror.codec.BinaryWriter
import tech.mmarca.openvitals.data.mirror.codec.MirrorPayloadException
import tech.mmarca.openvitals.healthconnect.AggregateValues
import tech.mmarca.openvitals.healthconnect.HealthRecordInternals
import java.time.Duration

/** An aggregate's answer as the copy keeps it: values by metric key, and the apps behind them. */
internal class StoredAggregateValues(
    private val values: Map<String, Any>,
    override val dataOrigins: Set<DataOrigin>,
) : AggregateValues {
    @Suppress("UNCHECKED_CAST")
    override fun <T : Any> get(metric: AggregateMetric<T>): T? = values[HealthRecordInternals.metricKey(metric)] as T?

    companion object {
        /**
         * The values of [metrics] in [answer], or null when one of them is of a kind the copy does
         * not know how to keep: that answer is passed on and not kept.
         */
        fun capture(metrics: Set<AggregateMetric<*>>, answer: AggregateValues): StoredAggregateValues? {
            val values = HashMap<String, Any>()
            for (metric in metrics) {
                val value = answer[metric] ?: continue
                if (kindOf(value) == null) return null
                values[HealthRecordInternals.metricKey(metric)] = value
            }
            return StoredAggregateValues(values, answer.dataOrigins)
        }

        fun empty(): StoredAggregateValues = StoredAggregateValues(emptyMap(), emptySet())

        fun decode(blob: ByteArray, origins: String): StoredAggregateValues {
            val reader = BinaryReader(blob)
            val values = HashMap<String, Any>()
            repeat(reader.count()) {
                val key = reader.string()
                values[key] = readValue(reader)
            }
            val dataOrigins = origins.split('\n').filter { it.isNotEmpty() }.map(::DataOrigin).toSet()
            return StoredAggregateValues(values, dataOrigins)
        }

        private fun kindOf(value: Any): Int? = when (value) {
            is Long -> KindLong
            is Double -> KindDouble
            is Length -> KindLength
            is Energy -> KindEnergy
            is Volume -> KindVolume
            is Mass -> KindMass
            is Power -> KindPower
            is Velocity -> KindVelocity
            is Duration -> KindDuration
            is Pressure -> KindPressure
            is Temperature -> KindTemperature
            else -> null
        }

        private fun readValue(reader: BinaryReader): Any = when (val kind = reader.byte()) {
            KindLong -> reader.long()
            KindDouble -> reader.double()
            KindLength -> Length.meters(reader.double())
            KindEnergy -> Energy.calories(reader.double())
            KindVolume -> Volume.liters(reader.double())
            KindMass -> Mass.grams(reader.double())
            KindPower -> Power.watts(reader.double())
            KindVelocity -> Velocity.metersPerSecond(reader.double())
            KindDuration -> {
                val seconds = reader.long()
                Duration.ofSeconds(seconds, reader.long())
            }
            KindPressure -> Pressure.millimetersOfMercury(reader.double())
            KindTemperature -> Temperature.celsius(reader.double())
            else -> throw MirrorPayloadException("aggregate value kind $kind")
        }

        private fun BinaryWriter.value(value: Any) {
            byte(checkNotNull(kindOf(value)))
            when (value) {
                is Long -> long(value)
                is Double -> double(value)
                is Length -> double(value.inMeters)
                is Energy -> double(value.inCalories)
                is Volume -> double(value.inLiters)
                is Mass -> double(value.inGrams)
                is Power -> double(value.inWatts)
                is Velocity -> double(value.inMetersPerSecond)
                is Duration -> {
                    long(value.seconds)
                    long(value.nano.toLong())
                }
                is Pressure -> double(value.inMillimetersOfMercury)
                is Temperature -> double(value.inCelsius)
            }
        }

        // Stored. A number is never reused.
        private const val KindLong = 0
        private const val KindDouble = 1
        private const val KindLength = 2
        private const val KindEnergy = 3
        private const val KindVolume = 4
        private const val KindMass = 5
        private const val KindPower = 6
        private const val KindVelocity = 7
        private const val KindDuration = 8
        private const val KindPressure = 9
        private const val KindTemperature = 10

        internal fun StoredAggregateValues.encode(): ByteArray = BinaryWriter().apply {
            count(values.size)
            for ((key, value) in values.toSortedMap()) {
                string(key)
                value(value)
            }
        }.toByteArray()
    }

    fun originsText(): String = dataOrigins.map { it.packageName }.sorted().joinToString("\n")
}
