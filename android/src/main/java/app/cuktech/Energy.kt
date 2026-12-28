package app.cuktech

import java.io.*
import java.time.Instant
import java.util.Locale
import java.util.UUID

fun Double.f(d: Int = 1) = "%.${d}f".format(Locale.US, this)

// Keep the stored multiplier for older recordings. Live ports use 1.0.
data class Port(val v: Double, val a: Double, val factor: Double = 1.0) {
    val w
        get() = v * a * factor

    init {
        require(v in 0.0..60.0 && a in 0.0..10.0 && v * a <= 260 && factor in 0.8..1.2)
    }
}

fun ByteArray.port(i: Int) = Port(be(i) / 1000.0, be(i + 2) / 1000.0)

fun ByteArray.usb(i: Int): String? {
    if (be(i) !in 1..65534 || be(i + 2) !in 1..65534) return null
    return "%04X:%04X".format(Locale.US, be(i), be(i + 2))
}

fun deviceName(id: String?) =
    when (id) {
        "05AC:7519" -> "iPhone 17 Pro"
        "05AC:7522" -> "iPhone Duo"
        "05AC:7122" -> "iPad Mini A20 Pro"
        "18D1:4EE1" -> "Google Pixel"
        "291A:110A" -> "Anker Prime 26K 300W"
        "04B4:F665" -> "Anker Prime 27K 250W"
        "291A:0001" -> "Anker MagGo 2 Pro 10K 25W"
        null,
        "" -> "Unidentified device"
        else ->
            when (id.take(4)) {
                "05AC" -> "Apple"
                "18D1" -> "Google"
                "04E8" -> "Samsung"
                "045E" -> "Microsoft"
                else -> "USB"
            } + " $id"
    }

data class Row(
    val time: Long,
    val tick: Long,
    val one: Port,
    val two: Port,
    val input: Port?,
    val id1: String? = null,
    val id2: String? = null,
    val wh1: Double = 0.0,
    val wh2: Double = 0.0,
    val battery1: Int? = null,
    val battery2: Int? = null,
    val interrupted: Boolean = false,
) {
    val w
        get() = one.w + two.w
}

data class Signal(val time: Long, val dbm: Int, val interrupted: Boolean = false)

internal fun recordingDuration(seconds: Double): String {
    val t = seconds.toLong().coerceAtLeast(0)
    return when {
        t >= 3600 -> String.format(Locale.ROOT, "%dh%02dm%02ds", t/3600, t/60%60, t%60)
        t >= 60 -> String.format(Locale.ROOT, "%dm%02ds", t/60, t%60)
        else -> t.toString() + "s"
    }
}

// Only the fixed header is needed to order the library, even for large merges.
// The writer repeats the exact boundary reading. A similar time or device name alone
// cannot identify a continuation. Ticks are relative to each file after NAS transfer.
internal data class Boundary(val time: Long, val one: Port, val two: Port)

internal data class RecordingPart(val number: Int, val firstId: String, val firstTitle: RecordingTitle)

internal data class RecordingOrder(
    val start: Long, val merged: Boolean, val first: Boundary?, val last: Boundary?,
    val fullTitle: RecordingTitle? = null
) {
    companion object {
        fun read(src: DataInputStream, load: () -> Recording): RecordingOrder {
            val version = src.readInt()
            require(version in 1..5)
            val demo = src.readBoolean()
            val count = src.readInt()
            val start = if (count > 0) src.readLong() else Long.MIN_VALUE
            if (demo || count <= 0 || version >= 3)
                return RecordingOrder(start, version == 3 || version == 5, null, null)
            src.readLong() // tick
            src.readBoolean() // input present
            fun port() = Port(src.readDouble(), src.readDouble(), src.readDouble())
            val first = Boundary(start, port(), port())
            val full = if (count == 3600) load() else null
            val last = full?.rows?.lastOrNull()?.let {
                Boundary(it.time, it.one, it.two)
            }
            return RecordingOrder(start, false, first, last, full?.titleInfo())
        }

        fun parts(entries: Map<String, RecordingOrder>): Map<String, RecordingPart> {
            val starts = entries.entries.groupBy { it.value.first }
            val ends = entries.values.groupingBy { it.last }.eachCount()
            val result = mutableMapOf<String, RecordingPart>()
            for ((id, order) in entries.entries.sortedBy { it.value.start }) {
                val end = order.last ?: continue
                if (end.time <= order.start || ends[end] != 1) continue
                val next = starts[end]?.singleOrNull() ?: continue
                val title = order.fullTitle ?: continue
                val part = result.getOrPut(id) { RecordingPart(1, id, title) }
                result[next.key] = part.copy(number = part.number + 1)
            }
            return result
        }
    }
}

