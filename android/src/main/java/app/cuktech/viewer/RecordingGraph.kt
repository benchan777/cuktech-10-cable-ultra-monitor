package app.cuktech.viewer

import androidx.compose.runtime.*
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.io.Reader
import app.cuktech.CsvTransfer
import app.cuktech.Recording
import java.time.Instant
import kotlin.math.*
import kotlinx.coroutines.*

const val CABLE_HEADER =
    "source,utc,out1_V,out1_A,out1_W,out2_V,out2_A,out2_W,total_W,input_V,input_A,input_W,elapsed_s,interval_status,out1_factor,out2_factor,out1_Wh,out2_Wh,out1_battery_pct,out2_battery_pct"

// Indexed by stable trace slot, independent of the order of the tiles.
private val columns =
    listOf(
        intArrayOf(4, 7, 8, 11, 16, 17),
        intArrayOf(2, 3, 4, 18, 16, 8),
        intArrayOf(5, 6, 7, 19, 17, 8),
        intArrayOf(9, 10, 11, 8, 4, 7),
    )
private val labels =
    mapOf(
        2 to "Voltage",
        3 to "Current",
        4 to "OUT1",
        5 to "Voltage",
        6 to "Current",
        7 to "OUT2",
        8 to "Combined",
        9 to "Voltage",
        10 to "Current",
        11 to "Input",
        16 to "OUT1 Wh",
        17 to "OUT2 Wh",
        18 to "Battery",
        19 to "Battery",
    )
private val numeric = Regex("""[+-]?(?:\d+(?:\.\d*)?|\.\d+)(?:[Ee][+-]?\d+)?""")

private fun metrics(map: IntArray) =
    tileOrder.map { slot ->
        val i = map[slot.column]
        val unit =
            when (i) {
                2,
                5,
                9 -> "V"
                3,
                6,
                10 -> "A"
                16,
                17 -> "Wh"
                18,
                19 -> "%"
                else -> "W"
            }
        Metric(
            when {
                slot.column == 2 && i != 8 -> "Power"
                slot.column == 4 && i >= 16 && map[2] != 8 -> "Energy"
                else -> labels.getValue(i)
            },
            unit,
            slot.column,
            source = i,
        )
    }

private fun profiles(name: String, rows: List<Reading>): List<GraphData> {
    val shared = ScaleWorkspace()
    return columns.map { GraphData(name, rows, metrics(it), it).apply { workspace = shared } }.also {
        // Prime only the initial profile on the loading worker.
        it.first().apply { allBands; active; peak; minSpan }
    }

}

// Keep the same slots and compressed-join coordinates as CSV import.
fun openRecording(recording: Recording, name: String): List<GraphData> {
    val source = recording.rows
    require(source.isNotEmpty()) { "No power readings in this recording." }
    val rows = ArrayList<Reading>(source.size)
    var plotted = -1L
    source.forEachIndexed { index, r ->
        val gap = index > 0 && (r.interrupted || r.tick - source[index - 1].tick > 5000)
        plotted = maxOf(r.tick - source.first().tick, plotted + 1)
        val v = DoubleArray(20)
        v[2] = r.one.v
        v[3] = r.one.a
        v[4] = r.one.w
        v[5] = r.two.v
        v[6] = r.two.a
        v[7] = r.two.w
        v[8] = r.w
        v[9] = r.input?.v ?: Double.NaN
        v[10] = r.input?.a ?: Double.NaN
        v[11] = r.input?.w ?: Double.NaN
        v[16] = r.wh1
        v[17] = r.wh2
        v[18] = r.battery1?.toDouble() ?: Double.NaN
        v[19] = r.battery2?.toDouble() ?: Double.NaN
        rows.add(Reading(plotted, emptyList(), v, gap,
            !gap && index > 0 && r.tick - source[index - 1].tick > 2000))
    }
    return profiles(name, rows)
}

