package app.cuktech.viewer

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class RangeResult(val minimum: Double, val average: Double, val peak: Double,
                                val energy: Double?, val milliseconds: Double)

// Clip each raw trapezoid at both viewport edges. Never bridge invalid readings or excluded joins.
internal fun GraphData.statistics(metric: Metric, window: Viewport): RangeResult? {
    var low = Double.POSITIVE_INFINITY
    var high = Double.NEGATIVE_INFINITY
    var area = 0.0
    var duration = 0.0
    for (i in 1..samples.lastIndex) {
        val a = samples[i - 1].ms
        val b = samples[i].ms
        if (a >= window.end) break
        if (b <= window.start || samples[i].gap || b <= a) continue
        val first = value(i - 1, metric.column)
        val last = value(i, metric.column)
        if (!first.isFinite() || !last.isFinite()) continue
        val start = maxOf(window.start, a.toDouble())
        val end = minOf(window.end, b.toDouble())
        if (end <= start) continue
        val slope = (last - first) / (b - a)
        val left = first + slope * (start - a)
        val right = first + slope * (end - a)
        low = minOf(low, left, right)
        high = maxOf(high, left, right)
        area += (left + right) * 0.5 * (end - start)
        duration += end - start
    }
    if (duration == 0.0) return null
    return RangeResult(low, area / duration, high, if (metric.unit == "W") area / 3600000 else null, duration)
}

@Composable
internal fun RangeStats(data: GraphData, window: Viewport, mask: Int, dismiss: () -> Unit) {
    val results by produceState<List<Pair<Metric, RangeResult?>>?>(null, data, window, mask) {
        value = withContext(Dispatchers.Default) {
            data.metrics.filter { mask.shows(it) }.map { it to data.statistics(it, window) }
        }
    }
    AlertDialog(onDismissRequest = dismiss, title = { Text("Range stats") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(elapsed(window.start.toLong()) + " – " + elapsed(window.end.toLong()))
                Text("Raw readings · Time-weighted averages · Excluded gaps skipped", style = MaterialTheme.typography.bodySmall)
                results?.forEach { (metric, result) ->
                    HorizontalDivider()
                    Text(metric.title, style = MaterialTheme.typography.titleSmall)
                    if (result == null) Text("No usable intervals")
                    else {
                        fun label(v: Double) = graphReadout(v, metric.unit) + " " + metric.unit
                        Text("Min ${label(result.minimum)}   Avg ${label(result.average)}   Peak ${label(result.peak)}")
                        result.energy?.let { Text("Energy ${graphReadout(it, "Wh")} Wh") }
                    }
                } ?: LinearProgressIndicator()
            }
        }, confirmButton = { TextButton(onClick = dismiss) { Text("Done") } })
}

internal data class EnergySeries(val wh: DoubleArray, val average: Double, val peak: Double) {
    fun fraction(index: Int) = energyFraction(wh[index], wh.last())
}

// Source columns are independent of visible traces, smoothing and zoom.
internal fun GraphData.energySeries(source: Int): EnergySeries {
    val wh = DoubleArray(samples.size)
    var peak = Double.NEGATIVE_INFINITY
    var area = 0.0
    var duration = 0L
    var previous = Double.NaN
    samples.forEachIndexed { i, row ->
        val v = row.values
        val power = v[source]
        if (power.isFinite()) peak = maxOf(peak, power)
        if (i > 0 && !row.gap && previous.isFinite() && power.isFinite()) {
            val dt = row.ms - samples[i-1].ms
            if (dt > 0) {
                area += (previous + power) * .5 * dt
                duration += dt
            }
        }
        previous = power
        wh[i] = when (source) {
            8 -> v[16] + v[17]
            4 -> v[16]
            7 -> v[17]
            11 -> area / 3600000
            else -> v[4] // Legacy meter CSV
        }
    }
    if (source == 11 && duration == 0L) wh.fill(Double.NaN)
    return EnergySeries(wh, if (duration > 0) area / duration else Double.NaN,
        if (peak.isFinite()) peak else Double.NaN)
}

internal fun energyPercent(fraction: Double) = when {
    fraction > 0 && fraction < .00005 -> "<0.01%"
    fraction < 1 && fraction >= .99995 -> ">99.99%"
    else -> String.format(java.util.Locale.US, "%.2f%%", fraction * 100)
}

private fun energyFraction(wh: Double, total: Double): Double? =
    if (total.isFinite() && total > 0 && wh.isFinite()) wh / total else null

internal fun GraphData.energyTooltip(index: Int, mask: Int, series: EnergySeries, label: String,
                                     bothActive: Boolean): List<String> {
    val lines = mutableListOf<String>()
    fun add(name: String, wh: Double, fraction: Double?) {
        if (fraction != null)
            lines.add("$name  " + graphReadout(wh, "Wh") + " Wh  (" + energyPercent(fraction) + ")")
    }
    for (metric in metrics) {
        if (metric.unit != "Wh" || !mask.shows(metric)) continue
        val wh = value(index, metric.column)
        val total = value(samples.lastIndex, metric.column)
        val name = when (metric.source) {
            16 -> "OUT1"
            17 -> "OUT2"
            else -> label
        }
        add(name, wh, energyFraction(wh, total))
    }
    if (lines.isEmpty() || bothActive) add(label, series.wh[index], series.fraction(index))
    return lines
}
