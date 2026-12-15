@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.cuktech

import android.Manifest.permission.*
import android.content.Intent
import android.content.pm.PackageManager.PERMISSION_GRANTED
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.*
import androidx.activity.compose.*
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    val m
        get() = application as Monitor

    private val nearby = arrayOf(BLUETOOTH_SCAN, BLUETOOTH_CONNECT)

    fun toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_SHORT).show()

    private val permissions =
        registerForActivityResult(RequestMultiplePermissions()) {
            if (nearby.all { checkSelfPermission(it) == PERMISSION_GRANTED }) m.radio.scan()
            else toast("Allow Nearby devices in Android settings to scan")
        }
    private val notify = registerForActivityResult(RequestPermission()) { m.set("notify", it) }

    fun alerts(on: Boolean) {
        if (on && Build.VERSION.SDK_INT >= 33) notify.launch(POST_NOTIFICATIONS)
        else m.set("notify", on)
    }

    fun scan() {
        if (nearby.all { checkSelfPermission(it) == PERMISSION_GRANTED }) m.radio.scan()
        else permissions.launch(nearby)
    }

    private var csv: String? = null
    private val create =
        registerForActivityResult(CreateDocument("text/csv")) { uri ->
            val data = csv
            csv = null
            if (uri != null && data != null)
                lifecycleScope.launch {
                    val ok =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                    requireNotNull(contentResolver.openOutputStream(uri))
                                        .bufferedWriter()
                                        .use { it.write(data) }
                                }
                                .isSuccess
                        }
                    toast(if (ok) "CSV saved" else "Could not save CSV")
                }
            else if (uri != null) toast("Please export again")
        }

    fun export(data: String, label: String = "Power") {
        csv = data
        create.launch("Cuktech-$label-${date(now(),"yyyyMMdd-HHmmss")}.csv")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            val rev = m.revision
            val dark =
                when (m.text("theme")) {
                    "Dark" -> true
                    "Light" -> false
                    else -> isSystemInDarkTheme()
                }
            LaunchedEffect(dark) {
                val style = if (dark) SystemBarStyle.dark(0) else SystemBarStyle.light(0, 0)
                enableEdgeToEdge(style, style)
            }
            val colors =
                if (m.pref("dynamic", true)) {
                    if (dark) dynamicDarkColorScheme(this) else dynamicLightColorScheme(this)
                } else if (dark)
                    darkColorScheme(
                        primary = Color(0xff56dbd8),
                        primaryContainer = Color(0xff004f50),
                        onPrimary = Color(0xff003737),
                        onPrimaryContainer = Color(0xffa2fffa),
                    )
                else
                    lightColorScheme(
                        primary = Color(0xff006a69),
                        primaryContainer = Color(0xff9af2ee),
                        onPrimaryContainer = Color(0xff002021),
                    )
            CompositionLocalProvider(
                LocalPulse provides rev,
                LocalApp provides m,
                LocalHost provides this,
                LocalDark provides dark,
            ) {
                MaterialTheme(colorScheme = colors) { Home() }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        m.tab = 0
    }

    override fun onResume() {
        super.onResume()
        m.foreground = true
        if (!m.loaded) {
            m.loaded = true
            val addr = m.text("last")
            if (
                addr.isNotEmpty() &&
                    m.pref("launch", true) &&
                    nearby.all { checkSelfPermission(it) == PERMISSION_GRANTED }
            )
                m.radio.scan(addr)
        }
    }

    override fun onStop() {
        m.foreground = false
        if (m.radio.active) m.save()
        super.onStop()
    }
}

val LocalPulse = compositionLocalOf { 0 }
val LocalHost = staticCompositionLocalOf<MainActivity> { error("Activity") }
val LocalApp = staticCompositionLocalOf<Monitor> { error("App") }
val LocalDark = staticCompositionLocalOf { false }

@Composable
fun model(): Monitor {
    LocalPulse.current
    return LocalApp.current
}

@Composable
fun ink(i: Int) =
    if (LocalDark.current) Color(if (i == 0) 0xff67dfdc else 0xffffc562)
    else Color(if (i == 0) 0xff006965 else 0xff835000)

val full = Modifier.fillMaxWidth()

