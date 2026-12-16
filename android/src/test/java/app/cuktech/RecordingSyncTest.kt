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

    @Test fun signInNoticeClearsAndIgnoresTimeouts() {
        for (code in listOf(106, 107, 119, 150)) assertFalse(requiresNasSignIn(code))
        for (code in listOf(400, 403, 404, 406)) assertTrue(requiresNasSignIn(code))
        org.robolectric.Shadows.shadowOf(app as android.app.Application)
            .grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS)
        app.sync.signInNeeded(true)
        app.sync.signInNeeded(true)
        val notices = app.notices.activeNotifications.filter { it.notification.channelId == "nas" }
        assertEquals(1, notices.size)
        assertEquals(NAS_SIGN_IN, org.robolectric.Shadows.shadowOf(notices.single().notification.contentIntent).savedIntent.action)
        app.sync.signInNeeded(false)
        assertFalse(app.notices.activeNotifications.any { it.notification.channelId == "nas" })
    }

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

    @Test fun chronologicalOrderingAndOverview() {
        val first = record()
        val second = record()
        val later = Recording()
        later.add(Row(1700001000000, 0, Port(5.0,1.0),Port(0.0,0.0),null))
        val merged = Recording.merge(listOf(app.load(File(app.files,"$first.bin")), later))
        for (item in listOf(later,merged)) DataOutputStream(File(app.files,item.id+".bin").outputStream()).use { item.write(it) }
        fun ids(active: String? = null) = app.orderedHistory(active).map { it.nameWithoutExtension }
        val expected = listOf(later.id,merged.id) + listOf(first,second).sorted()
        assertEquals(expected, ids())
        app.renameRecording(first,"Renamed")
        File(app.files,"$first.bin").setLastModified(1)
        assertEquals(expected, ids())
        assertEquals(first,ids(first).first())
        assertEquals("1h11m36s",recordingDuration(4296.7))
        assertEquals("3m27s",recordingDuration(207.0))
        assertEquals("1h30m50s",recordingDuration(5450.0))
        assertEquals("1h00m01s",recordingDuration(3601.0))
        assertEquals("3m07s",recordingDuration(187.0))
        assertEquals("0s",recordingDuration(0.0))
        val live = Recording()
        repeat(30000) { i ->
            val t = i*1000L
            live.add(Row(t,t,Port(5.0,1.0),Port(0.0,0.0),null,interrupted=i==123))
            live.signal(Signal(t,-50,i==123))
        }
        assertEquals(3600,live.rows.size)
        assertTrue(live.allRows().size <= 5648)
        assertEquals(0L,live.allRows().first().time)
        assertEquals(0L,live.allSignals().first().time)
        assertEquals(1,live.allRows().count { it.interrupted })
        assertEquals(1,live.allSignals().count { it.interrupted })
        assertEquals(live.rows.last(),live.allRows().last())
        assertTrue(Recording().allRows().isEmpty())
    }

    @Test fun sealedSegmentUploadAndDirtyName() {
        val id = record()
        val lib = library()
        app.parts.add(id)
        assertEquals(0,lib.pending())
        app.sealedSegments.add(id)
        assertEquals(1,lib.pending())
        lib.run(remote)
        assertFalse(lib.pending(id))
        assertTrue(library("other").pending(id))
        assertEquals(1,remote.writes)
        app.endRecovery()
        lib.rename(id)
        assertTrue(lib.pending(id))
        lib.run(remote)
        assertFalse(lib.pending(id))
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
        assertTrue(remote.names().single { it.endsWith(".name") }.startsWith("$METADATA_DIR/"))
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
        assertEquals(
            setOf("unrelated.csv", "$METADATA_DIR/cuktech-v1-$id.deleted"),
            remote.data.keys,
        )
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
    fun pollingRequiresActivityAndCreatesNoJobs() {
        assertEquals(5000L, revisionInterval(true, true, false))
        assertEquals(30000L, revisionInterval(true, false, true))
        assertEquals(60000L, revisionInterval(false, true, true))
        assertEquals(0L, revisionInterval(false, true, false))
        val prefs = app.getSharedPreferences("fileStation", 0)
        val fake = org.json.JSONArray(listOf("192.0.2.4", "5001", "tester", "/shared", "")).toString()
        prefs.edit().putBoolean("sync",true).putString("target",fake).putString("device","fake").apply()
        val controller = SyncController(app)
        record()
        controller.changed()
        controller.wake()
        controller.pulse()
        assertFalse(controller.busy)
        assertTrue(app.getSystemService(android.app.job.JobScheduler::class.java).allPendingJobs.isEmpty())
        controller.automatic(false)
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
        assertTrue(idx.startsWith("$METADATA_DIR/") && idx.endsWith(".idx"))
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
        assertEquals(setOf("$METADATA_DIR/$name"), remote.names())
        time += 7L * 86400000
        val broken =
            object : SyncFolder by remote {
                override fun fetch(name: String) =
                    if (name.endsWith(".idx")) byteArrayOf(1) else remote.fetch(name)
            }
        assertThrows(NasError::class.java) { a.run(broken) }
        assertArrayEquals(marker, remote.fetch("$METADATA_DIR/$name"))
        a.run(remote)
        assertTrue(remote.names().single().endsWith(".idx"))
        assertEquals(2, remote.writes)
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
        assertTrue(idx.startsWith("$METADATA_DIR/") && idx.endsWith(".idx"))
        assertArrayEquals(byteArrayOf(9), remote.fetch(unrelated))
        for (id in ids) assertTrue(remote.fetch(idx).decodeToString().contains(id))
    }

    private fun beta4(id: String): Triple<String, String, String> {
        val bytes = File(app.files, "$id.bin").readBytes()
        val key = "cuktech-v1-$id-${bytes.digest()}.bin"
        val ref = key.removeSuffix(".bin") + ".ref"
        val readable = "2023-11-14 22-13 UTC · Pixel · ${key.toByteArray().digest().take(12)}.bin"
        remote.data[ref] = key.toByteArray()
        remote.data[readable] = bytes
        return Triple(key, ref, readable)
    }

    @Test
    fun beta4RestoreFromNasAndRenameWithoutRef() {
        val id = record()
        val (key, ref, readable) = beta4(id)
        val bytes = remote.fetch(readable)
        val title = "title:Pixel".toByteArray()
        remote.data["cuktech-v1-$id-001700000000000-${title.digest()}.name"] = title
        val f = File(app.files, "$id.bin")
        assertTrue(f.delete())
        val a = library()
        a.run(remote)
        assertArrayEquals(bytes, f.readBytes())
        assertEquals("Pixel", app.recordingName(id))
        assertFalse(ref in remote.data || readable in remote.data)
        app.renameRecording(id, "Tablet")
        a.rename(id)
        a.run(remote)
        assertEquals(listOf(key), remote.names().filterNot { it.endsWith(".name") })
        assertArrayEquals(bytes, remote.fetch(key))
        val writes = remote.writes
        a.run(remote)
        assertEquals(writes, remote.writes)
    }

    @Test
    fun failedReadbackPreservesBeta4UntilRetry() {
        val (key, ref, readable) = beta4(record())
        val bad =
            object : SyncFolder by remote {
                override fun fetch(name: String) =
                    if (name == key) byteArrayOf(0) else remote.fetch(name)
            }
        val a = library()
        assertThrows(NasError::class.java) { a.run(bad) }
        assertEquals(setOf(key, ref, readable), remote.names())
        remote.data[readable.replace("Pixel", "Tablet")] = remote.fetch(readable)
        a.run(remote)
        assertEquals(setOf(key), remote.names())
    }

    @Test
    fun damagedReferenceOrCopyNeverReplacesData() {
        val (key, ref, readable) = beta4(record())
        val a = library()
        remote.data[ref] = byteArrayOf(1)
        assertThrows(NasError::class.java) { a.run(remote) }
        remote.data[ref] = key.toByteArray()
        remote.data[readable] = byteArrayOf(2)
        assertThrows(NasError::class.java) { a.run(remote) }
        assertEquals(setOf(ref, readable), remote.names())
    }

    @Test
    fun cleanupAfterInterruptedRemoval() {
        val (key, ref, readable) = beta4(record())
        remote.data[key] = remote.data.remove(readable)!!
        remote.data["other.ref"] = byteArrayOf(1)
        library().run(remote)
        assertFalse(ref in remote.data)
        assertEquals(setOf(key, "other.ref"), remote.names())
    }

    @Test
    fun interruptedHelperMigrationIsRetriedBeforeApplyingDeletion() {
        val id = record()
        val name = "cuktech-v1-$id.deleted"
        val marker = "Cuktech deletion v1 $id".toByteArray()
        remote.data[name] = marker
        val dest = "$METADATA_DIR/$name"
        val broken =
            object : SyncFolder by remote {
                override fun fetch(name: String) =
                    if (name == dest) byteArrayOf(9) else remote.fetch(name)
            }
        val a = library()
        assertThrows(NasError::class.java) { a.run(broken) }
        assertArrayEquals(marker, remote.fetch(name))
        assertTrue(File(app.files, "$id.bin").exists())
        a.run(remote)
        assertEquals(setOf(dest), remote.names())
        assertFalse(File(app.files, "$id.bin").exists())
    }
}
