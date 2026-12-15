package app.cuktech

import android.app.job.*
import android.content.*
import android.util.AtomicFile
import androidx.compose.runtime.*
import java.io.*
import java.security.MessageDigest
import kotlinx.coroutines.*

internal const val MAX_SYNC_BYTES = 16 * 1024 * 1024

internal interface SyncFolder {
    fun names(): Set<String>

    fun fetch(name: String): ByteArray

    fun put(name: String, bytes: ByteArray)

    fun remove(name: String)
}

internal fun ByteArray.digest() =
    MessageDigest.getInstance("SHA-256").digest(this).hex().lowercase()

private const val GRACE_MS = 7L * 24 * 60 * 60 * 1000
private val indexName = Regex("cuktech-deletions-v1-[0-9a-f]{64}[.]idx")
private const val PREFIX = "cuktech-v1-"
private const val UUID_PATTERN = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
private val managed =
    Regex("$PREFIX($UUID_PATTERN)(?:-[0-9a-f]{64}[.]bin|-[0-9]{15}-[0-9a-f]{64}[.]name|[.]deleted)")

private fun String.hashPart() = substringAfterLast('-').substringBefore('.')

private fun marker(id: String) = "Cuktech deletion v1 $id".toByteArray()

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

    private fun complete() =
        app.history().map { it.nameWithoutExtension }.filter { !locked(it) && it.matches(validId) }

    fun pending(): Int =
        complete().count { !ledger.contains("data.$it") || ledger.contains("dirty.$it") } +
            ledger.all.count { it.key.startsWith("delete.") && it.value == false }

    fun rename(id: String) {
        val previous =
            ledger
                .getString("name.$id", "")
                .orEmpty()
                .substringAfter("$PREFIX$id-")
                .substringBefore('-')
                .toLongOrNull() ?: 0
        ledger
            .edit()
            .putLong("dirty.$id", maxOf(now(), previous + 1, ledger.getLong("dirty.$id", 0) + 1))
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
    private fun readIndex(remote: SyncFolder, name: String): Set<String> {
        val text = remote.checked(name).decodeToString(throwOnInvalidSequence = true)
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
        checkActive: () -> Unit,
    ) {
        if (eligible.isEmpty() && indexes.size <= 1) return
        checkActive()
        val bytes =
            (archived + eligible)
                .sorted()
                .joinToString("\n", "Cuktech deletions v1\n", "\n")
                .toByteArray()
        val target = "cuktech-deletions-v1-${bytes.digest()}.idx"
        // Recheck the individual markers before migrating them, even on an old local ledger.
        for (id in eligible) {
            checkActive()
            remote.checked("$PREFIX$id.deleted")
        }
        if (target !in indexes) remote.publish(target, bytes)
        else verify(remote.fetch(target).contentEquals(bytes))
        for (id in eligible) {
            checkActive()
            remote.remove("$PREFIX$id.deleted")
            ledger.edit().remove("seen.$id").apply()
        }
        for (old in indexes) if (old != target) {
            checkActive()
            remote.remove(old)
        }
    }

    // Expose stable content keys to the sync engine even while two physical names
    // coexist after an interrupted rename. Only a verified reference binds a suffix.
    private inner class NamedFolder(val store: SyncFolder, val active: () -> Unit) : SyncFolder {
        val paths = mutableMapOf<String, MutableSet<String>>()
        val present = mutableSetOf<String>()
        val tags = mutableMapOf<String, String>()
        val pattern =
            Regex(
                "[0-9]{4}-[0-9]{2}-[0-9]{2} [0-9]{2}-[0-9]{2} UTC · [^/\\\\\\x00-\\x1f]+ · ([0-9a-f]{12})[.]bin"
            )
        val date =
            java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm", java.util.Locale.ROOT)
                .withZone(java.time.ZoneOffset.UTC)

        fun data(key: String) = key.endsWith(".bin") && managed.matches(key)

        fun id(key: String) = managed.matchEntire(key)!!.groupValues[1]

        fun tag(key: String) = key.toByteArray().digest().take(12)

        fun ref(key: String) = key.removeSuffix(".bin") + ".ref"

        fun bind(key: String) {
            active()
            verify(tags.getOrPut(tag(key)) { key } == key)
            val name = ref(key)
            val cache = "ref." + id(key)
            if (name !in present) {
                store.publish(name, key.toByteArray())
                present.add(name)
            } else if (ledger.getString(cache, null) == key) return
            else verify(store.fetch(name).contentEquals(key.toByteArray()))
            ledger.edit().putString(cache, key).apply()
        }

        override fun names(): Set<String> {
            val snapshot = store.names().toSet()
            present.addAll(snapshot)
            for (n in snapshot) {
                if (data(n)) paths.getOrPut(n) { mutableSetOf() }.add(n)
                if (n.endsWith(".ref")) {
                    val key = n.removeSuffix(".ref") + ".bin"
                    if (data(key)) bind(key)
                }
            }
            for (n in snapshot) {
                val key = tags[pattern.matchEntire(n)?.groupValues?.get(1) ?: continue] ?: continue
                paths.getOrPut(key) { mutableSetOf() }.add(n)
            }
            return snapshot + paths.keys
        }

        fun preferred(key: String): String {
            val uuid = id(key)
            val cache = "base." + key
            val base =
                ledger.getString(cache, null)
                    ?: run {
                        val r = app.load(file(uuid))
                        val time = r.rows.firstOrNull()?.time ?: r.signals.first().time
                        val label =
                            r.productLabels
                                .map { deviceName(it) }
                                .distinct()
                                .sorted()
                                .joinToString(" + ")
                                .ifBlank { "Recording" }
                        (date.format(java.time.Instant.ofEpochMilli(time)) + " UTC · " + label)
                            .also { ledger.edit().putString(cache, it).apply() }
                    }
            val raw = app.recordingName(uuid).ifBlank { base.substringAfter(" · ") }
            val title =
                raw.map {
                        if (
                            it.isISOControl() ||
                                it in "<>:\"/\\|?*," ||
                                Character.getType(it) == Character.FORMAT.toInt()
                        )
                            ' '
                        else it
                    }
                    .joinToString("")
                    .replace(Regex("\\s+"), " ")
                    .trim(' ', '.')
                    .take(60)
                    .trimEnd { it.isHighSurrogate() || it == ' ' || it == '.' }
                    .ifBlank { "Recording" }
            return base.substringBefore(" · ") + " · " + title + " · " + tag(key) + ".bin"
        }

        override fun fetch(name: String) = store.fetch(paths[name]?.firstOrNull() ?: name)

        override fun put(name: String, bytes: ByteArray) {
            if (!data(name)) return store.put(name, bytes)
            val target = preferred(name)
            verify(target !in present)
            bind(name)
            store.put(target, bytes)
            present.add(target)
            paths[name] = mutableSetOf(target)
        }

        fun checkedBytes(key: String, n: String) =
            store.fetch(n).also { verify(it.digest() == key.hashPart()) }

        override fun remove(name: String) {
            val copies = paths.remove(name) ?: return store.remove(name)
            for (n in copies) {
                active()
                checkedBytes(name, n)
                store.remove(n)
            }
        }

        fun finish() {
            for ((key, copies) in paths) {
                active()
                val uuid = id(key)
                if (
                    deleted(uuid) ||
                        !file(uuid).exists() ||
                        ledger.getString("data." + uuid, null) != key
                )
                    continue
                val target = preferred(key)
                val old = copies - target
                if (old.isEmpty()) continue
                if (target !in copies) {
                    verify(target !in present)
                    val bytes = checkedBytes(key, old.first())
                    bind(key)
                    store.put(target, bytes)
                    present.add(target)
                }
                checkedBytes(key, target)
                for (n in old) {
                    active()
                    checkedBytes(key, n)
                    store.remove(n)
                }
            }
            for (key in tags.values) {
                if (key !in paths && deleted(id(key))) {
                    active()
                    verify(store.fetch(ref(key)).contentEquals(key.toByteArray()))
                    store.remove(ref(key))
                    ledger.edit().remove("base." + key).remove("ref." + id(key)).apply()
                }
            }
        }
    }

    fun runNamed(remote: SyncFolder, checkActive: () -> Unit = {}) {
        val named = NamedFolder(remote, checkActive)
        run(named, checkActive)
        named.finish()
    }

    fun run(remote: SyncFolder, checkActive: () -> Unit = {}) {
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
        val local = main { complete() }
        val time = clock()
        for (id in (deletes + groups.keys + local).distinct()) {
            if (
                id in archived &&
                    id !in groups &&
                    id !in local &&
                    ledger.getBoolean("delete.$id", false)
            )
                continue
            checkActive()
            if (main { locked(id) }) continue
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
                main {
                    if (!locked(id)) {
                        if (file(id).exists() && !file(id).delete())
                            throw NasError("Could not remove a deleted recording from the phone.")
                        app.prefs.edit().remove("recordingName.$id").apply()
                        ledger
                            .edit()
                            .putBoolean("delete.$id", false)
                            .remove("data.$id")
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
            if (deleted(id)) continue
            checkActive()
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
                        app.historyChanged()
                    }
                }
            }
        }
        compact(remote, indexes, archived, eligible, checkActive)
    }
}

