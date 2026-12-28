package app.cuktech

import android.app.*
import android.content.*
import android.os.*
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import android.util.AtomicFile
import androidx.compose.runtime.*
import java.io.*
import java.security.KeyStore
import java.text.SimpleDateFormat
import java.util.*
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec
import kotlin.math.sin
import kotlinx.coroutines.*

fun now() = System.currentTimeMillis()

fun tick() = SystemClock.elapsedRealtime()

fun recordingTimeLabel(ms: Long, seconds: Boolean = false): String =
    SimpleDateFormat(if (seconds) "MMM d · h:mm:ss a" else "MMM d · h:mm a", Locale.US)
        .format(Date(ms))

fun date(ms: Long, pattern: String = "MMM d · HH:mm:ss") =
    SimpleDateFormat(pattern, Locale.getDefault()).format(Date(ms))

class Vault(private val prefs: SharedPreferences) {
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    fun save(addr: String, b: ByteArray) {
        val key =
            KeyGenerator.getInstance(KEY_ALGORITHM_AES, "AndroidKeyStore").run {
                init(
                    KeyGenParameterSpec.Builder("cable.$addr", PURPOSE_ENCRYPT or PURPOSE_DECRYPT)
                        .setBlockModes(BLOCK_MODE_GCM)
                        .setEncryptionPaddings(ENCRYPTION_PADDING_NONE)
                        .build()
                )
                generateKey()
            }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key)
        check(
            prefs
                .edit()
                .putString("key.$addr", (c.iv + c.doFinal(b)).hex())
                .putString("last", addr)
                .commit()
        )
    }

    fun load(addr: String): ByteArray? =
        runCatching {
                val data = prefs.getString("key.$addr", null)?.decode(40) ?: return null
                Cipher.getInstance("AES/GCM/NoPadding").run {
                    init(
                        Cipher.DECRYPT_MODE,
                        store().getKey("cable.$addr", null),
                        GCMParameterSpec(128, data, 0, 12),
                    )
                    doFinal(data, 12, data.size - 12)
                }
            }
            .getOrNull()

    fun forget(addr: String) {
        store().deleteEntry("cable.$addr")
        val edit = prefs.edit().remove("key.$addr")
        if (prefs.getString("last", null) == addr) edit.remove("last")
        check(edit.commit())
    }
}

class Monitor : Application() {
    val prefs by lazy { getSharedPreferences("local", MODE_PRIVATE) }
    internal val previews by lazy { PreviewCache(cacheDir) }
    internal val sync by lazy { SyncController(this) }

    fun historyChanged() {
        historyVersion++
        changed()
    }

    val vault by lazy { Vault(prefs) }
    val radio by lazy { Radio(this) }
    val handler = Handler(Looper.getMainLooper())
    val files by lazy { File(filesDir, "history").apply { mkdirs() } }
    val notices by lazy { getSystemService(NotificationManager::class.java) }
    var historyVersion by mutableIntStateOf(0)
        private set

    var revision by mutableIntStateOf(0)
    var monitorRequest by mutableIntStateOf(0)
    var live = Recording()
    var segment = Recording()
    var demo = false
    var lastSave = 0L
    var saveError = false
    var loaded = false
    var foreground = false
        set(value) {
            field = value
            service?.syncPower()
            if (demo && value) startPulse()
        }

    var resumeAddress: String? = null
    val parts = linkedSetOf<String>()
    val sealedSegments = mutableSetOf<String>()
    private val boot
        get() = Settings.Global.getInt(contentResolver, Settings.Global.BOOT_COUNT, -1)

    fun clearCheckpoint() {
        prefs.edit().remove("resume").apply()
    }

    fun endRecovery() {
        clearCheckpoint()
        parts.clear()
        sealedSegments.clear()
        resumeAddress = null
        handler.post { sync.changed() }
    }

