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

    @Test fun lastSyncSurvivesDisconnectAndRestartUntilForgotten() {
        val prefs = app.getSharedPreferences("fileStation", 0)
        prefs.edit().putLong("lastSync", 123456L).apply()
        val controller = SyncController(app)
        controller.disconnect()
        assertFalse(controller.enabled)
        assertEquals(123456L, controller.last)
        assertEquals(123456L, SyncController(app).last)
        prefs.edit().clear().apply()
        controller.reloadLastSync()
        assertEquals(0L, controller.last)
    }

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

    @Test fun copyUsesVerifiedFilenameForThisRecordingAndDestination() {
        val sync = library()
        val id = record()
        assertNull(sync.syncedFilename(id))
        sync.run(remote)
        val name = remote.names().single { it.endsWith(".bin") }
        assertEquals(name, sync.syncedFilename(id))
        assertNull(library("elsewhere").syncedFilename(id))
        sync.rename(id)
        assertEquals(name, sync.syncedFilename(id))
        val prefs = app.getSharedPreferences("ledger", 0)
        prefs.edit().putString("data.$id", name.replace(id, java.util.UUID.randomUUID().toString())).apply()
        assertNull(sync.syncedFilename(id))
        prefs.edit().putString("data.$id", name + ".name").apply()
        assertNull(sync.syncedFilename(id))
    }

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

    @Test fun usbNamesAndResetsWithoutRecordings() {
        val lib = library()
        val code = "04B4:F6E8"
        val path = "$METADATA_DIR/cuktech-usb-v1-04B4F6E8-001800000000000-7c45c5adea0827156c0783c63dd6283106b709b0e0c2d184e3cf7061fb02b89f.alias"
        app.applyProduct(code, "Desk ⚡", 1800000000000L)
        assertEquals(1, lib.pending())
        lib.run(remote)
        assertEquals(setOf(path), remote.names())
        assertEquals(0, lib.pending())
        app.applyProduct(code, "Legacy", 0)
        remote.damaged = true
        assertTrue(runCatching { lib.run(remote) }.isFailure)
        assertEquals("Legacy", app.alias(code))
        remote.damaged = false
        lib.run(remote)
        assertEquals("Desk ⚡", app.alias(code))
        app.nameProduct(code, "")
        remote.offline = true
        assertTrue(runCatching { lib.run(remote) }.isFailure)
        assertEquals(1, lib.pending())
        remote.offline = false
        lib.run(remote)
        lib.cleanup(remote)
        assertEquals(1,remote.names().size)
        app.applyProduct(code, "Stale", 1L)
        lib.run(remote)
        assertEquals("USB $code", app.alias(code))
        assertEquals(0,lib.pending())
        assertEquals(2,remote.writes)
    }

    @Test fun manualCleanupProtectsOfflineDevicesAndLatestTitle() {
        val lib = library()
        val keep = record()
        val gone = record()
        val old = File(app.files, "$gone.bin")
        val bytes = old.readBytes()
        app.renameRecording(keep, "Original")
        lib.rename(keep)
        lib.run(remote)
        app.renameRecording(keep, "")
        lib.rename(keep)
        assertTrue(lib.deleteLocal(gone))
        lib.run(remote, deferCompaction = true)
        val titles = remote.names().filter { it.endsWith(".name") }.sorted()
        assertEquals(2, titles.size)
        remote.data["$METADATA_DIR/other.name"] = byteArrayOf(1)
        val before = remote.data.values.sumOf { it.size }
        val damaged = object : SyncFolder by remote {
            override fun fetch(name: String) = if (name == titles.last()) byteArrayOf(7) else remote.fetch(name)
        }
        assertThrows(NasError::class.java) { lib.cleanup(damaged) }
        assertTrue(remote.names().containsAll(titles))
        assertTrue(remote.names().any { it.endsWith(".deleted") })
        val stats = lib.cleanup(remote)
        assertEquals(1, stats.markers)
        assertEquals(1, stats.titles)
        assertEquals((before - remote.data.values.sumOf { it.size }).toLong(), stats.saved)
        assertEquals("title:", remote.fetch(titles.last()).decodeToString())
        assertTrue(remote.names().contains("$METADATA_DIR/other.name"))
        assertFalse(remote.names().contains(titles.first()))
        assertEquals("No redundant metadata found.", lib.cleanup(remote).summary())
        old.writeBytes(bytes)
        library("offline").run(remote)
        assertFalse(old.exists())
        assertTrue(File(app.files, "$keep.bin").exists())
    }

    @Test fun generatedNamesStayLocalAndRemoteClearRestoresPeak() {
        val first = record()
        val second = record()
        val a = library()
        val b = library("second")
        val file = File(app.files, "$first.bin")
        val original = file.readBytes()
        val title = "23 W charging session"
        assertTrue(app.graphTitle(app.load(file)).endsWith(title))
        assertTrue(app.graphTitle(app.load(File(app.files, "$second.bin"))).endsWith(title))
        a.run(remote)
        assertEquals(2, remote.writes)
        assertFalse(remote.names().any { it.endsWith(".name") })
        app.renameRecording(first, "Travel")
        a.rename(first)
        a.run(remote)
        b.run(remote)
        app.renameRecording(first, "")
        b.rename(first)
        b.run(remote)
        app.renameRecording(first, "Travel")
        a.run(remote)
        assertEquals("", app.recordingName(first))
        assertTrue(app.graphTitle(app.load(file)).endsWith(title))
        assertArrayEquals(original, file.readBytes())
    }

    @Test fun sharedBoundariesNumberRecordingsAcrossLibraryChanges() {
        fun part(start: Int, count: Int, trimmed: Boolean = false): Recording {
            val rec = Recording(trimmedCopy = trimmed)
            repeat(count) { i ->
                rec.add(Row((start+i)*1000L, i*1000L, Port(5.0,1.0), Port(0.0,0.0), null))
            }
            DataOutputStream(File(app.files,rec.id+".bin").outputStream().buffered()).use { rec.write(it) }
            return rec
        }
        val first = part(0,3600)
        val third = part(7198,30)
        val separate = part(3598,10)
        val copy = part(3599,15,true)
        app.orderedHistory(null)
        assertTrue(app.recordingParts.isEmpty())
        val second = part(3599,3600)
        app.orderedHistory(third.id)
        assertEquals(mapOf(first.id to 1, second.id to 2, third.id to 3), app.recordingParts.mapValues { it.value.number })
        assertEquals("Part 2 · " + first.titleInfo().automatic(app::alias), app.partTitle(second.id, "2.86 W charging session"))
        app.renameRecording(first.id, "iniu 5k watch")
        assertEquals("Part 2 · iniu 5k watch", app.partTitle(second.id, "Phone"))
        app.renameRecording(second.id, "Custom")
        app.renameRecording(first.id, "Updated")
        assertEquals("Part 2 · Custom", app.partTitle(second.id, "Phone"))
        assertTrue(app.graphTitle(third).endsWith("Part 3 · Updated"))
        assertEquals("", app.recordingName(third.id))
        app.renameRecording(second.id, "")
        assertEquals("Part 2 · Updated", app.partTitle(second.id, "Phone"))
        assertEquals("Phone", app.partTitle(separate.id, "Phone"))
        assertFalse(app.recordingParts.containsKey(copy.id))
        part(3599,10)
        app.orderedHistory(null)
        assertFalse(app.recordingParts.containsKey(first.id))
    }

    private fun linkedPair(three: Boolean = false): List<String> {
        val spans = if (three) listOf(0..3599,3599..7198,7198..7210) else listOf(0..3599,3599..3610)
        return spans.map { span ->
            val r = Recording()
            for (i in span) r.add(Row(i*1000L,i*1000L,Port(5.0,1.0),Port(0.0,0.0),null))
            DataOutputStream(File(app.files,r.id+".bin").outputStream().buffered()).use { r.write(it) }
            r.id
        }
    }

    @Test fun middleDeletionKeepsNumbersAcrossFreshSync() {
        val (first, middle, last) = linkedPair(true)
        app.orderedHistory(null)
        app.renameRecording(first, "Watch")
        app.delete(setOf(middle))
        app.orderedHistory(null)
        assertEquals("Part 1 · Watch", app.partTitle(first,"Phone"))
        assertEquals("Part 3 · Watch", app.partTitle(last,"Phone"))
        app.renameRecording(last, "Tail")
        library().run(remote)
        assertEquals(2, remote.names().count { it.endsWith(".part") })
        for (id in listOf(first,last)) {
            File(app.files,"$id.bin").delete()
            app.prefs.edit().remove("recordingPart.$id").remove("recordingName.$id").apply()
        }
        val writes = remote.writes
        library("fresh").run(remote)
        app.orderedHistory(null)
        assertEquals("Part 1 · Watch", app.partTitle(first,"Phone"))
        assertEquals("Part 3 · Tail", app.partTitle(last,"Phone"))
        assertEquals(writes,remote.writes)
    }

    @Test fun remoteMiddleDeletionWithoutOpeningRecordings() {
        val (first,middle,last) = linkedPair(true)
        val lib = library()
        lib.run(remote)
        remote.data["$METADATA_DIR/cuktech-v1-$middle.deleted"] = "Cuktech deletion v1 $middle".toByteArray()
        lib.run(remote)
        assertEquals(1,app.savedPart(first))
        assertEquals(3,app.savedPart(last))
        assertEquals(2,remote.names().count { it.endsWith(".part") })
    }

    @Test fun retainNameAfterLocalDelete() {
        val (first, second) = linkedPair()
        app.orderedHistory(null)
        app.renameRecording(first, "iniu 5k watch")
        app.delete(setOf(first))
        app.orderedHistory(null)
        assertEquals("iniu 5k watch", app.partTitle(second, "2.86 W charging session"))
        assertEquals("", app.recordingName(first))
    }

    @Test fun backgroundDeletePreservesTitleOnNewReplica() {
        val (first, second) = linkedPair()
        val lib = library()
        app.renameRecording(first, "Watch")
        lib.run(remote)
        remote.data["$METADATA_DIR/cuktech-v1-$first.deleted"] = "Cuktech deletion v1 $first".toByteArray()
        lib.run(remote)
        assertFalse(File(app.files,"$first.bin").exists())
        assertEquals("Watch",app.recordingName(second))
        File(app.files,"$second.bin").delete()
        app.renameRecording(second,"")
        library("fresh").run(remote)
        assertEquals("Watch",app.recordingName(second))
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
        app.segment = app.load(f)
        val before = f.readBytes()
        app.renameRecording(id, "Pixel")
        a.rename(id)
        a.run(remote)
        assertEquals(0, remote.writes)
        assertArrayEquals(before, f.readBytes())
        assertEquals("Pixel", app.recordingName(id))
        app.segment = Recording()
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
        remote.data["$METADATA_DIR/cuktech-v1-$id.deleted"] = byteArrayOf()
        assertThrows(NasError::class.java) { a.run(remote) }
        assertTrue(f.exists())
        remote.data.remove("$METADATA_DIR/cuktech-v1-$id.deleted")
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
    fun consolidationVerifiesBeforeCleanupAndRetriesInterruptedPublish() {
        val id = record()
        val name = "cuktech-v1-$id.deleted"
        val marker = "Cuktech deletion v1 $id".toByteArray()
        remote.data["$METADATA_DIR/$name"] = marker
        var time = 1700000000000L
        val a = RecordingSync(app, app.getSharedPreferences("consolidation", 0)) { time }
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
        assertEquals(1, remote.writes)
    }

    @Test
    fun mergeSnapshotsAndRejectInvalidIndexes() {
        val ids = listOf(record(), record())
        val a = library()
        for (id in ids) {
            val content = "Cuktech deletions v1\n$id\n".toByteArray()
            remote.data["$METADATA_DIR/cuktech-deletions-v1-${content.digest()}.idx"] = content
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

    @Test
    fun unsupportedLayoutStopsBeforeAnyTransfer() {
        val id = record()
        val local = File(app.files, "$id.bin")
        val original = local.readBytes()
        val key = "cuktech-v1-$id"
        val a = library()
        remote.data["personal.ref"] = byteArrayOf(9)
        for (name in listOf("$key.deleted", "$key-${original.digest()}.ref",
            "$key-001700000000000-${original.digest()}.name", "cuktech-deletions-v1-${original.digest()}.idx")) {
            remote.data[name] = byteArrayOf(7)
            val before = remote.names().toSet()
            assertThrows(NasError::class.java) { a.run(remote) }
            assertEquals(before, remote.names())
            assertArrayEquals(original, local.readBytes())
            assertEquals(0, remote.writes)
            remote.data.remove(name)
        }
        a.run(remote)
        assertArrayEquals(byteArrayOf(9), remote.fetch("personal.ref"))
        assertArrayEquals(original, remote.fetch("$key-${original.digest()}.bin"))
    }
}
