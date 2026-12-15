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

    @Test
    fun cleanupAfterGraceAndOfflineRecovery() {
        var time = 1700000000000L
        fun device(key: String) = RecordingSync(app, app.getSharedPreferences(key, 0)) { time }
        val a = device("a")
        val first = record()
        val second = record()
        val old = File(app.files, "$first.bin")
        val bytes = old.readBytes()
        a.run(remote)
        assertTrue(a.deleteLocal(first))
        assertTrue(a.deleteLocal(second))
        a.run(remote)
        time += 7L * 86400000 - 1
        device("a").run(remote)
        assertEquals(2, remote.names().count { it.endsWith(".deleted") })
        time++
        device("a").run(remote)
        val idx = remote.names().single()
        assertTrue(idx.endsWith(".idx"))
        for (id in listOf(first, second)) assertTrue(
            remote.fetch(idx).decodeToString().contains(id)
        )
        old.writeBytes(bytes)
        device("offline").run(remote)
        assertFalse(old.exists())
        assertEquals(setOf(idx), remote.names())
        a.run(remote)
        assertEquals(setOf(idx), remote.names())
    }

    @Test
    fun migrationVerifiesBeforeCleanupAndRetriesInterruptedPublish() {
        val id = record()
        val name = "cuktech-v1-$id.deleted"
        val marker = "Cuktech deletion v1 $id".toByteArray()
        remote.data[name] = marker
        var time = 1700000000000L
        val a = RecordingSync(app, app.getSharedPreferences("legacy", 0)) { time }
        a.run(remote)
        assertEquals(setOf(name), remote.names())
        time += 7L * 86400000
        val broken =
            object : SyncFolder by remote {
                override fun fetch(name: String) =
                    if (name.endsWith(".idx")) byteArrayOf(1) else remote.fetch(name)
            }
        assertThrows(NasError::class.java) { a.run(broken) }
        assertArrayEquals(marker, remote.fetch(name))
        a.run(remote)
        assertTrue(remote.names().single().endsWith(".idx"))
        assertEquals(1, remote.writes)
    }

    @Test
    fun mergeSnapshotsAndRejectInvalidIndexes() {
        val ids = listOf(record(), record())
        val a = library()
        for (id in ids) {
            val content = "Cuktech deletions v1\n$id\n".toByteArray()
            remote.data["cuktech-deletions-v1-${content.digest()}.idx"] = content
        }
        val unrelated = "personal.idx"
        remote.data[unrelated] = byteArrayOf(9)
        remote.damaged = true
        assertThrows(NasError::class.java) { a.run(remote) }
        assertEquals(2, app.history().size)
        remote.damaged = false
        a.run(remote)
        assertTrue(app.history().isEmpty())
        val idx = remote.names().single { it != unrelated }
        assertTrue(idx.endsWith(".idx"))
        assertArrayEquals(byteArrayOf(9), remote.fetch(unrelated))
        for (id in ids) assertTrue(remote.fetch(idx).decodeToString().contains(id))
    }

    @Test
    fun readableMigrationRenameRestoreDelete() {
        val a = library()
        val id = record()
        val f = File(app.files, "$id.bin")
        val original = f.readBytes()
        a.run(remote)
        val legacy = remote.names().single()
        a.runNamed(remote)
        assertFalse(legacy in remote.data)
        val before = remote.names().single { it.endsWith(".bin") }
        assertTrue(before.startsWith("2023-11-14 22-13 UTC · Recording · "))
        app.renameRecording(id, "Pixel / dock")
        a.rename(id)
        a.runNamed(remote)
        val after = remote.names().single { it.endsWith(".bin") }
        assertEquals(before.replace("Recording", "Pixel dock"), after)
        assertArrayEquals(original, remote.fetch(after))
        val writes = remote.writes
        a.runNamed(remote)
        assertEquals(writes, remote.writes)
        f.delete()
        app.renameRecording(id, "")
        val b = library("second")
        b.runNamed(remote)
        assertArrayEquals(original, f.readBytes())
        assertEquals("Pixel / dock", app.recordingName(id))
        remote.data["unrelated.bin"] = byteArrayOf(9)
        assertTrue(b.deleteLocal(id))
        b.runNamed(remote)
        assertEquals(setOf("unrelated.bin", "cuktech-v1-$id.deleted"), remote.names())
    }

    @Test
    fun interruptedRenameKeepsOldUntilVerified() {
        val a = library()
        val id = record()
        a.runNamed(remote)
        val old = remote.names().single { it.endsWith(".bin") }
        app.renameRecording(id, "Tablet")
        a.rename(id)
        val bad =
            object : SyncFolder by remote {
                override fun fetch(name: String) =
                    if (name.contains("Tablet")) byteArrayOf(0) else remote.fetch(name)
            }
        assertThrows(NasError::class.java) { a.runNamed(bad) }
        assertTrue(old in remote.data)
        a.runNamed(remote)
        assertEquals(
            old.replace("Recording", "Tablet"),
            remote.names().single { it.endsWith(".bin") },
        )
    }

    @Test
    fun duplicateSanitizedNamesStayDistinct() {
        repeat(2) { app.renameRecording(record(), "USB: / ? * " + "測".repeat(100)) }
        library().runNamed(remote)
        val bins = remote.names().filter { it.endsWith(".bin") }
        assertEquals(2, bins.size)
        assertTrue(bins.all { it.contains("USB 測") && it.toByteArray().size <= 255 })
    }
}
