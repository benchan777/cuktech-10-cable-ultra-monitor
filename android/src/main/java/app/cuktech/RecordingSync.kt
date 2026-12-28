package app.cuktech

import android.net.ConnectivityManager
import android.net.Network
import android.content.*
import android.util.AtomicFile
import androidx.compose.runtime.*
import java.io.*
import java.security.MessageDigest
import kotlinx.coroutines.*

internal const val MAX_SYNC_BYTES = 16 * 1024 * 1024

internal const val METADATA_DIR = "Cuktech Metadata"

internal interface SyncFolder {
    fun names(): Set<String>

    fun fetch(name: String): ByteArray

    fun put(name: String, bytes: ByteArray)

    fun remove(name: String)
}

internal fun ByteArray.digest() =
    MessageDigest.getInstance("SHA-256").digest(this).hex().lowercase()

// The timestamp and product are also in the verified body. Empty text is a reset.
private val usbFile = Regex("cuktech-usb-v1-([0-9A-F]{8})-([0-9]{15})-[0-9a-f]{64}[.]alias")

private data class ProductName(val code: String, val revision: Long, val text: String) {
    val stamp get() = revision.toString().padStart(15, '0')
    val bytes get() = "usb:$code:$stamp:$text".toByteArray()
    val file get() = "cuktech-usb-v1-" + code.replace(":", "") + "-$stamp-" + bytes.digest() + ".alias"
}

private fun productCode(file: String): String? {
    val hex = usbFile.matchEntire(file)?.groupValues?.get(1) ?: return null
    return (hex.take(4) + ":" + hex.takeLast(4)).usbProduct()
}

private fun readProduct(file: String, bytes: ByteArray): ProductName {
    verify(bytes.size <= 4096)
    val code = productCode(file) ?: throw NasError("Invalid USB product.")
    val stamp = usbFile.matchEntire(file)!!.groupValues[2]
    val prefix = "usb:$code:$stamp:"
    val body = bytes.decodeToString(throwOnInvalidSequence = true)
    verify(body.startsWith(prefix) && stamp.toLong() < 253402300800000L)
    return ProductName(code, stamp.toLong(), body.removePrefix(prefix))
}

private const val GRACE_MS = 7L * 24 * 60 * 60 * 1000
private val indexName = Regex("cuktech-deletions-v1-[0-9a-f]{64}[.]idx")
private const val PREFIX = "cuktech-v1-"
private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private val managed =
    Regex("$PREFIX($UUID_PATTERN)(?:-[0-9a-f]{64}[.](?:bin|part)|-[0-9]{15}-[0-9a-f]{64}[.]name|[.]deleted)")

private fun String.hashPart() = substringAfterLast('-').substringBefore('.')

private fun marker(id: String) = "Cuktech deletion v1 $id".toByteArray()

internal class MetadataCleanup {
    var markers = 0
    var titles = 0
    var indexes = 0
    var saved = 0L

    fun summary(): String {
        val removed = markers + titles + indexes
        if (removed == 0) return "No redundant metadata found."
        val delta = if (saved < 0) "Metadata increased by ${-saved} bytes." else "Metadata reduced by $saved bytes."
        return "Deletion markers consolidated · $markers\nOld name files removed · $titles\nSuperseded indexes removed · $indexes\n\nFiles removed · $removed\n$delta"
    }
}

private fun verify(ok: Boolean) {
    if (!ok) throw NasError("Recording verification failed. Check the NAS files and retry.")
}

