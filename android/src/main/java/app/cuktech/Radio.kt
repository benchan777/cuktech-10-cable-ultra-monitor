@file:Suppress("DEPRECATION")

package app.cuktech

import android.annotation.SuppressLint
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Intent
import android.os.ParcelUuid
import java.time.Instant
import java.util.UUID
import org.json.JSONObject

val settings =
    linkedMapOf(
        202 to "Brightness",
        201 to "Screen display",
        203 to "Rotation interval",
        306 to "OUT1 safe charging",
        406 to "OUT2 safe charging",
        307 to "OUT1 UFCS",
        407 to "OUT2 UFCS",
        408 to "OUT2 SCP",
        213 to "Interface lock",
        214 to "Locked page",
    )
val defaults =
    settings.keys.associateWith {
        when (it) {
            202 -> 100
            201 -> 1
            203 -> 5
            else -> 0
        }
    }

fun allowed(key: Int, n: Int) =
    when (key) {
        202 -> n in 10..100
        203 -> n in listOf(2, 5, 8, 10)
        else -> key in settings && n in 0..1
    }

fun uuid(n: Int) = UUID.fromString("%08x-0000-1000-8000-00805f9b34fb".format(n))

val vendor = UUID.fromString("efcdab89-6745-2301-efcd-ab8967452301")
val endpoints = listOf(0x10, 0x19, 0x1a, 0x1b)

data class Found(val addr: String, val rssi: Int, val product: Int, val flags: Int) {
    val standard
        get() = product == 30415 && flags and 13 == 9

    val info
        get() =
            if (product != 30415) "Name match only"
            else
                "30415 · v${flags shr 4} · " +
                    listOf("RC4", "Secure", "Standard", "PSK")[flags shr 2 and 3] +
                    if (flags and 1 == 1) " · registered" else " · unregistered"
}

class Socket {
    var id: String? = null
    var battery: Int? = null
    var attached: Boolean? = null
    var idTime = 0L
    var levelTime = 0L
    var detached = -1
    var identity = -1
    var level = -1

    fun identify(code: String?, n: Int, t: Long) {
        if (code == null || n <= detached) return
        if (code != id) {
            if (id != null && level < n) battery = null
            identity = n
        }
        id = code
        idTime = t
    }

    fun observe(data: ByteArray, i: Int, n: Int, t: Long) {
        level = n
        levelTime = t
        attached = data.u(1) and (1 shl i) != 0
        battery = data.u(3 + i).takeIf { attached == true && it <= 100 }
        if (attached == false) {
            detached = n
            if (identity <= n) id = null
        }
    }

    fun expire(t: Long) {
        if (t - idTime >= 4000) id = null
        if (t - levelTime >= 4000) {
            battery = null
            attached = null
        }
    }
}

class Capture {
    val lines = ArrayDeque<String>()
    var load = "Idle"
    private val previous = mutableMapOf<String, ByteArray>()
    private val baseline = mutableMapOf<String, ByteArray>()

    fun add(source: String, data: ByteArray = byteArrayOf()) {
        val b = data.copyOf()
        if (source == "FE95" && b.size >= 11 && b.u(0) and 16 != 0) b.fill(0, 5, 11)
        fun differences(old: ByteArray?) =
            if (old == null) ""
            else
                (0 until maxOf(old.size, b.size))
                    .filter { old.getOrNull(it) != b.getOrNull(it) }
                    .joinToString(" ")
        val first = baseline.getOrPut(source) { b }
        val last = previous.put(source, b)
        if (lines.size >= 12000) lines.removeFirst()
        lines.add(
            "${Instant.now()},$load,$source,${b.hex()},${differences(last)},${differences(first)}"
        )
    }

    fun csv() = "utc,load,source,hex,changed_offsets,baseline_offsets\n" + lines.joinToString("\n")
}

