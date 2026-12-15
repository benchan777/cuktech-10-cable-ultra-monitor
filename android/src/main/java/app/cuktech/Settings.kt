package app.cuktech

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun History(scroll: LazyListState) {
    val m = model()
    val host = LocalHost.current
    val files = m.history()
    val locked = if (m.radio.running || m.demo || m.saveError) m.segment.id else null
    val eligible =
        files.map { it.nameWithoutExtension }.filter { it != locked && it !in m.parts }.toSet()
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf(false) }
    val selected = chosen.intersect(eligible)
    Column(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        Title("Sessions · ${files.size}")
        if (files.isEmpty())
            Small("Cable sessions save automatically. Use Reset session to save a demo.")
        else
            Line {
                TextButton(
                    { chosen = if (selected == eligible) emptySet() else eligible },
                    enabled = eligible.isNotEmpty(),
                ) {
                    Text(if (selected == eligible) "Clear selection" else "Select all")
                }
                TextButton({ confirm = true }, enabled = selected.isNotEmpty()) {
                    Text(
                        "Delete selected (${selected.size})",
                        color =
                            if (selected.isEmpty()) MaterialTheme.colorScheme.outline
                            else MaterialTheme.colorScheme.error,
                    )
                }
            }
        LazyColumn(
            state = scroll,
            verticalArrangement = Arrangement.spacedBy(12.dp),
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
                Panel {
                    Line {
                        Checkbox(
                            id in selected,
                            { chosen = if (it) chosen + id else chosen - id },
                            enabled = !active && id !in m.parts,
                        )
                        Column(Modifier.weight(1f)) {
                            Title(date(rec?.rows?.firstOrNull()?.time ?: file.lastModified()))
                            Small(
                                when {
                                    active -> "Active · locked"
                                    id in m.parts -> "Earlier segment · locked"
                                    failed -> "Unable to read session"
                                    rec == null -> "Loading recording"
                                    rec.demo -> "Demo"
                                    else -> "Cable"
                                }
                            )
                        }
                        if (rec != null)
                            TextButton({ open = !open }) { Text(if (open) "Close" else "Details") }
                    }
                    if (rec != null) {
                        Text(
                            rec.devices.keys
                                .joinToString(" + ") { m.alias(it) }
                                .ifBlank { "Unidentified device" }
                        )
                        Title("${rec.total.f(3)} Wh · ${(rec.seconds/60).f()} min")
                        Text("OUT1  ${rec.wh1.f(3)} Wh     OUT2  ${rec.wh2.f(3)} Wh")
                        Chart(rec, true, !open)
                        if (open) {
                            Stats(rec)
                            FilledTonalButton({ host.export(rec.csv()) }) { Text("Export CSV") }
                        }
                    }
                }
            }
        }
    }
    if (confirm)
        Confirm(
            "Delete ${selected.size} recordings?",
            "This permanently removes the selected sessions from this phone.",
            "Delete",
            { confirm = false },
        ) {
            m.delete(selected)
            chosen = emptySet()
        }
}

@Composable
fun CapturePanel() {
    val m = model()
    val r = m.radio
    val host = LocalHost.current
    Panel {
        Title("Passive capture")
        Small(
            "Only this cable’s advertisements and selected GATT values are recorded. No login or charging commands. Review payloads before sharing."
        )
        if (r.scanning)
            r.target?.let { item -> Button({ r.connect(item) }) { Text("Connect & listen") } }
        val options = listOf("Idle", "OUT1", "OUT2", "Both")
        Choose(options, options.indexOf(r.capture.load)) { r.mark(options[it]) }
        Text("${r.capture.lines.size} rows · ${r.capture.load}")
        Line {
            TextButton({ r.stop() }) { Text("End capture") }
            TextButton({ host.export(r.capture.csv(), "Capture") }) { Text("Export CSV") }
        }
    }
}

