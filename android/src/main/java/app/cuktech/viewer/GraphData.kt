package app.cuktech.viewer

import java.io.Reader
import java.util.Locale
import kotlin.math.*

data class Metric(val title: String, val unit: String, val column: Int, val source: Int = -1) {
    companion object {
        val POWER = Metric("Power", "W", 2)
        val CURRENT = Metric("Current", "A", 1)
        val VOLTAGE = Metric("Voltage", "V", 0)
        val ENERGY = Metric("Energy", "Wh", 4)
        val CAPACITY = Metric("Capacity", "Ah", 5)
        val RESISTANCE = Metric("Resistance", "Ω", 3)
    }
}

class Reading(
    val ms: Long,
    val raw: List<String>,
    val values: DoubleArray,
    val gap: Boolean = false,
)

data class Viewport(val start: Double, val width: Double) {
    val end
        get() = start + width

    fun fraction(ms: Long) = ((ms - start) / width).toFloat()

    fun time(fraction: Float) = start + width * fraction.coerceIn(0f, 1f)
}

class GraphData(val name: String, val rows: List<Reading>, val metrics: List<Metric> = tileOrder) {
    val peak = rows.indices.maxBy { rows[it].values[2] }
    val full =
        Viewport(rows.first().ms.toDouble(), max(1L, rows.last().ms - rows.first().ms).toDouble())
    // Build full-recording axes on the same worker that parses the file.
    val allBands by lazy { bands(rows.indices, ALL_TRACES) }
    val minSpan =
        (1..rows.lastIndex).minOfOrNull { rows[it].ms - rows[it - 1].ms }?.toDouble() ?: 1.0

    // Round the displayed width once so it stays steady while panning. Keep
    // the labels within the recording and make the displayed times add up.
    fun visibleTimes(window: Viewport): VisibleTimes {
        val first = (rows.first().ms + 500) / 1000
        val last = (rows.last().ms + 500) / 1000
        if (rows.size == 1 || window.width >= full.width) return VisibleTimes(first, last)
        val width = (window.width / 1000).roundToLong().coerceAtMost(last - first)
        val start =
            if (window.end >= full.end) last - width
            else (window.start / 1000).roundToLong().coerceIn(first, last - width)
        return VisibleTimes(start, start + width)
    }

    fun nearest(ms: Double): Int {
        val result = rows.binarySearch { it.ms.toDouble().compareTo(ms) }
        if (result >= 0) return result
        val right = -result - 1
        if (right == 0) return 0
        if (right == rows.size) return rows.lastIndex
        return if (ms - rows[right - 1].ms <= rows[right].ms - ms) right - 1 else right
    }

    // Keep the same time under the midpoint of a moving pinch gesture.
    fun transform(window: Viewport, zoom: Float, from: Float, to: Float): Viewport {
        if (!zoom.isFinite() || zoom <= 0 || rows.size == 1) return window
        val span = (window.width / zoom).coerceIn(minSpan, full.width)
        val position = window.time(from) - span * to.coerceIn(0f, 1f)
        val start = position.coerceIn(full.start, max(full.start, full.end - span))
        val center = rows[nearest(start + span / 2)].ms.toDouble()
        // Unevenly spaced samples can leave a zoomed window entirely in a gap.
        return Viewport(
            start
                .coerceIn(center - span, center)
                .coerceIn(full.start, max(full.start, full.end - span)),
            span,
        )
    }

    fun visible(window: Viewport): IntRange {
        val first = nearest(window.start)
        val last = nearest(window.end)
        val a = if (rows[first].ms < window.start && first < last) first + 1 else first
        val b = if (rows[last].ms > window.end && last > a) last - 1 else last
        return a..b
    }

    fun centered(index: Int, window: Viewport) =
        Viewport(
            (rows[index].ms - window.width / 2).coerceIn(
                full.start,
                max(full.start, full.end - window.width),
            ),
            window.width,
        )
}

private const val HEADER =
    "Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)"
