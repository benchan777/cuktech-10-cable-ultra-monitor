package app.cuktech

import android.provider.Settings
import java.io.*
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecordingTest {
    @Test
    fun historyWindowOptions() {
        assertEquals(listOf(0), historyRanges(60000))
        assertEquals(listOf(1, 5, 0), historyRanges(301000))
        assertEquals(listOf(1, 5, 15, 0), historyRanges(2700000))
    }

    private val m
        get() = RuntimeEnvironment.getApplication() as Monitor

    private fun row(i: Int) =
        Row(
            1700000000000L + i * 1000,
            i * 1000L,
            Port(10.0, 1.0),
            Port(5.0, 1.0),
            Port(20.0, 0.8),
            "05AC:7522",
            battery1 = 65,
        )

    private fun startRecording():
        org.robolectric.android.controller.ServiceController<CableService> {
        val app = m
        val controller = org.robolectric.Robolectric.buildService(CableService::class.java).create()
        val service = controller.get()
        app.foreground = true
        app.radio.running = true
        Radio::class
            .java
            .getDeclaredField("link")
            .apply { isAccessible = true }
            .set(app.radio, Link(ByteArray(12), ByteArray(16), ByteArray(16) { 1 }))
        app.add(row(0).copy(tick = tick()))
        val intent = android.content.Intent(app, CableService::class.java)
        assertEquals(android.app.Service.START_STICKY, service.onStartCommand(intent, 0, 1))
        assertEquals("Disconnect", app.notification().actions.single().title)
        assertEquals("Recording", app.recordingStatus())
        return controller
    }

    @Test
    fun notificationOnlyUpdatesForVisibleChanges() {
        val app = m
        val controller = startRecording()
        val service = controller.get()
        assertFalse(service.refreshNotification())
        val last = app.live.rows.last()
        app.add(last.copy(time = last.time + 1000, tick = last.tick + 1000, one = Port(10.0, 2.0)))
        assertTrue(service.refreshNotification())
        assertFalse(service.refreshNotification())
        app.radio.stop()
        controller.destroy()
    }

    @Test
    fun foregroundOnly() {
        val app = m
        val controller = startRecording()
        app.allowBackground(false)
        assertTrue(app.radio.running)
        app.leaveScreen(true)
        assertTrue(app.radio.running)
        app.leaveScreen(false)
        assertFalse(app.radio.running)
        assertNull(app.recoveryAddress())
        assertEquals(1, app.load(app.history().single()).samples)
        controller.destroy()
        assertEquals("Stopped", app.recordingStatus())
    }

    @Test
    fun recentsIgnoresLegacyStopPreference() {
        val app = m
        val controller = startRecording()
        assertTrue(app.backgroundEnabled)
        app.leaveScreen(false)
        controller.get().onTaskRemoved(null)
        assertTrue(app.radio.running)
        app.foreground = true
        app.set("stopOnRemoval", true)
        app.leaveScreen(false)
        assertTrue(app.radio.running)
        controller.get().onTaskRemoved(null)
        assertTrue(app.radio.running)
        assertTrue(org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock().isHeld)
        app.radio.stop()
        assertFalse(app.radio.running)
        assertFalse(org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock().isHeld)
        assertEquals(1, app.load(app.history().single()).samples)
        controller.destroy()
    }

    @Test
    fun backgroundService() {
        val app = m
        val controller = startRecording()
        val service = controller.get()
        val intent = android.content.Intent(app, CableService::class.java)
        app.foreground = false
        val lock = org.robolectric.shadows.ShadowPowerManager.getLatestWakeLock()
        assertTrue(lock.isHeld)
        app.foreground = true
        assertFalse(lock.isHeld)
        app.foreground = false
        assertTrue(lock.isHeld)
        assertEquals(
            android.app.Service.START_NOT_STICKY,
            service.onStartCommand(intent.setAction("stop"), 0, 2),
        )
        assertFalse(lock.isHeld)
        assertFalse(app.radio.running)
        controller.destroy()
    }

    @Test
    fun longRecording() {
        val app = m
        val addr = "test"
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 1)
        app.set("last", addr)
        app.set("key.$addr", "test")
        Radio::class
            .java
            .getDeclaredField("link")
            .apply { isAccessible = true }
            .set(app.radio, Link(ByteArray(12), ByteArray(16), ByteArray(16) { 1 }))
        val reference = Recording()
        for (i in 0..7500) {
            app.foreground = i < 20 || i > 7450
            if (i % 5 == 0) {
                val s = Signal(row(i).time, -50)
                app.live.signal(s)
                app.segment.signal(s)
            }
            reference.add(row(i))
            app.add(row(i))
        }
        assertTrue(app.save())
        assertEquals(3, app.history().size)
        assertEquals(3, app.parts.size)
        assertEquals(31.25, app.live.total, 1e-8)
        app.parts.clear()
        app.live = Recording()
        app.segment = Recording()
        runBlocking {
            assertFalse(app.restore("other"))
            assertTrue(app.restore(addr))
        }
        assertEquals(reference.samples, app.live.samples)
        assertEquals(reference.input, app.live.input, 1e-8)
        assertEquals(reference.wh1, app.live.wh1, 1e-10)
        assertEquals(reference.wh2, app.live.wh2, 1e-10)
        assertEquals(reference.wh1, app.live.wh1, 1e-8)
        assertEquals(reference.wh2, app.live.wh2, 1e-8)
        assertEquals(100.0, app.live.coverage, 1e-8)
        assertEquals(1501, app.live.signals.size)
        assertEquals(65, app.live.rows.first().battery1)
        assertNull(app.live.rows.first().battery2)
        app.add(row(7502))
        assertEquals(reference.total, app.live.total, 1e-8)
        assertEquals(2.0, app.live.excluded, 1e-8)
        assertTrue(
            app.load(File(app.files, app.segment.id + ".bin"))
                .csv()
                .lineSequence()
                .last { it.isNotEmpty() }
                .contains(",excluded,")
        )
        app.set("reconnect", false)
        assertNull(app.recoveryAddress())
        app.set("reconnect", true)
        assertEquals(addr, app.recoveryAddress())
        Settings.Global.putInt(app.contentResolver, Settings.Global.BOOT_COUNT, 2)
        assertNull(app.recoveryAddress())
        app.radio.stop()
        assertTrue(app.text("resume").isEmpty())
    }

    @Test
    fun legacySession() {
        val bytes = ByteArrayOutputStream()
        DataOutputStream(bytes).use {
            it.writeInt(1)
            it.writeBoolean(false)
            it.writeInt(1)
            it.writeLong(10)
            it.writeLong(5)
            it.writeBoolean(false)
            repeat(2) { _ ->
                it.writeDouble(5.0)
                it.writeDouble(1.0)
                it.writeDouble(1.0)
            }
            it.writeUTF("")
            it.writeUTF("")
            it.writeInt(0)
        }
        val sample =
            Recording.read("legacy", DataInputStream(bytes.toByteArray().inputStream()))
                .rows
                .single()
        assertNull(sample.battery1)
        assertFalse(sample.interrupted)
        assertEquals(10.0, sample.w, 0.0)
    }

    @Test
    fun mergedHistory() = runBlocking {
        fun part(start: Int, end: Int) =
            Recording().apply {
                for (i in start..end) add(row(i).copy(tick = (i - start) * 1000L))
                signal(Signal(row(start).time, -50))
            }
        val a = part(0, 2200)
        val b = part(2200, 3700)
        val c = part(3701, 3702)
        val value = Recording.merge(listOf(c, b, a))
        assertEquals(3703, value.rows.size)
        assertEquals(a.total + b.total + c.total, value.total, 1e-8)
        assertEquals(1, value.skipped)
        assertEquals(3701.0, value.pairedTime, 0.0)
        assertTrue(value.csv().contains(",excluded,"))
        assertTrue(runCatching { Recording.merge(listOf(a, part(100, 101))) }.isFailure)
        for (r in listOf(a, b, c)) {
            m.segment = r
            assertTrue(m.save())
        }
        m.segment = Recording()
        val ids = setOf(a.id, b.id, c.id)
        m.parts.add(a.id)
        assertFalse(m.merge(ids))
        m.parts.clear()
        assertTrue(m.merge(ids))
        val saved = m.history().map { m.load(it) }
        assertTrue(saved.map { it.id }.containsAll(ids))
        val merged = saved.single { it.merged }
        assertEquals(value.rows, merged.rows)
        assertEquals(value.signals, merged.signals)
    }

    @Test
    fun energyStaysOnEachOutput() {
        val rec = Recording()
        for (i in 0..3) rec.add(if (i < 2) row(i) else row(i).copy(id1 = null, id2 = "05AC:7522"))
        assertEquals(30.0 / 3600, rec.wh1, 1e-10)
        assertEquals(15.0 / 3600, rec.wh2, 1e-10)
    }
}
