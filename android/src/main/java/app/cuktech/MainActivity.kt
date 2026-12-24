@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.cuktech

import androidx.compose.animation.animateContentSize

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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.*
import androidx.compose.foundation.selection.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.*
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.*
import androidx.lifecycle.lifecycleScope
import app.cuktech.viewer.*
import kotlinx.coroutines.*

class MainActivity : ComponentActivity() {
    internal val nas by viewModels<NasModel>()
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

    private val livePermission = registerForActivityResult(RequestPermission()) {}

    fun offerNotification() {
        if (
            Build.VERSION.SDK_INT >= 33 &&
                !m.pref("notificationOffered") &&
                checkSelfPermission(POST_NOTIFICATIONS) != PERMISSION_GRANTED
        ) {
            m.set("notificationOffered", true)
            livePermission.launch(POST_NOTIFICATIONS)
        }
    }

    fun alerts(on: Boolean) {
        if (on && Build.VERSION.SDK_INT >= 33) notify.launch(POST_NOTIFICATIONS)
        else m.set("notify", on)
    }

    fun scan() {
        if (nearby.all { checkSelfPermission(it) == PERMISSION_GRANTED }) m.radio.scan()
        else permissions.launch(nearby)
    }

    val graphs by viewModels<GraphModel>()
    private var csv: Recording?
        get() = graphs.pendingExport
        set(value) {
            graphs.pendingExport = value
        }

    private val openDocument =
        registerForActivityResult(OpenDocument()) { uri ->
            val resolver = applicationContext.contentResolver
            if (uri != null) graphs.transferCsv(false) { importDocument(resolver, uri, it) }
        }

    fun openCsv() =
        openDocument.launch(
            arrayOf(
                "text/*",
                "application/csv",
                "application/octet-stream",
                "application/vnd.ms-excel",
            )
        )

    fun reviewGaps(recording: Recording) {
        val current = recording === m.live
        val prior = if (current && recording.samples > recording.rows.size)
            m.parts.filter { it in m.sealedSegments } else emptyList()
        val tail = recording.snapshot()
        val title = m.graphTitle(recording)
        graphs.open {
            // The Monitor deque rolls over. Recover the earlier full-resolution
            // rows from immutable segments and skip the shared boundary sample.
            val data = if (prior.isEmpty()) tail else Recording(merged = true).apply {
                fun append(part: Recording) {
                    for (row in part.rows) if (rows.isEmpty() || row.tick > rows.last().tick) add(row)
                }
                for (id in prior) append(m.load(java.io.File(m.files, "$id.bin")))
                append(tail)
            }
            GraphModel.Snapshot(openRecording(data, title), data, true)
        }
    }

    fun viewSession(file: java.io.File, title: String, active: Recording? = null) {
        // Row values are immutable. Capture the segment on the UI thread before dispatching IO.
        val snapshot = if (active === m.segment) active.snapshot() else active
        graphs.open {
            val data = snapshot ?: m.load(file)
            GraphModel.Snapshot(openRecording(data, title), data)
        }
    }

    private val create =
        registerForActivityResult(CreateDocument("text/csv")) { uri ->
            val data = csv
            csv = null
            val app = applicationContext
            if (uri != null && data != null) {
                graphs.transferCsv(true) {
                    exportDocument(app.contentResolver, uri, data, it)
                    withContext(Dispatchers.Main) { Toast.makeText(app, "CSV saved", Toast.LENGTH_SHORT).show() }
                    null
                }
            }
            else if (uri != null) toast("Please export again")
        }

