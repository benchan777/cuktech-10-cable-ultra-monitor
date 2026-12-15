package app.cuktech

import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.*
import kotlin.math.*

@Composable
fun Metric(
    label: String,
    value: String,
    detail: String = "",
    accent: Color = MaterialTheme.colorScheme.onSurface,
) {
    Small(label)
    Text(
        value,
        style = MaterialTheme.typography.titleLarge,
        color = accent,
        fontWeight = FontWeight.SemiBold,
    )
    if (detail.isNotEmpty()) Small(detail)
}

@Composable
fun Dashboard() {
    val m = model()
    val r = m.radio
    val live = m.live
    val host = LocalHost.current
    if (!m.demo && !r.active) Connect()
    if (m.saveError)
        Text(
            "Storage error. Recording retained in memory. Free space and retry.",
            color = MaterialTheme.colorScheme.error,
        )
    if (!m.demo && !r.active && (r.running || live.rows.isEmpty())) return
    val last = live.rows.lastOrNull()
    val fresh = last?.takeIf { m.demo || r.active && tick() - it.tick < 15000 }
    val ratio = if (fresh == null) null else live.rolling(tick(), if (m.demo) 0 else r.ratioStart)
    val input = fresh?.input
    var reset by remember(live.id) { mutableStateOf(false) }
    Panel(MaterialTheme.colorScheme.surfaceContainerHigh) {
        Line {
            Small(
                when {
                    m.demo -> "SIMULATED"
                    !r.active -> "LAST SESSION"
                    last == null -> "WAITING FOR DATA"
                    fresh == null -> "STALE · " + date(last.time, "HH:mm:ss")
                    else -> "LIVE  ·  " + date(last.time, "HH:mm:ss")
                },
                Modifier.weight(1f),
            )
            if (r.active)
                IconButton({ r.refresh() }, enabled = !r.busy) {
                    Icon(Icons.Default.Refresh, "Refresh power")
                }
        }
        Line {
            Column(Modifier.weight(1f)) {
                Metric(
                    "Combined output",
                    fresh?.let { it.w.f() + " W" } ?: "—",
                    live.total.f(3) + " Wh",
                    MaterialTheme.colorScheme.primary,
                )
            }
            Column(Modifier.weight(1f)) {
                Metric(
                    "Input",
                    input?.let { it.w.f() + " W" } ?: "—",
                    input?.let { "${it.v.f(2)} V · ${it.a.f(2)} A" } ?: "—",
                )
            }
        }
        HorizontalDivider()
        Line {
            Column(Modifier.weight(1f)) {
                Small("Efficiency · 5 s")
                Title(ratio?.let { it.first.f() + "%" } ?: "—")
            }
            Column(Modifier.weight(1f)) {
                Small("Power loss · 5 s")
                Title(ratio?.let { it.second.f(2) + " W" } ?: "—")
            }
        }
    }
    BoxWithConstraints {
        if (
            maxWidth >= 330.dp &&
                androidx.compose.ui.platform.LocalDensity.current.fontScale < 1.35f
        )
            Row(
                full.height(IntrinsicSize.Min),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                repeat(2) { PortCard(it, fresh, Modifier.weight(1f).fillMaxHeight()) }
            }
        else
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(2) { PortCard(it, fresh, full) }
            }
    }
    Panel {
        Chart(live)
        Line {
            FilledTonalButton({ host.export(live.csv()) }, enabled = last != null) {
                Text("Export CSV")
            }
            TextButton(
                { reset = true },
                enabled = (r.active || m.demo) && (last != null || live.signals.isNotEmpty()),
            ) {
                Text("Reset session")
            }
        }
    }
    if (reset && (m.demo || r.active))
        Confirm(
            "Start a new session?",
            "Save this recording and reset both energy totals. The connection stays active.",
            "Save and reset",
            { reset = false },
        ) {
            m.reset()
        }
    if (m.demo || r.active) Controls()
    Group("Session energy", true) { Stats(live) }
}