    fun checkpoint(address: String) {
        if (segment.rows.isEmpty() || demo) return
        parts.add(segment.id)
        if (backgroundEnabled && pref("reconnect", true) && prefs.contains("key.$address"))
            prefs.edit().putString("resume", "$boot|$address|" + parts.joinToString(",")).apply()
        else clearCheckpoint()
    }

    fun recoveryAddress(): String? {
        if (!backgroundEnabled) return null
        val fields = text("resume").split('|')
        if (
            fields.size != 3 || boot < 0 || fields[0] != boot.toString() || !pref("reconnect", true)
        )
            return null
        return fields[1].takeIf { prefs.contains("key.$it") }
    }

    suspend fun restore(address: String): Boolean {
        val marker = text("resume")
        if (address != recoveryAddress()) return false
        val ids = marker.substringAfterLast('|').split(',')
        val all = Recording()
        val tail =
            withContext(Dispatchers.IO) {
                runCatching {
                        var last: Recording? = null
                        for (id in ids) {
                            require(UUID.fromString(id).toString() == id)
                            val part = load(File(files, "$id.bin"))
                            require(!part.demo && part.rows.isNotEmpty())
                            // The shared boundary sample is ignored by Recording.add.
                            part.rows.forEach(all::add)
                            part.signals.forEach(all::signal)
                            last = part
                        }
                        last
                    }
                    .getOrNull()
            } ?: return false
        if (radio.running || demo || marker != text("resume") || address != recoveryAddress())
            return false
        parts.addAll(ids)
        sealedSegments.addAll(ids.dropLast(if (tail.rows.size == 3600) 0 else 1))
        gate = IdleGate().apply { active = true }
        live = all
        segment = tail
        resumeAddress = address
        if (segment.rows.size == 3600) segment = Recording().apply { add(tail.rows.last()) }
        sync.changed()
        record("Recovered ${all.samples} samples · waiting for cable")
        return true
    }

    var service by mutableStateOf<CableService?>(null)
    val backgroundEnabled
        get() = pref("backgroundRecording", true)

    val canStop
        get() = radio.running || service?.recovering == true

    fun allowBackground(enabled: Boolean) {
        set("backgroundRecording", enabled)
        if (!enabled) {
            clearCheckpoint()
            if (service?.recovering == true || !foreground && radio.running) radio.stop()
        } else if (radio.active) save()
    }

    fun leaveScreen(changingConfiguration: Boolean) {
        if (changingConfiguration) return
        if (!backgroundEnabled && canStop) radio.stop() else if (radio.active) saveAsync()
        foreground = false
        sync.pulse()
    }

    fun recordingStatus(): String =
        when {
            service?.recovering == true -> "Restoring session"
            !radio.running -> if (service == null) "Stopped" else "Stopping"
            service == null -> "Starting"
            !radio.active -> radio.state
            live.rows.lastOrNull()?.let { tick() - it.tick < 15000 } == true &&
                resumeAddress == null -> activityLabel
            else -> "Waiting for readings"
        }

    val log = ArrayDeque<String>()

    fun record(msg: String) {
        if (log.size >= 600) log.removeFirst()
        log.add(date(now(), "HH:mm:ss.SSS") + "  " + msg)
        changed()
    }

    fun changed() {
        revision++
    }

    fun pref(key: String, default: Boolean = false) = prefs.getBoolean(key, default)

    fun text(key: String, default: String = "") = prefs.getString(key, default) ?: default

    fun set(key: String, value: Boolean) {
        prefs.edit().putBoolean(key, value).apply()
        changed()
    }

    fun set(key: String, value: String) {
        prefs.edit().putString(key, value).apply()
        changed()
    }

    fun alias(id: String?): String {
        val key = id?.usbProduct() ?: return deviceName(id)
        return text("alias.$key").ifBlank { deviceName(key) }
    }

