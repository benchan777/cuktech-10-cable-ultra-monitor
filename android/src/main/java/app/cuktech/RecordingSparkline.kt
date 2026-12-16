package app.cuktech

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal data class PreviewPoint(val x: Float, val one: Float, val two: Float, val gap: Boolean)

// Keep both ports' extrema in chronological order. Use elapsed time so compressed
// joins and retained pauses have the same spacing as in the recording viewer.
internal fun powerPreview(rows: List<Row>): List<PreviewPoint> {
    if (rows.size < 2) return emptyList()
    val start = rows.first().tick
    val span = (rows.last().tick - start).toDouble()
    if (span <= 0) return emptyList()
    val points = ArrayList<PreviewPoint>()
    val indices = IntArray(6)
    var first = 0
    var lastBreak = -1
    var previous = -1
    while (first < rows.size) {
        val bin = ((rows[first].tick - start) / span * 96).toInt()
        indices.fill(first)
        var end = first + 1
        while (end < rows.size && ((rows[end].tick - start) / span * 96).toInt() == bin) {
            val row = rows[end]
            if (row.one.w < rows[indices[1]].one.w) indices[1] = end
            if (row.one.w > rows[indices[2]].one.w) indices[2] = end
            if (row.two.w < rows[indices[3]].two.w) indices[3] = end
            if (row.two.w > rows[indices[4]].two.w) indices[4] = end
            end++
        }
        indices[5] = end - 1
        indices.sort()
        for (index in indices) {
            if (index == previous) continue
            for (i in maxOf(1, previous + 1)..index) {
                if (rows[i].interrupted || rows[i].tick - rows[i - 1].tick > 5000) lastBreak = i
            }
            val row = rows[index]
            points.add(PreviewPoint(((row.tick - start) / span).toFloat(),
                row.one.w.toFloat(), row.two.w.toFloat(), lastBreak > previous))
            previous = index
        }
        first = end
    }
    return points
}

internal class PreviewCache {
    // Saved recordings are immutable. Edits to their samples create a new ID.
    private val cache = android.util.LruCache<String, List<PreviewPoint>>(64)
    suspend fun load(recording: Recording): List<PreviewPoint> =
        cache.get(recording.id) ?: withContext(Dispatchers.Default) {
            powerPreview(recording.rows).also { cache.put(recording.id, it) }
        }
}

@Composable
internal fun RecordingSparkline(rec: Recording, liveSamples: Int?, cache: PreviewCache, modifier: Modifier) {
    val points = if (liveSamples != null) {
        // Active segments have at most 3,600 readings. Never share mutable rows with a worker.
        remember(rec, liveSamples) { powerPreview(rec.rows) }
    } else {
        val preview by produceState(emptyList<PreviewPoint>(), rec) { value = cache.load(rec) }
        preview
    }
    if (points.size < 2) return
    val cyan = ink(0)
    val amber = ink(1)
    Spacer(modifier.testTag("recording-sparkline").drawWithCache {
        val peak = points.maxOf { maxOf(it.one, it.two) }.coerceAtLeast(0.01f)
        val stroke = Stroke(1.25.dp.toPx())
        val height = (size.height - stroke.width).coerceAtLeast(0f)
        val paths = Array(2) { port ->
            Path().apply {
                for ((index, p) in points.withIndex()) {
                    val x = p.x * size.width
                    val y = stroke.width / 2 + height * (1 - (if (port == 0) p.one else p.two) / peak)
                    if (index == 0 || p.gap) moveTo(x, y) else lineTo(x, y)
                }
            }
        }
        onDrawBehind {
            drawPath(paths[0], cyan, style = stroke)
            drawPath(paths[1], amber, style = stroke)
        }
    })
}