data class Request(
    val key: Int,
    val value: Int? = null,
    val expected: Int? = null,
    val retry: Boolean = false,
) {
    fun packet(tid: Int): ByteArray {
        val body =
            when {
                key == 0 -> bytes(4, 2, 2, 0, 2, 5, 0, 2, 6, 0, 2, 12, 0)
                retry && key in 213..214 -> bytes(1, 2, key % 100, 0)
                else -> bytes(1, key / 100, key % 100, 0, 1, 16, value ?: 0)
            }
        return word(0x2000 + 5 + body.size) + word(tid) + bytes(if (value == null) 2 else 0) + body
    }
}

@SuppressLint("MissingPermission")
class Radio(val m: Monitor) {
    val h = m.handler
    private val adapter
        get() = m.getSystemService(BluetoothManager::class.java).adapter

    var state = "Disconnected"
    var running = false
    var scanning = false
    var ready = false
    var passive = false
    var target: Found? = null
    var wanted: String? = null
    val nearby = linkedMapOf<String, Found>()
    var firmware = "—"
    var rssi: Int? = null
    var info = ""
    var capture = Capture()
    var sockets = Array(2) { Socket() }
    var ratioStart = 0L
    val values = mutableMapOf<Int, Int>()
    val results = mutableMapOf<Int, String>()
    val raw = mutableMapOf<Int, String>()
    val counts = mutableMapOf<String, Int>()
    private val previous = mutableMapOf<Int, ByteArray>()
    private val changedOffsets = mutableMapOf<Int, MutableSet<Int>>()

    private fun inspect(field: Field) {
        val key = field.key
        if (field.data.size > 256 || previous.size >= 64 && key !in previous) return
        val data =
            if (key in listOf(205, 209, 212))
                runCatching { field.data.decodeToString().checked(if (key == 209) 14 else 11) }
                    .getOrDefault(field.data)
            else field.data
        val offsets =
            when (key) {
                209 -> listOf(0, 5, 6, 11, 12)
                205 -> listOf(0, 2, 9)
                212 -> listOf(0, 9)
                else -> data.indices.toList()
            }
        val changes = changedOffsets.getOrPut(key) { sortedSetOf() }
        previous.put(key, data)?.let { prior ->
            changes.addAll(
                offsets.filter { it < data.size && it < prior.size && data[it] != prior[it] }
            )
        }
    }

    private val newest = mutableMapOf<Int, Int>()
    private val chars = mutableMapOf<Int, BluetoothGattCharacteristic>()
    private val queue = ArrayDeque<() -> Boolean>()
    private var executing = false
    private var gatt: BluetoothGatt? = null
    private var scanner: BluetoothLeScanner? = null
    private var lastSignal = 0L
    private var generation = 0
    private var login: Login? = null
    private var remember: ByteArray? = null
    private var link: Link? = null
    private val wires = mutableMapOf<Int, Channel>()
    private var tid = 0
    private var started = 0L
    private var pending: Request? = null
    private val requests = ArrayDeque<Request>()
    private var input: Port? = null
    private var inputTime = 0L
    val active
        get() = link != null

    val busy
        get() = pending != null || login != null

    val address
        get() = target?.addr ?: m.text("last")

    val saved
        get() = m.prefs.contains("key.$address")

    var note = ""
    var failedKey: String? = null

    private fun status(msg: String) {
        state = msg
        m.record(msg)
    }

    fun report() = buildString {
        appendLine("Cuktech Android 0.15.0 beta 1 · C2C615U · $state")
        appendLine("Firmware $firmware · ${target?.info.orEmpty()}\n$info")
        previous.forEach { (k, data) ->
            appendLine(
                "${k/100}.${k%100} · ${data.size} B · changed offsets ${changedOffsets[k]?.joinToString()}"
            )
        }
        results.forEach { (k, v) -> appendLine("${settings[k]} · $v") }
        counts.forEach { (k, v) -> appendLine("$k · $v") }
        append(m.log.joinToString("\n"))
    }