    fun nameProduct(id: String, draft: String) {
        val key = id.usbProduct() ?: return
        val name = draft.trim()
        if (name.length > 40) return
        val existing = text("alias.$key")
        if (name == existing || (existing.isBlank() && name == deviceName(key))) return
        applyProduct(key, name, maxOf(now(), prefs.getLong("usbRevision.$key", 0L) + 1))
        sync.changed()
    }

    internal fun applyProduct(key: String, name: String, revision: Long) {
        val edit = prefs.edit().putLong("usbRevision.$key", revision)
        if (name.isEmpty()) edit.remove("alias.$key") else edit.putString("alias.$key", name)
        edit.apply()
        changed()
    }

    fun recordingName(id: String) = text("recordingName.$id")

    internal fun graphTitle(recording: Recording): String {
        val name = partTitle(recording.id, recording.titleInfo().automatic(::alias))
        return recording.rows.firstOrNull()?.let { recordingTimeLabel(it.time) + " · " + name } ?: name
    }

    fun renameRecording(id: String, draft: String, automatic: String? = null) {
        val name = draft.trim().let { if (it == automatic) "" else it }
        val key = "recordingName.$id"
        if (name.isEmpty()) {
            prefs.edit().remove(key).apply()
            changed()
        } else set(key, name)
        sync.library?.rename(id)
        sync.changed()
    }

    fun history() =
        files
            .listFiles()
            .orEmpty()
            .filter { it.extension == "bin" }

    private data class CachedOrder(val bytes: Long, val modified: Long, val order: RecordingOrder)
    private val ordering = mutableMapOf<String, CachedOrder>()
    internal var recordingParts by mutableStateOf(emptyMap<String, RecordingPart>())
        private set

    // Read current preferences at display time. Inherited titles must never be
    // written as overrides or synced separately from the first recording.
    internal fun inheritedTitle(id: String): String? {
        val part = recordingParts[id] ?: return null
        if (part.number == 1) return null
        return recordingName(part.firstId).trim().ifBlank { part.firstTitle.automatic(::alias) }
    }

    internal fun partTitle(id: String, fallback: String): String {
        val title = recordingName(id).trim().ifBlank { inheritedTitle(id) ?: fallback }
        val number = savedPart(id).takeIf { it > 0 } ?: recordingParts[id]?.number
        return if (number == null) title else "Part $number · $title"
    }

    internal var lastIndex = emptyMap<String, LibrarySummary>()
    @Volatile internal var lastHistory: List<File> = emptyList()
        private set
    internal fun recordingOrders(files: List<File>) = synchronized(ordering) {
            ordering.keys.retainAll(files.map { it.nameWithoutExtension }.toSet())
            files.associateWith { file ->
                val id = file.nameWithoutExtension
                runCatching {
                    val bytes = file.length()
                    val modified = file.lastModified()
                    ordering[id]?.takeIf { it.bytes == bytes && it.modified == modified }?.order
                        ?: DataInputStream(file.inputStream().buffered()).use { input ->
                            RecordingOrder.read(input) { load(file) }.also {
                                ordering[id] = CachedOrder(bytes, modified, it)
                            }
                        }
                }.getOrNull()
            }
        }

    fun orderedHistory(active: String?): List<File> {
        val files = history()
        previews.pruneOnce(files)
        val keys = recordingOrders(files)
        recordingParts = RecordingOrder.parts(keys.mapNotNull { (file, key) ->
            key?.let { file.nameWithoutExtension to it }
        }.toMap())
        return files.sortedWith(compareByDescending<File> { it.nameWithoutExtension == active }
            .thenByDescending { keys[it]?.start ?: Long.MIN_VALUE }
            .thenByDescending { keys[it]?.merged == true }.thenBy { it.name }).also { lastHistory = it }
    }

    fun load(f: File) =
        AtomicFile(f).openRead().buffered().let {
            DataInputStream(it).use { src -> Recording.read(f.nameWithoutExtension, src) }
        }

    internal fun savedPart(id: String) = prefs.getInt("recordingPart.$id", 0)

