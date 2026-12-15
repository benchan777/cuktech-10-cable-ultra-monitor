package app.cuktech

import java.io.*
import java.time.Instant
import java.util.Locale
import java.util.UUID

fun Double.f(d: Int = 1) = "%.${d}f".format(Locale.US, this)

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
        "05AC:7522" -> "iPhone Duo"
        "05AC:7122" -> "iPad Mini A20 Pro"
        "18D1:4EE1" -> "Google Pixel"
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

data class Signal(val time: Long, val dbm: Int)

class Recording(val demo: Boolean = false, val id: String = UUID.randomUUID().toString()) {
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
    var samples = 0
    val devices = mutableMapOf<String, Double>()
    val total
        get() = wh1 + wh2

    val coverage
        get() = if (seconds > 0) covered * 100 / seconds else 0.0

    private fun credit(before: String?, after: String?, amount: Double) {
        if (amount == 0.0) return
        val key = if (before == after) before.orEmpty() else ""
        devices[key] = (devices[key] ?: 0.0) + amount
    }

    fun add(r: Row) {
        val old = rows.lastOrNull()
        if (old != null) {
            val dt = (r.tick - old.tick) / 1000.0
            if (dt <= 0) return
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
                credit(old.id1, r.id1, a)
                credit(old.id2, r.id2, b)
                if (old.input != null && r.input != null) {
                    paired += a + b
                    pairedTime += dt
                    input += (old.input.w + r.input.w) * dt / 7200
                }
            }
        }
        samples++
        rows.add(r.copy(wh1 = wh1, wh2 = wh2))
        if (rows.size > 3600) rows.removeFirst()
    }

    fun signal(s: Signal) {
        signals.add(s)
        if (signals.size > 3600) signals.removeFirst()
    }

    fun rolling(now: Long, from: Long): Pair<Double, Double>? {
        var a = 0.0
        var b = 0.0
        var count = 0
        for (r in rows.asReversed()) {
            if (now - r.tick >= 5000 || r.tick < from || r.input == null || r.input.w < 0.1) break
            a += r.input.w
            b += r.w
            count++
            if (r.interrupted) break
        }
        return if (a > 0 && b <= a) Pair(b * 100 / a, (a - b) / count) else null
    }

    fun csv() = buildString {
        appendLine(
            "source,utc,out1_V,out1_A,out1_W,out2_V,out2_A,out2_W,total_W,input_V,input_A,input_W,elapsed_s,interval_status,out1_factor,out2_factor,out1_Wh,out2_Wh,out1_battery_pct,out2_battery_pct"
        )
        rows.forEachIndexed { i, r ->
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
    }

    fun write(out: DataOutputStream) =
        with(out) {
            writeInt(2)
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
            }
        }

    companion object {
        fun read(id: String, src: DataInputStream): Recording =
            with(src) {
                val version = readInt()
                require(version in 1..2)
                fun battery() = if (version >= 2) readUnsignedByte().takeIf { it <= 100 } else null
                val rec = Recording(readBoolean(), id)
                fun port() = Port(readDouble(), readDouble(), readDouble())
                repeat(readInt().also { require(it in 0..3600) }) {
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
                repeat(readInt().also { require(it in 0..3600) }) {
                    rec.signal(Signal(readLong(), readInt()))
                }
                rec
            }
    }
}
