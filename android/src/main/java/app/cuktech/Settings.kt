package app.cuktech

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun History(scroll: LazyListState) {
    val m = model()
    val host = LocalHost.current
    val files = remember(m.historyVersion) { m.history() }
    val locked = if (m.radio.running || m.demo || m.saveError) m.segment.id else null
    val eligible =
        remember(files, locked, m.parts.toSet()) {
            files.map { it.nameWithoutExtension }.filter { it != locked && it !in m.parts }.toSet()
        }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf(false) }
    val selected = chosen.intersect(eligible)
    var mergeRequest by remember { mutableStateOf(setOf<String>()) }
    val scope = rememberCoroutineScope()
    var selecting by remember { mutableStateOf(false) }
    fun cancelSelection() {
        chosen = emptySet()
        selecting = false
    }
    androidx.activity.compose.BackHandler(enabled = selecting) { cancelSelection() }
    Column(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        if (!selecting) {
            Line {
                Title("Recordings · ${files.size}", Modifier.weight(1f))
                TextButton({ host.openCsv() }) { Text("Open CSV") }
                if (eligible.isNotEmpty()) TextButton({ selecting = true }) { Text("Select") }
            }
        } else {
            Line {
                IconButton({ cancelSelection() }) { Icon(Icons.Default.Close, "Exit selection") }
                Title("${selected.size} selected", Modifier.weight(1f))
                TextButton(
                    { chosen = if (selected == eligible) emptySet() else eligible },
                    enabled = !m.merging && eligible.isNotEmpty(),
                ) {
                    Text(if (selected == eligible) "Deselect all" else "Select all")
                }
            }
            FlowRow(full, horizontalArrangement = Arrangement.End) {
                TextButton(
                    { mergeRequest = selected },
                    enabled = selected.size >= 2 && !m.merging,
                ) {
                    Text(if (m.merging) "Merging…" else "Merge")
                }
                TextButton(
                    { confirm = true },
                    enabled = !m.merging && selected.isNotEmpty(),
                    colors =
                        ButtonDefaults.textButtonColors(
                            contentColor = MaterialTheme.colorScheme.error
                        ),
                ) {
                    Text("Delete")
                }
            }
        }
        if (files.isEmpty()) Small("Cable sessions save automatically.")
        LazyColumn(
            state = scroll,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(files, key = { it.name }) { file ->
                val id = file.nameWithoutExtension
                val active = id == locked
                var open by remember { mutableStateOf(false) }
                var failed by remember { mutableStateOf(false) }
                val stored by
                    produceState<Recording?>(null, id, active) {
                        if (!active) {
                            value =
                                withContext(Dispatchers.IO) {
                                    runCatching { m.load(file) }.getOrNull()
                                }
                            failed = value == null
                        }
                    }
                val rec = if (active) model().segment else stored
                val protected = active || id in m.parts
                val fallback = remember(file) { file.lastModified() }
                val time = rec?.rows?.firstOrNull()?.time ?: fallback
                val timestamp = remember(time) { date(time, "MMM d · HH:mm") }
                val name =
                    (if (rec?.trimmedCopy == true) "Trimmed · " else "") +
                        (if (rec?.merged == true) "Merged · " else "") +
                        when {
                            failed -> "Unable to read session"
                            rec == null -> "Loading recording"
                            rec.demo -> "Demo"
                            else ->
                                rec.productLabels
                                    .joinToString(" + ") { m.alias(it) }
                                    .ifBlank { "Unidentified device" }
                        }
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Column {
                        Row(
                            full.padding(horizontal = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (protected)
                                Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
                                    Icon(
                                        Icons.Default.Lock,
                                        if (active) "Active · locked"
                                        else "Earlier segment · locked",
                                        Modifier.size(18.dp),
                                        tint =
                                            if (active) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            else if (selecting)
                                Checkbox(
                                    id in selected,
                                    { chosen = if (it) chosen + id else chosen - id },
                                    enabled = !m.merging,
                                )
                            Row(
                                Modifier.weight(1f)
                                    .combinedClickable(
                                        enabled =
                                            if (selecting) !protected && !m.merging
                                            else rec != null,
                                        onLongClick =
                                            if (protected || m.merging) null
                                            else {
                                                {
                                                    selecting = true
                                                    chosen = chosen + id
                                                }
                                            },
                                        onLongClickLabel = "Select recording",
                                        onClickLabel =
                                            if (selecting) "Toggle selection"
                                            else if (open) "Collapse session" else "Expand session",
                                        onClick = {
                                            if (selecting)
                                                chosen =
                                                    if (id in selected) chosen - id else chosen + id
                                            else open = !open
                                        },
                                    )
                                    .padding(vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    val total = rec?.let { it.total.f(3) + " Wh" } ?: "—"
                                    val duration =
                                        rec?.let { (it.seconds / 60).f() + " min" } ?: "—"
                                    val first = "OUT1  " + (rec?.let { it.wh1.f(3) + " Wh" } ?: "—")
                                    val second =
                                        "OUT2  " + (rec?.let { it.wh2.f(3) + " Wh" } ?: "—")
                                    val muted = MaterialTheme.colorScheme.onSurfaceVariant
                                    val small = MaterialTheme.typography.bodySmall
                                    val title = MaterialTheme.typography.titleMedium
                                    BoxWithConstraints(full) {
                                        if (maxWidth < scaled(232))
                                            Column {
                                                Text(
                                                    name,
                                                    style = title,
                                                    maxLines = 1,
                                                    overflow = TextOverflow.Ellipsis,
                                                )
                                                Small(timestamp)
                                                Line {
                                                    Reading(
                                                        total,
                                                        Modifier.weight(1f),
                                                        title,
                                                        align = TextAlign.Start,
                                                    )
                                                    Reading(
                                                        duration,
                                                        Modifier.weight(1f),
                                                        small,
                                                        muted,
                                                    )
                                                }
                                                Reading(first, full, small, ink(0), TextAlign.Start)
                                                Reading(
                                                    second,
                                                    full,
                                                    small,
                                                    ink(1),
                                                    TextAlign.Start,
                                                )
                                            }
                                        else
                                            Column {
                                                Line {
                                                    Text(
                                                        name,
                                                        Modifier.weight(1f),
                                                        style = title,
                                                        maxLines = 1,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    Reading(
                                                        total,
                                                        Modifier.width(scaled(100)),
                                                        title,
                                                    )
                                                }
                                                Line {
                                                    Reading(
                                                        timestamp,
                                                        Modifier.weight(1.3f),
                                                        small,
                                                        muted,
                                                        TextAlign.Start,
                                                    )
                                                    Reading(
                                                        duration,
                                                        Modifier.weight(1f),
                                                        small,
                                                        muted,
                                                    )
                                                }
                                                Line {
                                                    Reading(
                                                        first,
                                                        Modifier.weight(1f),
                                                        small,
                                                        ink(0),
                                                        TextAlign.Start,
                                                    )
                                                    Reading(
                                                        second,
                                                        Modifier.weight(1f),
                                                        small,
                                                        ink(1),
                                                    )
                                                }
                                            }
                                    }
                                }
                                if (!selecting)
                                    Icon(
                                        if (open) Icons.Default.KeyboardArrowUp
                                        else Icons.Default.KeyboardArrowDown,
                                        if (open) "Collapse session" else "Expand session",
                                        Modifier.width(32.dp),
                                    )
                            }
                        }
                        if (!selecting && open && rec != null)
                            Column(
                                full.padding(horizontal = 14.dp).padding(bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                HorizontalDivider()
                                Text(name)
                                Small(date(time))
                                Chart(rec, history = true)
                                Stats(rec)
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    if (!active)
                                        Button({ host.viewSession(file, "$timestamp · $name") }) {
                                            Text("View graph")
                                        }
                                    if (!protected)
                                        TextButton(
                                            { scope.launch { m.trim(rec) } },
                                            enabled = !m.merging,
                                        ) {
                                            Text("Trim idle time")
                                        }
                                    FilledTonalButton({ host.export(rec.csv()) }) {
                                        Text("Export CSV")
                                    }
                                }
                            }
                    }
                }
            }
        }
    }
    if (mergeRequest.isNotEmpty()) {
        val ids = mergeRequest
        var removeGaps by rememberSaveable(ids) { mutableStateOf(false) }
        Confirm(
            "Merge ${ids.size} sessions?",
            "Create a new recording in time order. Originals stay saved. Gaps never add energy.",
            "Merge",
            { mergeRequest = emptySet() },
            options = {
                Toggle(
                    "Remove gaps",
                    removeGaps,
                    detail = "Skip time between recordings. Keep pauses within each recording.",
                ) {
                    removeGaps = it
                }
            },
        ) {
            scope.launch {
                if (m.merge(ids, removeGaps)) {
                    cancelSelection()
                    scroll.requestScrollToItem(0)
                }
            }
        }
    }
    m.mergeMessage?.let { message ->
        AlertDialog(
            onDismissRequest = { m.mergeMessage = null },
            text = { Text(message) },
            confirmButton = { TextButton({ m.mergeMessage = null }) { Text("OK") } },
        )
    }
    if (confirm)
        Confirm(
            "Delete ${selected.size} recordings?",
            "This permanently removes the selected sessions from this phone.",
            "Delete",
            { confirm = false },
        ) {
            m.delete(selected)
            cancelSelection()
        }
}

@Composable
private fun SettingsHeading(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 12.dp, top = 10.dp).semantics { heading() },
    )
}