    // Keep the original ordinals only if there are survivors on both sides.
    internal fun preserveGapNumbers(chain: Map<String, RecordingPart>, removed: Set<String>,
                                    editor: android.content.SharedPreferences.Editor) {
        for (entries in chain.entries.groupBy { it.value.firstId }.values) {
            val kept = entries.filter { it.key !in removed }
            if (kept.size < 2 || kept.size == entries.size) continue
            val numbers = kept.map { it.value.number }
            if (numbers.max() - numbers.min() + 1 <= kept.size) continue
            for ((id, part) in kept) {
                if (part.number > savedPart(id)) editor.putInt("recordingPart.$id", part.number)
            }
        }
        removed.forEach { editor.remove("recordingPart.$it") }
    }

    // Promote the new head only, unless its own override would change later titles.
    internal fun retainedTitles(chain: Map<String, RecordingPart>, removed: Set<String>): Map<String,String> {
        val result = mutableMapOf<String,String>()
        for ((root, entries) in chain.entries.groupBy { it.value.firstId }) {
            if (entries.none { it.key in removed }) continue
            var detached = false
            var needsHead = false
            for ((id, part) in entries.sortedBy { it.value.number }) {
                if (id in removed) {
                    detached = true
                    needsHead = true
                    continue
                }
                if (!detached) continue
                val original = recordingName(root).trim().ifBlank { part.firstTitle.automatic(::alias) }
                val custom = recordingName(id).trim()
                if (custom.isEmpty()) result[id] = original
                if (needsHead) detached = custom.isNotEmpty() && custom != original
                needsHead = false
            }
        }
        return result
    }

    fun delete(selected: Set<String>) {
        if (merging) return
        val removed = mutableSetOf<String>()
        val failures =
            history()
                .filter {
                    it.nameWithoutExtension in selected &&
                        it.nameWithoutExtension != segment.id &&
                        it.nameWithoutExtension !in parts
                }
                .count { file ->
                    if (!(sync.library?.deleteLocal(file.nameWithoutExtension) ?: file.delete()))
                        true
                    else {
                        removed.add(file.nameWithoutExtension)
                        false
                    }
                }
        val editor = prefs.edit()
        for ((id, title) in retainedTitles(recordingParts, removed)) {
            editor.putString("recordingName.$id", title)
            sync.library?.retainTitle(id)
        }
        preserveGapNumbers(recordingParts, removed, editor)
        removed.forEach { editor.remove("recordingName.$it") }
        editor.apply()
        historyVersion++
        sync.changed()
        record(
            if (failures == 0) "Recordings deleted" else "$failures recordings could not be deleted"
        )
    }

    private fun persist(value: Recording) {
        val file = AtomicFile(File(files, value.id + ".bin"))
        val stream = file.startWrite()
        try {
            val out = DataOutputStream(stream.buffered())
            value.write(out)
            out.flush()
            file.finishWrite(stream)
        } catch (e: Exception) {
            file.failWrite(stream)
            throw e
        }
    }

    var merging by mutableStateOf(false)
        private set

    var mergeMessage by mutableStateOf<String?>(null)

    suspend fun merge(ids: Set<String>, removeGaps: Boolean = false): Boolean {
        if (merging) return false
        merging = true
        try {
            val sources = history().filter { it.nameWithoutExtension in ids }
            require(
                sources.size == ids.size &&
                    ids.none {
                        it in parts || (it == segment.id && (radio.running || demo || saveError))
                    }
            ) {
                "Select completed recordings only."
            }
            withContext(Dispatchers.IO) {
                var count = 0
                val inputs =
                    sources.map {
                        val part = load(it)
                        count += part.rows.size + part.signals.size
                        require(count <= Recording.MAX_MERGED) {
                            "Merge fewer sessions. The limit is 100,000 power and signal readings combined."
                        }
                        part
                    }
                val result = Recording.merge(inputs, removeGaps)
                persist(result)
            }
            mergeMessage = "Merged ${ids.size} sessions. Originals kept."
            return true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            mergeMessage =
                if (e is IllegalArgumentException && e.message != "Failed requirement.") e.message
                else "Unable to merge recordings. Originals kept."
            return false
        } finally {
            historyVersion++
            merging = false
            sync.changed()
        }
    }

