package app.cuktech

import android.app.Application
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import android.util.Base64
import androidx.compose.animation.core.*
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.clickable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import java.time.Instant
import java.time.ZoneId
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.*
import org.json.JSONArray

private val initialNas = NasTarget("", "5001", "", "/Cuktech/Recordings", "")

// Independent from Bluetooth secrets. Bind ciphertext to the exact verified destination.
internal class NasStore(private val prefs: SharedPreferences) {
    private val alias = "cuktech.fileStation.v1"

    private fun keys() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }

    private fun NasTarget.encode() = JSONArray(listOf(ip, port, user, folder, pin)).toString()

    fun target(): NasTarget? {
        val saved = prefs.getString("target", null) ?: return null
        val a = JSONArray(saved)
        return NasTarget(
                a.getString(0),
                a.getString(1),
                a.getString(2),
                a.getString(3),
                a.getString(4),
            )
            .validated()
    }

    fun save(target: NasTarget, password: String) {
        val key =
            keys().getKey(alias, null)
                ?: KeyGenerator.getInstance("AES", "AndroidKeyStore").run {
                    init(
                        KeyGenParameterSpec.Builder(alias, PURPOSE_ENCRYPT or PURPOSE_DECRYPT)
                            .setBlockModes(BLOCK_MODE_GCM)
                            .setEncryptionPaddings(ENCRYPTION_PADDING_NONE)
                            .build()
                    )
                    generateKey()
                }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val encoded = target.encode()
        cipher.updateAAD(encoded.toByteArray())
        val payload = cipher.iv + cipher.doFinal(password.toByteArray())
        check(
            prefs
                .edit()
                .remove("device")
                .apply { if (target != this@NasStore.target()) remove("lastSync") }
                .putString("target", encoded)
                .putString("secret", Base64.encodeToString(payload, Base64.NO_WRAP))
                .commit()
        )
    }

    private fun decrypt(target: NasTarget, field: String): String {
        check(target == target())
        val bytes = Base64.decode(prefs.getString(field, null)!!, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            keys().getKey(alias, null),
            GCMParameterSpec(128, bytes, 0, 12),
        )
        cipher.updateAAD((target.encode() + if (field == "device") "/device" else "").toByteArray())
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }

    fun password(target: NasTarget) = decrypt(target, "secret")

    fun device(target: NasTarget) =
        if (prefs.contains("device")) decrypt(target, "device") else null

    fun rememberDevice(target: NasTarget, did: String?) {
        check(target == target())
        if (did == null) {
            check(prefs.edit().remove("device").commit())
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, keys().getKey(alias, null))
        cipher.updateAAD((target.encode() + "/device").toByteArray())
        val bytes = cipher.iv + cipher.doFinal(did.toByteArray())
        check(
            prefs.edit().putString("device", Base64.encodeToString(bytes, Base64.NO_WRAP)).commit()
        )
    }

    fun clear() {
        check(prefs.edit().clear().commit())
        keys().deleteEntry(alias)
    }
}

internal class NasModel(app: Application) : AndroidViewModel(app) {
    val sync = (app as Monitor).sync
    private val store = NasStore(app.getSharedPreferences("fileStation", 0))
    private var saved by mutableStateOf(runCatching { store.target() }.getOrNull())
    var target by mutableStateOf(saved ?: initialNas)
        private set

    var busy by mutableStateOf(false)
        private set

    var message by mutableStateOf("")
        private set

    val hasSaved
        get() = saved != null

    val matches
        get() = saved != null && saved == target

    var preview by mutableStateOf<CertificatePreview?>(null)
        private set

    var certificateStatus by mutableStateOf("")
        private set

    fun dismissPreview() {
        preview = null
    }

