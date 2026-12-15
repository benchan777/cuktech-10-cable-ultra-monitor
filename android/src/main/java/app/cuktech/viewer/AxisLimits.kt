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

// Shorten display strings only. Keep extra digits for unusually close ticks.
internal fun displayNumber(value: Double, step: Double = 0.0): String {
    if (!value.isFinite()) return "—"
    if (value == 0.0) return "0"
    val digits = if (step > 0) (ceil(log10(abs(value) / step)).toInt() + 2).coerceIn(6, 15) else 6
    val n = BigDecimal.valueOf(value).round(MathContext(digits)).stripTrailingZeros()
    return if (abs(value) < 1e-4 || abs(value) >= 1e6) {
        val exponent = n.precision() - n.scale() - 1
        n.movePointLeft(exponent).stripTrailingZeros().toPlainString() + "e" + exponent
    } else n.toPlainString()
}

internal fun Array<String>.limits(axis: TraceAxis): AxisLimits? {
    val m = axis.metric
    val index = m.column * 2
    fun parse(i: Int) = this[i].trim().replace(',', '.').toDoubleOrNull() ?: Double.NaN
    if (this[index].isBlank() && this[index + 1].isBlank()) return null
    val autoLow = this[index].isBlank()
    val autoHigh = this[index + 1].isBlank()
    val low = if (autoLow) axis.bottom else parse(index)
    val high = if (autoHigh) axis.top else parse(index + 1)
    val range = AxisLimits(low, high)
    if (range.valid() || (!autoLow && !autoHigh)) return range
    // Panning can put every sample beyond the pinned edge. Retain a usable span.
    val anchor = if (autoLow) high else low
    val width = max(axis.top - axis.bottom, max(.001, abs(anchor) * .05))
    return if (autoLow) AxisLimits(max(-1e20, high - width), high)
    else AxisLimits(low, min(1e20, low + width))
}

internal fun GraphData.withLimits(
    source: Bands,
    visible: IntRange,
    fields: Array<String>,
    mask: Int,
    divisions: Int,
): Bands {
    if (fields.all { it.isBlank() }) return source
    val outside = BooleanArray(visible.count())
    val items =
        source.items.map { band ->
            val limit = fields.limits(band.axis(mask, false, divisions))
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