    private val writer = java.util.concurrent.Executors.newSingleThreadExecutor()
    private var saveSequence = 0L

    // Periodic saves never wait on disk. A transition that discards the current
    // segment must confirm durability before replacing it or advancing recovery.
    private fun saveAsync() {
        if (segment.rows.isEmpty() && segment.signals.isEmpty()) return
        val copy = segment.snapshot()
        val sequence = ++saveSequence
        lastSave = tick()
        writer.execute {
            val result = runCatching { persist(copy) }
            handler.post {
                if (sequence == saveSequence && segment.id == copy.id) {
                    if (result.isSuccess) saved()
                    else {
                        saveError = true
                        record("Save failed · recording retained")
                    }
                }
            }
        }
    }

    private fun saved() {
        if (segment.id !in parts || saveError) historyVersion++
        if (radio.active || resumeAddress != null) checkpoint(resumeAddress ?: radio.address)
        saveError = false
    }

    fun save(): Boolean {
        if (segment.rows.isEmpty() && segment.signals.isEmpty()) return true
        lastSave = tick()
        return try {
            saveSequence++
            val copy = segment.snapshot()
            writer.submit { persist(copy) }.get()
            saved()
            true
        } catch (e: Exception) {
            saveError = true
            record("Save failed · recording retained")
            false
        }
    }

    private var gate = IdleGate()
    val activityLabel
        get() = gate.label

    val recordingActive
        get() = gate.active

    internal fun setting(option: ActivitySetting) = text(option.key, option.initial)

    fun policy() =
        IdlePolicy(
            enabled = pref("idleEnabled", true),
            discard = pref("idleDiscard", true),
            threshold = setting(ActivitySetting.Threshold).toDouble(),
            timeout = setting(ActivitySetting.Timeout).toLong() * 1000,
            before = setting(ActivitySetting.Before).toLong() * 1000,
            after = setting(ActivitySetting.After).toLong() * 1000,
            confirmation = setting(ActivitySetting.Confirmation).toLong() * 1000,
        )

    fun finishTail(): Boolean {
        if (!gate.active && !policy().discard) storeRows(gate.drain())
        if (!save()) return false
        gate = IdleGate()
        return true
    }

    fun addSignal(point: Signal) {
        live.signal(point)
        if (gate.active && gate.remaining == null) segment.signal(point)
    }

    fun reset(): Boolean {
        if (!finishTail()) return false
        endRecovery()
        live = Recording(demo)
        segment = Recording(demo)
        radio.resetInput()
        record("Session reset")
        return true
    }

    fun add(sample: Row) {
        val row = if (resumeAddress != null) sample.copy(interrupted = true) else sample
        resumeAddress = null
        if (demo) {
            live.add(row)
            storeRows(listOf(row))
            changed()
            return
        }
        val (event, rows) = gate.accept(row, policy())
        when (event) {
            IdleGate.Event.FINISH -> {
                if (save()) {
                    endRecovery()
                    segment = Recording()
                    live = Recording()
                    record("Recording finished · idle timeout")
                } else gate.active = true
                live.add(row)
            }
            IdleGate.Event.START -> {
                if (segment.rows.isEmpty() || save()) {
                    endRecovery()
                    segment = Recording()
                    val fresh = Recording()
                    live.signals.filter { it.time >= rows.first().time }.forEach(fresh::signal)
                    rows.forEach(fresh::add)
                    live = fresh
                    record("Recording started · activity confirmed")
                } else live.add(row)
                storeRows(rows)
            }
            else -> {
                live.add(row)
                storeRows(rows)
            }
        }
        changed()
    }

