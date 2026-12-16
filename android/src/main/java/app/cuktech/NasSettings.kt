package app.cuktech

import android.app.Application
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import android.util.Base64
import androidx.compose.foundation.layout.*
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
                if (result.success && rememberPassword) saved = dest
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
    var password by remember { mutableStateOf("") }
    var otp by remember { mutableStateOf("") }
    var save by remember { mutableStateOf(false) }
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
    if (vm.hasSaved)
        TextButton(
            {
                password = ""
                otp = ""
                save = false
                vm.forget()
            },
            enabled = enabled,
        ) {
            Text("Forget NAS connection")
        }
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

@Composable
private fun SyncControls(sync: SyncController, vm: NasModel, enabled: Boolean) {
    var code by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    Text(
        if (sync.enabled) "Two-way recording sync" else "Sync saved recordings",
        style = MaterialTheme.typography.titleMedium,
    )
    Small(vm.target.folder)
    if (sync.enabled) {
        if (sync.status.isNotEmpty()) Text(sync.status, style = MaterialTheme.typography.bodyMedium)
        if (sync.busy) LinearProgressIndicator(modifier = full)
        Small(
            "Last successful sync · " +
                if (sync.last > 0) date(sync.last, "MMM d, yyyy · h:mm a") else "Never"
        )
        Small("Pending local changes · ${sync.pending}")
        Toggle(
            "Automatic sync",
            sync.auto && sync.trusted,
            enabled && sync.trusted,
            "Check for changes every 5 s in Recordings, 30 s elsewhere and 60 s during background recording. Sync pauses when closed. Deletions sync across devices.",
        ) {
            sync.automatic(it)
        }
    } else
        Small(
            "Upload completed recordings and download recordings from other devices. Deleting in Cuktech also deletes on the NAS and other synced devices."
        )
    if (!sync.trusted) {
        Small(
            "Enter a fresh code to request trusted sign-in for this phone. If DSM requires a code each time, use manual sync."
        )
        NasField("Sync verification code", code, enabled, KeyboardType.NumberPassword) { code = it }
    }
    Button(
        {
            sync.manual(code)
            code = ""
        },
        enabled = enabled && (sync.trusted || code.matches(Regex("[0-9]{6}"))),
        modifier = full,
    ) {
        Text(if (sync.enabled) "Sync now" else "Enable two-way sync")
    }
    if (sync.enabled) {
        TextButton({ confirm = true }, enabled = enabled) { Text("Turn off sync") }
        if (confirm)
            Confirm(
                "Turn off sync?",
                "Keep recordings on both sides and stop all transfers. Pending deletions resume when you enable sync for this destination again.",
                "Turn off",
                { confirm = false },
            ) {
                sync.disconnect()
                confirm = false
            }
    }
}
