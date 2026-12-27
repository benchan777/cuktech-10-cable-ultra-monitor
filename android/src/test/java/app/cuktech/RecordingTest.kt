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
    @Test fun unchangedDeviceNamesKeepTheirSyncRevision() {
        val code = "04B4:F6E8"
        fun revision() = m.prefs.getLong("usbRevision.$code", 0L)
        m.nameProduct(code, m.alias(code))
        assertEquals(0L, revision())
        m.nameProduct(code, "Desk")
        val saved = revision()
        assertTrue(saved > 0)
        m.nameProduct(code, "  Desk  ")
        assertEquals(saved, revision())
        m.nameProduct(code, "")
        val reset = revision()
        assertTrue(reset > saved)
        m.nameProduct(code, "  ")
        assertEquals(reset, revision())
    }

    @Test fun persistentProductNames() {
        val code = "04B4:F6E8"
        val off = Port(0.0,0.0)
        val on = Port(10.0,1.0)
        val old = Recording().apply { add(Row(0,0,on,off,null,id1=code)) }
        val captured = old.titleInfo()
        assertEquals(listOf(code), captured.products())
        m.nameProduct(code.lowercase(), "  Desk charger  ")
        assertEquals("Desk charger", captured.automatic(m::alias))
        val next = Recording().apply { add(Row(0,0,off,on,null,id2=code)) }
        assertEquals("Desk charger", next.titleInfo().automatic(m::alias))
        m.renameRecording(old.id,"Test run")
        m.nameProduct(code, "Updated")
        assertTrue(m.graphTitle(old).endsWith("Test run"))
        assertEquals("Updated", next.titleInfo().automatic(m::alias))
        assertEquals(listOf("04B4:F6E8","18D1:4EE1"),
            captured.copy(labels=listOf("18D1:4EE1",code,code,"0000:FFFF","invalid")).products())
        assertTrue(captured.copy(demo=true).products().isEmpty())
        m.nameProduct(code,"")
        assertEquals("USB $code", captured.automatic(m::alias))
    }

    @Test fun automaticTitlesUseAcceptedCombinedPeaks() {
        fun title(vararg values: Double) = RecordingPower().apply { values.forEach(::accept) }.title()
        assertEquals("Cuktech session", title(Double.NaN, Double.POSITIVE_INFINITY))
        assertEquals("Idle session", title(0.0))
        assertEquals("3.50 W charging session", title(3.5))
        assertEquals("10.00 W charging session", title(9.999))
        assertEquals("27 W charging session", title(26.5))
        assertEquals("0.00 W charging session", title(0.001))
        assertEquals("12 W session", title(-12.2, 0.0))
        assertEquals("12 W charging session", title(-12.2, 3.0))
        val off = Port(0.0, 0.0)
        val on = Port(10.0, 3.0)
        val rec = Recording()
        rec.add(Row(0,0,on,off,null))
        rec.add(Row(1000,1000,off,on,null))
        rec.add(Row(1000,1000,on,on,null))
        assertEquals("30 W charging session", rec.titleInfo().automatic(m::alias))
        rec.add(Row(2000,2000,on,on,null))
        val automatic = "60 W charging session"
        assertEquals(automatic, rec.snapshot().titleInfo().automatic(m::alias))
        val file = File(m.files, rec.id + ".bin")
        DataOutputStream(file.outputStream()).use { rec.write(it) }
        val old = file.readBytes()
        val cached = File(m.cacheDir, "recording-previews-v1/${file.name}-${file.length()}-${file.lastModified()}")
        cached.parentFile!!.mkdirs()
        cached.writeBytes(ByteArray(50))
        assertEquals(automatic, PreviewCache(m.cacheDir).load(file, m::load).titleInfo.automatic(m::alias))
        assertArrayEquals(old, file.readBytes())
        m.renameRecording(rec.id, "  Travel  ")
        assertTrue(m.graphTitle(m.load(file)).endsWith(" · Travel"))
        m.renameRecording(rec.id, automatic, automatic)
        assertEquals("", m.recordingName(rec.id))
        assertTrue(m.graphTitle(rec).endsWith(automatic))
        rec.add(Row(3000,3000,on,on,null,id1="291A:110A"))
        assertEquals("Anker Prime 26K 300W",rec.titleInfo().automatic(m::alias))
    }

    @Test
    fun previewCacheCanRebuildWithoutTouchingRecordings() {
        val rec = Recording().apply { add(row(0)); add(row(1)) }
        val original = File(m.files, rec.id + ".bin")
        DataOutputStream(original.outputStream()).use { rec.write(it) }
        val bytes = original.readBytes()
        val cache = PreviewCache(m.cacheDir)
        val first = cache.load(original, m::load)
        assertEquals(rec.total, first.total, 0.0)
        val disk = PreviewCache(m.cacheDir)
        assertEquals(first.points, disk.load(original) { error("cache miss") }.points)
        val sentinel = File(m.cacheDir, "other-data").apply { writeText("keep") }
        assertTrue(disk.clear())
        assertEquals("keep", sentinel.readText())
        assertArrayEquals(bytes, original.readBytes())
        var reads = 0
        disk.load(original) { reads++; m.load(it) }
        assertEquals(1, reads)
        rec.add(row(2))
        DataOutputStream(original.outputStream()).use { rec.write(it) }
        assertEquals(3, disk.load(original, m::load).samples)
    }

    @Test
    fun periodicSaveCannotOverwriteNewerFinalSave() {
        val app = m
        val controller = startRecording()
        val active = app.segment
        val base = active.rows.first().tick
        app.lastSave = tick() - 31000
        app.add(row(1).copy(tick = base + 1000))
        app.add(row(2).copy(tick = base + 2000))
        assertEquals(3, active.rows.size)
        assertTrue(app.save())
        val restored = app.load(File(app.files, active.id + ".bin"))
        assertEquals(active.rows.toList(), restored.rows.toList())
        app.radio.stop()
        controller.destroy()
    }

    @Test
    fun chartPreservesPeaksBreaksAndExactInspection() {
        val rows = List(10000) { i ->
            Point(i.toLong(), if (i == 40) 50.0 else 1.0, if (i == 80) 0.0 else 2.0, i == 57)
        }
        val points = plotPoints(rows, 0, 10000, 50, 0, 5000)
        assertTrue(points.size < 320)
        assertTrue(points.containsAll(listOf(rows.first(), rows[40], rows[57], rows[80], rows.last())))
        assertEquals(rows[90], rows.closest(90.4))
        assertEquals(rows[91], rows.closest(90.6))
        val gap = listOf(rows[0], rows[9000], rows[9001])
        assertTrue(plotPoints(gap, 0, 10000, 1, 0, 5000)[1].interrupted)
    }

    @Test
    fun recordingNamesAndTime() {
        m.segment =
            Recording().apply {
                add(row(0))
                add(row(1))
            }
        assertTrue(m.save())
        val id = m.segment.id
        m.segment = Recording()
        val file = m.history().single { it.nameWithoutExtension == id }
        val original = file.readBytes()
        m.renameRecording(id, "  Night / 1  ")
        assertEquals("Night / 1", m.recordingName(m.load(file).id))
        assertArrayEquals(original, file.readBytes())
        m.renameRecording(id, "  ")
        assertEquals("", m.recordingName(id))
        m.renameRecording(id, "Again")
        m.delete(setOf(id))
        assertEquals("", m.recordingName(id))
        val clock = java.util.Calendar.getInstance()
        clock.set(2026, 0, 1, 0, 7, 5)
        assertTrue(recordingTimeLabel(clock.timeInMillis).endsWith("12:07 AM"))
        clock.add(java.util.Calendar.HOUR_OF_DAY, 12)
        assertTrue(recordingTimeLabel(clock.timeInMillis, true).endsWith("12:07:05 PM"))
    }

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
        app.set("idleEnabled", false) // Test service lifecycle in continuous mode.
        app.add(row(0).copy(tick = tick()))
        val intent = android.content.Intent(app, CableService::class.java)
        assertEquals(android.app.Service.START_STICKY, service.onStartCommand(intent, 0, 1))
        assertEquals("Disconnect", app.notification().actions.single().title)
        assertEquals("Recording", app.recordingStatus())
        return controller
    }

    @Test
    fun liveNotification() = checkLiveNotification()

    @Test
    @Config(qualifiers = "night")
    fun liveNotificationDark() = checkLiveNotification()

    private fun checkLiveNotification() {
        val app = m
        val controller = startRecording()
        val last = app.live.rows.last()
        app.add(last.copy(time = last.time + 1000, tick = last.tick + 1000))
        val notice = app.notification()
        assertEquals("15.0 W combined", notice.extras.getString(android.app.Notification.EXTRA_TITLE))
        assertEquals("Recording · 1s", notice.extras.getString(android.app.Notification.EXTRA_SUB_TEXT))
        val expanded = notice.bigContentView.apply(app, android.widget.FrameLayout(app))
        fun text(id: Int) = expanded.findViewById<android.widget.TextView>(id).text.toString()
        assertEquals("15.0 W combined", text(R.id.live_power))
        assertEquals("OUT1 10.0 W", text(R.id.live_one))
        assertEquals("OUT2 5.0 W", text(R.id.live_two))
        assertEquals("0.004 Wh", text(R.id.live_energy))
        assertNull(app.notification(true).bigContentView)
        app.live.rows.clear()
        app.live.rows.add(last.copy(tick = tick() - 15001))
        assertEquals("Waiting for fresh readings", app.notificationText().message)
        assertNull(app.notification().bigContentView)
        app.radio.stop()
        controller.destroy()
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
        val compact = Recording.merge(listOf(c, b, a), removeGaps = true)
        assertEquals(3701.0, compact.seconds, 0.0)
        assertEquals(100.0, compact.coverage, 0.0)
        assertEquals(value.total, compact.total, 0.0)
        assertEquals(value.rows.map { it.time }, compact.rows.map { it.time })
        assertTrue(compact.rows[3701].interrupted)
        val data = ByteArrayOutputStream()
        compact.write(DataOutputStream(data))
        val restored = Recording.read(compact.id, DataInputStream(data.toByteArray().inputStream()))
        assertEquals(compact.rows, restored.rows)
        val (power, signal) = restored.historySeries()
        assertEquals(power[3700].time, power[3701].time)
        assertEquals(power[3701].time, signal.last().time)
        assertEquals(3701, restored.intervals)
        val graph = app.cuktech.viewer.openRecording(compact.csv().reader(), "joined").first()
        assertTrue(graph.rows[3701].gap)
        assertEquals(3701000L, graph.rows.last().ms)
        val nested = Recording.merge(listOf(compact, part(4000, 4010)), true)
        assertEquals(3711.0, nested.seconds, 0.0)
        val preserved = Recording.merge(listOf(value, part(4000, 4010)), true)
        assertEquals(3712.0, preserved.seconds, 0.0)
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

    @Test
    fun automaticIdleCycle() {
        val off = Port(0.0, 0.0)
        val app = m
        for (i in 0..250) {
            val r =
                row(i)
                    .copy(
                        one = off,
                        two = if (i in 50..65 || i in 100..110) Port(10.0, 1.0) else off,
                    )
            val s = Signal(r.time, -50)
            app.addSignal(s)
            app.add(r)
            if (i == 52) {
                assertTrue(app.history().isEmpty())
                assertEquals("Waiting for activity", app.activityLabel)
            }
            if (i == 53) assertEquals("Recording", app.activityLabel)
        }
        val rec = app.load(app.history().single())
        assertEquals(71, rec.samples)
        assertEquals(45000L, rec.rows.first().tick)
        assertEquals(115000L, rec.rows.last().tick)
        assertEquals(70.0, rec.seconds, 0.0)
        assertEquals("Waiting for activity", app.activityLabel)
        for (i in 251..254) app.add(row(i))
        assertEquals(2, app.history().size)
        assertEquals(246000L, app.live.rows.first().tick)
    }

    @Test
    fun gapAndSensitivity() {
        val gate = IdleGate()
        val p = IdlePolicy(threshold = 0.05, timeout = 30000)
        fun send(i: Int, w: Double) =
            gate.accept(row(i).copy(one = Port(1.0, w), two = Port(1.0, w)), p)
        for (i in 0..9) send(i, 0.04)
        assertFalse(gate.active)
        for (i in 10..13) send(i, 0.06)
        assertTrue(gate.active)
        send(14, 0.0)
        send(100, 0.0)
        assertEquals(30L, gate.remaining)
        assertTrue(gate.active)
    }

    @Test
    fun idleOnlyOptIn() {
        m.set("idleDiscard", false)
        for (i in 0..12) m.add(row(i).copy(one = Port(0.0, 0.0), two = Port(0.0, 0.0)))
        assertTrue(m.finishTail())
        assertEquals(13, m.load(m.history().single()).samples)
    }

    @Test
    fun customRecordingValues() {
        val timeout = ActivitySetting.Timeout
        assertEquals("95", timeout.parse("1:35"))
        assertEquals("1m35s", timeout.display("95"))
        for (bad in listOf("0", "1:60", "-2", "3.5", "3601", "1:3", "", "999999999999")) assertNull(
            timeout.parse(bad)
        )
        assertEquals("0.075", ActivitySetting.Threshold.parse("0,075"))
        assertNull(ActivitySetting.Threshold.parse("NaN"))
        m.set("idleConfirmation", "7")
        m.set("idleTimeout", "19")
        m.set("idleBefore", "8")
        m.set("idleAfter", "6")
        val off = Port(0.0, 0.0)
        for (i in 0..50) {
            m.add(if (i in 12..25) row(i) else row(i).copy(one = off, two = off))
            if (i == 18) assertFalse(m.recordingActive)
            if (i == 19 || i == 44) assertTrue(m.recordingActive)
            if (i == 45) assertFalse(m.recordingActive)
        }
        val saved = m.load(m.history().single())
        assertEquals(4000L, saved.rows.first().tick)
        assertEquals(31000L, saved.rows.last().tick)
        assertEquals(
            IdleGate.Event.START,
            IdleGate().accept(row(0), IdlePolicy(confirmation = 0)).first,
        )
    }
}