// Immutable, content-addressed recordings. Titles change independently. An explicit marker
// always wins over a concurrent upload. Missing files alone never mean deletion.
internal class RecordingSync(
    private val app: Monitor,
    private val ledger: SharedPreferences,
    private val clock: () -> Long = ::now,
) {
    private fun file(id: String) = File(app.files, "$id.bin")

    private fun deleted(id: String) = ledger.contains("delete.$id")

    private fun locked(id: String) =
        app.merging ||
            id == app.segment.id ||
            id in app.parts ||
            (app.recoveryAddress() != null &&
                id in app.text("resume").substringAfterLast('|').split(','))

    private val validId = Regex(UUID_PATTERN)

    private fun sealed(id: String) = id in app.sealedSegments && id != app.segment.id && !app.merging

    fun pending(id: String) = !ledger.contains("data.$id") || ledger.contains("dirty.$id") ||
        app.savedPart(id) > ledger.getInt("part.$id", 0)

    // Use the last verified data file even while a title change is pending.
    fun syncedFilename(id: String): String? {
        if (deleted(id)) return null
        val name = ledger.getString("data.$id", null) ?: return null
        return name.takeIf { it.endsWith(".bin") && managed.matchEntire(it)?.groupValues?.get(1) == id }
    }

    private fun candidates() = app.history().mapNotNullTo(linkedSetOf()) {
        it.nameWithoutExtension.takeIf(validId::matches)
    }

    private fun complete(ids: Set<String>) = ids.filterTo(hashSetOf()) { !locked(it) || sealed(it) }

    suspend fun countPending(): Int {
        val files = withContext(Dispatchers.IO) { candidates() }
        return pending(files)
    }

    fun pending(): Int = pending(candidates())

    private fun pending(files: Set<String>): Int =
        localProducts().values.count { ledger.getString("usbSeen.${it.code}", null) != it.file } +
            complete(files).count { pending(it) } +
            ledger.all.count { it.key.startsWith("delete.") && it.value == false }

    private fun localProducts(): Map<String, ProductName> {
        val prefs = app.prefs.all
        return prefs.keys.mapNotNull {
            when {
                it.startsWith("alias.") || it.startsWith("usbRevision.") -> it.substringAfter('.').usbProduct()
                else -> null
            }
        }.distinct().mapNotNull { code ->
            val name = prefs["alias.$code"] as? String ?: ""
            val rev = prefs["usbRevision.$code"] as? Long ?: 0L
            if (rev == 0L && name.isBlank()) null else code to ProductName(code, rev, name)
        }.toMap()
    }

    private fun exchangeProducts(remote: SyncFolder, snapshot: Set<String>, checkActive: () -> Unit) {
        val groups = snapshot.groupBy(::productCode).filterKeys { it != null }
        val local = localProducts()
        for (code in local.keys + groups.keys.filterNotNull()) {
            checkActive()
            val current = local[code]
            val latest = groups[code]?.maxOrNull()
            val key = "usbSeen.$code"
            if (current != null && (latest == null || current.file > latest)) {
                verify(current.bytes.size <= 4096)
                remote.publish(current.file, current.bytes)
                ledger.edit().putString(key, current.file).apply()
            } else if (latest != null && current?.file != latest) {
                val incoming = readProduct(latest, remote.checked(latest))
                checkActive()
                main {
                    // An edit during the download must remain pending.
                    if (localProducts()[code] == current) {
                        app.applyProduct(code, incoming.text, incoming.revision)
                        ledger.edit().putString(key, latest).apply()
                    }
                }
            } else if (latest != null && ledger.getString(key, null) != latest) {
                readProduct(latest, remote.checked(latest))
                ledger.edit().putString(key, latest).apply()
            }
        }
    }

    // Give unseen explicit edits priority over automatic preservation.
    fun retainTitle(id: String) = markTitle(id, 1L)
    fun rename(id: String) = markTitle(id, now())

    private fun markTitle(id: String, revision: Long) {
        val previous =
            ledger
                .getString("name.$id", "")
                .orEmpty()
                .substringAfter("$PREFIX$id-")
                .substringBefore('-')
                .toLongOrNull() ?: 0
        ledger
            .edit()
            .putLong("dirty.$id", maxOf(revision, previous + 1, ledger.getLong("dirty.$id", 0) + if (revision == 1L) 0 else 1))
            .apply()
    }

    fun deleteLocal(id: String): Boolean {
        // Record intent before unlink, including an upload currently in flight.
        if (!ledger.edit().putBoolean("delete.$id", false).commit()) return false
        if (file(id).delete()) return true
        ledger.edit().remove("delete.$id").commit()
        return false
    }

    private fun <T> main(block: () -> T) = runBlocking(Dispatchers.Main.immediate) { block() }

    private fun SyncFolder.checked(name: String): ByteArray =
        fetch(name).also {
            verify(
                if (name.endsWith(".deleted"))
                    it.contentEquals(marker(name.removePrefix(PREFIX).removeSuffix(".deleted")))
                else it.digest() == name.hashPart()
            )
        }

    private fun SyncFolder.publish(name: String, bytes: ByteArray) {
        require(bytes.size <= MAX_SYNC_BYTES)
        put(name, bytes)
        verify(fetch(name).contentEquals(bytes))
    }

    // Index names are immutable. Concurrent writers can leave multiple snapshots,
    // which the next successful sync unions before retiring only the observed inputs.
    private fun readIndex(remote: SyncFolder, name: String, report: MetadataCleanup? = null): Set<String> {
        val data = remote.checked(name)
        if (report != null) report.saved += data.size
        val text = data.decodeToString(throwOnInvalidSequence = true)
        verify(text.startsWith("Cuktech deletions v1\n") && text.endsWith("\n"))
        val ids = text.dropLast(1).split('\n').drop(1)
        verify(
            ids.isNotEmpty() && ids.all { validId.matches(it) } && ids == ids.distinct().sorted()
        )
        return ids.toSet()
    }

    private fun compact(
        remote: SyncFolder,
        indexes: List<String>,
        archived: Set<String>,
        eligible: Set<String>,
        report: MetadataCleanup?,
        checkActive: () -> Unit,
    ) {
        if (eligible.isEmpty() && indexes.size <= 1) {
            report?.saved = 0
            return
        }
        checkActive()
        val bytes =
            (archived + eligible)
                .sorted()
                .joinToString("\n", "Cuktech deletions v1\n", "\n")
                .toByteArray()
        val target = "cuktech-deletions-v1-${bytes.digest()}.idx"
        // Verify each marker again before consolidating deletion history.
        for (id in eligible) {
            checkActive()
            val markerBytes = remote.checked("$PREFIX$id.deleted")
            if (report != null) report.saved += markerBytes.size
        }
        if (target !in indexes) remote.publish(target, bytes)
        else verify(remote.fetch(target).contentEquals(bytes))
        if (report != null) report.saved -= bytes.size
        for (id in eligible) {
            checkActive()
            remote.remove("$PREFIX$id.deleted")
            if (report != null) report.markers++
            ledger.edit().remove("seen.$id").apply()
        }
        for (old in indexes) if (old != target) {
            checkActive()
            remote.remove(old)
            if (report != null) report.indexes++
        }
    }

    // Keep recordings in the root and route only recognized helpers into metadata.
    private class LibraryFolder(val store: SyncFolder) : SyncFolder {
        fun helper(n: String) = productCode(n) != null || indexName.matches(n) || (managed.matches(n) && !n.endsWith(".bin"))

        fun path(n: String) = if (helper(n)) "$METADATA_DIR/$n" else n

        override fun names(): Set<String> {
            val result = mutableSetOf<String>()
            for (name in store.names()) {
                when {
                    name.startsWith("$METADATA_DIR/") -> {
                        val child = name.removePrefix("$METADATA_DIR/")
                        if (helper(child)) result.add(child)
                    }
                    helper(name) || (name.endsWith(".ref") &&
                        managed.matches(name.removeSuffix(".ref") + ".bin")) ->
                        throw NasError("Older NAS layout. Sync this folder with Android 0.31.0-beta6 before continuing.")
                    managed.matches(name) -> result.add(name)
                }
            }
            return result
        }

        override fun put(name: String, bytes: ByteArray) = store.put(path(name), bytes)

        override fun fetch(name: String) = store.fetch(path(name))

        override fun remove(name: String) = store.remove(path(name))
    }

    // Called only after the normal two-way exchange succeeds. A fresh listing
    // includes any markers or title revisions published during that exchange.
    fun cleanup(store: SyncFolder, checkActive: () -> Unit = {}): MetadataCleanup {
        val remote = LibraryFolder(store)
        val snapshot = remote.names()
        val report = MetadataCleanup()
        val indexes = snapshot.filter { indexName.matches(it) }
        val archived = mutableSetOf<String>()
        for (index in indexes) {
            checkActive()
            archived.addAll(readIndex(remote, index, report))
        }
        val groups = snapshot.mapNotNull { n -> managed.matchEntire(n)?.let { it.groupValues[1] to n } }
            .groupBy({ it.first }, { it.second })
        val markers = groups.filter { (id, files) -> "$PREFIX$id.deleted" in files }.keys
        val stale = mutableListOf<String>()
        var titleBytes = 0L
        for ((id, files) in groups) {
            if (id in archived || id in markers || files.count { it.endsWith(".bin") } != 1) continue
            val titles = files.filter { it.endsWith(".name") }
            if (titles.size < 2) continue
            val winner = titles.max()
            // Use the same revision and hash tie-break as sync, including title clears.
            for (name in titles) {
                checkActive()
                val bytes = remote.checked(name)
                verify(bytes.size <= 4096 && bytes.decodeToString(throwOnInvalidSequence = true).startsWith("title:"))
                if (name != winner) {
                    stale.add(name)
                    titleBytes += bytes.size
                }
            }
        }
        for ((code, versions) in snapshot.groupBy(::productCode)) {
            if (code == null || versions.size < 2) continue
            val winner = versions.max()
            for (file in versions) {
                checkActive()
                val data = remote.checked(file)
                readProduct(file, data)
                if (file != winner) { stale.add(file); titleBytes += data.size }
            }
        }
        compact(remote, indexes, archived, markers, report, checkActive)
        for (name in stale) {
            checkActive()
            remote.remove(name)
            report.titles++
        }
        report.saved += titleBytes
        return report
    }

    private fun syncPart(remote: SyncFolder, id: String, names: List<String>) {
        val files = names.filter { it.endsWith(".part") }
        val original = app.savedPart(id)
        if (original == 0 && files.isEmpty()) return
        val prefix = "part:$id:"
        fun body(n: Int) = "$prefix$n".toByteArray()
        fun filename(n: Int) = "$PREFIX$id-${body(n).digest()}.part"
        var number = original
        for (file in files) {
            if (number > 0 && file == filename(number)) continue
            val bytes = remote.checked(file)
            verify(bytes.size <= 64)
            val n = bytes.decodeToString().removePrefix(prefix).toIntOrNull() ?: 0
            verify(n > 0 && bytes.contentEquals(body(n)))
            number = maxOf(number, n)
        }
        if (deleted(id)) return
        if (number > original) main {
            if (!locked(id) && !deleted(id) && file(id).exists()) {
                app.prefs.edit().putInt("recordingPart.$id", number).apply()
                app.changed()
            }
        }
        if (filename(number) !in files) remote.publish(filename(number), body(number))
        if (ledger.getInt("part.$id", 0) != number) ledger.edit().putInt("part.$id", number).apply()
    }

    fun run(store: SyncFolder, deferCompaction: Boolean = false, progress: (String?) -> Unit = {}, checkActive: () -> Unit = {}) {
        val remote = LibraryFolder(store)
        val snapshot = remote.names()
        val indexes = snapshot.filter { indexName.matches(it) }
        val archived = mutableSetOf<String>()
        for (name in indexes) {
            checkActive()
            archived.addAll(readIndex(remote, name))
        }
        val eligible = mutableSetOf<String>()
        val groups =
            snapshot
                .mapNotNull { n -> managed.matchEntire(n)?.let { it.groupValues[1] to n } }
                .groupBy({ it.first }, { it.second })
        val deletes =
            ledger.all.keys.filter { it.startsWith("delete.") }.map { it.substringAfter('.') }
        val candidates = candidates()
        val local = main { complete(candidates) }
        val time = clock()
        // A background sync may run before the library has ever been opened.
        val incoming = local.filterTo(hashSetOf()) {
            it in archived || "$PREFIX$it.deleted" in groups[it].orEmpty() || it in deletes
        }
        val orders = if (incoming.isEmpty()) mutableMapOf() else
            app.recordingOrders(app.history()).mapNotNull { (f, key) ->
                key?.let { f.nameWithoutExtension to it }
            }.toMap().toMutableMap()
        // Receive deletions before reconciling titles. Publish local markers last.
        val outgoing = deletes.toSet() - incoming
        val normal = (groups.keys + local) - incoming - outgoing
        for (id in incoming.toList() + normal + outgoing) {
            if (
                id in archived &&
                    id !in groups &&
                    id !in local &&
                    ledger.getBoolean("delete.$id", false)
            )
                continue
            checkActive()
            // Check current protection and report progress in one main-thread turn.
            val remoteDeletion = id in archived || "$PREFIX$id.deleted" in groups[id].orEmpty()
            val uploadOnly = main {
                val sealed = sealed(id)
                val skip = if (sealed) remoteDeletion || deleted(id) else locked(id)
                if (skip) null
                else { progress(id); sealed }
            } ?: continue
            val names = groups[id].orEmpty()
            val tomb = "$PREFIX$id.deleted"
            if (tomb in names) {
                val since = ledger.getLong("seen.$id", 0)
                if (id in archived || (since > 0 && time - since >= GRACE_MS)) eligible.add(id)
                else if (since <= 0 || since > time) ledger.edit().putLong("seen.$id", time).apply()
            }
            if (
                tomb in names &&
                    names.size == 1 &&
                    ledger.getBoolean("delete.$id", false) &&
                    !file(id).exists()
            )
                continue
            if (id in archived || tomb in names || deleted(id)) {
                if (tomb in names) {
                    if (
                        !ledger.getBoolean("delete.$id", false) ||
                            names.size > 1 ||
                            file(id).exists()
                    )
                        remote.checked(tomb)
                } else if (id !in archived) {
                    remote.publish(tomb, marker(id))
                    ledger.edit().putLong("seen.$id", time).apply()
                }
                checkActive()
                val chain = if (id in orders) RecordingOrder.parts(orders) else emptyMap()
                main {
                    if (!locked(id)) {
                        if (file(id).exists() && !file(id).delete())
                            throw NasError("Could not remove a deleted recording from the phone.")
                        orders.remove(id)
                        val editor = app.prefs.edit()
                        for ((child, title) in app.retainedTitles(chain, setOf(id))) {
                            if (locked(child)) continue
                            val latest = groups[child]?.filter { it.endsWith(".name") }?.maxOrNull()
                            if (latest != null && latest != ledger.getString("name.$child", null)) continue
                            editor.putString("recordingName.$child", title)
                            retainTitle(child)
                        }
                        app.preserveGapNumbers(chain, setOf(id), editor)
                        editor.remove("recordingName.$id").apply()
                        ledger
                            .edit()
                            .putBoolean("delete.$id", false)
                            .remove("data.$id")
                            .remove("part.$id")
                            .remove("dirty.$id")
                            .remove("name.$id")
                            .apply()
                        if (id in local) app.historyChanged()
                    }
                }
                for (n in names.filter { it != tomb }) {
                    checkActive()
                    remote.checked(n)
                    remote.remove(n)
                }
                ledger.edit().putBoolean("delete.$id", true).apply()
                continue
            }
            val recordings = names.filter { it.endsWith(".bin") }
            if (recordings.size > 1)
                throw NasError("Conflicting copies of one recording. Both preserved.")
            val remoteData = recordings.singleOrNull()
            val f = file(id)
            if (f.exists()) {
                if (remoteData == null || ledger.getString("data.$id", null) != remoteData) {
                    if (f.length() > MAX_SYNC_BYTES)
                        throw NasError("A recording exceeds the 16 MiB sync limit.")
                    val bytes = f.readBytes()
                    val key = "$PREFIX$id-${bytes.digest()}.bin"
                    if (remoteData != null) {
                        verify(key == remoteData)
                        remote.checked(key)
                    } else if (!deleted(id)) remote.publish(key, bytes)
                    if (!deleted(id)) ledger.edit().putString("data.$id", key).apply()
                }
            } else if (remoteData != null) {
                val bytes = remote.checked(remoteData)
                val src = DataInputStream(bytes.inputStream())
                val recording = Recording.read(id, src)
                verify(
                    src.available() == 0 &&
                        (recording.rows.isNotEmpty() || recording.signals.isNotEmpty())
                )
                checkActive()
                val temp = AtomicFile(f)
                val stream = temp.startWrite()
                try {
                    stream.write(bytes)
                    val allowed = main { !locked(id) && !deleted(id) && !f.exists() }
                    if (!allowed) {
                        temp.failWrite(stream)
                        continue
                    }
                    temp.finishWrite(stream)
                    check(f.exists())
                    f.setLastModified(
                        recording.rows.lastOrNull()?.time ?: recording.signals.last().time
                    )
                    ledger.edit().putString("data.$id", remoteData).apply()
                    main { app.historyChanged() }
                } catch (e: Exception) {
                    temp.failWrite(stream)
                    throw e
                }
            } else continue
            if (deleted(id) || uploadOnly) continue
            checkActive()
            syncPart(remote, id, names)
            val title = names.filter { it.endsWith(".name") }.maxOrNull()
            val known = ledger.getString("name.$id", null)
            val (text, dirty) = main { app.recordingName(id) to ledger.getLong("dirty.$id", 0) }
            if (dirty > 0 || title == null && text.isNotEmpty()) {
                val bytes = ("title:" + text).toByteArray()
                if (bytes.size > 4096) throw NasError("Shorten the recording name to sync it.")
                val revision =
                    maxOf(
                        dirty,
                        known?.substringAfter("$PREFIX$id-")?.substringBefore('-')?.toLongOrNull()
                            ?: 0,
                        1L,
                    )
                val next =
                    "$PREFIX$id-${revision.toString().padStart(15,'0')}-${bytes.digest()}.name"
                if (title == null || next > title) {
                    remote.publish(next, bytes)
                    main {
                        if (ledger.getLong("dirty.$id", 0) == dirty)
                            ledger.edit().putString("name.$id", next).remove("dirty.$id").apply()
                    }
                    continue
                }
            }
            if (title != null && (known != title || dirty > 0)) {
                val bytes = remote.checked(title)
                verify(bytes.size <= 4096)
                val raw = bytes.decodeToString(throwOnInvalidSequence = true)
                verify(raw.startsWith("title:"))
                val newName = raw.removePrefix("title:")
                main {
                    if (!deleted(id) && !locked(id) && ledger.getLong("dirty.$id", 0) == dirty) {
                        app.prefs.edit().putString("recordingName.$id", newName).apply()
                        ledger.edit().putString("name.$id", title).remove("dirty.$id").apply()
                        app.changed() // Titles do not invalidate file ordering or previews.
                    }
                }
            }
        }
        main { progress(null) }
        exchangeProducts(remote, snapshot, checkActive)
        if (!deferCompaction) compact(remote, indexes, archived, eligible, null, checkActive)
    }
}

