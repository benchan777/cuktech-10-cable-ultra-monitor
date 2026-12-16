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
    if (samples.size == 1) return full
    val span = (abs(right - left) * full.width).coerceIn(minSpan, full.width)
    val start =
        (full.start + min(left, right) * full.width).coerceIn(
            full.start,
            max(full.start, full.end - span),
        )
    val center = samples[nearest(start + span / 2)].ms.toDouble()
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
    val meanMagnitude: Double = 0.0,
)

class Bands(val items: List<Band>, val clipped: Int)

fun GraphData.bands(visible: IntRange, mask: Int): Bands {
    val cached = if (mask != ALL_TRACES && visible == samples.indices) allBands else null
    return synchronized(workspace) { calculateBands(visible, mask, cached) }
}

private fun GraphData.calculateBands(visible: IntRange, mask: Int, cached: Bands?): Bands {
    val count = visible.count()
    val outside = lazy(LazyThreadSafetyMode.NONE) { BooleanArray(count) }
    val bands =
        metrics
            .filter { mask.shows(it) }
            .map { m ->
                val shared = visible == samples.indices && m.source >= 0
                val existing = cached?.items?.first { it.metric == m }
                    ?: if (shared) workspace.bySource[m.source]?.copy(metric = m) else null
                if (existing != null) {
                    val band = existing
                    if (band.focus.outside > 0)
                        for (i in visible) {
                            val v = value(i, m.column)
                            if (v < band.focus.low || v > band.focus.high) outside.value[i] = true
                        }
                    return@map band
                }
                // Reuse one buffer across traces. Partitioning preserves the extrema
                // at the ends, but clipping must use the original sample order.
                if (workspace.scratch.size < count) workspace.scratch = DoubleArray(count)
                val values = workspace.scratch
                var sum = 0.0
                var n = 0
                for (i in visible) {
                    val x = value(i, m.column)
                    if (x.isFinite()) {
                        values[n++] = x
                        sum += x
                    }
                }
                if (n == 0) return@map Band(m, 0.0, 1.0, GraphScale(0.0, 1.0, 0, 0)).also {
                    if (shared) workspace.bySource[m.source] = it
                }
                val scale = graphScale(values, reuse = true, count = n)
                if (scale.outside > 0)
                    for (i in 0 until count) {
                        val v = value(visible.first + i, m.column)
                        if (v < scale.low || v > scale.high) outside.value[i] = true
                    }
                Band(m, values[0], values[n - 1], scale, meanMagnitude = abs(sum / n)).also {
                    if (shared) workspace.bySource[m.source] = it
                }
            }
    return Bands(bands, if (outside.isInitialized()) outside.value.count { it } else 0)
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

    fun y(v: Double, plotted: Double = v) =
        when (side(v)) {
            1 -> 1f
            -1 -> 0f
            else -> ((top - plotted) / (top - bottom)).toFloat().coerceIn(0f, 1f)
        }

    private var reused: List<String>? = null
    internal fun reuseLabels(labels: List<String>) { reused = labels }
    val labels: List<String> by lazy {
        reused?.let { return@lazy it }
        if (band.fixed && !full) {
            val digits = (ceil(-log10(step)).toInt() + 1).coerceIn(0, 14)
            return@lazy List(divisions + 1) { i ->
                val v =
                    when (i) {
                        0 -> top
                        divisions -> bottom
                        else -> top - step * i
                    }
                if (i == 0 || i == divisions) displayNumber(v, step)
                else
                    java.math.BigDecimal.valueOf(v)
                        .setScale(digits, java.math.RoundingMode.HALF_UP)
                        .toDouble()
                        .let { displayNumber(it, step) }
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
            if (abs(v) >= 1e6 || digits > 6) displayNumber(v, step)
            else {
                val label = String.format(Locale.US, "%." + digits + "f", v)
                if (digits == 0) label else label.trimEnd('0').trimEnd('.')
            }
        }
    }
}

// Match the Mac chart's independent scales on a common time grid.
fun Band.axis(mask: Int, full: Boolean, divisions: Int, zero: Boolean = false, navigator: Boolean = false): TraceAxis {
    if (fixed && !full) return TraceAxis(this, focus.low, focus.high, divisions, false)
    var lo = if (full) low else focus.low
    var hi = if (full) high else focus.high
    if (zero) {
        lo = min(0.0, lo)
        hi = max(0.0, hi)
    }
    // Expand the display only. Raw extrema and off-scale counts stay intact.
    val minimum = when (metric.unit) {
        "V" -> .5
        "W" -> max(2.0, .2 * meanMagnitude)
        "A" -> max(.2, .2 * meanMagnitude)
        else -> 0.0
    }
    if ((!full || navigator) && !zero && hi - lo < minimum) {
        lo = max(if (lo >= 0) 0.0 else Double.NEGATIVE_INFINITY, (lo + hi) / 2 - minimum / 2)
        hi = lo + minimum
    }
    val nonnegative = lo >= 0
    if (hi - lo < max(1e-18, abs(lo) * 1e-13)) {
        val pad = max(.001, abs(lo) * .05)
        lo -= pad
        hi += pad
    }
    val span = hi - lo
    var lower = lo - span * .05
    var upper = hi + span * .05
    if (metric.unit == "A" && mask.shows(Metric.POWER)) lower -= span * .10
    if (metric.unit == "Ah" && mask.shows(Metric.ENERGY)) upper += span * .22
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
        val bin = (window.fraction(samples[first].ms) * pixels).toInt()
        while (
            end < range.last &&
                !samples[end + 1].gap &&
                value(end + 1, column).isFinite() == value(first, column).isFinite() &&
                (window.fraction(samples[end + 1].ms) * pixels).toInt() == bin
        ) {
            end++
            val value = value(end, column)
            if (value < value(lo, column)) lo = end
            if (value > value(hi, column)) hi = end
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

internal enum class ScaleMode(val label: String) {
    AUTO("Auto"),
    FIT("Fit all"),
    ZERO("Zero-based"),
}

internal fun GraphData.activePorts() = active

internal fun GraphData.detectPorts(): Int {
    var ports = 0
    for (i in samples.indices) {
        for (j in 0..1) if (abs(value(i, j)) >= .0005 || abs(value(i, j + 4)) >= .0005)
            ports = ports or (1 shl j)
        if (ports == 3) break
    }
    return ports
}

internal fun initialMask(page: Int, ports: Int) =
    when (page) {
        0 ->
            when (ports) {
                1 -> 17
                2 -> 34
                else -> 7
            }
        3 -> 5 or (ports shl 4)
        else -> DEFAULT_TRACES
    }

internal fun GraphData.plotMask(mask: Int): Int {
    val combined = metrics.firstOrNull { it.source == 8 && mask.shows(it) } ?: return mask
    for (m in metrics) if (
        (m.source == 4 || m.source == 7) &&
            mask.shows(m) &&
            samples.indices.all { value(it, m.column).compareTo(value(it, combined.column)) == 0 }
    )
        return mask xor combined.bit
    return mask
}

internal fun GraphData.hasSignal(mask: Int, range: IntRange = samples.indices) =
    range.any { i -> metrics.any { mask.shows(it) && abs(value(i, it.column)) >= .0005 } }

// Classify clipping from the actual reading. A moving average can include
// samples outside the viewport and must never generate an off-scale marker.
internal fun GraphData.lineY(axis: TraceAxis, i: Int, smooth: Boolean): Float {
    val col = axis.metric.column
    val raw = value(i, col)
    val value = if (smooth && axis.metric.unit != "Wh") smoothed(i, col) else raw
    return axis.y(raw, value)
}

internal fun GraphData.smoothed(i: Int, col: Int): Double {
    var sum = value(i, col)
    var n = 1
    for (step in -1..1 step 2) for (offset in 1..2) {
        val j = i + step * offset
        if (j !in samples.indices || samples[if (step < 0) j + 1 else j].gap) break
        val v = value(j, col)
        if (!v.isFinite()) break
        sum += v
        n++
    }
    return sum / n
}

// Use the union of wattage ranges. Recount clipped timestamps once across all channels.
internal fun GraphData.sharedPower(source: Bands, visible: IntRange): Bands {
    val watts = source.items.filter { it.metric.unit == "W" }
    if (watts.size < 2) return source
    val valid = watts.filter { b -> visible.any { value(it, b.metric.column).isFinite() } }
    if (valid.isEmpty()) return source
    // A shared axis must satisfy the minimum of every visible wattage trace.
    val mean = valid.maxOf { it.meanMagnitude }
    val low = valid.minOf { it.low }
    val high = valid.maxOf { it.high }
    val lo = valid.minOf { it.focus.low }
    val hi = valid.maxOf { it.focus.high }
    val clipped = lazy(LazyThreadSafetyMode.NONE) { BooleanArray(visible.count()) }
    val items =
        source.items.map { b ->
            val power = b.metric.unit == "W"
            val l = if (power) lo else b.focus.low
            val h = if (power) hi else b.focus.high
            var above = 0
            var below = 0
            if (b.low < l || b.high > h)
                for (i in visible) {
                    val v = value(i, b.metric.column)
                    if (v < l) below++ else if (v > h) above++ else continue
                    clipped.value[i - visible.first] = true
                }
            if (power)
                b.copy(low = low, high = high, focus = GraphScale(l, h, below, above), meanMagnitude = mean)
            else b
        }
    return Bands(items, if (clipped.isInitialized()) clipped.value.count { it } else 0)
}

internal fun List<TraceAxis>.labelAxes() = distinctBy {
    if (it.metric.unit == "W") -1 else it.metric.column
}
