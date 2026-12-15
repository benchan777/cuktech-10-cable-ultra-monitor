package app.cuktech

import android.app.*
import android.content.*
import android.os.*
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

fun now() = System.currentTimeMillis()

fun tick() = SystemClock.elapsedRealtime()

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
    val vault by lazy { Vault(prefs) }
    val radio by lazy { Radio(this) }
    val handler = Handler(Looper.getMainLooper())
    val files by lazy { File(filesDir, "history").apply { mkdirs() } }
    val notices by lazy { getSystemService(NotificationManager::class.java) }
    var revision by mutableIntStateOf(0)
    var tab by mutableIntStateOf(0)
    var live = Recording()
    var segment = Recording()
    var demo = false
    var lastSave = 0L
    var saveError = false
    var loaded = false
    var foreground = false
    var service: CableService? = null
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
        if (key.startsWith("factor.")) radio.ratioStart = tick()
        prefs.edit().putString(key, value).apply()
        changed()
    }

    fun alias(id: String?) = text("alias.$id").ifBlank { deviceName(id) }

    fun factor(port: Int) = text("factor.${radio.address}.$port").toDoubleOrNull() ?: 1.0

    fun history() =
        files
            .listFiles()
            .orEmpty()
            .filter { it.extension == "bin" }
            .sortedByDescending { it.lastModified() }

    fun load(f: File) =
        AtomicFile(f).openRead().buffered().let {
            DataInputStream(it).use { src -> Recording.read(f.nameWithoutExtension, src) }
        }

    fun delete(selected: Set<String>) {
        val failures =
            history()
                .filter {
                    it.nameWithoutExtension in selected && it.nameWithoutExtension != segment.id
                }
                .count { !it.delete() }
        record(
            if (failures == 0) "Recordings deleted" else "$failures recordings could not be deleted"
        )
    }

    fun save(): Boolean {
        if (segment.rows.isEmpty() && segment.signals.isEmpty()) return true
        val file = AtomicFile(File(files, segment.id + ".bin"))
        lastSave = tick()
        return try {
            val stream = file.startWrite()
            try {
                val out = DataOutputStream(stream.buffered())
                segment.write(out)
                out.flush()
                file.finishWrite(stream)
            } catch (e: Exception) {
                file.failWrite(stream)
                throw e
            }
            saveError = false
            true
        } catch (e: Exception) {
            saveError = true
            record("Save failed · recording retained")
            false
        }
    }

    fun reset(): Boolean {
        if (!save()) return false
        live = Recording(demo)
        segment = Recording(demo)
        radio.resetInput()
        record("Session reset")
        return true
    }

    fun add(row: Row) {
        live.add(row)
        segment.add(row)
        if (segment.rows.size >= 3600 && save()) {
            segment = Recording(demo)
            segment.add(row)
        } else if (!demo && (segment.rows.size == 1 || tick() - lastSave >= 30000)) save()
        changed()
    }

    fun simulate(t: Long, wall: Long) {
        val x = t / 5000.0
        val a = Port(14.92, 0.81 + 0.35 * sin(x))
        val b = Port(9.12, 2.5 + 0.5 * sin(x * 1.7))
        add(Row(wall, t, a, b, Port(20.0, (a.w + b.w) / 18.7), "05AC:7522", "18D1:4EE1"))
    }

    fun demo(enable: Boolean) {
        if (radio.running || demo == enable) return
        if (!demo && !save()) return
        demo = enable
        live = Recording(demo)
        segment = Recording(demo)
        radio.values.clear()
        if (enable) {
            for (i in 60 downTo 0) simulate(tick() - i * 1000, now() - i * 1000)
            radio.values.putAll(defaults)
            tab = 0
        }
        changed()
    }

    override fun onCreate() {
        super.onCreate()
        notices.createNotificationChannel(
            NotificationChannel("live", "Power monitor", NotificationManager.IMPORTANCE_LOW)
        )
        notices.createNotificationChannel(
            NotificationChannel("loss", "Connection loss", NotificationManager.IMPORTANCE_DEFAULT)
        )
        handler.post(
            object : Runnable {
                override fun run() {
                    if (demo && foreground && tick() - (live.rows.lastOrNull()?.tick ?: 0L) >= 900)
                        simulate(tick(), now())
                    if (radio.running) {
                        radio.pulse()
                        if (service != null) notices.notify(1, notification())
                        changed()
                    }
                    handler.postDelayed(this, 1000)
                }
            }
        )
    }

    fun notification(loss: Boolean = false): Notification {
        val r = live.rows.lastOrNull()?.takeIf { radio.active && tick() - it.tick < 15000 }
        val msg =
            if (loss) "Bluetooth connection lost"
            else if (r == null) radio.state
            else "OUT1 ${r.one.w.f()} W   •   OUT2 ${r.two.w.f()} W   •   ${live.total.f(3)} Wh"
        val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        val view = Intent(this, MainActivity::class.java).setAction("app.cuktech.MONITOR")
        val stop = Intent(this, CableService::class.java).setAction("stop")
        return Notification.Builder(this, if (loss) "loss" else "live")
            .setSmallIcon(R.drawable.bolt)
            .setContentTitle(if (r == null || loss) "Cuktech" else "Cuktech · ${r.w.f()} W")
            .setContentText(msg)
            .setOnlyAlertOnce(!loss)
            .setOngoing(!loss)
            .setContentIntent(PendingIntent.getActivity(this, 1, view, flags))
            .apply {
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

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val m = application as Monitor
        if (intent?.action == "stop" || !m.radio.running) {
            m.radio.stop()
            stopSelf()
        } else {
            m.service = this
            startForeground(1, m.notification())
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        (application as Monitor).service = null
        super.onDestroy()
    }
}