@Composable
private fun PreferenceGroup(
    title: String,
    icon: Int,
    summary: String,
    initiallyOpen: Boolean = false,
    body: @Composable ColumnScope.() -> Unit,
) {
    val m = model()
    val key = "group.$title"
    val expanded = m.pref(key, initiallyOpen)
    val colors = MaterialTheme.colorScheme
    Surface(shape = MaterialTheme.shapes.large, color = colors.surfaceContainer, modifier = full) {
        Column {
            ListItem(
                modifier =
                    full
                        .clickable(
                            role = Role.Button,
                            onClickLabel = if (expanded) "Collapse" else "Expand",
                        ) {
                            m.set(key, !expanded)
                        }
                        .semantics { stateDescription = if (expanded) "Expanded" else "Collapsed" },
                colors = ListItemDefaults.colors(containerColor = colors.surfaceContainer),
                leadingContent = { Icon(painterResource(icon), null, tint = colors.primary) },
                headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
                supportingContent = { Text(summary, style = MaterialTheme.typography.bodyMedium) },
                trailingContent = {
                    Icon(
                        if (expanded) Icons.Default.KeyboardArrowUp
                        else Icons.Default.KeyboardArrowDown,
                        null,
                    )
                },
            )
            if (expanded)
                Column(
                    full.padding(start = 16.dp, end = 16.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    HorizontalDivider()
                    body()
                }
        }
    }
}

@Composable
private fun BackgroundRecording() {
    val m = model()
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.extraLarge,
        color = colors.surfaceContainerHigh,
        modifier = full,
    ) {
        Column(full.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Surface(
                    shape = androidx.compose.foundation.shape.CircleShape,
                    color = colors.primaryContainer,
                ) {
                    Icon(
                        painterResource(R.drawable.settings_auto_record),
                        null,
                        modifier = Modifier.padding(10.dp),
                        tint = colors.onPrimaryContainer,
                    )
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        "Background recording",
                        style = MaterialTheme.typography.titleMedium,
                        modifier = Modifier.semantics { heading() },
                    )
                    Text(
                        m.recordingStatus(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = colors.primary,
                    )
                }
            }
            HorizontalDivider()
            Toggle(
                "Keep recording in background",
                m.backgroundEnabled,
                detail =
                    if (m.backgroundEnabled)
                        "Continue with the screen off or after leaving the app."
                    else "Leaving the app saves the recording and disconnects Bluetooth.",
            ) {
                m.allowBackground(it)
            }
            if (m.canStop) {
                FilledTonalButton(onClick = { m.radio.stop() }, modifier = full) {
                    Text("Stop recording")
                }
                Small("Saves the recording and disconnects Bluetooth. Charging continues.")
            }
            if (m.saveError)
                Text(
                    "Could not save the recording. Free up space and retry before closing the app.",
                    color = colors.error,
                )
        }
    }
}

