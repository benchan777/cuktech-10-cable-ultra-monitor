package app.cuktech.viewer

import java.util.Locale
import kotlin.math.*

// Bits match the actual CSV columns, not the order of tiles on screen.
val tileOrder =
    listOf(
        Metric.VOLTAGE,
        Metric.CURRENT,
        Metric.POWER,
        Metric.ENERGY,
        Metric.CAPACITY,
        Metric.RESISTANCE,
    )
val Metric.bit
    get() = 1 shl column
const val DEFAULT_TRACES = 23
const val ALL_TRACES = 63

fun Int.shows(metric: Metric) = this and metric.bit != 0

fun toggleTrace(mask: Int, m: Metric) = (mask xor m.bit).takeIf { it != 0 } ?: mask

fun GraphData.section(left: Double, right: Double): Viewport {
    if (rows.size == 1) return full
    val span = (abs(right - left) * full.width).coerceIn(minSpan, full.width)
    val start =
        (full.start + min(left, right) * full.width).coerceIn(
            full.start,
            max(full.start, full.end - span),
        )
    val center = rows[nearest(start + span / 2)].ms.toDouble()
    return Viewport(
        start
            .coerceIn(center - span, center)
            .coerceIn(full.start, max(full.start, full.end - span)),
        span,
    )
}

data class Band(
    val metric: Metric,
    val low: Double,
    val high: Double,
    val focus: GraphScale,
    val fixed: Boolean = false,
)

class Bands(val items: List<Band>, val clipped: Int)

fun GraphData.bands(visible: IntRange, mask: Int): Bands {
    val outside = BooleanArray(visible.last - visible.first + 1)
    val scratch by lazy(LazyThreadSafetyMode.NONE) { DoubleArray(outside.size) }
    val bands =
        metrics
            .filter { mask.shows(it) }
            .map { m ->
                if (mask != ALL_TRACES && visible == rows.indices) {
                    val band = allBands.items.first { it.metric == m }
                    if (band.focus.outside > 0)
                        for (i in visible) {
                            val v = rows[i].values[m.column]
                            if (v < band.focus.low || v > band.focus.high) outside[i] = true
                        }
                    return@map band
                }
                // Reuse one buffer across traces. Partitioning preserves the extrema
                // at the ends, but clipping must use the original sample order.
                val values = scratch
                var n = 0
                for (i in visible) {
                    val x = rows[i].values[m.column]
                    if (x.isFinite()) values[n++] = x
                }
                if (n == 0) return@map Band(m, 0.0, 1.0, GraphScale(0.0, 1.0, 0, 0))
                val sorted = if (n == values.size) values else values.copyOf(n)
                val scale = graphScale(sorted, reuse = true)
                if (scale.outside > 0)
                    for (i in values.indices) {
                        val v = rows[visible.first + i].values[m.column]
                        if (v < scale.low || v > scale.high) outside[i] = true
                    }
                Band(m, sorted.first(), sorted.last(), scale)
            }
    return Bands(bands, outside.count { it })
}

private val steps =
    doubleArrayOf(1.0, 1.2, 1.5, 2.0, 2.5, 3.0, 4.0, 5.0, 6.0, 7.5, 8.0, 10.0, 12.0, 15.0, 20.0)

class TraceAxis(
    val band: Band,
    val bottom: Double,
    val top: Double,
    val divisions: Int,
    val full: Boolean,
) {
    val metric
        get() = band.metric

    val step = (top - bottom) / divisions

    fun side(v: Double) =
        when {
            full -> 0
            v < band.focus.low -> 1
            v > band.focus.high -> -1
            else -> 0
        }

    fun y(v: Double) =
        when (side(v)) {
            1 -> 1f
            -1 -> 0f
            else -> ((top - v) / (top - bottom)).toFloat().coerceIn(0f, 1f)
        }

    val labels: List<String> by lazy {
        if (band.fixed && !full) {
            val digits = (ceil(-log10(step)).toInt() + 1).coerceIn(0, 14)
            return@lazy List(divisions + 1) { i ->
                val v =
                    when (i) {
                        0 -> top
                        divisions -> bottom
                        else -> top - step * i
                    }
                if (i == 0 || i == divisions) axisNumber(v)
                else
                    java.math.BigDecimal.valueOf(v)
                        .setScale(digits, java.math.RoundingMode.HALF_UP)
                        .stripTrailingZeros()
                        .toPlainString()
            }
        }
        var digits = 0
        var s = step
        while (digits < 12 && (s < .999999 || abs(round(s) - s) > 1e-6)) {
            digits++
            s *= 10
        }
        List(divisions + 1) { i ->
            val value = bottom + (divisions - i) * step
            val v = if (abs(value) < step * 1e-5) 0.0 else value
            if (abs(v) >= 1e6 || digits > 7) String.format(Locale.US, "%.4g", v).replace("e+", "e")
            else String.format(Locale.US, "%." + digits + "f", v)
        }
    }
}

// Match the Mac chart's independent scales on a common time grid.
fun Band.axis(mask: Int, full: Boolean, divisions: Int): TraceAxis {
    if (fixed && !full) return TraceAxis(this, focus.low, focus.high, divisions, false)
    var lo = if (full) low else focus.low
    var hi = if (full) high else focus.high
    val nonnegative = lo >= 0
    if (hi - lo < max(1e-18, abs(lo) * 1e-13)) {
        val pad = max(.001, abs(lo) * .05)
        lo -= pad
        hi += pad
    }
    val span = hi - lo
    var lower = lo - span * .05
    var upper = hi + span * .05
    if (metric == Metric.POWER && mask.shows(Metric.CURRENT)) upper += span * .18
    if (metric == Metric.CURRENT && mask.shows(Metric.POWER)) lower -= span * .10
    if (metric == Metric.CAPACITY && mask.shows(Metric.ENERGY)) upper += span * .22
    if (nonnegative) lower = max(0.0, lower)
    val unit = 10.0.pow(floor(log10((upper - lower) / divisions)))
    for (option in steps) {
        val step = option * unit
        var base = floor(lower / step) * step
        if (base + step * divisions < upper) continue
        val room = floor((base + step * divisions - upper) / step)
        base -= ceil(room * .5) * step
        if (nonnegative) base = max(0.0, base)
        return TraceAxis(this, base, base + step * divisions, divisions, full)
    }
    return TraceAxis(this, lower, upper, divisions, full)
}

// Keep the first, last and both extrema of every pixel in time order.
inline fun GraphData.traceIndices(
    range: IntRange,
    window: Viewport,
    column: Int,
    pixels: Float,
    emit: (Int) -> Unit,
) {
    var first = range.first
    while (first <= range.last) {
        var end = first
        var lo = end
        var hi = end
        val bin = (window.fraction(rows[first].ms) * pixels).toInt()
        while (
            end < range.last &&
                !rows[end + 1].gap &&
                rows[end + 1].values[column].isFinite() == rows[first].values[column].isFinite() &&
                (window.fraction(rows[end + 1].ms) * pixels).toInt() == bin
        ) {
            end++
            val value = rows[end].values[column]
            if (value < rows[lo].values[column]) lo = end
            if (value > rows[hi].values[column]) hi = end
        }
        val a = min(lo, hi)
        val b = max(lo, hi)
        emit(first)
        if (a > first && a < end) emit(a)
        if (b > a && b < end) emit(b)
        if (end > first) emit(end)
        first = end + 1
    }
}