    private fun storeRows(rows: List<Row>) {
        if (rows.isEmpty()) return
        if (rows.size > 1 || segment.rows.isEmpty() || gate.remaining != null || !gate.active) {
            val lower =
                segment.signals.lastOrNull()?.time
                    ?: segment.rows.lastOrNull()?.time
                    ?: (rows.first().time - 1)
            live.signals
                .asReversed()
                .takeWhile { it.time > lower }
                .asReversed()
                .filter { it.time <= rows.last().time }
                .forEach(segment::signal)
        }
        val first = segment.rows.isEmpty()
        for (row in rows) {
            segment.add(row)
            if (segment.rows.size >= 3600 && save()) {
                sealedSegments.add(segment.id)
                segment = Recording(demo)
                segment.add(row)
                sync.changed()
            }
        }
        if (!demo) {
            // Recovery and history readers must see the new segment or reconnect boundary immediately.
            if (first || rows.last().interrupted) save()
            else if (tick() - lastSave >= (if (foreground) 30000 else 15000)) saveAsync()
        }
    }

    fun simulate(t: Long, wall: Long) {
        val x = t / 5000.0
        val a = Port(14.92, 0.81 + 0.35 * sin(x))
        val b = Port(9.12, 2.5 + 0.5 * sin(x * 1.7))
        add(Row(wall, t, a, b, Port(20.0, (a.w + b.w) / 18.7), "05AC:7522", "18D1:4EE1"))
    }

    fun demo(enable: Boolean) {
        if (!BuildConfig.DEBUG || radio.running || demo == enable) return
        if (!demo && !save()) return
        demo = enable
        if (enable) startPulse()
        live = Recording(demo)
        segment = Recording(demo)
        radio.values.clear()
        if (enable) {
            for (i in 60 downTo 0) simulate(tick() - i * 1000, now() - i * 1000)
            radio.values.putAll(defaults)
            monitorRequest++
        }
        changed()
    }

    var libraryMetadataVersion by mutableIntStateOf(0)
        private set
    private val libraryListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key.startsWith("recordingName.") || key.startsWith("recordingPart.") || key.startsWith("favorite.") || key.startsWith("alias."))
            libraryMetadataVersion++
    }

    override fun onCreate() {
        super.onCreate()
        prefs.registerOnSharedPreferenceChangeListener(libraryListener)
        // Retire the two persisted jobs from beta 7 and older installations.
        getSystemService(android.app.job.JobScheduler::class.java)?.let {
            it.cancel(3030)
            it.cancel(3031)
        }
        notices.createNotificationChannel(
            NotificationChannel("live", "Power monitor", NotificationManager.IMPORTANCE_LOW)
        )
        notices.createNotificationChannel(
            NotificationChannel("loss", "Connection loss", NotificationManager.IMPORTANCE_DEFAULT)
        )
    }

    private val monitorPulse = object : Runnable {
        override fun run() {
            if (demo && foreground && tick() - (live.rows.lastOrNull()?.tick ?: 0L) >= 900)
                simulate(tick(), now())
            if (radio.running) {
                radio.pulse()
                service?.syncPower()
                service?.refreshNotification()
                changed()
            }
            if (radio.running || demo && foreground) handler.postDelayed(this, 1000)
        }
    }

    internal fun startPulse() {
        handler.removeCallbacks(monitorPulse)
        handler.postDelayed(monitorPulse, 1000)
    }

    data class Notice(val title: String, val message: String, val readings: LiveValues? = null)

    data class LiveValues(val one: String, val two: String, val energy: String, val duration: String)

    fun notificationText(loss: Boolean = false): Notice {
        if (loss) return Notice("Cuktech", "Bluetooth connection lost")
        val r = live.rows.lastOrNull()
        if (!radio.active || r == null) return Notice("Cuktech", radio.state)
        if (tick() - r.tick >= 15000) return Notice("Cuktech", "Waiting for fresh readings")
        val title = "${r.w.f()} W combined"
        if (!gate.active || gate.remaining != null) return Notice(title, activityLabel)
        val values = LiveValues(
            "OUT1 ${r.one.w.f()} W",
            "OUT2 ${r.two.w.f()} W",
            "${live.total.f(3)} Wh",
            recordingDuration(live.seconds),
        )
        return Notice(title, "${values.one} · ${values.two} · ${values.energy}", values)
    }

    fun notification(
        loss: Boolean = false,
        content: Notice = notificationText(loss),
    ): Notification {
        val (title, msg, readings) = content
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val view =
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .setAction("app.cuktech.MONITOR")
        val stop = Intent(this, CableService::class.java).setAction("stop")
        return Notification.Builder(this, if (loss) "loss" else "live")
            .setSmallIcon(R.drawable.bolt)
            .setContentTitle(title)
            .setContentText(msg)
            .setOnlyAlertOnce(!loss)
            .setOngoing(!loss)
            .setContentIntent(PendingIntent.getActivity(this, 1, view, flags))
            .apply {
                if (readings != null) {
                    setShowWhen(false)
                    setSubText("Recording · ${readings.duration}")
                    setStyle(Notification.DecoratedCustomViewStyle())
                    setCustomBigContentView(
                        android.widget.RemoteViews(packageName, R.layout.live_recording).apply {
                            setTextViewText(R.id.live_power, title)
                            setTextViewText(R.id.live_energy, readings.energy)
                            setTextViewText(R.id.live_one, readings.one)
                            setTextViewText(R.id.live_two, readings.two)
                        }
                    )
                }
                if (!loss)
                    addAction(
                        Notification.Action.Builder(
                                null,
                                "Disconnect",
                                PendingIntent.getService(this@Monitor, 2, stop, flags),
                            )
                            .build()
                    )
            }
            .build()
    }
}

