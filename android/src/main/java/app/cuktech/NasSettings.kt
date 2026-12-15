package app.cuktech

import android.app.Application
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties.*
import android.util.Base64
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.text.input.*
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
                .putString("target", encoded)
                .putString("secret", Base64.encodeToString(payload, Base64.NO_WRAP))
                .commit()
        )
    }

    fun password(target: NasTarget): String {
        check(target == target())
        val bytes = Base64.decode(prefs.getString("secret", null)!!, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            keys().getKey(alias, null),
            GCMParameterSpec(128, bytes, 0, 12),
        )
        cipher.updateAAD(target.encode().toByteArray())
        return cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    }

    fun clear() {
        check(prefs.edit().clear().commit())
        keys().deleteEntry(alias)
    }
}

internal class NasModel(app: Application) : AndroidViewModel(app) {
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

    fun edit(value: NasTarget) {
        if (!busy) {
            target = value
            message = ""
        }
    }

    fun forget() {
        if (busy) return
        busy = true
        viewModelScope.launch {
            val ok = withContext(Dispatchers.IO) { runCatching { store.clear() }.isSuccess }
            saved = null
            target = initialNas
            message =
                if (ok) "Saved NAS connection removed."
                else "Could not confirm removal. Check Android app storage."
            busy = false
        }
    }

    fun runTest(password: String, otp: String, rememberPassword: Boolean) {
        if (busy) return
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
    val enabled = !vm.busy
    fun edit(dest: NasTarget) {
        if (dest != target) {
            password = ""
            otp = ""
            save = false
            vm.edit(dest)
        }
    }
    Small(
        "Connection test only. Recordings stay on this phone. Use a dedicated DSM account with access to one folder."
    )
    NasField("NAS IPv4 address", target.ip, enabled) { edit(target.copy(ip = it)) }
    NasField("HTTPS port", target.port, enabled, KeyboardType.Number) {
        edit(target.copy(port = it))
    }
    NasField("File Station folder", target.folder, enabled) { edit(target.copy(folder = it)) }
    Small("Enter an existing folder, starting with the shared folder name.")
    NasField("Certificate SHA-256 (optional)", target.pin, enabled) { edit(target.copy(pin = it)) }
    Small(
        "Leave blank for normal HTTPS checks. For a certificate that doesn’t match the IP, enter its SHA-256 fingerprint verified independently on your home network. Only that unexpired certificate will be accepted."
    )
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
        Text(if (enabled) "Test connection" else "Testing…")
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
private fun NasField(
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