    fun inspect() {
        if (busy) return
        val address =
            try {
                target.endpoint()
            } catch (e: NasError) {
                certificateStatus = e.detail
                return
            }
        message = ""
        certificateStatus = "Retrieving certificate…"
        busy = true
        viewModelScope.launch {
            try {
                val result = withContext(Dispatchers.IO) { retrieveCertificate(address) }
                if (address == target.endpoint()) preview = result
                certificateStatus = ""
            } catch (_: java.security.cert.CertificateException) {
                certificateStatus =
                    "Certificate expired or not yet valid. Check DSM and the phone clock."
            } catch (_: Exception) {
                certificateStatus =
                    "Could not retrieve a valid certificate. Check the NAS address, network and HTTPS port."
            } finally {
                busy = false
            }
        }
    }

    fun edit(value: NasTarget) {
        if (!busy) {
            preview = null
            certificateStatus = ""
            target = value
            message = ""
        }
    }

    fun forget() {
        if (busy || sync.busy) return
        sync.disconnect()
        busy = true
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { store.clear() }.isSuccess }
            sync.reloadLastSync()
            saved = null
            certificateStatus = ""
            target = initialNas
            message =
                if (ok) "Saved NAS connection removed."
                else "Could not confirm removal. Check Android app storage."
            busy = false
        }
    }

    fun runTest(password: String, otp: String, rememberPassword: Boolean) {
        if (busy || sync.busy || sync.enabled) return
        val dest =
            try {
                target.validated()
            } catch (e: NasError) {
                message = e.detail
                return
            }
        val reuse = matches && password.isEmpty()
        if (!reuse && password.isEmpty()) {
            message = "Enter a password for this connection."
            return
        }
        if (!otp.matches(Regex("[0-9]{6}"))) {
            message = "Enter a fresh six-digit code."
            return
        }
        busy = true
        target = dest
        certificateStatus = ""
        message = "Preparing test…"
        viewModelScope.launch {
            try {
                val result =
                    withContext(Dispatchers.IO) {
                        val secret = if (reuse) store.password(dest) else password
                        val response =
                            FileStation(dest, NasHttps(dest)).test(secret, otp) { stage ->
                                viewModelScope.launch(Dispatchers.Main) { message = "$stage…" }
                            }
                        if (response.success && rememberPassword && !reuse) {
                            try {
                                store.save(dest, secret)
                            } catch (_: Exception) {
                                throw NasError(
                                    "Test passed but Android Keystore could not save the connection."
                                )
                            }
                        }
                        response
                    }
                if (result.success && rememberPassword) {
                    saved = dest
                    sync.reloadLastSync()
                }
                message =
                    result.message +
                        if (result.success && rememberPassword) " Connection saved." else ""
            } catch (e: NasError) {
                message = e.detail
            } catch (_: Exception) {
                message =
                    "Could not use the saved connection. Forget it and enter the settings again."
            } finally {
                busy = false
            }
        }
    }
}

