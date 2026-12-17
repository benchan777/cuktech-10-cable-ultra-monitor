package app.cuktech

import java.io.*
import org.junit.Assert.*
import org.junit.Test

class ProtocolTest {
    @Test
    fun ankerPowerBanks() {
        assertEquals("Anker Prime 26K 300W", deviceName(bytes(0x29, 0x1A, 0x11, 0x0A).usb(0)))
        assertEquals("Anker Prime 27K 250W", deviceName(bytes(0x04, 0xB4, 0xF6, 0x65).usb(0)))
        assertEquals("Anker MagGo 2 Pro 10K 25W", deviceName(bytes(0x29, 0x1A, 0, 1).usb(0)))
        assertEquals("USB 04B4:F6E8", deviceName("04B4:F6E8"))
        assertEquals("USB 291A:1340", deviceName("291A:1340"))
    }

    @Test
    fun appleModels() {
        assertEquals("iPad Mini A20 Pro", deviceName("05AC:7122"))
        assertEquals("iPhone Duo", deviceName("05AC:7522"))
        assertEquals("iPhone 17 Pro", deviceName(bytes(5, 172, 117, 25).usb(0)))
        assertEquals("Apple 05AC:7518", deviceName("05AC:7518"))
    }

    private val local = ByteArray(16) { it.toByte() }
    private val remote = ByteArray(16) { (16 + it).toByte() }
    private val token = ByteArray(12) { it.toByte() }
    private val proof =
        bytes(
            153,
            147,
            111,
            28,
            154,
            10,
            29,
            205,
            163,
            115,
            208,
            20,
            23,
            44,
            203,
            244,
            101,
            100,
            38,
            141,
            43,
            86,
            192,
            47,
            14,
            243,
            236,
            110,
            173,
            84,
            67,
            51,
        )
    private val answer =
        bytes(
            110,
            173,
            139,
            131,
            81,
            21,
            161,
            74,
            121,
            149,
            116,
            118,
            197,
            250,
            198,
            226,
            149,
            106,
            137,
            110,
            226,
            57,
            85,
            179,
            82,
            24,
            239,
            212,
            13,
            104,
            70,
            49,
        )

    private fun authorize(key: ByteArray): Link {
        val flow = Login(key, local)
        assertArrayEquals(bytes(0, 0, 0, 11, 1, 0), flow.begin())
        val writes = mutableListOf<ByteArray>()
        fun rx(b: ByteArray) {
            writes.clear()
            flow.process(b) { writes.add(it) }
        }
        rx(bytes(0, 0, 1, 1))
        assertArrayEquals(word(1) + local, writes.single())
        rx(bytes(0, 0, 1, 0))
        rx(bytes(0, 0, 0, 13, 1, 0))
        rx(word(1) + remote)
        rx(bytes(0, 0, 0, 12, 2, 0))
        rx(word(1) + proof.copyOf(18))
        rx(word(2) + proof.copyOfRange(18, 32))
        assertArrayEquals(bytes(0, 0, 0, 10, 2, 0), writes.last())
        rx(bytes(0, 0, 1, 1))
        assertArrayEquals(answer, writes.flatMap { it.drop(2) }.toByteArray())
        rx(bytes(0, 0, 1, 0))
        return flow.accept(bytes(33, 0, 0, 0))
    }

    @Test
    fun macVectors() {
        val link = authorize(token)
        assertArrayEquals(
            bytes(0, 0, 125, 119, 10, 189, 192, 75, 203, 128, 117),
            link.send(bytes(5, 32, 1, 0, 240)),
        )
        val incoming = bytes(0, 0, 175, 10, 189, 193, 98, 160, 83, 144, 176)
        assertThrows(IllegalArgumentException::class.java) {
            link.read(incoming.copyOf().apply { this[3] = 0 })
        }
        assertEquals(240, link.read(incoming).op)
        assertThrows(IllegalArgumentException::class.java) { link.read(incoming) }
        assertThrows(IllegalArgumentException::class.java) { authorize(ByteArray(12) { 42 }) }
    }

    @Test
    fun power() {
        val b = bytes(0, 78, 32, 11, 184, 35, 40, 7, 208, 0)
        val field = (b + bytes(b.sum())).hex()
        val frame =
            Frame(0, bytes(33, 32, 1, 0, 4, 1, 2, 12, 0, 22, 160) + field.toByteArray(), false)
        val value = frame.fields().single()
        assertEquals(212, value.key)
        val data = value.data.decodeToString().checked(11)
        assertEquals(78.0, data.port(1).w + data.port(5).w, 1e-8)
        assertThrows(IllegalArgumentException::class.java) { ("1" + field.drop(1)).checked(11) }
    }

    @Test
    fun controls() {
        assertArrayEquals(bytes(12, 32, 4, 0, 0, 1, 2, 2, 0, 1, 16, 10), Request(202, 10).packet(4))
        assertFalse(allowed(202, 9))
        assertFalse(allowed(203, 0))
        assertFalse(allowed(308, 1))
        assertTrue(allowed(408, 1))
        val field =
            Frame(1, bytes(14, 32, 4, 0, 3, 1, 2, 2, 0, 0, 0, 1, 16, 10), false).fields().single()
        assertEquals(10, field.data.u(0))
    }

    @Test
    fun energy() {
        val r = Recording()
        for (t in listOf(0L, 1000L, 4000L, 10000L)) {
            r.add(
                Row(
                    t,
                    t,
                    Port(20.0, 1.0, 1.1),
                    Port(9.0, 2.0),
                    Port(20.0, 2.2),
                    "05AC:7522",
                    "18D1:4EE1",
                )
            )
        }
        assertEquals(160.0 / 3600, r.total, 1e-10)
        assertEquals(120.0 / 3600, r.estimated, 1e-10)
        assertEquals(6.0, r.excluded, 0.0)
        assertEquals(10.0, r.coverage, 0.0)
        assertEquals(176.0 / 3600, r.input, 1e-10)
        assertEquals(4.0, r.rolling(10001, 0)!!.second, 0.0001)
        val out = ByteArrayOutputStream()
        r.signal(Signal(1, -60))
        r.write(DataOutputStream(out))
        val copy = Recording.read(r.id, DataInputStream(out.toByteArray().inputStream()))
        assertEquals(r.wh1, copy.wh1, 1e-10)
        assertEquals(r.wh2, copy.wh2, 1e-10)
        assertEquals(r.csv(), copy.csv())
        assertFalse(copy.csv().contains("05AC"))
        assertEquals(-60, copy.signals.first().dbm)
    }

    @Test
    fun battery() {
        val s = Socket()
        s.identify("05AC:7522", 1, 1000)
        s.observe(bytes(0, 1, 0, 65, 0), 0, 2, 1010)
        assertEquals(65, s.battery)
        s.observe(bytes(0, 0, 0, 65, 0), 0, 3, 1020)
        s.identify("05AC:7522", 2, 1025)
        assertNull(s.id)
        assertNull(s.battery)
        s.identify("18D1:4EE1", 4, 1030)
        s.expire(5030)
        assertNull(s.id)
    }
}