    fun export(data: Recording, label: String = "Power") {
        csv = data
        create.launch("Cuktech-$label-${date(now(),"yyyyMMdd-HHmmss")}.csv")
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (intent.action == NAS_SIGN_IN && savedInstanceState == null) m.sync.openSettings = true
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
            val wallpaper = m.pref("dynamic", true)
            val colors =
                remember(wallpaper, dark, LocalConfiguration.current) {
                    if (wallpaper) {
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
                }
            CompositionLocalProvider(
                LocalPulse provides rev,
                LocalApp provides m,
                LocalHost provides this,
                LocalDark provides dark,
            ) {
                MaterialTheme(colorScheme = colors) {
                    Box(Modifier.fillMaxSize()) {
                        val graph = graphs.graph
                        val holder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                        val recentGraphs = rememberSaveable { arrayListOf<String>() }
                        if (graph == null) holder.SaveableStateProvider("monitor") { Home() }
                        if (graph != null)
                            key(graph.recording?.id ?: graph, graph.reviewGaps) {
                                val id = graph.recording?.id
                                var shown by remember { mutableStateOf(graphs.refreshed ?: graph) }
                                var live by remember { mutableStateOf(!graph.reviewGaps && id != null && id == m.segment.id) }
                                LaunchedEffect(graph) {
                                    if (live && id != null) {
                                        while (m.segment.id == id && (m.demo || m.radio.running || m.saveError)) {
                                            if (m.segment.rows.size > (shown.recording?.rows?.size ?: 0)) {
                                                val copy = m.segment.snapshot()
                                                shown = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                                                    GraphModel.Snapshot(openRecording(copy, m.graphTitle(copy)),copy)
                                                }
                                                graphs.refreshed = shown
                                            }
                                            kotlinx.coroutines.delay(1000)
                                        }
                                        val final = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                                            runCatching {
                                                val copy = m.load(java.io.File(m.files,"$id.bin"))
                                                GraphModel.Snapshot(openRecording(copy, m.graphTitle(copy)),copy)
                                            }.getOrNull()
                                        }
                                        if (final != null && final.views.first().rows.size >= shown.views.first().rows.size) shown = final
                                        graphs.refreshed = shown
                                        live = false
                                    }
                                }
                                val viewer: @Composable () -> Unit = {
                                    GraphViewer(
                                        reviewGaps = graph.reviewGaps,
                                        initial = graph.views.first(),
                                        views = shown.views,
                                        streaming = live,
                                        openCsv = ::openCsv,
                                        save = shown.recording?.let { data -> { export(data) } },
                                        close = graphs::close,
                                    )
                                }
                                if (id == null || graph.reviewGaps) viewer()
                                else {
                                    val key = "recording-$id"
                                    LaunchedEffect(key) {
                                        recentGraphs.remove(key)
                                        recentGraphs.add(key)
                                        if (recentGraphs.size > 16) holder.removeState(recentGraphs.removeAt(0))
                                    }
                                    holder.SaveableStateProvider(key, viewer)
                                }
                            }
                        val task = graphs.transfer
                        if (task != null) {
                            var show by remember(task) { mutableStateOf(false) }
                            LaunchedEffect(task) { delay(250); show = true }
                            BackHandler { task.cancel() }
                            if (show) AlertDialog(
                                onDismissRequest = task::cancel,
                                title = { Text(if (task.exporting) "Exporting CSV" else "Opening CSV") },
                                text = {
                                    val fraction = task.fraction
                                    if (fraction == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                                    else LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth())
                                },
                                confirmButton = {
                                    TextButton(task::cancel, enabled = !task.cancelled && !task.finished) {
                                        Text(if (task.cancelled) "Cancelling…" else "Cancel")
                                    }
                                }
                            )
                        } else if (graphs.busy) {
                            if (graph == null) BackHandler { graphs.close() }
                            LinearProgressIndicator(Modifier.fillMaxWidth().statusBarsPadding())
                        }
                        graphs.error?.let { message ->
                            AlertDialog(
                                onDismissRequest = { graphs.error = null },
                                title = { Text("Recording operation failed") },
                                text = { Text(message) },
                                confirmButton = {
                                    TextButton({ graphs.error = null }) { Text("OK") }
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (intent.action == NAS_SIGN_IN) {
            graphs.close()
            m.sync.openSettings = true
            return
        }
        m.monitorRequest++
    }

    override fun onResume() {
        super.onResume()
        m.foreground = true
        m.sync.wake()
        if (!m.loaded) {
            m.loaded = true
            val addr = m.text("last")
            if (
                addr.isNotEmpty() &&
                    m.service == null &&
                    m.pref("launch", true) &&
                    nearby.all { checkSelfPermission(it) == PERMISSION_GRANTED }
            )
                m.radio.scan(addr)
        }
    }

    override fun onStop() {
        m.leaveScreen(isChangingConfigurations)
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
    if (LocalDark.current) Color(if (i == 0) 0xff38dce6 else 0xffffc043)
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
fun ActivityDetail(text: String) =
    Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)

@Composable
fun Toggle(
    label: String,
    on: Boolean,
    enabled: Boolean = true,
    detail: String? = null,
    activityDetail: Boolean = false,
    action: (Boolean) -> Unit,
) {
    Row(
        full
            .heightIn(min = 48.dp)
            .toggleable(value = on, enabled = enabled, role = Role.Switch, onValueChange = action),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
            Text(
                label,
                style = MaterialTheme.typography.bodyLarge,
                color =
                    if (enabled) LocalContentColor.current
                    else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            )
            if (detail != null) {
                if (activityDetail) ActivityDetail(detail) else Small(detail)
            }
        }
        Switch(checked = on, onCheckedChange = null, enabled = enabled)
    }
}

@Composable
fun Group(label: String, initial: Boolean = false, preference: String = label,
    headerAction: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val m = model()
    val open = m.pref("group.$preference", initial)
    Surface(
        shape = RoundedCornerShape(20.dp),
        modifier = full,
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(Modifier.animateContentSize()) {
            Row(
                full
                    .heightIn(min = 52.dp)
                    .clickable { m.set("group.$preference", !open) }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Title(label, Modifier.weight(1f))
                if (open) headerAction?.invoke()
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
fun Confirm(
    title: String,
    message: String,
    button: String,
    dismiss: () -> Unit,
    options: (@Composable () -> Unit)? = null,
    yes: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = dismiss,
        title = { Text(title) },
        text = {
            Column(full.verticalScroll(rememberScrollState())) {
                Text(message)
                options?.invoke()
            }
        },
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
            LocalWindowInfo.current.containerSize.width.toDp() < 390.dp
        } || LocalDensity.current.fontScale > 1.2f
    Box {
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
                        else if (LocalDark.current) Color(0xff51e6ad) else Color(0xff197344),
                        CircleShape,
                    )
            )
            Spacer(Modifier.width(8.dp))
            val status =
                when {
                    last == null -> "Waiting"
                    !fresh -> "Stale"
                    else -> "Connected"
                }
            // Reserve the widest state without leaving padding between the two labels.
            Box(contentAlignment = Alignment.CenterEnd) {
                val style = MaterialTheme.typography.labelLarge
                Text(
                    "Connected",
                    style = style,
                    color = Color.Transparent,
                    modifier = Modifier.clearAndSetSemantics {},
                    maxLines = 1,
                )
                Text(status, style = style, maxLines = 1)
            }
            if (!compact) {
                Spacer(Modifier.width(6.dp))
                Reading(
                    (r.rssi?.toString() ?: "—") + " dBm",
                    Modifier.width(scaled(56)),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    align = androidx.compose.ui.text.style.TextAlign.Start,
                )
            }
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
private fun PageIcon(monitor: Boolean) {
    val color = LocalContentColor.current
    Canvas(Modifier.size(19.dp)) {
        val u = size.width / 20
        fun line(a: Int, b: Int, c: Int, d: Int) =
            drawLine(color, Offset(a * u, b * u), Offset(c * u, d * u), 1.7f * u)
        if (monitor) {
            line(0, 10, 5, 10)
            line(5, 10, 8, 3)
            line(8, 3, 12, 17)
            line(12, 17, 15, 10)
            line(15, 10, 20, 10)
        } else {
            drawArc(
                color,
                205f,
                310f,
                false,
                Offset(3 * u, 3 * u),
                androidx.compose.ui.geometry.Size(14 * u, 14 * u),
                style = Stroke(1.7f * u),
            )
            line(1, 4, 3, 8)
            line(3, 8, 7, 6)
            line(10, 5, 10, 10)
            line(10, 10, 14, 12)
        }
    }
}

@Composable
fun Home() {
    val m = model()
    val r = m.radio
    val host = LocalHost.current

    val pager = rememberPagerState { 2 }
    val scope = rememberCoroutineScope()
    val history = rememberLazyListState()
    val monitor = rememberScrollState()
    val preferences = rememberScrollState()
    var detail by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val showing = drawer.isOpen || drawer.targetValue == DrawerValue.Open
    LaunchedEffect(pager.settledPage, showing, detail) { m.sync.page(pager.settledPage == 1 && !showing && detail == null) }
    var handled by rememberSaveable { mutableIntStateOf(m.monitorRequest) }
    LaunchedEffect(m.monitorRequest) {
        if (handled != m.monitorRequest) {
            detail = null
            handled = m.monitorRequest
            drawer.close()
            pager.scrollToPage(0)
        }
    }
    LaunchedEffect(m.sync.openSettings) {
        if (m.sync.openSettings) {
            detail = SettingsPage.Sync
            m.sync.openSettings = false
        }
    }
    LaunchedEffect(r.active, m.sync.enabled) {
        if (r.active || m.sync.enabled) host.offerNotification()
    }
    BackHandler(!showing && pager.currentPage != 0) {
        scope.launch { pager.animateScrollToPage(0) }
    }
    val colors = MaterialTheme.colorScheme
    val width = with(LocalDensity.current) { LocalWindowInfo.current.containerSize.width.toDp() }
    Box(Modifier.fillMaxSize()) {
        ModalNavigationDrawer(
            modifier = if (detail != null) Modifier.clearAndSetSemantics {} else Modifier,
            drawerState = drawer,
            // Swiping a closed drawer would compete with the pager and chart.
            gesturesEnabled = drawer.isOpen && detail == null,
            drawerContent = {
                ModalDrawerSheet(
                    drawerState = drawer,
                    modifier = Modifier.width(minOf(360.dp, (width - 48.dp).coerceAtLeast(240.dp))),
                    drawerContainerColor = colors.surface,
                ) {
                    if (showing) {
                        Row(
                            full.heightIn(min = 56.dp).padding(start = 20.dp, end = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "Settings",
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.weight(1f).semantics { heading() },
                            )
                            IconButton({ scope.launch { drawer.close() } }) {
                                Icon(Icons.Default.Close, "Close settings")
                            }
                        }
                        Column(
                            full
                                .weight(1f)
                                .imePadding()
                                .verticalScroll(preferences)
                                .padding(12.dp, 4.dp, 12.dp, 24.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Preferences { detail = it }
                        }
                    }
                }
            },
        ) {
            Scaffold(
                modifier = if (showing) Modifier.clearAndSetSemantics {} else Modifier,
                containerColor = colors.surface,
                topBar = {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        if (m.sync.needsSignIn) {
                            TextButton({ detail = SettingsPage.Sync }, Modifier.statusBarsPadding()) {
                                Text("NAS sync paused · Sign in again", color = colors.error)
                            }
                        }
                        TopAppBar(
                            expandedHeight = 56.dp,
                            navigationIcon = {
                                IconButton({ scope.launch { drawer.open() } }) {
                                    Icon(Icons.Default.Menu, "Settings")
                                }
                            },
                            title = {
                                Column {
                                    Text(
                                        "Cuktech",
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                    )
                                    if (!r.active) Row(verticalAlignment=Alignment.CenterVertically) {
                                        Box(Modifier.size(9.dp).background(if(r.running || m.demo) colors.tertiary else colors.outline,CircleShape))
                                        Spacer(Modifier.width(6.dp))
                                        Text(
                                            if (m.demo) "Demo · simulated" else r.state,
                                            style = MaterialTheme.typography.bodySmall,
                                            maxLines = 1,
                                            overflow =
                                                androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            },
                            actions = {
                                if (m.demo) TextButton({ m.demo(false) }) { Text("Exit demo") }
                                else if (r.active) ConnectionMenu()
                                else if (r.running)
                                    TextButton({ r.stop() }) {
                                        Text(if (r.scanning) "Stop" else "Disconnect")
                                    }
                                else
                                    FilledTonalButton({
                                        m.monitorRequest++
                                        host.scan()
                                    }) {
                                        Text("Scan")
                                    }
                            },
                        )
                        Row(
                            Modifier.widthIn(max = 840.dp)
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .clip(CircleShape)
                                .background(colors.surfaceContainerHigh)
                                .selectableGroup()
                        ) {
                            listOf("Monitor", "Recordings").forEachIndexed { i, title ->
                                val selected = pager.currentPage == i
                                CompositionLocalProvider(
                                    LocalContentColor provides
                                        if (selected) colors.onPrimary else colors.onSurfaceVariant
                                ) {
                                    Row(
                                        Modifier.weight(1f)
                                            .heightIn(min = 48.dp)
                                            .clip(CircleShape)
                                            .background(
                                                if (selected) colors.primary else Color.Transparent
                                            )
                                            .selectable(
                                                selected,
                                                role = Role.Tab,
                                                onClick = {
                                                    scope.launch { pager.animateScrollToPage(i) }
                                                },
                                            ),
                                        horizontalArrangement =
                                            Arrangement.spacedBy(
                                                8.dp,
                                                Alignment.CenterHorizontally,
                                            ),
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        PageIcon(i == 0)
                                        Text(title, style = MaterialTheme.typography.labelLarge)
                                    }
                                }
                            }
                        }
                    }
                },
            ) { pad ->
                Box(
                    Modifier.padding(pad).fillMaxSize().imePadding(),
                    contentAlignment = Alignment.TopCenter,
                ) {
                    val content = Modifier.widthIn(max = 840.dp).fillMaxSize()
                    HorizontalPager(state = pager, modifier = content) { page ->
                        if (page == 1) History(history)
                        else
                            Column(
                                full
                                    .fillMaxHeight()
                                    .verticalScroll(monitor)
                                    .padding(14.dp, 4.dp, 14.dp, 16.dp),
                                verticalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Dashboard(pager.settledPage == 0)
                            }
                    }
                }
            }
        }
        detail?.let { page -> SettingsDetail(page, close = { scope.launch { drawer.close(); detail = null } }) { detail = null } }
    }
}

@Composable
fun Connect() {
    val m = model()
    val r = m.radio
    val host = LocalHost.current
    if (!r.running) {
        Surface(
            modifier = full,
            shape = RoundedCornerShape(16.dp),
            color = MaterialTheme.colorScheme.surfaceContainer,
        ) {
            Column(full.padding(horizontal = 16.dp, vertical = 20.dp),
                horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Icon(androidx.compose.ui.res.painterResource(R.drawable.settings_cable),null,Modifier.size(52.dp),tint=MaterialTheme.colorScheme.primary)
                Text("10 Cable Ultra · C2C615U · 2-in-1", style = MaterialTheme.typography.labelLarge)
                Text("Power the cable and disconnect Xiaomi Home or the Mac app, then tap Scan.",style=MaterialTheme.typography.bodySmall,textAlign=androidx.compose.ui.text.style.TextAlign.Center)
                DemoButton(m)
            }
        }
    } else if (r.scanning)
        Panel {
            LinearProgressIndicator(modifier = full)
            Title("Nearby cables")
            if (r.nearby.isEmpty()) Small("Looking for C2C615U over Bluetooth…")
            r.nearby.values.toList().forEach { item ->
                Text("C2C615U · …${item.addr.takeLast(5)} · ${item.rssi} dBm")
                Small(item.info)
                Button({ r.connect(item) }) { Text("Connect") }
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