@Composable
internal fun NasSettings(vm: NasModel) {
    val target = vm.target
    var password by remember(vm.hasSaved) { mutableStateOf("") }
    var otp by remember(vm.hasSaved) { mutableStateOf("") }
    var save by remember(vm.hasSaved) { mutableStateOf(false) }
    val sync = vm.sync
    val enabled = !vm.busy && !sync.busy
    fun edit(dest: NasTarget) {
        if (dest != target) {
            password = ""
            otp = ""
            save = false
            vm.edit(dest)
        }
    }
    if (vm.hasSaved && (vm.matches || sync.enabled)) {
        SyncControls(sync, vm, enabled)
        if (sync.enabled) return
        HorizontalDivider()
    }
    Small("Use a dedicated DSM account. Save a successful connection to enable recording sync.")
    NasField("NAS IPv4 address", target.ip, enabled) { edit(target.copy(ip = it)) }
    NasField("HTTPS port", target.port, enabled, KeyboardType.Number) {
        edit(target.copy(port = it))
    }
    NasField("File Station folder", target.folder, enabled) { edit(target.copy(folder = it)) }
    Small("Enter an existing folder, starting with the shared folder name.")
    NasField("Certificate SHA-256 (optional)", target.pin, enabled) { edit(target.copy(pin = it)) }
    Small("Leave blank for Android’s standard HTTPS checks, or verify the NAS certificate below.")
    OutlinedButton(vm::inspect, enabled = enabled, modifier = full) { Text("Retrieve certificate") }
    if (vm.certificateStatus.isNotEmpty()) Small(vm.certificateStatus)
    vm.preview?.let { cert ->
        val old = target.pin.filterNot { it == ':' || it == ' ' }.lowercase()
        val changed = old.isNotBlank() && old != cert.hash
        AlertDialog(
            onDismissRequest = vm::dismissPreview,
            title = { Text(if (changed) "Certificate changed" else "Verify NAS certificate") },
            text = {
                Column(
                    androidx.compose.ui.Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        "${cert.address.hostString}:${cert.address.port} · Expires ${cert.expires}"
                    )
                    if (changed)
                        Text(
                            "This differs from the current fingerprint. Cancel unless you can confirm the replacement.",
                            color = MaterialTheme.colorScheme.error,
                        )
                    if (old == cert.hash) Text("Matches the current fingerprint.")
                    Text("SHA-256", style = MaterialTheme.typography.labelLarge)
                    Text(
                        cert.hash.uppercase().chunked(16).joinToString("\n") {
                            it.chunked(4).joinToString(" ")
                        },
                        fontFamily = FontFamily.Monospace,
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "Compare every digit with the DSM certificate on a trusted device. If you cannot verify it, cancel. No credentials were sent."
                    )
                }
            },
            dismissButton = { TextButton(vm::dismissPreview) { Text("Cancel") } },
            confirmButton = {
                TextButton({
                    if (vm.preview == cert && vm.target.endpoint() == cert.address)
                        edit(vm.target.copy(pin = cert.hash))
                    vm.dismissPreview()
                }) {
                    Text(if (changed) "I verified the replacement" else "Fingerprints match")
                }
            },
        )
    }
    NasField("DSM username", target.user, enabled) { edit(target.copy(user = it)) }
    NasField(
        if (vm.matches) "Password (saved)" else "Password",
        password,
        enabled,
        KeyboardType.Password,
    ) {
        password = it
    }
    if (vm.matches && password.isEmpty()) Small("Using the saved password for this connection.")
    else
        Toggle(
            if (vm.hasSaved) "Replace saved connection" else "Remember connection",
            save,
            enabled,
            "Save after a successful test. Android Keystore protects the password.",
        ) {
            save = it
        }
    NasField("6-digit verification code", otp, enabled, KeyboardType.NumberPassword) { otp = it }
    Small("Use an authenticator code, not a push approval. Codes are never saved.")
    HorizontalDivider()
    Small(
        "The test creates, downloads and deletes a small temporary file. It won’t change existing recordings."
    )
    Button(
        {
            vm.runTest(password, otp, save)
            password = ""
            otp = ""
        },
        enabled = enabled && otp.length == 6 && (password.isNotEmpty() || vm.matches),
        modifier = full,
    ) {
        Text(if (enabled || vm.certificateStatus.isNotEmpty()) "Test connection" else "Testing…")
    }
    if (vm.busy) LinearProgressIndicator(modifier = full)
    if (vm.message.isNotEmpty()) Text(vm.message, style = MaterialTheme.typography.bodyMedium)

}

@Composable
internal fun NasField(
    label: String,
    value: String,
    enabled: Boolean,
    keyboard: KeyboardType = KeyboardType.Ascii,
    change: (String) -> Unit,
) {
    val secret = keyboard == KeyboardType.Password || keyboard == KeyboardType.NumberPassword
    OutlinedTextField(
        value = value,
        onValueChange = change,
        enabled = enabled,
        label = { Text(label) },
        modifier = full,
        keyboardOptions = KeyboardOptions(keyboardType = keyboard, autoCorrectEnabled = false),
        visualTransformation =
            if (secret) PasswordVisualTransformation() else VisualTransformation.None,
        singleLine = true,
    )
}