@Composable
fun Small(s: String, modifier: Modifier = Modifier) =
    Text(
        s,
        modifier,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@Composable
fun Title(s: String, modifier: Modifier = Modifier) =
    Text(
        s,
        modifier,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.SemiBold,
    )

@Composable
fun Panel(
    color: Color = MaterialTheme.colorScheme.surfaceContainer,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(color = color, shape = RoundedCornerShape(24.dp), modifier = full) {
        Column(
            Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
fun Line(content: @Composable RowScope.() -> Unit) =
    Row(
        full,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )

@Composable
fun Toggle(label: String, on: Boolean, enabled: Boolean = true, action: (Boolean) -> Unit) {
    Row(full.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        Switch(on, action, enabled = enabled)
    }
}

@Composable
fun Group(label: String, initial: Boolean = false, content: @Composable ColumnScope.() -> Unit) {
    val m = model()
    val open = m.pref("group.$label", initial)
    Surface(
        shape = RoundedCornerShape(20.dp),
        modifier = full,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column {
            Row(
                full
                    .heightIn(min = 52.dp)
                    .clickable { m.set("group.$label", !open) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Title(label, Modifier.weight(1f))
                Icon(
                    if (open) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                    if (open) "Collapse" else "Expand",
                )
            }
            if (open) {
                Column(
                    Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    HorizontalDivider()
                    content()
                }
            }
        }
    }
}

@Composable
fun Choose(options: List<String>, selected: Int, action: (Int) -> Unit) {
    SingleChoiceSegmentedButtonRow(full) {
        options.forEachIndexed { i, s ->
            SegmentedButton(
                selected = i == selected,
                onClick = { action(i) },
                shape = SegmentedButtonDefaults.itemShape(i, options.size),
                icon = {},
            ) {
                Text(s)
            }
        }
    }
}

@Composable
fun Confirm(title: String, message: String, button: String, dismiss: () -> Unit, yes: () -> Unit) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = {
            TextButton(
                onClick = {
                    dismiss()
                    yes()
                }
            ) {
                Text(button)
            }
        },
        dismissButton = { TextButton(onClick = dismiss) { Text("Cancel") } },
    )
}

@Composable
fun ConnectionMenu() {
    val m = model()
    val r = m.radio
    var open by remember { mutableStateOf(false) }
    val last = m.live.rows.lastOrNull()
    val fresh = last != null && tick() - last.tick < 15000
    val compact =
        with(LocalDensity.current) {
            LocalWindowInfo.current.containerSize.width.toDp() < 360.dp
        } || LocalDensity.current.fontScale > 1.2f
    Box(Modifier.padding(end = 10.dp)) {
        OutlinedButton(
            { open = true },
            contentPadding = PaddingValues(horizontal = 12.dp),
            colors =
                ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                ),
        ) {
            Box(
                Modifier.size(9.dp)
                    .background(
                        if (!fresh) MaterialTheme.colorScheme.tertiary
                        else if (LocalDark.current) Color(0xff65df94) else Color(0xff197344),
                        CircleShape,
                    )
            )
            Spacer(Modifier.width(8.dp))
            Text(
                if (!fresh && last != null) "Stale" else "Connected",
                style = MaterialTheme.typography.labelLarge,
            )
            if (!compact) r.rssi?.let { Small("  $it dBm") }
            Icon(Icons.Default.KeyboardArrowDown, "Connection details", Modifier.size(18.dp))
        }
        DropdownMenu(open, { open = false }) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 10.dp)) {
                Title("Authenticated · Standard")
                Small("C2C615U" + (r.rssi?.let { " · $it dBm" } ?: ""))
                Small(
                    last?.let { "Last output · " + date(it.time, "HH:mm:ss") }
                        ?: "Waiting for output"
                )
            }
            HorizontalDivider()
            DropdownMenuItem(
                text = { Text("Refresh power") },
                enabled = !r.busy,
                onClick = {
                    open = false
                    r.refresh()
                },
            )
            DropdownMenuItem(
                text = { Text("Disconnect") },
                onClick = {
                    open = false
                    r.stop()
                },
            )
        }
    }
}