private val decimal = Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[Ee][+-]?\d+)?""")

// Preserve precision and exponent signs in older files. Validate before removing a leading minus.
fun readGraph(input: Reader, name: String): GraphData {
    val rows = ArrayList<Reading>()
    val reader = input.buffered()
    var lineNo = 0
    var header = false
    var characters = 0
    val line = StringBuilder()
    while (true) {
        val c = reader.read()
        require(++characters <= 16 * 1024 * 1024) {
            "CSV exceeds 16 MB. Open a single KM003C export."
        }
        if (c >= 0 && c != 10) {
            require(line.length < 512) { "Line " + (lineNo + 1) + " is too long for a KM003C CSV." }
            line.append(c.toChar())
            continue
        }
        lineNo++
        val text = line.toString().trim().removePrefix("\uFEFF")
        line.setLength(0)
        if (text.isNotBlank()) {
            val fields = text.split(',').map { it.trim().removeSurrounding("\"").trim() }
            if (!header) {
                require(fields.joinToString(",").equals(HEADER, true)) {
                    "Choose a Compatible CSV exported by KM003C Recordings on Android or Mac."
                }
                header = true
            } else {
                require(rows.size < 65535) { "A recording may contain up to 65,535 readings." }
                require(fields.size == 7) { "Expected seven columns on line " + lineNo + "." }
                val ms = fields.last().toLongOrNull()
                require(
                    ms != null &&
                        ms in 0L..9007199254740991L &&
                        (rows.isEmpty() || ms > rows.last().ms)
                ) {
                    "Time(ms) must increase on line " + lineNo + "."
                }
                val values =
                    DoubleArray(6) { i ->
                        val cell = fields[i]
                        val v = cell.toDoubleOrNull()
                        require(
                            cell.length <= 32 &&
                                decimal.matches(cell) &&
                                v != null &&
                                v.isFinite() &&
                                abs(v) <= 1e20
                        ) {
                            "Invalid measurement on line " + lineNo + "."
                        }
                        abs(v)
                    }
                val magnitudes =
                    if (fields.any { it.startsWith("-") }) fields.map { it.removePrefix("-") }
                    else fields
                rows.add(Reading(ms, magnitudes, values))
            }
        }
        if (c < 0) break
    }
    require(rows.isNotEmpty()) { "This file contains no readings. Choose a KM003C CSV." }
    return GraphData(name, rows).also { it.allBands }
}

// Only the readouts use whole seconds. Gestures and sample lookups use milliseconds.
data class VisibleTimes(val start: Long, val end: Long) {
    val width
        get() = end - start

    fun tick(index: Int, steps: Int): Long =
        if (steps == 0) start else start + (width * index + steps / 2) / steps
}

internal fun graphDuration(seconds: Long): String = buildString {
    if (seconds >= 3600) append(seconds / 3600).append("h ")
    if (seconds >= 60) append(seconds / 60 % 60).append("m ")
    append(seconds % 60).append('s')
}

fun elapsed(ms: Long, precise: Boolean = true): String {
    val s = ms / 1000
    val base =
        if (s >= 3600) String.format(Locale.US, "%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
        else String.format(Locale.US, "%d:%02d", s / 60, s % 60)
    return if (precise && ms % 1000 != 0L) base + "." + (ms % 1000).toString().padStart(3, '0')
    else base
}

// Exclude a sparse tail only when a clear gap separates it from the
// varying central band. No samples are removed from the timeline or readout.
data class GraphScale(val low: Double, val high: Double, val below: Int, val above: Int) {
    val outside
        get() = below + above
}

// Only the lowest and highest 2% need to be ordered for scale detection.
internal fun DoubleArray.sortTails(limit: Int) {
    if (size < 1024) {
        sort()
        return
    }
    fun partition(begin: Int, target: Int) {
        var left = begin
        var right = lastIndex
        repeat(28) {
            if (right - left < 32) {
                sort(left, right + 1)
                return
            }
            val a = this[left]
            val b = this[(left + right) / 2]
            val c = this[right]
            val pivot = max(min(a, b), min(max(a, b), c))
            var i = left
            var j = right
            while (i <= j) {
                while (this[i] < pivot) i++
                while (this[j] > pivot) j--
                if (i <= j) {
                    val tmp = this[i]
                    this[i] = this[j]
                    this[j] = tmp
                    i++
                    j--
                }
            }
            when {
                target <= j -> right = j
                target >= i -> left = i
                else -> return
            }
        }
        sort(left, right + 1)
    }
    partition(0, limit)
    partition(limit + 1, lastIndex - limit)
    sort(0, limit + 1)
    sort(lastIndex - limit, size)
}

fun graphScale(values: DoubleArray, reuse: Boolean = false): GraphScale {
    val v =
        if ((1..values.lastIndex).all { values[it] >= values[it - 1] }) values
        else (if (reuse) values else values.copyOf()).apply { sortTails(size / 50) }
    val end = v.lastIndex
    val limit = v.size / 50
    val core = v[end - limit] - v[limit]
    var a = 0
    var b = end
    if (core > 0) {
        for (i in 1..limit) {
            if (v[i] - v[i - 1] > core * 1.5) a = i
            if (v[end - i + 1] - v[end - i] > core * 1.5) b = end - i
        }
    }
    val width = v[b] - v[a]
    if (width <= 0 || width * 2 >= v[end] - v[0]) {
        a = 0
        b = end
    }
    return GraphScale(v[a], v[b], a, end - b)
}