internal fun lastSyncLabel(time: Long, current: Long = now()): String {
    if (time <= 0) return "Never"
    val zone = ZoneId.systemDefault()
    val today = Instant.ofEpochMilli(current).atZone(zone).toLocalDate()
    val clock = date(time, "h:mm a")
    return when (Instant.ofEpochMilli(time).atZone(zone).toLocalDate()) {
        today -> "Today at $clock"
        today.minusDays(1) -> "Yesterday at $clock"
        else -> date(time, "MMM d, yyyy · h:mm a")
    }
}

internal fun SyncController.summaryLabel(): String = when {
    busy -> "Syncing…"
    !enabled -> "Sync off"
    needsSignIn || !trusted -> "Sign-in required"
    status.isNotBlank() && status != "Sync complete" -> "Sync failed"
    pending > 0 -> "$pending pending"
    last > 0 -> "Up to date"
    else -> "Awaiting first sync"
}

@Composable
internal fun NasMenu(vm: NasModel) {
    if (!vm.hasSaved) return
    var open by remember { mutableStateOf(false) }
    var forget by remember { mutableStateOf(false) }
    Box {
        IconButton({ open = true }, enabled = !vm.busy && !vm.sync.busy) {
            Icon(Icons.Default.MoreVert, "Connection options")
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text("Forget connection…", color = MaterialTheme.colorScheme.error) },
                onClick = { open = false; forget = true },
            )
        }
    }
    if (forget) Confirm(
        "Forget connection?",
        "Stop syncing and remove saved NAS credentials from this phone. Recordings are kept on both devices.",
        "Forget connection", { forget = false },
    ) {
        forget = false
        vm.forget()
    }
}

@Composable
private fun SyncStatus(sync: SyncController) {
    val label = sync.summaryLabel()
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.luminance() < 0.5f
    val tint = when (label) {
        "Up to date" -> if (dark) Color(0xff82dc96) else Color(0xff17672f)
        "Sync failed" -> colors.error
        "Syncing…" -> colors.primary
        "Sync off" -> colors.onSurfaceVariant
        else -> if (dark) Color(0xffffc562) else Color(0xff855000)
    }
    Line {
        when (label) {
            "Syncing…" -> {
                val rotation = rememberInfiniteTransition(label = "Sync").animateFloat(
                    0f, 360f, infiniteRepeatable(tween(1200, easing = LinearEasing)), label = "Rotation",
                )
                Icon(painterResource(R.drawable.sync_arrows), null,
                    Modifier.size(22.dp).graphicsLayer { rotationZ = rotation.value }, tint)
            }
            "Up to date" -> Icon(Icons.Default.CheckCircle, null, tint = tint)
            "Sign-in required" -> Icon(painterResource(R.drawable.sync_key), null, tint = tint)
            "Sync failed" -> Icon(Icons.Default.Warning, null, tint = tint)
            else -> Icon(painterResource(if (sync.enabled) R.drawable.sync_pending else R.drawable.sync_waiting), null, tint = tint)
        }
        Text(label, color = tint, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite })
    }
    if (sync.enabled || sync.last > 0) Small("Last synced · " + lastSyncLabel(sync.last))
    if (!sync.busy && sync.status.isNotBlank() && sync.status != "Sync complete")
        Text(sync.status, color = colors.error)
}