    private fun count(s: String) {
        counts[s] = (counts[s] ?: 0) + 1
    }

    fun scan(auto: String? = null) {
        if (running || m.demo) return
        wanted = auto
        running = true
        nearby.clear()
        if (!startScan() || m.service != null) return
        runCatching { m.startForegroundService(Intent(m, CableService::class.java)) }
            .onFailure { stop("Open the app to start Bluetooth") }
    }

    private fun startScan(): Boolean {
        return try {
            scanner = requireNotNull(adapter.bluetoothLeScanner)
            scanning = true
            scanner!!.startScan(
                listOf(
                    ScanFilter.Builder().setDeviceName("C2C615U").build(),
                    ScanFilter.Builder()
                        .setServiceData(
                            ParcelUuid(uuid(0xfe95)),
                            bytes(0, 0, 207, 118),
                            bytes(0, 0, 255, 255),
                        )
                        .build(),
                ),
                ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build(),
                scanCallback,
            )
            status(if (wanted == null) "Scanning" else "Waiting for your cable")
            true
        } catch (e: Exception) {
            stop("Check Bluetooth and Nearby devices access")
            false
        }
    }

    private fun endScan() {
        scanning = false
        runCatching { scanner?.stopScan(scanCallback) }
        scanner = null
    }

    private val scanCallback =
        object : ScanCallback() {
            override fun onScanFailed(errorCode: Int) {
                if (scanning) stop("Scan failed · $errorCode")
            }

            override fun onScanResult(type: Int, result: ScanResult) {
                if (!scanning) return
                val data =
                    result.scanRecord?.getServiceData(ParcelUuid(uuid(0xfe95))) ?: byteArrayOf()
                val product =
                    if (data.size >= 5 && (data.u(0) and 16 == 0 || data.size >= 11)) data.le(2)
                    else 0
                if (product != 30415 && result.scanRecord?.deviceName != "C2C615U") return
                val addr = result.device.address
                val found = Found(addr, result.rssi, product, if (product == 0) 0 else data.u(1))
                if (passive) {
                    if (addr == address) {
                        capture.add("FE95", data)
                        m.changed()
                    }
                    return
                }
                nearby[addr] = found
                m.changed()
                if (addr == wanted && found.standard) connect(found)
            }
        }

    fun listen(item: Found) {
        if (!scanning || item.product != 30415) return
        passive = true
        target = item
        wanted = null
        capture = Capture()
        status("Listening · advertisements")
    }

    fun connect(item: Found) {
        if (!scanning) return
        if (m.resumeAddress == item.addr) m.record("Resuming recording") else if (!m.reset()) return
        endScan()
        target = item
        rssi = item.rssi
        firmware = "—"
        info = ""
        status("Connecting")
        try {
            gatt =
                requireNotNull(
                    adapter
                        .getRemoteDevice(item.addr)
                        .connectGatt(
                            m,
                            false,
                            callback,
                            BluetoothDevice.TRANSPORT_LE,
                            BluetoothDevice.PHY_LE_1M_MASK,
                            h,
                        )
                )
            h.postDelayed(timeout, 15000)
        } catch (e: Exception) {
            stop("Connection unavailable")
        }
    }

    private val timeout = Runnable { lost("Bluetooth operation timed out") }
    private val loginTimeout = Runnable {
        failedKey = address
        stop("Authentication timed out · reconnect")
    }

    private fun clear() {
        generation++
        h.removeCallbacks(timeout)
        h.removeCallbacks(loginTimeout)
        h.removeCallbacks(requestTimeout)
        val old = gatt
        gatt = null
        runCatching {
            old?.disconnect()
            old?.close()
        }
        queue.clear()
        executing = false
        chars.clear()
        ready = false
        rssi = null
        login = null
        link = null
        remember?.fill(0)
        remember = null
        wires.clear()
        requests.clear()
        pending = null
        newest.clear()
        input = null
        sockets = Array(2) { Socket() }
        values.clear()
        results.clear()
        raw.clear()
        changedOffsets.clear()
        previous.clear()
        note = ""
        m.service?.syncPower()
    }