private const val REGULAR = 3030
private const val SOON = 3031

internal class SyncController(private val app: Monitor) {
    private val prefs = app.getSharedPreferences("fileStation", 0)
    private val store = NasStore(prefs)
    private val scheduler by lazy { app.getSystemService(JobScheduler::class.java) }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var enabled by mutableStateOf(prefs.getBoolean("sync", false))
        private set

    var auto by mutableStateOf(prefs.getBoolean("auto", true))
        private set

    var trusted by mutableStateOf(prefs.contains("device") && !prefs.getBoolean("blocked", false))
        private set

    var busy by mutableStateOf(false)
        private set

    var status by mutableStateOf(prefs.getString("status", "").orEmpty())
        private set

    var last by mutableLongStateOf(prefs.getLong("lastSync", 0))
        private set

    var pending by mutableIntStateOf(0)
        private set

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

    private val scheduled
        get() = enabled && auto && trusted

    private fun schedule(id: Int) {
        val job =
            JobInfo.Builder(id, ComponentName(app, RecordingSyncJob::class.java))
                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                .setPersisted(true)
        if (id == REGULAR) job.setPeriodic(15 * 60_000L)
        else
            job.setMinimumLatency(3000L)
                .setBackoffCriteria(30000L, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
        if (scheduler.schedule(job.build()) != JobScheduler.RESULT_SUCCESS)
            report("Could not schedule background sync. Use Sync now.")
    }

    private fun report(text: String) {
        status = text
        prefs.edit().putString("status", text).apply()
    }

    fun ensureSchedule() {
        pending = library?.pending() ?: 0
        if (scheduled) {
            if (scheduler.getPendingJob(REGULAR) == null) schedule(REGULAR)
            if (pending > 0 && scheduler.getPendingJob(SOON) == null) schedule(SOON)
        } else if (enabled || prefs.contains("auto")) {
            scheduler.cancel(REGULAR)
            scheduler.cancel(SOON)
        }
    }

    fun changed() {
        if (!enabled) return
        pending = library?.pending() ?: 0
        if (scheduled && pending > 0 && !busy && scheduler.getPendingJob(SOON) == null)
            schedule(SOON)
    }

    fun automatic(value: Boolean) {
        auto = value
        prefs.edit().putBoolean("auto", value).apply()
        ensureSchedule()
    }

    fun disconnect() {
        check(!busy)
        enabled = false
        library = null
        trusted = false
        last = 0
        pending = 0
        scheduler.cancel(SOON)
        scheduler.cancel(REGULAR)
        prefs
            .edit()
            .remove("device")
            .remove("blocked")
            .remove("sync")
            .remove("lastSync")
            .remove("status")
            .remove("auto")
            .apply()
        status = ""
        auto = true
    }

    fun manual(otp: String) {
        if (busy || (!trusted && !otp.matches(Regex("[0-9]{6}")))) return
        val target =
            runCatching { store.target() }.getOrNull()
                ?: return report("Check your saved NAS connection.")
        if (!enabled) {
            enabled = true
            library = libraryFor(target)
            prefs.edit().putBoolean("sync", true).apply()
        }
        scope.launch { perform(otp) }
    }

    suspend fun background(): Boolean {
        if (!scheduled) return false
        if (busy) return true
        return perform("")
    }

    private suspend fun perform(otp: String): Boolean {
        val lib = library ?: return false
        pending = lib.pending()
        busy = true
        status = "Connecting to DSM…"
        var retry = false
        try {
            withContext(Dispatchers.IO) {
                val dest = store.target() ?: throw NasError("Save the NAS connection again.", true)
                val device =
                    if (otp.isBlank())
                        store.device(dest)
                            ?: throw NasError("A new verification code is needed.", true)
                    else null
                val context = currentCoroutineContext()
                FileStation(dest, NasHttps(dest)).synchronize(
                    store.password(dest),
                    otp,
                    device,
                    { did ->
                        if (device == null || did != null) store.rememberDevice(dest, did)
                        prefs.edit().remove("blocked").apply()
                        app.handler.post { status = "Syncing recordings…" }
                    },
                ) { folder ->
                    lib.runNamed(folder) { context.ensureActive() }
                }
            }
            last = now()
            prefs.edit().putLong("lastSync", last).apply()
            report("Sync complete")
        } catch (e: CancellationException) {
            report("Sync interrupted. Changes kept for retry.")
            throw e
        } catch (e: Exception) {
            if (e is NasError && e.authFailure) {
                prefs.edit().putBoolean("blocked", true).apply()
                report(e.detail + " Automatic sign-in paused.")
            } else {
                retry = e is IOException && e !is javax.net.ssl.SSLException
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
            trusted = prefs.contains("device") && !prefs.getBoolean("blocked", false)
            busy = false
            pending = lib.pending()
            if (scheduled) {
                if (scheduler.getPendingJob(REGULAR) == null) schedule(REGULAR)
                if (
                    (retry || (pending > 0 && status == "Sync complete")) &&
                        scheduler.getPendingJob(SOON) == null
                )
                    schedule(SOON)
            } else {
                scheduler.cancel(REGULAR)
                scheduler.cancel(SOON)
            }
        }
        return retry && scheduled
    }
}

class RecordingSyncJob : JobService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val jobs = mutableMapOf<Int, Job>()

    override fun onStartJob(params: JobParameters): Boolean {
        jobs[params.jobId] =
            scope.launch {
                val retry = (application as Monitor).sync.background()
                jobs.remove(params.jobId)
                jobFinished(params, retry)
            }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        jobs.remove(params.jobId)?.cancel()
        return true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