@Composable
private fun SyncCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(full, shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(full.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}

@Composable
private fun SyncControls(sync: SyncController, vm: NasModel, enabled: Boolean) {
    var code by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var clean by remember { mutableStateOf(false) }
    var details by remember { mutableStateOf(false) }
    var info by remember { mutableStateOf(false) }
    SyncCard {
        Line {
            Icon(painterResource(R.drawable.sync_arrows),null,Modifier.size(22.dp),tint=MaterialTheme.colorScheme.primary)
            Text("Synology File Station", style = MaterialTheme.typography.titleLarge)
        }
        SyncStatus(sync)
        HorizontalDivider()
        Row(full.heightIn(min = 48.dp).clickable { details = !details }
            .semantics { stateDescription = if (details) "Expanded" else "Collapsed" },
            verticalAlignment = Alignment.CenterVertically) {
            Text("Connection details", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
            Icon(if (details) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown, null)
        }
        val app = model()
        val hidden = app.pref("nas.hideDetails", true)
        if (details) {
            Toggle("Hide connection details", hidden) { app.set("nas.hideDetails", it) }
        }
        if (details && !hidden) {
            Small("Server")
            Text(vm.target.ip + ":" + vm.target.port)
            Small("Folder")
            Text(vm.target.folder)
            Small("DSM account")
            Text(vm.target.user)
        }
    }
    SyncCard {
        if (sync.enabled) {
            Row(full,verticalAlignment=Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) {
                    Toggle("Automatic sync", sync.auto && sync.trusted, enabled && sync.trusted,
                        detail="Automatically sync recordings, titles, device names and deletions.") { sync.automatic(it) }
                }
                IconButton({ info = true }) { Icon(Icons.Default.Info, "Sync intervals") }
            }
        } else {
            Small("Sync completed recordings, titles, device names and deletions. Deleting a recording also removes it from the NAS and other synced devices.")
        }
        if (!sync.trusted) {
            Small("Enter a fresh code to request trusted sign-in for this phone. If DSM requires a code each time, use manual sync.")
            NasField("Sync verification code", code, enabled, KeyboardType.NumberPassword) {
                code = it.filter(Char::isDigit).take(6)
            }
        }
        Button(
            { sync.manual(code); code = "" },
            enabled = enabled && (sync.trusted || code.matches(Regex("[0-9]{6}"))),
            modifier = full,
        ) {
            Icon(painterResource(R.drawable.sync_arrows), null, Modifier.size(20.dp))
            Spacer(Modifier.width(8.dp))
            Text(if (sync.enabled) "Sync now" else "Enable two-way sync")
        }
        if (sync.enabled) OutlinedButton(
            { clean = true }, modifier = full,
            enabled = enabled && (sync.trusted || code.length == 6),
        ) { Icon(Icons.Default.Build,null,Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)); Text("Clean up NAS metadata") }
        if (sync.enabled) TextButton({ confirm = true }, modifier = full, enabled = enabled) {
            Text("Turn off sync")
        }
    }
    if (info) AlertDialog(
        onDismissRequest = { info = false },
        title = { Text("Sync intervals") },
        text = { Text("Checks every 5 seconds in Recordings, 30 seconds elsewhere and 60 seconds during background recording. Sync pauses when the app is closed.") },
        confirmButton = { TextButton({ info = false }) { Text("OK") } },
    )
    if (clean) Confirm(
        "Clean up NAS metadata?",
        "Sync first, including pending deletions. Then consolidate deletion markers and remove older name revisions. Current names and deletion history are kept. The other device can be offline.",
        "Sync and clean up", { clean = false },
    ) {
        sync.manual(code, cleanup = true)
        code = ""
    }
    sync.cleanupResult?.let { summary ->
        AlertDialog(
            onDismissRequest = { sync.cleanupResult = null },
            title = { Text("NAS cleanup complete") },
            text = { Text(summary) },
            confirmButton = { TextButton({ sync.cleanupResult = null }) { Text("Done") } },
        )
    }
    if (confirm) Confirm(
        "Turn off sync?",
        "Keep recordings on both sides and stop all transfers. Pending deletions resume when you enable sync for this destination again.",
        "Turn off", { confirm = false },
    ) {
        sync.disconnect()
        confirm = false
    }
}
