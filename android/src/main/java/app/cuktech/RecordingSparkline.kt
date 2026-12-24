package app.cuktech

import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.sp
import androidx.compose.material3.MaterialTheme
import java.io.*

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

internal class CardSummary(
    val time: Long?, val samples: Int,
    val wh1: Double, val wh2: Double, val seconds: Double,
    val titleInfo: RecordingTitle, val points: List<PreviewPoint>
) {
    val total get() = wh1 + wh2
    constructor(r: Recording) : this(r.rows.firstOrNull()?.time, r.rows.size, r.wh1, r.wh2, r.seconds, r.titleInfo(), powerPreview(r.rows))
}

// All disk access runs on IO. A cache miss never changes the source recording.
internal class PreviewCache(root: File) {
    private val directory = File(root, "recording-previews-v1")
    private val recent = object : LinkedHashMap<String, CardSummary>(64, .75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CardSummary>): Boolean {
            if (size <= 64) return false
            val name = eldest.key.substringBeforeLast('-').substringBeforeLast('-')
            if (displayed[name] === eldest.value) displayed.remove(name)
            return true
        }
    }
    private var generation = 0L

    // Prune on the first history read, off the UI thread, once per process.
    private var pruned = false
    @Synchronized fun pruneOnce(files: List<File>) {
        if (pruned) return
        pruned = true
        val cached = directory.listFiles() ?: return
        val names = files.mapTo(hashSetOf()) { it.name }
        cached.filter { it.name.substringBefore(".bin-") + ".bin" !in names }.forEach { it.delete() }
    }

    @Synchronized fun clear(): Boolean {
        generation++
        recent.clear()
        displayed.clear()
        return directory.deleteRecursively()
    }

    // Seed Compose from memory only. load() validates the file version on IO.
    private val displayed = java.util.concurrent.ConcurrentHashMap<String, CardSummary>()
    fun peek(file: File) = displayed[file.name]

    fun load(file: File, decode: (File) -> Recording): CardSummary {
        val key = "${file.name}-${file.length()}-${file.lastModified()}"
        val target = File(directory, key)
        val epoch = synchronized(this) { recent[key]?.let { displayed[file.name] = it; return it }; generation }
        val disk = runCatching {
            DataInputStream(target.inputStream().buffered()).use {
                with(it) {
                    require(readInt() == 2) // Older previews lack full-resolution title data.
                    val time = readLong().takeUnless { it == Long.MIN_VALUE }
                    val count = readInt()
                    val demo = readBoolean()
                    val merged = readBoolean()
                    val trimmed = readBoolean()
                    val result = CardSummary(time, count,
                        readDouble(), readDouble(), readDouble(),
                        RecordingTitle(List(readInt().also { require(it in 0..2048) }) { readUTF() },
                            readUTF(), demo, merged, trimmed),
                        List(readInt().also { require(it in 0..582) }) {
                            PreviewPoint(readFloat(), readFloat(), readFloat(), readBoolean())
                        })
                    require(read() == -1 && result.points.all { p ->
                        p.x in 0f..1f && p.one.isFinite() && p.two.isFinite()
                    })
                    result
                }
            }
        }.getOrNull()
        val summary = disk ?: CardSummary(decode(file))
        synchronized(this) {
            if (generation != epoch) return summary
            recent[key] = summary
            displayed[file.name] = summary
            if (disk == null) runCatching {
                directory.mkdirs()
                DataOutputStream(target.outputStream().buffered()).use {
                    with(it) {
                        writeInt(2)
                        writeLong(summary.time ?: Long.MIN_VALUE)
                        writeInt(summary.samples)
                        writeBoolean(summary.titleInfo.demo)
                        writeBoolean(summary.titleInfo.merged)
                        writeBoolean(summary.titleInfo.trimmed)
                        writeDouble(summary.wh1)
                        writeDouble(summary.wh2)
                        writeDouble(summary.seconds)
                        writeInt(summary.titleInfo.labels.size)
                        summary.titleInfo.labels.forEach(::writeUTF)
                        writeUTF(summary.titleInfo.power)
                        writeInt(summary.points.size)
                        summary.points.forEach { p ->
                            writeFloat(p.x); writeFloat(p.one); writeFloat(p.two); writeBoolean(p.gap)
                        }
                    }
                }
            }
        }
        return summary
    }
}

// Long intervals alone can be caused by downsampling. Only use explicit breaks.
internal fun previewGaps(points: List<PreviewPoint>) = points.zipWithNext { a, b ->
    if (b.gap && b.x > a.x) a.x..b.x else null
}.filterNotNull()

@Composable
internal fun RecordingSparkline(points: List<PreviewPoint>, modifier: Modifier) {
    if (points.size < 2) return
    val cyan = ink(0)
    val amber = ink(1)
    val gaps = remember(points) { previewGaps(points) }
    val ink = MaterialTheme.colorScheme.onSurfaceVariant
    val style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.sp, lineHeight = 12.sp, color = ink)
    val measurer = rememberTextMeasurer()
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
        val label = if (gaps.isEmpty()) null else measurer.measure("Gap", style)
        onDrawBehind {
            for (gap in gaps) {
                val x = gap.start * size.width
                val width = (gap.endInclusive - gap.start) * size.width
                if (width < 3.dp.toPx()) continue
                drawRect(ink.copy(alpha = 0.14f), Offset(x, 0f), Size(width, size.height))
                if (label != null && label.size.width + 6.dp.toPx() <= width && label.size.height <= size.height) {
                    drawText(label, topLeft = Offset(x + (width-label.size.width)/2, (size.height-label.size.height)/2))
                }
            }
            drawPath(paths[0], cyan, style = stroke)
            drawPath(paths[1], amber, style = stroke)
        }
    })
}