    fun stop(reason: String = "Disconnected") {
        endScan()
        clear()
        if (!m.demo && m.save()) m.segment = Recording()
        m.endRecovery()
        passive = false
        running = false
        wanted = null
        nearby.clear()
        m.stopService(Intent(m, CableService::class.java))
        status(reason)
    }

    private fun lost(reason: String) {
        if (!running) return
        if (ready && m.pref("notify")) runCatching { m.notices.notify(2, m.notification(true)) }
        if (passive || !m.pref("reconnect", true)) {
            stop(reason)
            return
        }
        wanted = address
        if (m.live.rows.isNotEmpty() && (active || m.resumeAddress == address)) {
            m.save()
            m.resumeAddress = address
        }
        clear()
        status("$reason · retrying")
        val gen = generation
        h.postDelayed({ if (running && gen == generation) startScan() }, 6000)
    }

    private fun enqueue(action: () -> Boolean) {
        queue.add(action)
        drain()
    }

    private fun drain() {
        if (executing || queue.isEmpty() || gatt == null) return
        executing = true
        h.postDelayed(timeout, 8000)
        if (!runCatching { queue.removeFirst()() }.getOrDefault(false))
            lost("GATT operation refused")
    }

    private fun done() {
        h.removeCallbacks(timeout)
        executing = false
        drain()
    }

    private fun read(id: Int) {
        val c = chars[id] ?: return
        enqueue { gatt!!.readCharacteristic(c) }
    }

    fun firmware() {
        read(4)
    }

    fun mark(load: String) {
        capture.load = load
        capture.add("Mark")
        read(5)
        read(-1)
        m.changed()
    }

    private fun subscribe(id: Int) {
        val c = chars[id] ?: return
        enqueue {
            val d = requireNotNull(c.getDescriptor(uuid(0x2902)))
            d.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            gatt!!.setCharacteristicNotification(c, true) && gatt!!.writeDescriptor(d)
        }
    }

    private fun send(id: Int, b: ByteArray) {
        enqueue {
            val c = chars.getValue(id)
            c.writeType = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            c.value = b
            gatt!!.writeCharacteristic(c)
        }
    }

    private fun code(c: BluetoothGattCharacteristic) =
        if (c.uuid == vendor) -1 else c.uuid.toString().substring(4, 8).toInt(16)

    private val callback =
        object : BluetoothGattCallback() {
            override fun onConnectionStateChange(g: BluetoothGatt, s: Int, newState: Int) {
                if (g !== gatt) return
                if (s != 0 || newState == BluetoothProfile.STATE_DISCONNECTED)
                    lost("Link lost · $s")
                else if (newState == BluetoothProfile.STATE_CONNECTED && !g.discoverServices())
                    lost("Service discovery failed")
            }

            override fun onServicesDiscovered(g: BluetoothGatt, s: Int) {
                if (g !== gatt) return
                h.removeCallbacks(timeout)
                if (s != 0) {
                    lost("Discovery error · $s")
                    return
                }
                info = buildString {
                    for (service in g.services) {
                        appendLine(service.uuid)
                        for (c in service.characteristics) {
                            val id = code(c)
                            if (
                                (service.uuid == uuid(0xfe95) && c.uuid == uuid(id)) ||
                                    (service.uuid == vendor && (id == -1 || c.uuid == uuid(0x5f01)))
                            )
                                chars[id] = c
                            val props =
                                mapOf(
                                    2 to "read",
                                    4 to "write NR",
                                    8 to "write",
                                    16 to "notify",
                                    32 to "indicate",
                                )
                            appendLine(
                                "  ${c.uuid}  " +
                                    props
                                        .filterKeys { c.properties and it != 0 }
                                        .values
                                        .joinToString()
                            )
                        }
                    }
                }
                ready = true
                status(if (passive) "Listening · GATT" else "Connected · read only")
                firmware()
                if (passive) {
                    listOf(5, 26, 27, 28, 0x5f01).forEach { subscribe(it) }
                    mark(capture.load)
                } else if (saved && failedKey != address && target?.standard == true)
                    authenticate("", false)
            }