@Composable
fun PortCard(index: Int, row: Row?, modifier: Modifier) {
    val m = model()
    val r = m.radio
    val c = ink(index)
    val p = if (index == 0) row?.one else row?.two
    val wh = if (index == 0) m.live.wh1 else m.live.wh2
    val s = r.sockets[index]
    val id = if (m.demo) if (index == 0) row?.id1 else row?.id2 else s.id
    val level = if (m.demo) if (index == 0) 65 else null else s.battery
    var edit by remember(id) { mutableStateOf(false) }
    Surface(
        modifier,
        shape = RoundedCornerShape(24.dp),
        color = c.copy(alpha = .09f).compositeOver(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(
                "OUT${index+1}",
                color = c,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.Bold,
            )
            Text(
                p?.let { it.w.f() + " W" } ?: "—",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
            )
            Small(p?.let { "${it.v.f()} V · ${it.a.f(2)} A" } ?: "— V · — A")
            Text(wh.f(3) + " Wh", color = c, style = MaterialTheme.typography.titleSmall)
            Row(
                full.heightIn(min = 48.dp).clickable(enabled = id != null) { edit = true },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    if (id != null) m.alias(id)
                    else if (p == null) "—"
                    else if (s.attached == false || p.w == 0.0) "No device" else "Unidentified",
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.bodySmall,
                )
                if (id != null) Icon(Icons.Default.Edit, "Rename", Modifier.size(16.dp))
            }
            if (level != null)
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        Modifier.size(26.dp, 14.dp)
                            .border(1.dp, c, RoundedCornerShape(4.dp))
                            .padding(3.dp)
                    ) {
                        Box(
                            Modifier.fillMaxHeight()
                                .fillMaxWidth(level / 100f)
                                .background(c, RoundedCornerShape(2.dp))
                        )
                    }
                    Small("$level%")
                }
        }
    }
    if (edit && id != null) {
        var text by remember { mutableStateOf(m.alias(id)) }
        AlertDialog(
            onDismissRequest = { edit = false },
            title = { Title("Name device · $id") },
            text = {
                Column {
                    OutlinedTextField(text, { text = it.take(40) }, singleLine = true)
                    Small("Applies to this USB product on either output. Clear to restore default.")
                }
            },
            confirmButton = {
                TextButton({
                    m.set("alias.$id", text.trim())
                    edit = false
                }) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton({ edit = false }) { Text("Cancel") } },
        )
    }
}

@Composable
fun Controls() {
    val m = model()
    val r = m.radio
    Group("Cable settings") {
        Line {
            Small(
                if (m.demo) "Simulated controls"
                else r.note.ifBlank { "${r.values.size} of 10 available" },
                Modifier.weight(1f),
            )
            if (!m.demo) TextButton({ r.loadSettings() }, enabled = !r.busy) { Text("Refresh") }
        }
        Small("Changing charging modes can briefly interrupt power.")
        for (k in listOf(306, 307, 406, 407, 408, 201, 202, 203, 213, 214)) {
            if (k == 214 && r.values[213] != 1 || k == 203 && r.values[213] == 1) continue
            if (k == 201 || k == 406) HorizontalDivider()
            val v = r.values[k]
            val label = settings.getValue(k)
            val enabled = !r.busy
            when {
                v == null ->
                    Line {
                        Text(label, Modifier.weight(1f))
                        Small(r.cached(k)?.let { "Last · $it" } ?: "—")
                        TextButton({ r.refresh(k) }, enabled = enabled) { Text("Read") }
                    }
                k == 202 -> {
                    var draft by remember(v) { mutableFloatStateOf(v.toFloat()) }
                    Line {
                        Text("Brightness · ${draft.roundToInt()}%", Modifier.weight(1f))
                        TextButton(
                            { r.change(k, draft.roundToInt()) },
                            enabled = enabled && draft.roundToInt() != v,
                        ) {
                            Text("Apply")
                        }
                    }
                    Slider(draft, { draft = it }, valueRange = 10f..100f, enabled = enabled)
                }
                k == 203 -> {
                    Text(label + if (v == 0) " · Off" else "")
                    val list = listOf(2, 5, 8, 10)
                    Choose(list.map { "$it s" }, list.indexOf(v)) {
                        if (enabled) r.change(k, list[it])
                    }
                }
                k == 214 -> {
                    Text(label)
                    Choose(listOf("Main", "OUT1 + OUT2"), v) { if (enabled) r.change(k, it) }
                }
                else -> Toggle(label, v == 1, enabled) { r.change(k, if (it) 1 else 0) }
            }
        }
        if (m.demo)
            Line {
                TextButton({
                    settings.keys.forEach { m.set("preset.$it", r.values.getValue(it).toString()) }
                }) {
                    Text("Save preset")
                }
                TextButton(
                    { settings.keys.forEach { r.values[it] = m.text("preset.$it").toInt() } },
                    enabled = m.text("preset.201") != "",
                ) {
                    Text("Apply preset")
                }
            }
    }
}