@Composable
fun Home() {
    val m = model()
    val r = m.radio
    val pages = listOf("Monitor", "Sessions", "Settings")
    val icons = listOf(Icons.Default.Home, Icons.AutoMirrored.Filled.List, Icons.Default.Settings)
    val host = LocalHost.current
    val wide =
        with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() >= 600.dp }
    val scrolls = listOf(rememberScrollState(), rememberScrollState(), rememberScrollState())
    BackHandler(m.tab != 0) { m.tab = 0 }
    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(
                            "Cuktech",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                        if (!r.active)
                            Small(
                                if (m.demo) "Demo · simulated"
                                else r.state + (r.rssi?.let { " · $it dBm" } ?: "")
                            )
                    }
                },
                actions = {
                    if (m.demo) TextButton(onClick = { m.demo(false) }) { Text("Exit demo") }
                    else if (r.active) ConnectionMenu()
                    else if (r.running)
                        TextButton(onClick = { r.stop() }) {
                            Text(if (r.scanning) "Stop" else "Disconnect")
                        }
                    else if (m.tab != 0 || m.live.rows.isNotEmpty())
                        FilledTonalButton(
                            onClick = {
                                m.tab = 0
                                host.scan()
                            }
                        ) {
                            Text("Scan")
                        }
                },
            )
        },
        bottomBar = {
            if (!wide)
                NavigationBar {
                    pages.forEachIndexed { i, page ->
                        NavigationBarItem(
                            selected = m.tab == i,
                            onClick = { m.tab = i },
                            icon = { Icon(icons[i], null) },
                            label = { Text(page) },
                        )
                    }
                }
        },
    ) { pad ->
        Row(Modifier.padding(pad).fillMaxSize().imePadding()) {
            if (wide)
                NavigationRail {
                    pages.forEachIndexed { i, page ->
                        NavigationRailItem(
                            selected = m.tab == i,
                            onClick = { m.tab = i },
                            icon = { Icon(icons[i], null) },
                            label = { Text(page) },
                        )
                    }
                }
            Box(Modifier.weight(1f), contentAlignment = Alignment.TopCenter) {
                if (m.tab == 1) History()
                else
                    Column(
                        Modifier.widthIn(max = 840.dp)
                            .fillMaxSize()
                            .verticalScroll(scrolls[m.tab])
                            .padding(14.dp, 4.dp, 14.dp, 16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (m.tab == 0) Dashboard() else Preferences()
                    }
            }
        }
    }
}

@Composable
fun Connect() {
    val m = model()
    val r = m.radio
    val host = LocalHost.current
    if (!r.running) {
        Panel(MaterialTheme.colorScheme.primaryContainer) {
            Text(
                "10 Cable Ultra",
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text("C2C615U  ·  2-in-1", style = MaterialTheme.typography.labelLarge)
            Text("Power the cable and disconnect Xiaomi Home or the Mac app before scanning.")
            Button(onClick = host::scan, modifier = full) { Text("Scan for cable") }
            if (m.live.rows.isEmpty())
                TextButton(onClick = { m.demo(true) }, modifier = full) { Text("Explore demo") }
        }
    } else if (r.passive) CapturePanel()
    else if (r.scanning)
        Panel {
            LinearProgressIndicator(modifier = full)
            Title("Nearby cables")
            if (r.nearby.isEmpty()) Small("Looking for C2C615U over Bluetooth…")
            r.nearby.values.toList().forEach { item ->
                Text("C2C615U · …${item.addr.takeLast(5)} · ${item.rssi} dBm")
                Small(item.info)
                Line {
                    Button({ r.connect(item) }) { Text("Connect") }
                    if (item.product == 30415) TextButton({ r.listen(item) }) { Text("Listen") }
                }
            }
        }
    else if (!r.ready || r.busy && !r.active)
        Panel {
            LinearProgressIndicator(modifier = full)
            Small(r.state)
        }
    else if (!r.active)
        Panel {
            Title("Authorize this cable")
            if (r.target?.standard != true)
                Small("Read only · requires a registered Standard BLE cable.")
            else {
                var token by remember(r.target) { mutableStateOf("") }
                var save by remember { mutableStateOf(false) }
                val import =
                    rememberLauncherForActivityResult(OpenDocument()) { uri ->
                        if (uri != null)
                            host.lifecycleScope.launch {
                                val value =
                                    withContext(Dispatchers.IO) {
                                        runCatching {
                                                requireNotNull(
                                                        host.contentResolver.openInputStream(uri)
                                                    )
                                                    .use { stream ->
                                                        val b = ByteArray(65)
                                                        var n = 0
                                                        while (n < 65) {
                                                            val len = stream.read(b, n, 65 - n)
                                                            if (len <= 0) break
                                                            n += len
                                                        }
                                                        require(n <= 64)
                                                        b.copyOf(n).decodeToString().trim().also {
                                                            it.decode(12)
                                                        }
                                                    }
                                            }
                                            .getOrNull()
                                    }
                                if (value == null)
                                    host.toast("Choose a text file containing only the token")
                                else token = value
                            }
                    }
                OutlinedTextField(
                    token,
                    { token = it.trim() },
                    full,
                    label = { Text("Device token · 24 hex characters") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions =
                        androidx.compose.foundation.text.KeyboardOptions(
                            keyboardType = KeyboardType.Password
                        ),
                )
                Toggle("Save verified token on this phone", save) { save = it }
                Line {
                    Button(
                        onClick = {
                            r.authenticate(token, save)
                            token = ""
                        },
                        enabled =
                            (token.isEmpty() && r.saved) || token.matches(Regex("[a-fA-F0-9]{24}")),
                    ) {
                        Text(if (token.isEmpty() && r.saved) "Use saved key" else "Authenticate")
                    }
                    TextButton({ import.launch(arrayOf("text/*", "application/octet-stream")) }) {
                        Text("Import file")
                    }
                }
            }
        }
}