internal fun revisionInterval(foreground: Boolean, recordings: Boolean, recording: Boolean): Long =
    when {
        foreground && recordings -> 5_000L
        foreground -> 30_000L
        recording -> 60_000L
        else -> 0L
    }

internal const val NAS_SIGN_IN = "app.cuktech.NAS_SIGN_IN"
private const val NAS_NOTICE = 702
internal fun requiresNasSignIn(code: Int) = code in 400..499

internal class SyncController(private val app: Monitor) {
    private val prefs = app.getSharedPreferences("fileStation", 0)
    private val store = NasStore(prefs)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var enabled by mutableStateOf(prefs.getBoolean("sync", false))
        private set

    var auto by mutableStateOf(prefs.getBoolean("auto", true))
        private set

    var trusted by mutableStateOf(prefs.contains("device") && !prefs.getBoolean("blocked", false))
        private set

    var needsSignIn by mutableStateOf(enabled && prefs.getBoolean("reauth", false))
        private set
    var openSettings by mutableStateOf(false)

    internal fun signInNeeded(value: Boolean) {
        if (needsSignIn == value) return
        needsSignIn = value
        prefs.edit().putBoolean("reauth", value).apply()
        if (!value) {
            app.notices.cancel(NAS_NOTICE)
            return
        }
        app.notices.createNotificationChannel(android.app.NotificationChannel(
            "nas", "Recording sync", android.app.NotificationManager.IMPORTANCE_DEFAULT))
        if (android.os.Build.VERSION.SDK_INT >= 33 &&
            app.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED) return
        val intent = Intent(app, MainActivity::class.java).setAction(NAS_SIGN_IN)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = android.app.PendingIntent.getActivity(app, NAS_NOTICE, intent,
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        val notice = android.app.Notification.Builder(app, "nas")
            .setSmallIcon(R.drawable.bolt)
            .setContentTitle("NAS sign-in required")
            .setContentText("Recording sync paused. Open sync settings to sign in again.")
            .setAutoCancel(true).setOnlyAlertOnce(true).setContentIntent(open).build()
        try { app.notices.notify(NAS_NOTICE, notice) } catch (_: SecurityException) {
            // The in-app action remains available if notification permission changes.
        }
    }

    var busy by mutableStateOf(false)
        private set

    var status by mutableStateOf(prefs.getString("status", "").orEmpty())
        private set

    var last by mutableLongStateOf(prefs.getLong("lastSync", 0))
        private set

    var pending by mutableIntStateOf(0)
        private set

    var transferring by mutableStateOf<String?>(null)
        private set
    private var failed by mutableStateOf<String?>(null)
    private var interrupted by mutableStateOf(false)
    private var queued = false
    private var statusVersion by mutableIntStateOf(0)
    fun syncedFilename(id: String): String? {
        statusVersion
        return if (enabled) library?.syncedFilename(id) else null
    }

    fun badge(id: String, protected: Boolean): String {
        statusVersion
        if (protected && id !in app.sealedSegments) return "Waiting for recording to finish"
        if (transferring == id) return "Syncing"
        if (failed == id) return "Sync failed"
        if (library?.pending(id) == false) return "Synced"
        return if (interrupted) "Sync failed" else "Pending sync"
    }

    private fun libraryFor(dest: NasTarget): RecordingSync {
        val key =
            listOf(dest.ip, dest.port, dest.user, dest.folder)
                .joinToString("\u0000")
                .toByteArray()
                .digest()
        return RecordingSync(app, app.getSharedPreferences("sync-$key", 0))
    }

    var library =
        if (enabled) runCatching { store.target()?.let(::libraryFor) }.getOrNull() else null
        private set

    private val interval get() = revisionInterval(app.foreground, recordings,
        app.service != null && app.backgroundEnabled && app.radio.running)
    private val watching get() = enabled && auto && trusted && interval > 0
    private var recordings = false
    private var next = 0L
    private var retryAt = 0L
    private var backoff = 5000L
    private var localDue = 0L
    private var checking = false
    private var cached: FileStation? = null
    private var generation = 0
    private var listening = false
    private val network = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            app.handler.post { if (watching) wake() }
        }
    }

    private fun release(client: FileStation?) {
        if (client != null) scope.launch(Dispatchers.IO) { runCatching { client.close() } }
    }

    private val due = Runnable { pulse() }

    fun schedule() {
        app.handler.removeCallbacks(due)
        if (!watching) { pause(); return }
        if (busy || checking) return // completion schedules the next check
        val deadline = maxOf(retryAt, if (localDue != 0L) localDue else next)
        app.handler.postDelayed(due, (deadline - tick()).coerceAtLeast(if (app.merging) 1000L else 1L))
    }

    private fun pause() {
        app.handler.removeCallbacks(due)
        if (listening) {
            listening = false
            runCatching { app.getSystemService(ConnectivityManager::class.java).unregisterNetworkCallback(network) }
        }
        if (next != 0L || cached != null) generation++
        release(cached)
        cached = null
        next = 0
    }

    fun page(visible: Boolean) {
        if (recordings == visible) return
        recordings = visible
        if (visible) wake() else { next = tick() + interval; schedule() }
    }

    fun wake() {
        if (!watching) { pause(); return }
        retryAt = 0
        next = 0
        pulse()
    }

    private fun failedCheck() {
        retryAt = tick() + backoff
        backoff = minOf(300_000L, backoff * 2)
    }

    // One deadline while eligible. No job or wake lock is started for sync.
    fun pulse() {
        try { checkDue() } finally { schedule() }
    }

    private fun checkDue() {
        if (!watching) { pause(); return }
        if (!listening) listening = runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerDefaultNetworkCallback(network)
        }.isSuccess
        if (busy || checking || app.merging || tick() < retryAt) return
        if (localDue != 0L && tick() < localDue) return
        if (tick() < next && localDue == 0L) return
        val full = localDue != 0L || cached == null
        localDue = 0
        next = tick() + interval
        if (full) {
            scope.launch { perform("") }
            return
        }
        val client = cached ?: return
        cached = null
        checking = true
        val epoch = generation
        scope.launch {
            val result = runCatching { withContext(Dispatchers.IO) { client.needsSync() } }
            checking = false
            schedule()
            if (!watching || generation != epoch || busy) {
                release(client)
                return@launch
            }
            if (result.isFailure) {
                report("Could not check the NAS for updates. Sync will retry automatically.")
                release(client)
                failedCheck()
                schedule()
                return@launch
            }
            cached = client
            backoff = 5000
            if (result.getOrThrow() || pending > 0) perform("")
        }
    }

    private fun report(text: String) {
        status = text
        prefs.edit().putString("status", text).apply()
    }

    private var pendingJob: Job? = null

    fun changed() {
        if (!enabled) return
        statusVersion++
        if (busy) { queued = true; return }
        val lib = library ?: return
        pendingJob?.cancel()
        val deadline = tick() + 3000
        pendingJob = scope.launch {
            val count = lib.countPending()
            if (library !== lib || busy) return@launch
            pending = count
            if (count > 0) localDue = deadline
            schedule()
        }
    }

    fun automatic(value: Boolean) {
        auto = value
        prefs.edit().putBoolean("auto", value).apply()
        if (value) wake() else pause()
    }

    fun reloadLastSync() {
        last = prefs.getLong("lastSync", 0)
    }

    fun disconnect() {
        check(!busy)
        signInNeeded(false)
        enabled = false
        pendingJob?.cancel()
        library = null
        failed = null
        interrupted = false
        trusted = false
        pending = 0
        pause()
        localDue = 0
        prefs
            .edit()
            .remove("device")
            .remove("blocked")
            .remove("sync")
            .remove("status")
            .remove("auto")
            .apply()
        status = ""
        auto = true
    }

    var cleanupResult by mutableStateOf<String?>(null)

    fun manual(otp: String, cleanup: Boolean = false) {
        if (cleanup && !enabled) return
        if (busy || (!trusted && !otp.matches(Regex("[0-9]{6}")))) return
        val target =
            runCatching { store.target() }.getOrNull()
                ?: return report("Check your saved NAS connection.")
        if (!enabled) {
            enabled = true
            library = libraryFor(target)
            prefs.edit().putBoolean("sync", true).apply()
        }
        scope.launch { perform(otp, cleanup) }
    }

    private suspend fun perform(otp: String, cleanup: Boolean = false) {
        var result: MetadataCleanup? = null
        val lib = library ?: return
        pendingJob?.cancel()
        generation++
        localDue = 0
        busy = true
        queued = false
        failed = null
        interrupted = false
        status = "Connecting to DSM…"
        var connection = cached
        cached = null
        var success = false
        try {
            withContext(Dispatchers.IO) {
                val dest = store.target() ?: throw NasError("Save the NAS connection again.", true)
                val client = connection?.takeIf { it.target == dest && otp.isEmpty() } ?: run {
                    release(connection)
                    val device = if (otp.isBlank()) store.device(dest)
                        ?: throw NasError("A new verification code is needed.", true) else null
                    val fresh = FileStation(dest, NasHttps(dest))
                    connection = fresh
                    val did = fresh.open(store.password(dest), otp, device, device == null) {}
                    if (device == null || did != null) store.rememberDevice(dest, did)
                    prefs.edit().remove("blocked").apply()
                    fresh
                }
                val context = currentCoroutineContext()
                app.handler.post { status = "Syncing recordings…" }
                client.exchange { folder ->
                    lib.run(folder, deferCompaction = cleanup, progress = { transferring = it }) { context.ensureActive() }
                }
                if (cleanup) {
                    withContext(Dispatchers.Main.immediate) { status = "Cleaning up NAS metadata…" }
                    client.exchange { folder ->
                        result = lib.cleanup(folder) { context.ensureActive() }
                    }
                }
            }
            success = true
            last = now()
            prefs.edit().putLong("lastSync", last).apply()
            report("Sync complete")
            if (cleanup) cleanupResult = result?.summary()
        } catch (e: CancellationException) {
            report("Sync interrupted. Changes kept for retry.")
            throw e
        } catch (e: Exception) {
            failed = transferring
            interrupted = failed == null
            if (e is NasError && e.authFailure) {
                prefs.edit().putBoolean("blocked", true).apply()
                if (trusted) signInNeeded(true)
                report(e.detail + " Automatic sign-in paused.")
            } else {
                report(
                    when (e) {
                        is NasError -> e.detail
                        is javax.net.ssl.SSLException ->
                            "TLS verification failed. Check the NAS certificate."
                        is IOException -> "Transfer interrupted. Changes kept for retry."
                        else -> "Could not sync. Check saved credentials and recording files."
                    }
                )
            }
        } finally {
            if (!prefs.getBoolean("blocked", false)) signInNeeded(false)
            trusted = prefs.contains("device") && !prefs.getBoolean("blocked", false)
            transferring = null
            val beforeCount = statusVersion
            pending = withContext(NonCancellable) { lib.countPending() }
            val recount = beforeCount != statusVersion
            busy = false
            statusVersion++
            if (success) {
                retryAt = 0
                backoff = 5000
                next = tick() + interval
            } else failedCheck()
            if (success && watching && !cleanup) cached = connection else release(connection)
            if (queued && pending > 0) localDue = tick() + 3000
            if (recount) changed()
            schedule()
        }
    }
}