            override fun onCharacteristicRead(
                g: BluetoothGatt,
                c: BluetoothGattCharacteristic,
                s: Int,
            ) {
                if (g !== gatt) return
                val id = code(c)
                if (s == 0 && id == 4) {
                    firmware =
                        c.value.decodeToString().substringBefore('\u0000').filter { it in ' '..'~' }
                    m.record("Firmware $firmware")
                } else if (s == 0 && passive) capture.add("Read %04X".format(id), c.value)
                else m.record("Read error · $s")
                done()
            }

            override fun onReadRemoteRssi(g: BluetoothGatt, r: Int, s: Int) {
                if (g !== gatt) return
                if (s == 0 && r in -127..0) {
                    rssi = r
                    if (active) {
                        val point = Signal(now(), r)
                        m.live.signal(point)
                        m.segment.signal(point)
                    }
                }
                done()
            }

            override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, s: Int) {
                if (g !== gatt) return
                if (s != 0 && !passive) {
                    stop("Subscription failed · $s")
                    return
                }
                m.record("Subscription %04X · status $s".format(code(d.characteristic)))
                done()
            }

            override fun onCharacteristicWrite(
                g: BluetoothGatt,
                c: BluetoothGattCharacteristic,
                s: Int,
            ) {
                if (g !== gatt) return
                if (s != 0) lost("Write error · $s") else done()
            }