@Composable
fun Preferences() {
    val m = model()
    val r = m.radio
    val host = LocalHost.current
    var forget by remember { mutableStateOf(false) }
    BackgroundRecording()
    val enabled = m.pref("idleEnabled", true)
    val threshold = ActivitySetting.Threshold
    val timeout = ActivitySetting.Timeout
    PreferenceGroup(
        "Recording activity",
        R.drawable.settings_auto_record,
        if (enabled)
            "${threshold.display(m.setting(threshold))} threshold · ${timeout.display(m.setting(timeout))} idle timeout"
        else "Continuous recording",
    ) {
        Toggle(
            "Automatic idle detection",
            enabled,
            detail =
                if (enabled) "Start when either output stays above the threshold."
                else "Include idle time in recordings.",
        ) {
            m.set("idleEnabled", it)
        }
        HorizontalDivider()
        IdleOption(ActivitySetting.Threshold)
        if (enabled) {
            IdleOption(ActivitySetting.Confirmation)
            IdleOption(ActivitySetting.Timeout)
        }
        HorizontalDivider()
        Text(
            "Recording buffers",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        IdleOption(ActivitySetting.Before)
        IdleOption(ActivitySetting.After)
        if (enabled && m.policy().after > m.policy().timeout)
            Small(
                "Live recording ends at the idle timeout. Manual trimming uses the full after-activity buffer."
            )
        if (enabled)
            Toggle("Discard idle-only recordings", m.pref("idleDiscard", true)) {
                m.set("idleDiscard", it)
            }
        Small(
            "Trim idle time saves a new copy using this threshold and both buffers, even with automatic detection off."
        )
    }
    SettingsHeading("Preferences")
    val theme = m.text("theme", "System")
    val dynamic = m.pref("dynamic", true)
    PreferenceGroup(
        "Appearance",
        R.drawable.settings_theme,
        theme + " · " + if (dynamic) "Wallpaper colors" else "Cuktech colors",
        true,
    ) {
        val options = listOf("System", "Light", "Dark")
        BoxWithConstraints(full) {
            if (maxWidth < scaled(16) * 16) {
                Column(full.selectableGroup()) {
                    options.forEach { option ->
                        Row(
                            full
                                .heightIn(min = 48.dp)
                                .selectable(
                                    selected = option == theme,
                                    role = Role.RadioButton,
                                    onClick = { m.set("theme", option) },
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            RadioButton(selected = option == theme, onClick = null)
                            Text(option)
                        }
                    }
                }
            } else Choose(options, options.indexOf(theme)) { m.set("theme", options[it]) }
        }
        Toggle(
            "Use wallpaper colors",
            dynamic,
            detail = "Wallpaper colors apply to controls. Readings keep their own colors.",
        ) {
            m.set("dynamic", it)
        }
    }
    PreferenceGroup(
        "Connection",
        R.drawable.settings_bluetooth,
        if (m.pref("reconnect", true)) "Automatic reconnect on" else "Automatic reconnect off",
    ) {
        Toggle("Connect on launch", m.pref("launch", true)) { m.set("launch", it) }
        Toggle("Automatically reconnect", m.pref("reconnect", true)) {
            m.set("reconnect", it)
            if (!it) m.clearCheckpoint() else if (m.radio.active) m.save()
        }
        Toggle("Notify on connection loss", m.pref("notify")) { host.alerts(it) }
        Small(
            "The ongoing notification displays power while connected. Bluetooth loss does not imply charging has stopped."
        )
    }
    PreferenceGroup("Device", R.drawable.settings_cable, "C2C615U · Firmware ${r.firmware}") {
        Title("CUKTECH 10 Cable Ultra")
        Small(r.target?.info ?: "No cable selected")
        Small(if (r.saved) "Token saved with Android Keystore" else "No saved key for this cable")
        TextButton({ forget = true }, enabled = r.saved) { Text("Forget saved key") }
    }
    if (forget)
        Confirm(
            "Forget saved key?",
            "Removes this cable’s saved token from this phone. You’ll need it again after disconnecting.",
            "Forget",
            { forget = false },
        ) {
            r.forget()
        }
    SettingsHeading("Tools and information")
    PreferenceGroup(
        "Output calibration",
        R.drawable.settings_calibration,
        if (!r.active) "Connect your cable to adjust readings"
        else "OUT1 ×${m.factor(1).f(3)} · OUT2 ×${m.factor(2).f(3)}",
    ) {
        if (!r.active) Small("Authenticate to adjust future power and energy readings.")
        else {
            Small(
                "At steady load, divide reference watts by raw cable watts. Voltage and current remain unchanged."
            )
            for (i in 1..2) key(i, r.address) {
                var draft by remember { mutableIntStateOf((m.factor(i) * 1000).roundToInt()) }
                Text("OUT$i · ×${(draft/1000.0).f(3)}")
                Slider(draft.toFloat(), { draft = it.roundToInt() }, valueRange = 800f..1200f)
                FlowRow(full, horizontalArrangement = Arrangement.SpaceBetween) {
                    TextButton(
                        { draft-- },
                        enabled = draft > 800,
                        modifier =
                            Modifier.semantics { contentDescription = "Decrease OUT$i calibration" },
                    ) {
                        Text("−")
                    }
                    TextButton(
                        { draft++ },
                        enabled = draft < 1200,
                        modifier =
                            Modifier.semantics { contentDescription = "Increase OUT$i calibration" },
                    ) {
                        Text("+")
                    }
                    TextButton({
                        draft = 1000
                        m.set("factor.${r.address}.$i", "1.0")
                    }) {
                        Text("Reset")
                    }
                    TextButton({ m.set("factor.${r.address}.$i", (draft / 1000.0).toString()) }) {
                        Text("Apply")
                    }
                }
            }
        }
    }
    PreferenceGroup("Diagnostics", R.drawable.settings_report, "Connection log and reports") {
        Small("The report omits tokens, raw telemetry, device names and Bluetooth addresses.")
        FlowRow(full, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton({
                m.getSystemService(ClipboardManager::class.java)
                    .setPrimaryClip(ClipData.newPlainText("Cuktech", r.report()))
                host.toast("Report copied")
            }) {
                Text("Copy report")
            }
            TextButton({
                m.log.clear()
                r.counts.clear()
                m.changed()
            }) {
                Text("Clear log")
            }
        }
        SelectionContainer {
            Text(
                r.report(),
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                fontFamily = FontFamily.Monospace,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (r.active) {
            HorizontalDivider()
            Title("Screen lock checks")
            Small(
                "Read one property without changing it. Lock and page may not respond on firmware 2.1.1_0016."
            )
            for (k in 213..214) {
                val label = settings.getValue(k)
                Line {
                    Column(Modifier.weight(1f)) {
                        Text(label)
                        Small(r.results[k] ?: "—")
                    }
                    TextButton({ r.refresh(k) }, enabled = !r.busy) { Text("Read") }
                }
            }
        }
    }
    PreferenceGroup("About", R.drawable.settings_about_app, "Version ${BuildConfig.VERSION_NAME}") {
        Title("Cuktech for Android")
        Small("For CUKTECH 10 Cable Ultra · C2C615U")
    }
}

@Composable
private fun IdleOption(option: ActivitySetting) {
    val m = model()
    var open by remember { mutableStateOf(false) }
    var draft by rememberSaveable(option.key) { mutableStateOf<String?>(null) }
    val current = m.setting(option)
    val raw = draft
    if (raw != null) {
        val parsed = option.parse(raw)
        val watts = option == ActivitySetting.Threshold
        androidx.activity.compose.BackHandler { draft = null }
        Column(full) {
            OutlinedTextField(
                modifier = full,
                value = raw,
                onValueChange = { draft = it },
                singleLine = true,
                label = { Text(option.label + if (watts) " (W)" else " (seconds)") },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = if (watts) KeyboardType.Decimal else KeyboardType.Number
                    ),
                isError = parsed == null,
                supportingText = {
                    Text(
                        if (parsed != null && !watts && parsed.toInt() >= 60) option.display(parsed)
                        else option.hint
                    )
                },
            )
            Row(full, horizontalArrangement = Arrangement.End) {
                TextButton({ draft = null }) { Text("Cancel") }
                FilledTonalButton(
                    {
                        if (parsed != null) {
                            m.set(option.key, parsed)
                            draft = null
                        }
                    },
                    enabled = parsed != null,
                ) {
                    Text("Save")
                }
            }
        }
        return
    }
    Box {
        Row(
            full
                .heightIn(min = 48.dp)
                .clickable(role = Role.Button, onClickLabel = "Choose value") { open = true }
                .semantics { contentDescription = option.label + " options" },
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(option.label, Modifier.weight(1f))
            Text(
                option.display(current),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
            Icon(Icons.Default.ArrowDropDown, null, tint = MaterialTheme.colorScheme.primary)
        }
        Box(Modifier.align(Alignment.BottomEnd)) {
            DropdownMenu(open, { open = false }) {
                option.presets.forEach { v ->
                    DropdownMenuItem(
                        text = { Text(option.display(v)) },
                        onClick = {
                            m.set(option.key, v)
                            open = false
                        },
                        trailingIcon = { if (current == v) Icon(Icons.Default.Check, "Selected") },
                    )
                }
                HorizontalDivider()
                DropdownMenuItem(
                    text = { Text("Custom…") },
                    onClick = {
                        open = false
                        draft = current
                    },
                    trailingIcon = {
                        if (current !in option.presets) Icon(Icons.Default.Check, "Selected")
                    },
                )
            }
        }
    }
}