fun openRecording(input: Reader, name: String): List<GraphData> {
    val reader = input.buffered()
    val rows = ArrayList<Reading>()
    var header = false
    var chars = 0
    var previous = -1L
    var plotted = -1L
    var origin = 0L
    var line = 0
    val buffer = StringBuilder()
    while (true) {
        val ch = reader.read()
        require(++chars <= 64 * 1024 * 1024) { "File exceeds 64 MiB." }
        require(ch != 0 && buffer.length <= 1024) { "Invalid line ${line+1}." }
        if (ch >= 0 && ch != 10) {
            buffer.append(ch.toChar())
            continue
        }
        line++
        val text = buffer.toString().removePrefix("\uFEFF").trim()
        buffer.clear()
        if (text.isNotEmpty()) {
            val cells = text.split(',').map { it.trim().removeSurrounding("\"").trim() }
            if (!header) {
                val names = cells.joinToString(",")
                if (names.startsWith("Voltage(V)", true)) {
                    require(chars <= 16 * 1024 * 1024) { "CSV too large." }
                    val start = "\n".repeat(line - 1) + text + "\n"
                    val prefix = start.reader()
                    val both =
                        object : Reader() {
                            override fun read(c: CharArray, off: Int, len: Int): Int {
                                val n = prefix.read(c, off, len)
                                return if (n < 0) reader.read(c, off, len) else n
                            }

                            override fun close() = reader.close()
                        }
                    return listOf(readGraph(both, name))
                }
                require(names.equals(CABLE_HEADER, true)) {
                    "Unsupported header on line $line. Choose a Cuktech or KM003C CSV."
                }
                header = true
            } else {
                require(rows.size < 100000 && cells.size == 20) {
                    "Invalid row or sample limit exceeded on line $line."
                }
                require(cells[13] in listOf("start", "regular", "estimated", "excluded")) {
                    "Invalid interval on line $line."
                }
                val values = DoubleArray(20) { Double.NaN }
                for (i in 2..19) {
                    if (i == 13 || cells[i].isEmpty() && (i in 9..12 || i >= 18)) continue
                    val v = cells[i].toDoubleOrNull()
                    require(
                        cells[i].length <= 32 &&
                            numeric.matches(cells[i]) &&
                            v != null &&
                            v.isFinite() &&
                            abs(v) <= 1e20
                    ) {
                        "Invalid measurement on line $line."
                    }
                    values[i] = v
                }
                val utc = runCatching { Instant.parse(cells[1]).toEpochMilli() }.getOrNull()
                require(utc != null) { "Invalid UTC on line $line." }
                if (rows.isEmpty()) origin = utc
                val time = if (cells[12].isEmpty()) (utc - origin).toDouble() else values[12] * 1000
                require(
                    time in 0.0..9007199254740991.0 &&
                        (time.roundToLong() > previous ||
                            (cells[13] == "excluded" && time.roundToLong() == previous))
                ) {
                    "Time must increase on line $line."
                }
                previous = time.roundToLong()
                // Only the plotted position needs a distinct millisecond at a compressed join.
                plotted = maxOf(previous, plotted + 1)
                rows.add(Reading(plotted, cells, values, cells[13] == "excluded", cells[13] == "estimated"))
            }
        }
        if (ch < 0) break
    }
    require(rows.isNotEmpty()) { "No power readings in this recording." }
    return profiles(name, rows)
}

class GraphModel : ViewModel() {
    data class Snapshot(val views: List<GraphData>, val recording: Recording?, val reviewGaps: Boolean = false)

    // Keep the latest immutable batch across rotation, with stable graph identity.
    var refreshed: Snapshot? = null
    var graph by mutableStateOf<Snapshot?>(null)
        private set

    var busy by mutableStateOf(false)
        private set

    var error by mutableStateOf<String?>(null)
    var pendingExport: Recording? = null
    private var job: Job? = null

    var transfer by mutableStateOf<CsvTransfer?>(null)
        private set

    fun transferCsv(exporting: Boolean, work: suspend (CsvTransfer) -> Snapshot?) {
        if (transfer != null) return
        job?.cancel()
        val task = CsvTransfer(exporting)
        transfer = task
        busy = true
        error = null
        job = viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { work(task) }
                if (result != null) {
                    refreshed = null
                    graph = result
                }
            } catch (e: CancellationException) {
                // A cancelled import leaves any previously open graph intact.
                if (!isActive) throw e
            } catch (e: Exception) {
                if (isActive) error = e.message ?: "CSV transfer failed."
            } finally {
                if (transfer === task) {
                    transfer = null
                    busy = false
                }
            }
        }
    }

    fun close() {
        transfer?.cancel()
        transfer = null
        job?.cancel()
        refreshed = null
        graph = null
        busy = false
        error = null
    }

    fun open(load: () -> Snapshot) {
        if (transfer != null) return
        job?.cancel()
        busy = true
        error = null
        job =
            viewModelScope.launch {
                try {
                    val loaded = withContext(Dispatchers.IO) { load() }
                    refreshed = null
                    graph = loaded
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    error = e.message ?: "Unable to open recording."
                } finally {
                    if (isActive) busy = false
                }
            }
    }
}
