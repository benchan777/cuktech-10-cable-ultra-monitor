package app.cuktech

import java.io.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RecordingSyncTest {
    private val app
        get() = RuntimeEnvironment.getApplication() as Monitor

    private fun library(key: String = "ledger") =
        RecordingSync(app, app.getSharedPreferences(key, 0))

    private val remote =
        object : SyncFolder {
            val data = linkedMapOf<String, ByteArray>()
            var offline = false
            var damaged = false
            var writes = 0

            override fun names(): Set<String> {
                if (offline) throw IOException()
                return data.keys.toSet()
            }

            override fun fetch(name: String) = if (damaged) byteArrayOf(17) else data.getValue(name)

            override fun put(name: String, bytes: ByteArray) {
                check(name !in data)
                writes++
                data[name] = bytes
            }

            override fun remove(name: String) {
                check(data.remove(name) != null)
            }
        }

    private fun record(): String {
        val r = Recording()
        r.add(Row(1700000000000, 1000, Port(5.0, 1.0), Port(9.0, 2.0), null))
        r.signal(Signal(1700000000000, -50))
        DataOutputStream(File(app.files, r.id + ".bin").outputStream()).use { r.write(it) }
        return r.id
    }

    @Test
    fun uploadPullRenameAndDeleteAcrossReplicas() {
        val a = library()
        val id = record()
        val f = File(app.files, "$id.bin")
        app.renameRecording(id, "Pixel")
        assertEquals(1, a.pending())
        a.run(remote)
        assertEquals(0, a.pending())
        a.run(remote)
        assertEquals(2, remote.writes)
        val original = f.readBytes()
        f.delete()
        app.renameRecording(id, "")
        val b = library("second")
        b.run(remote)
        assertArrayEquals(original, f.readBytes())
        assertEquals("Pixel", app.recordingName(id))
        app.renameRecording(id, "Tablet")
        b.rename(id)
        b.run(remote)
        assertEquals(3, remote.writes)
        app.renameRecording(id, "Pixel")
        a.run(remote)
        assertEquals("Tablet", app.recordingName(id))
        remote.data["unrelated.csv"] = byteArrayOf(1)
        remote.offline = true
        assertTrue(a.deleteLocal(id))
        assertThrows(IOException::class.java) { a.run(remote) }
        assertEquals(1, library().pending())
        remote.offline = false
        library().run(remote)
        assertEquals(0, library().pending())
        assertEquals(setOf("unrelated.csv", "cuktech-v1-$id.deleted"), remote.data.keys)
        f.writeBytes(original)
        b.run(remote)
        assertFalse(f.exists())
        b.run(remote)
        assertEquals(4, remote.writes)
    }

    @Test
    fun integrityAndDeletionGuards() {
        val a = library()
        val id = record()
        val f = File(app.files, "$id.bin")
        app.parts.add(id)
        a.run(remote)
        assertTrue(remote.data.isEmpty())
        app.parts.clear()
        remote.damaged = true
        assertThrows(NasError::class.java) { a.run(remote) }
        assertEquals(1, a.pending())
        remote.damaged = false
        a.run(remote)
        assertEquals(1, remote.writes)
        remote.data.clear()
        a.run(remote)
        assertTrue(f.exists())
        assertEquals(2, remote.writes)
        remote.data["cuktech-v1-$id.deleted"] = byteArrayOf()
        assertThrows(NasError::class.java) { a.run(remote) }
        assertTrue(f.exists())
        remote.data.remove("cuktech-v1-$id.deleted")
        f.delete()
        remote.damaged = true
        assertThrows(NasError::class.java) { library("another").run(remote) }
        assertFalse(f.exists())
    }

    @Test
    fun backgroundJobsRequireTrustAndCanBeDisabled() {
        val scheduler = app.getSystemService(android.app.job.JobScheduler::class.java)
        val prefs = app.getSharedPreferences("fileStation", 0)
        val fake =
            org.json.JSONArray(listOf("192.0.2.4", "5001", "tester", "/shared", "")).toString()
        prefs.edit().putBoolean("sync", true).putString("target", fake).apply()
        record()
        SyncController(app).ensureSchedule()
        assertTrue(scheduler.allPendingJobs.isEmpty())
        prefs.edit().putString("device", "fake-encrypted-data").apply()
        val controller = SyncController(app)
        controller.ensureSchedule()
        assertEquals(2, scheduler.allPendingJobs.size)
        assertTrue(scheduler.allPendingJobs.all { it.isPersisted && it.requiredNetwork != null })
        assertTrue(scheduler.allPendingJobs.any { it.isPeriodic && it.intervalMillis == 900000L })
        controller.automatic(false)
        assertTrue(scheduler.allPendingJobs.isEmpty())
        controller.disconnect()
        assertFalse(prefs.contains("device"))
    }
}
