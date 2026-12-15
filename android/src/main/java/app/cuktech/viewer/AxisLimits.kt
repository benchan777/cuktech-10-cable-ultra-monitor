package app.cuktech.viewer

import java.math.BigDecimal
import java.math.MathContext
import kotlin.math.*

// Each pair belongs to a CSV column. Two empty strings mean automatic scaling.
internal fun automaticAxes() = Array(12) { "" }

internal fun axisNumber(value: Double): String =
    BigDecimal.valueOf(value).round(MathContext(14)).stripTrailingZeros().toPlainString()

internal data class AxisLimits(val low: Double, val high: Double) {
    fun valid() =
        low.isFinite() &&
            high.isFinite() &&
            max(abs(low), abs(high)) <= 1e20 &&
            high - low >= max(1e-12, max(abs(low), abs(high)) * 1e-12)

    fun resized(factor: Double): AxisLimits {
        val width = (high - low) * factor
        val left = (low + high - width) / 2
        val base = if (low >= 0) max(0.0, left) else left
        return AxisLimits(base, base + width)
    }
}

internal fun Array<String>.limits(m: Metric): AxisLimits? {
    val index = m.column * 2
    fun parse(i: Int) = this[i].trim().replace(',', '.').toDoubleOrNull() ?: Double.NaN
    if (this[index].isBlank() && this[index + 1].isBlank()) return null
    return AxisLimits(parse(index), parse(index + 1))
}

internal fun GraphData.withLimits(source: Bands, visible: IntRange, fields: Array<String>): Bands {
    if (source.items.none { fields.limits(it.metric) != null }) return source
    val outside = BooleanArray(visible.count())
    val items =
        source.items.map { band ->
            val limit = fields.limits(band.metric)
            val low = limit?.low ?: band.focus.low
            val high = limit?.high ?: band.focus.high
            var below = 0
            var above = 0
            if (band.low < low || band.high > high)
                for (i in visible) {
                    val v = rows[i].values[band.metric.column]
                    if (v < low) below++ else if (v > high) above++ else continue
                    outside[i - visible.first] = true
                }
            if (limit == null) band
            else band.copy(focus = GraphScale(low, high, below, above), fixed = true)
        }
    return Bands(items, outside.count { it })
}