// Keep the first point and decimate the evicted prefix only. Carry real
// discontinuities forward so thinning never invents gaps or bridges outages.
private class Overview<T>(val gap: (T,T) -> Boolean, val mark: (T) -> T) {
    private val points = ArrayList<Pair<T,Boolean>>()
    private var stride = 1L
    private var skip = 0L
    private var broken = false
    fun evict(old: T, next: T) {
        if (skip == 0L) {
            points.add(old to broken)
            broken = false
            if (points.size == 2048) {
                for (i in 1 until 1024) {
                    val (value, flag) = points[2*i]
                    points[i] = value to (flag || points[2*i-1].second)
                }
                broken = points.last().second
                points.subList(1024,2048).clear()
                skip = stride
                stride *= 2
            } else skip = stride
        }
        skip--
        broken = broken || gap(old,next)
    }
    fun series(tail: List<T>): List<T> {
        if (points.isEmpty()) return tail
        return buildList(points.size + tail.size) {
            for ((v,flag) in points) add(if (flag) mark(v) else v)
            tail.forEachIndexed { index,v -> add(if (index == 0 && broken) mark(v) else v) }
        }
    }
}

// Feed only accepted, synchronized output samples, before any preview reduction.
internal class RecordingPower {
    private var high = Double.NEGATIVE_INFINITY
    private var low = Double.POSITIVE_INFINITY

    fun snapshot() = RecordingPower().also { it.high = high; it.low = low }

    fun accept(watts: Double) {
        if (!watts.isFinite()) return
        high = maxOf(high, watts)
        low = minOf(low, watts)
    }

    fun title(): String {
        if (!high.isFinite()) return "Cuktech session"
        val magnitude = maxOf(kotlin.math.abs(low), kotlin.math.abs(high))
        if (magnitude == 0.0) return "Idle session"
        val value = java.math.BigDecimal.valueOf(magnitude)
            .setScale(if (magnitude < 10) 2 else 0, java.math.RoundingMode.HALF_UP)
        return value.toPlainString() + if (high > 0) " W charging session" else " W session"
    }
}

private val productId = Regex("[0-9A-Fa-f]{4}:[0-9A-Fa-f]{4}")
internal fun String.usbProduct(): String? =
    takeIf { productId.matches(it) && it.split(':').all { part -> part.toInt(16) in 1..65534 } }
        ?.uppercase(Locale.US)

internal data class RecordingTitle(
    val labels: List<String>, val power: String, val demo: Boolean,
    val merged: Boolean, val trimmed: Boolean
) {
    fun products() = if (demo) emptyList() else labels.mapNotNull { it.usbProduct() }.distinct().sorted()

    fun automatic(alias: (String) -> String): String {
        val prefix = (if (trimmed) "Trimmed · " else "") + (if (merged) "Merged · " else "")
        if (demo) return prefix + "Demo"
        val devices = labels.sorted().map { alias(it).trim() }
            .filter { it.isNotEmpty() && it != "Unidentified device" }
        return prefix + devices.joinToString(" + ").ifEmpty { power }
    }
}