class CableService : Service() {
    override fun onBind(intent: Intent?) = null

    private val m
        get() = application as Monitor

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val cpu by lazy {
        getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Cuktech:Recording")
            .apply { setReferenceCounted(false) }
    }
    var recovering by mutableStateOf(false)
        private set

    private var lastNotification: Monitor.Notice? = null

    fun refreshNotification(): Boolean {
        val text = m.notificationText()
        if (text == lastNotification) return false
        m.notices.notify(1, m.notification(content = text))
        lastNotification = text
        return true
    }

    private var renew = 0L

    fun syncPower() {
        val last = m.live.rows.lastOrNull()
        if (
            m.backgroundEnabled &&
                !m.foreground &&
                m.radio.active &&
                last != null &&
                tick() - last.tick < 15000
        ) {
            if (tick() >= renew || !cpu.isHeld) {
                cpu.acquire(60000L)
                renew = tick() + 30000L
            }
        } else if (cpu.isHeld) cpu.release()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == "stop") {
            m.radio.stop()
            stopSelf()
            return START_NOT_STICKY
        }
        val resume = if (intent == null && !m.radio.running) m.recoveryAddress() else null
        if (!m.radio.running && resume == null) {
            stopSelf()
            return START_NOT_STICKY
        }
        try {
            val text = m.notificationText()
            startForeground(1, m.notification(content = text))
            lastNotification = text
        } catch (e: SecurityException) {
            m.radio.stop("Check Nearby devices permission")
            stopSelf()
            return START_NOT_STICKY
        }
        m.service = this
        m.sync.schedule()
        if (resume != null) {
            recovering = true
            scope.launch {
                if (m.restore(resume)) m.radio.scan(resume) else if (!m.radio.running) stopSelf()
                recovering = false
            }
        }
        return START_STICKY
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!m.backgroundEnabled) {
            scope.cancel()
            recovering = false
            m.radio.stop()
            stopSelf()
        } else if (m.radio.active) m.save()
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        scope.cancel()
        if (cpu.isHeld) cpu.release()
        if (m.radio.active) m.save()
        m.service = null
        m.sync.schedule()
        super.onDestroy()
    }
}