            override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
                if (g === gatt) receive(code(c), c.value.copyOf())
            }

            override fun onCharacteristicChanged(
                g: BluetoothGatt,
                c: BluetoothGattCharacteristic,
                value: ByteArray,
            ) {
                if (g === gatt) receive(code(c), value)
            }
        }

    fun resetInput() {
        input = null
        inputTime = 0
        ratioStart = tick()
    }

    fun pulse() {
        val t = tick()
        sockets.forEach { it.expire(t) }
        if (ready && !busy && t - lastSignal >= 5000 && !executing) {
            lastSignal = t
            enqueue { gatt!!.readRemoteRssi() }
        }
    }

    fun forget() {
        runCatching { m.vault.forget(address) }
            .onSuccess {
                m.clearCheckpoint()
                m.record("Saved key removed")
            }
            .onFailure { m.record("Could not remove saved key") }
    }

    fun authenticate(text: String, save: Boolean) {
        if (!ready || busy || active || passive || target?.standard != true) return
        if (!endpoints.all { chars[it]?.properties?.and(20) == 20 }) {
            status("Missing Xiaomi characteristics")
            return
        }
        val token =
            if (text.isBlank()) m.vault.load(address)
            else runCatching { text.trim().decode(12) }.getOrNull()
        if (token == null) {
            status("Enter a valid 24-character token")
            return
        }
        login = Login(token)
        if (save && text.isNotBlank()) remember = token
        status("Verifying cable")
        h.postDelayed(loginTimeout, 15000)
        endpoints.forEach { subscribe(it) }
        login?.let {
            send(16, bytes(36, 0, 0, 0))
            send(25, it.begin())
        }
    }

    private fun receive(id: Int, b: ByteArray) {
        if (passive) {
            capture.add("Notify %04X".format(id), b)
            return
        }
        val flow = login
        if (flow != null) {
            try {
                if (id == 25) flow.process(b) { send(id, it) }
                if (id == 16) {
                    link = flow.accept(b)
                    login = null
                    failedKey = null
                    h.removeCallbacks(loginTimeout)
                    remember?.let { key ->
                        runCatching { m.vault.save(address, key) }
                            .onFailure { m.record("Key unavailable · session only") }
                        key.fill(0)
                        remember = null
                    }
                    status("Authenticated")
                    loadSettings()
                }
            } catch (e: Exception) {
                failedKey = address
                stop("Authentication failed · reconnect to retry")
            }
            return
        }
        val secure = link ?: return
        if (id !in 26..27) return
        val message =
            try {
                wires.getOrPut(id) { Channel() }.receive(b) { send(id, it) } ?: return
            } catch (e: Exception) {
                wires.remove(id)
                count("Fragment errors")
                return
            }
        try {
            val frame = secure.read(message)
            count("Verified ${message.size} B · opcode ${frame.op}")
            if (frame.reordered) count("Verified out of order")
            if (frame.op == 4) {
                update(frame)
                return
            }
            val req = pending ?: return
            if (
                frame.tid != tid ||
                    frame.p.u(1) shr 4 != 2 ||
                    frame.op != (if (req.value == null) 3 else 1)
            )
                return
            m.record("#$tid reply · ${tick()-started} ms")
            if (req.value != null) {
                val ack =
                    frame.p
                        .drop(5)
                        .toByteArray()
                        .contentEquals(bytes(1, req.key / 100, req.key % 100, 0, 0, 0))
                m.record(if (ack) "Write acknowledged" else "Checking unconfirmed write")
                requests.addFirst(Request(req.key, expected = req.value))
            } else {
                update(frame)
                val k = req.key
                if (k != 0 && newest[k] != frame.counter && (newest[k] ?: -1) < frame.counter) {
                    retry(req)
                    return
                }
                if (k != 0) {
                    val value = values[k]
                    val last = m.text("confirmed.$address.$k")
                    note =
                        when {
                            newest[k] != frame.counter -> "Newer reading"
                            req.expected != null && req.expected == value -> {
                                m.set("confirmed.$address.$k", value.toString())
                                "Confirmed"
                            }
                            req.expected != null -> "Different value reported"
                            last.isEmpty() -> "Available"
                            last == value.toString() -> "Retained"
                            else -> "Changed"
                        }
                    results[k] = note
                    m.record("${settings[k]} = $value · $note")
                }
            }
            complete()
        } catch (e: Exception) {
            count("Rejected packets")
            m.record("Packet rejected · ${message.size} B · pending ${pending?.key?:0}")
        }
    }

    private fun cache(k: Int) = "setting.$address.$firmware.$k"

    fun cached(k: Int) = m.text(cache(k)).toIntOrNull()

    private fun update(frame: Frame) {
        val t = tick()
        sockets.forEach { it.expire(t) }
        val n = frame.counter
        val fields = frame.fields().filter { n > (newest[it.key] ?: -1) }
        for (f in
            fields.sortedBy {
                when (it.key) {
                    209 -> 0
                    205 -> 1
                    212 -> 3
                    206 -> 4
                    else -> 2
                }
            }) {
            val k = f.key
            if (k in settings && f.type in 0..1 && f.data.size == 1) {
                val v = f.data.u(0)
                if (allowed(k, v) || k == 203 && v == 0 || k == 202 && v < 10) {
                    values[k] = v
                    newest[k] = n
                    m.set(cache(k), v.toString())
                    if (k in 213..214) m.set("support." + cache(k), true)
                }
                continue
            }
            if (k !in settings) inspect(f)
            if (f.type != 10 || f.data.size > 512) continue
            val text = f.data.decodeToString()
            raw[k] = text
            runCatching {
                    when (k) {
                        209 -> {
                            val b = text.checked(14)
                            sockets.forEachIndexed { i, s -> s.identify(b.usb(1 + i * 6), n, t) }
                            count("USB reports")
                        }
                        205 -> {
                            val b = text.checked(11)
                            input = b.port(5)
                            inputTime = t
                            sockets.forEachIndexed { i, s ->
                                val old = s.attached
                                s.observe(b, i, n, t)
                                if (old != null && old != s.attached) ratioStart = t
                            }
                        }
                        212,
                        206 -> {
                            if (
                                n <= (newest[212] ?: -1) || k == 206 && fields.any { it.key == 212 }
                            )
                                return@runCatching
                            val (a, b) =
                                if (k == 212) {
                                    val data = text.checked(11)
                                    data.port(1) to data.port(5)
                                } else {
                                    val json = JSONObject(text)
                                    fun port(label: String) =
                                        json.getJSONObject(label).let {
                                            Port(it.getDouble("volts"), it.getDouble("amps"))
                                        }
                                    port("OUT1") to port("OUT2")
                                }
                            val previous = m.live.rows.lastOrNull()
                            if (previous != null && t - previous.tick > 2000)
                                m.record("Output gap · ${t-previous.tick} ms")
                            m.add(
                                Row(
                                    now(),
                                    t,
                                    a.copy(factor = m.factor(1)),
                                    b.copy(factor = m.factor(2)),
                                    input.takeIf { t - inputTime <= 2000 },
                                    sockets[0].id,
                                    sockets[1].id,
                                    battery1 = sockets[0].battery,
                                    battery2 = sockets[1].battery,
                                )
                            )
                            newest[212] = n
                            if (m.live.samples == 1 || m.live.samples % 60 == 0)
                                m.record("Output stream · sample ${m.live.samples}")
                        }
                    }
                    newest[k] = n
                }
                .onFailure { count("Invalid field $k") }
        }
        m.changed()
    }

    private val requestTimeout = Runnable {
        pending?.let {
            m.record("#$tid timed out")
            retry(it)
        }
    }

    private fun retry(req: Request) {
        val k = req.key
        if (req.value != null) requests.addFirst(Request(k, expected = req.value))
        else if (!req.retry && k != 0) requests.addFirst(req.copy(retry = true))
        else {
            note = "No confirmation"
            results[k] = note
            if (k in 213..214) m.set("support." + cache(k), false)
        }
        complete()
    }

    private fun complete() {
        h.removeCallbacks(requestTimeout)
        wires.remove(26)
        pending = null
        next()
    }

    private fun next() {
        m.changed()
        val session = link ?: return
        if (pending != null || requests.isEmpty()) return
        val req = requests.removeFirst()
        pending = req
        tid = tid % 65534 + 1
        started = tick()
        m.record(
            "#$tid " +
                (if (req.value == null) "Read " else "Write ") +
                (settings[req.key] ?: "power")
        )
        try {
            val encrypted = session.send(req.packet(tid))
            h.postDelayed(requestTimeout, 4000)
            send(26, wires.getOrPut(26) { Channel() }.start(0, encrypted))
        } catch (e: Exception) {
            stop("Secure session ended · reconnect")
        }
    }

    fun loadSettings() {
        if (!active || busy) return
        settings.keys.forEach { k ->
            if (k in 213..214 && !m.pref("support." + cache(k), firmware != "2.1.1_0016"))
                results[k] = "Manual only"
            else requests.add(Request(k))
        }
        next()
    }

    fun refresh(k: Int = 0) {
        if (active && !busy && (k == 0 || k in settings)) {
            requests.add(Request(k))
            next()
        }
    }

    fun change(k: Int, v: Int) {
        if (k == 214 && values[213] != 1 || k == 203 && values[213] == 1) return
        if (!allowed(k, v) || values[k] == null || v == values[k]) return
        if (m.demo) {
            values[k] = v
            m.changed()
            return
        }
        if (active && !busy) {
            values.remove(k)
            note = "Checking change…"
            requests.add(Request(k, v))
            next()
        }
    }
}