@Composable
fun Stats(rec: Recording) {
    val m = model()
    val paired = rec.pairedTime > 0
    Title(if (rec.demo) "Demo · both outputs" else "Cable · both outputs")
    Line {
        Column(Modifier.weight(1f)) {
            Small("Session input")
            Title(if (paired) rec.input.f(3) + " Wh" else "—")
        }
        Column(Modifier.weight(1f)) {
            Small("Conversion loss")
            Title(if (paired) (rec.input - rec.paired).f(3) + " Wh" else "—")
        }
    }
    Line {
        Column(Modifier.weight(1f)) {
            Small("Efficiency")
            Title(if (rec.input > 0) (100 * rec.paired / rec.input).f() + "%" else "—")
        }
        Column(Modifier.weight(1f)) {
            Small("Coverage")
            Title(rec.coverage.f() + "%")
        }
    }
    if (rec.input < rec.paired)
        Small("Output exceeds measured input. Check calibration and timing.")
    HorizontalDivider()
    Title("Device energy")
    rec.devices.forEach { (id, wh) ->
        Line {
            Text(m.alias(id), Modifier.weight(1f))
            Text(wh.f(3) + " Wh")
        }
    }
    if (rec.devices.isEmpty()) Small("No energy attributed yet")
    Small("Matching USB product IDs share a total across both outputs.")
    if (rec.samples > 1) {
        Small("${rec.samples} samples · ${rec.seconds.f()} s · paired ${rec.pairedTime.f()} s")
        Small(
            "Interval · avg ${(rec.seconds/(rec.samples-1)).f(3)} s · min ${rec.min.f(3)} s · max ${rec.max.f(3)} s"
        )
        Small(
            "${rec.gaps} estimated intervals · ${rec.estimated.f(3)} Wh included\n${rec.skipped} excluded intervals · ${rec.excluded.f()} s skipped"
        )
        Small(
            "Coverage counts intervals up to 2 s. Gaps through 5 s are estimated. Longer gaps are excluded."
        )
    }
}

private data class Point(val time: Long, val a: Double, val b: Double?)

private val plots = listOf("Power", "Accumulated energy", "Voltage", "Current", "Bluetooth signal")