@Composable
fun Preferences() {
    val m = model()
    val r = m.radio
    val host = LocalHost.current
    var forget by remember { mutableStateOf(false) }
    Group("Appearance", true) {
        val options = listOf("System", "Light", "Dark")
        Choose(options, options.indexOf(m.text("theme", "System"))) { m.set("theme", options[it]) }
        Toggle("Use wallpaper colors", m.pref("dynamic", true)) { m.set("dynamic", it) }
    }
    Group("Background recording", true) {
        Line {
            Text("Service", Modifier.weight(1f))
            Text(m.recordingStatus(), color = MaterialTheme.colorScheme.primary)
        }
        Toggle("Keep recording in background", m.backgroundEnabled) { m.allowBackground(it) }
        Small(
            if (m.backgroundEnabled) "Recording continues when you switch apps or lock your phone."
            else
                "Leaving the app or locking your phone saves the session and disconnects Bluetooth."
        )
        Toggle("Stop when removed from Recents", m.stopOnRemoval, enabled = m.backgroundEnabled) {
            m.set("stopOnRemoval", it)
        }
        HorizontalDivider()
        FilledTonalButton(onClick = { r.stop() }, enabled = m.canStop, modifier = full) {
            Text("Stop recording")
        }
        Small("Saves the session and disconnects Bluetooth. Charging continues.")
        if (m.saveError)
            Text(
                "Could not save the session. Export CSV before closing the app.",
                color = MaterialTheme.colorScheme.error,
            )
    }
    Group("Connection", true) {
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
    Group("Device") {
        Title("CUKTECH 10 Cable Ultra")
        Text("C2C615U · Firmware ${r.firmware}")
        Small(r.target?.info ?: "No cable selected")
        TextButton({ r.firmware() }, enabled = r.ready && !r.busy) { Text("Read firmware") }
        Small(if (r.saved) "Token saved with Android Keystore" else "No saved key for this cable")
        TextButton({ forget = true }, enabled = r.saved) { Text("Forget saved key") }
        if (r.info.isNotEmpty()) Small(r.info)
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
    Group("Measurements") {
        if (m.live.rows.isNotEmpty()) Stats(m.live)
        HorizontalDivider()
        Title("Output calibration")
        if (!r.active) Small("Authenticate to adjust future power and energy readings.")
        else {
            Small(
                "At steady load, divide reference watts by raw cable watts. Voltage and current remain unchanged."
            )
            for (i in 1..2) key(i, r.address) {
                var draft by remember { mutableIntStateOf((m.factor(i) * 1000).roundToInt()) }
                Text("OUT$i · ×${(draft/1000.0).f(3)}")
                Slider(draft.toFloat(), { draft = it.roundToInt() }, valueRange = 800f..1200f)
                Line {
                    TextButton({ draft-- }, enabled = draft > 800) { Text("−") }
                    TextButton({ draft++ }, enabled = draft < 1200) { Text("+") }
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
    Group("Diagnostics & logs") {
        Small("The report omits tokens, raw telemetry, device names and Bluetooth addresses.")
        Line {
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
        if (r.raw.isNotEmpty()) {
            Title("Raw telemetry · local only")
            r.raw.forEach { (key, value) -> Small("${key/100}.${key%100}  $value") }
        }
    }
    Group("Troubleshooting") {
        if (r.active) {
            Title("Manual setting checks")
            Small(
                "Read one property without changing it. Lock and page may not respond on firmware 2.1.1_0016."
            )
            settings.forEach { (k, label) ->
                Line {
                    Column(Modifier.weight(1f)) {
                        Text(label)
                        Small(r.results[k] ?: "—")
                    }
                    TextButton({ r.refresh(k) }, enabled = !r.busy) { Text("Read") }
                }
            }
        }
        if (r.passive) CapturePanel()
        else {
            Small("For passive capture, disconnect and choose Scan, then Listen beside your cable.")
            if (r.capture.lines.isNotEmpty())
                TextButton({ host.export(r.capture.csv(), "Capture") }) {
                    Text("Export last capture")
                }
        }
        FilledTonalButton({ m.demo(!m.demo) }, enabled = !r.running) {
            Text(if (m.demo) "Exit demo" else "Start demo")
        }
        Small("Demo data is simulated. Exiting discards the unsaved segment.")
    }
    Small("Cuktech for Android · 0.16.0 beta 1")
}