class Recording(
    val demo: Boolean = false,
    val id: String = UUID.randomUUID().toString(),
    val merged: Boolean = false,
    val trimmedCopy: Boolean = false,
) {
    private val earlier = Overview<Row>({ a,b -> b.interrupted || b.time-a.time !in 1..5000L || b.tick-a.tick > 5000 }, { it.copy(interrupted = true) })
    private val earlierSignals = Overview<Signal>({ a,b -> b.interrupted || b.time-a.time !in 1..12000L }, { it.copy(interrupted = true) })
    fun allRows() = earlier.series(rows)
    fun allSignals() = earlierSignals.series(signals)
    val rows = ArrayDeque<Row>()
    val signals = ArrayDeque<Signal>()
    var wh1 = 0.0
    var wh2 = 0.0
    var input = 0.0
    var paired = 0.0
    var pairedTime = 0.0
    var seconds = 0.0
    var covered = 0.0
    var estimated = 0.0
    var excluded = 0.0
    var min = Double.MAX_VALUE
    var max = 0.0
    var gaps = 0
    var skipped = 0
    // Keep activity visible even after the powered rows leave the live window.
    var hasOutput = false
        private set
    var samples = 0
    var intervals = 0
        private set

    // Product labels are used only for the saved session title.
    val productLabels = linkedSetOf<String>()
    private var titlePower = RecordingPower()
    internal fun titleInfo() = RecordingTitle(productLabels.toList(), titlePower.title(), demo, merged, trimmedCopy)
    val total
        get() = wh1 + wh2

    val coverage
        get() = if (seconds > 0) covered * 100 / seconds else 0.0

    var orderedPower = true
        private set
    var orderedSignal = true
        private set

    fun add(r: Row) {
        val old = rows.lastOrNull()
        if (old != null) {
            val dt = (r.tick - old.tick) / 1000.0
            // A compressed join retains both samples at one elapsed time.
            if (dt < 0 || (dt == 0.0 && (!r.interrupted || r.time <= old.time))) return
            if (dt > 0) {
                intervals++
                seconds += dt
                min = minOf(min, dt)
                max = maxOf(max, dt)
                if (!r.interrupted && dt <= 2) covered += dt
                if (r.interrupted || dt > 5) {
                    excluded += dt
                    skipped++
                } else {
                    val a = (old.one.w + r.one.w) * dt / 7200
                    val b = (old.two.w + r.two.w) * dt / 7200
                    wh1 += a
                    wh2 += b
                    if (dt > 2) {
                        estimated += a + b
                        gaps++
                    }
                    if (old.input != null && r.input != null) {
                        paired += a + b
                        pairedTime += dt
                        input += (old.input.w + r.input.w) * dt / 7200
                    }
                }
            }
        }
        titlePower.accept(r.w)
        r.id1?.let(productLabels::add)
        r.id2?.let(productLabels::add)
        if (r.one.w > 0 || r.two.w > 0) hasOutput = true
        if (old != null && old.time > r.time) orderedPower = false
        samples++
        rows.add(r.copy(wh1 = wh1, wh2 = wh2))
        if (!merged && rows.size > 3600) earlier.evict(rows.removeFirst(), rows.first())
    }

    // Retain UTC in storage. Project both series onto elapsed time for history charts.
    fun historySeries(): Pair<List<Row>, List<Signal>> {
        if (intervals == rows.size - 1 || rows.isEmpty()) return rows to signals
        val origin = rows.first()
        fun plotTime(r: Row) = origin.time + (r.tick - origin.tick)
        var index = 0
        val mapped =
            signals.map { signal ->
                while (index < rows.lastIndex && rows[index + 1].time <= signal.time) index++
                val ref = rows[index]
                val next = rows.getOrNull(index + 1)
                val time = plotTime(ref) + (signal.time - ref.time)
                signal.copy(time = if (next == null) time else minOf(time, plotTime(next)))
            }
        return rows.map { it.copy(time = plotTime(it)) } to mapped
    }

    fun signal(s: Signal) {
        if (signals.isNotEmpty() && signals.last().time > s.time) orderedSignal = false
        signals.add(s)
        if (!merged && signals.size > 3600) earlierSignals.evict(signals.removeFirst(), signals.first())
    }

    fun rolling(now: Long, from: Long): Pair<Double, Double>? {
        var a = 0.0
        var b = 0.0
        var count = 0
        for (r in rows.asReversed()) {
            if (now - r.tick >= 5000 || r.tick < from || r.input == null ||
                (r.w > 0 && r.input.w < 0.1)) break
            a += r.input.w
            b += r.w
            count++
            if (r.interrupted) break
        }
        // A measured zero is valid at standby. Efficiency is hidden with idle outputs.
        if (count > 0 && a == 0.0 && b == 0.0) return 0.0 to 0.0
        return if (a > 0 && b <= a) Pair(b * 100 / a, (a - b) / count) else null
    }

    // Elements are immutable, only the active deques need copying.
    fun snapshot() = Recording(demo, id, merged, trimmedCopy).also {
        it.rows.addAll(rows)
        it.productLabels.addAll(productLabels)
        it.titlePower = titlePower.snapshot()
        it.signals.addAll(signals)
    }

    fun csv() = buildString { writeCsv(this) }

    fun writeCsv(destination: Appendable, checkpoint: (Int) -> Unit = {}) = with(destination) {
        appendLine(
            "source,utc,out1_V,out1_A,out1_W,out2_V,out2_A,out2_W,total_W,input_V,input_A,input_W,elapsed_s,interval_status,out1_factor,out2_factor,out1_Wh,out2_Wh,out1_battery_pct,out2_battery_pct"
        )
        rows.forEachIndexed { i, r ->
            if (i % 128 == 0) checkpoint(i)
            val dt = if (i == 0) 0 else r.tick - rows[i - 1].tick
            val status =
                when {
                    i == 0 -> "start"
                    r.interrupted || dt > 5000 -> "excluded"
                    dt > 2000 -> "estimated"
                    else -> "regular"
                }
            appendLine(
                listOf(
                        if (demo) "demo" else "cable",
                        Instant.ofEpochMilli(r.time),
                        r.one.v,
                        r.one.a,
                        r.one.w,
                        r.two.v,
                        r.two.a,
                        r.two.w,
                        r.w,
                        r.input?.v,
                        r.input?.a,
                        r.input?.w,
                        (r.tick - rows.first().tick) / 1000.0,
                        status,
                        r.one.factor,
                        r.two.factor,
                        r.wh1,
                        r.wh2,
                        r.battery1,
                        r.battery2,
                    )
                    .joinToString(",") { it?.toString().orEmpty() }
            )
        }
        checkpoint(rows.size)
    }

    fun write(out: DataOutputStream) =
        with(out) {
            writeInt((if (merged) 3 else 2) + if (trimmedCopy) 2 else 0)
            writeBoolean(demo)
            writeInt(rows.size)
            for (r in rows) {
                writeLong(r.time)
                writeLong(r.tick)
                writeBoolean(r.input != null)
                for (p in listOfNotNull(r.one, r.two, r.input)) {
                    writeDouble(p.v)
                    writeDouble(p.a)
                    writeDouble(p.factor)
                }
                writeUTF(r.id1.orEmpty())
                writeUTF(r.id2.orEmpty())
                writeByte(r.battery1 ?: -1)
                writeByte(r.battery2 ?: -1)
                writeBoolean(r.interrupted)
            }
            writeInt(signals.size)
            for (s in signals) {
                writeLong(s.time)
                writeInt(s.dbm)
                if (merged) writeBoolean(s.interrupted)
            }
        }

    companion object {
        const val MAX_MERGED = 100_000

        fun merge(parts: List<Recording>, removeGaps: Boolean = false): Recording {
            require(parts.size >= 2 && parts.map { it.id }.distinct().size == parts.size) {
                "Choose at least two different recordings."
            }
            require(parts.all { it.rows.isNotEmpty() && it.rows.size == it.samples }) {
                "Every session needs a complete set of power readings."
            }
            require(parts.all { it.demo == parts.first().demo }) {
                "Choose either demo or cable recordings."
            }
            val out = Recording(parts.first().demo, merged = true)
            for (part in parts.sortedBy { it.rows.first().time }) {
                val first = part.rows.first()
                val prior = out.rows.lastOrNull()
                val shared =
                    prior != null &&
                        prior.time == first.time &&
                        prior.copy(
                            tick = first.tick,
                            wh1 = first.wh1,
                            wh2 = first.wh2,
                            interrupted = first.interrupted,
                        ) == first
                require(
                    prior == null || first.time > prior.time || (shared && part.rows.size > 1)
                ) {
                    "These sessions overlap. Choose non-overlapping recordings."
                }
                val base =
                    if (prior == null) 0L
                    else if (removeGaps) prior.tick else prior.tick + (first.time - prior.time)
                part.rows.forEachIndexed { i, r ->
                    if (i != 0 || !shared) {
                        require(out.rows.size < MAX_MERGED) {
                            "Too many readings. Merge fewer sessions."
                        }
                        if (i > 0)
                            require(
                                r.time > part.rows[i - 1].time &&
                                    (r.tick > part.rows[i - 1].tick ||
                                        (r.interrupted && r.tick == part.rows[i - 1].tick))
                            ) {
                                "The recording contains a clock change."
                            }
                        out.add(
                            r.copy(
                                tick = base + (r.tick - first.tick),
                                interrupted = if (i == 0) prior != null else r.interrupted,
                            )
                        )
                    }
                }
                require(out.signals.size + part.signals.size <= MAX_MERGED) {
                    "Too many signal readings. Merge fewer sessions."
                }
                part.signals.forEachIndexed { i, s ->
                    out.signal(
                        if (i == 0 && prior != null && !shared) s.copy(interrupted = true) else s
                    )
                }
            }
            out.signals.sortBy { it.time }
            return out
        }

        fun read(id: String, src: DataInputStream): Recording =
            with(src) {
                val version = readInt()
                require(version in 1..5)
                fun battery() = if (version >= 2) readUnsignedByte().takeIf { it <= 100 } else null
                val rec = Recording(readBoolean(), id, version == 3 || version == 5, version >= 4)
                val limit = if (rec.merged) MAX_MERGED else 3600
                fun port() = Port(readDouble(), readDouble(), readDouble())
                repeat(readInt().also { require(it in 0..limit) }) {
                    val time = readLong()
                    val tick = readLong()
                    val input = readBoolean()
                    rec.add(
                        Row(
                            time,
                            tick,
                            port(),
                            port(),
                            if (input) port() else null,
                            readUTF().ifEmpty { null },
                            readUTF().ifEmpty { null },
                            battery1 = battery(),
                            battery2 = battery(),
                            interrupted = version >= 2 && readBoolean(),
                        )
                    )
                }
                repeat(readInt().also { require(it in 0..limit) }) {
                    rec.signal(Signal(readLong(), readInt(), rec.merged && readBoolean()))
                }
                rec
            }
    }
}