@Composable
fun Chart(rec: Recording, history: Boolean = false, mini: Boolean = false) {
    val m = model()
    val kind = if (mini) 0 else plots.indexOf(m.text("chart")).coerceAtLeast(0)
    val unit = listOf("W", "Wh", "V", "A", "dBm")[kind]
    val places = if (kind == 1) 3 else if (kind == 4) 0 else 2
    var menu by remember { mutableStateOf(false) }
    val range = m.text("window", "1").toInt()
    val last = if (kind == 4) rec.signals.lastOrNull()?.time else rec.rows.lastOrNull()?.time
    val start = if (history || mini) 0L else (last ?: 0L) - range * 60000L
    val rows =
        if (kind == 4)
            rec.signals.filter { it.time >= start }.map { Point(it.time, it.dbm.toDouble(), null) }
        else
            rec.rows
                .filter { it.time >= start }
                .map {
                    when (kind) {
                        1 -> Point(it.time, it.wh1, it.wh2)
                        2 -> Point(it.time, it.one.v, it.two.v)
                        3 -> Point(it.time, it.one.a, it.two.a)
                        else -> Point(it.time, it.one.w, it.two.w)
                    }
                }
    val a = ink(0)
    val b = ink(1)
    val grid = MaterialTheme.colorScheme.outlineVariant
    if (!mini) {
        Box {
            TextButton({ menu = true }) {
                Title(plots[kind])
                Icon(Icons.Default.ArrowDropDown, "Graph type")
            }
            DropdownMenu(menu, { menu = false }) {
                plots.forEach { s ->
                    DropdownMenuItem(
                        text = { Text(s) },
                        onClick = {
                            m.set("chart", s)
                            menu = false
                        },
                    )
                }
            }
        }
        if (!history)
            Choose(listOf("1 min", "5 min", "15 min"), listOf(1, 5, 15).indexOf(range)) {
                m.set("window", listOf("1", "5", "15")[it])
            }
    }
    if (rows.isEmpty()) {
        if (!mini) Small(if (kind == 4) "No signal readings recorded" else "Waiting for samples")
        return
    }
    val first = rows.first().time
    val duration = (rows.last().time - first).coerceAtLeast(1L)
    val max = rows.maxOf { maxOf(it.a, it.b ?: it.a) }
    val hi = if (kind == 4) ceil(max / 5) * 5 else maxOf(if (kind == 1) 0.001 else 1.0, max * 1.12)
    val lo = if (kind == 4) floor(rows.minOf { it.a } / 5) * 5 - 5 else 0.0
    var cursor by remember(rec.id, kind, range) { mutableStateOf<Float?>(null) }
    val selected =
        cursor?.let { x -> rows.minBy { abs(it.time - first - duration * x.toDouble()) } }
            ?: rows.last()
    val description =
        "${plots[kind]} · ${selected.a.f(places)} $unit" +
            (selected.b?.let { " · ${it.f(places)} $unit" } ?: "")
    if (!mini) {
        Text(
            if (kind == 4) "Signal  ${selected.a.f(0)} dBm"
            else "OUT1  ${selected.a.f(places)} $unit",
            color = a,
        )
        selected.b?.let { Text("OUT2  ${it.f(places)} $unit", color = b) }
        Line {
            Small(hi.f(places) + " $unit", Modifier.weight(1f))
            Small(date(selected.time, "HH:mm:ss"))
        }
    }
    val inspect =
        if (mini) Modifier
        else
            Modifier.pointerInput(Unit) {
                    detectTapGestures(
                        onTap = { cursor = it.x / size.width },
                        onDoubleTap = { cursor = null },
                    )
                }
                .pointerInput(Unit) {
                    detectHorizontalDragGestures { change, _ ->
                        cursor = (change.position.x / size.width).coerceIn(0f, 1f)
                    }
                }
    Canvas(
        full.height(if (mini) 42.dp else 148.dp).then(inspect).semantics {
            contentDescription = description
        }
    ) {
        fun x(p: Point) = size.width * ((p.time - first).toDouble() / duration).toFloat()
        fun y(value: Double) = size.height * ((hi - value) / (hi - lo)).toFloat()
        if (!mini)
            for (i in 0..4) {
                val height = size.height * i / 4
                drawLine(
                    grid,
                    Offset(0f, height),
                    Offset(size.width, height),
                    1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 10f)),
                )
            }
        for (i in 0..if (kind == 4) 0 else 1) {
            val color = if (i == 0) a else b
            fun value(p: Point) = if (i == 0) p.a else p.b!!
            val path = Path()
            rows.forEachIndexed { idx, p ->
                if (idx == 0 || p.time - rows[idx - 1].time > (if (kind == 4) 12000 else 5000))
                    path.moveTo(x(p), y(value(p)))
                else path.lineTo(x(p), y(value(p)))
            }
            drawPath(
                path,
                color,
                style =
                    androidx.compose.ui.graphics.drawscope.Stroke(
                        width = 2.dp.toPx(),
                        cap = StrokeCap.Round,
                    ),
            )
            if (!mini) drawCircle(color, 4.dp.toPx(), Offset(x(selected), y(value(selected))))
        }
        if (cursor != null)
            drawLine(grid, Offset(x(selected), 0f), Offset(x(selected), size.height))
    }
    if (!mini)
        Line {
            Small(lo.f(places) + " $unit", Modifier.weight(1f))
            if (cursor != null) TextButton({ cursor = null }) { Text("Latest") }
            else Small(date(first, "HH:mm:ss") + " – " + date(rows.last().time, "HH:mm:ss"))
        }
}
