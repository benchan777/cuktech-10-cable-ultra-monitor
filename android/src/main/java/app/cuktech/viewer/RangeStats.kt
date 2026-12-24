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
