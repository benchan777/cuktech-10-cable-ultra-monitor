package app.cuktech

import androidx.compose.runtime.saveable.rememberSaveable

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.*
import kotlin.math.*

@Composable
private fun outputInk() = if (LocalDark.current) Color(0xff38DCE6) else Color(0xff006270)

@Composable
private fun energyInk() = if (LocalDark.current) Color(0xffD5B4FF) else Color(0xff6735A2)

@Composable private fun inputInk() = if (LocalDark.current) Color(0xff81AFFF) else Color(0xff244EB0)

@Composable
private fun voltageInk() = if (LocalDark.current) Color(0xff76ED91) else Color(0xff00653B)

@Composable
private fun currentInk() = if (LocalDark.current) Color(0xffFF974A) else Color(0xff854900)

// Size numeric slots from scaled text units. Changing the sample never changes the slot.
@Composable
fun Reading(
    value: String,
    modifier: Modifier = Modifier,
    style: TextStyle = MaterialTheme.typography.bodySmall,
    color: Color = LocalContentColor.current,
    align: TextAlign = TextAlign.End,
) {
    BasicText(
        value,
        modifier,
        style = style.copy(color = color, fontFeatureSettings = "tnum", textAlign = align),
        maxLines = 1,
        softWrap = false,
        autoSize =
            TextAutoSize.StepBased(
                minFontSize = (style.fontSize.value * 0.72f).sp,
                maxFontSize = style.fontSize,
                stepSize = 0.5.sp,
            ),
    )
}

@Composable fun scaled(n: Int) = with(LocalDensity.current) { n.sp.toDp() }

@Composable
private fun InputElectrical(port: Port?, style: TextStyle) {
    val numeric =
        style.copy(
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurface,
            fontFeatureSettings = "tnum",
        )
    Row(
        full,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        listOf(port?.v?.f(2) to "V", port?.a?.f(2) to "A").forEachIndexed {
            index,
            (number, unit) ->
            val tint = if (index == 0) voltageInk() else currentInk()
            BasicText(
                buildAnnotatedString {
                    append(number ?: "—")
                    append(" ")
                    withStyle(
                        SpanStyle(
                            color = tint,
                            fontWeight = FontWeight.Medium,
                        )
                    ) {
                        append(unit)
                    }
                },
                Modifier.weight(1f),
                style =
                    numeric.copy(
                        color = tint,
                        textAlign = if (index == 0) TextAlign.Start else TextAlign.End,
                    ),
                maxLines = 1,
                softWrap = false,
                autoSize =
                    TextAutoSize.StepBased(
                        minFontSize = (style.fontSize.value * 0.72f).sp,
                        maxFontSize = style.fontSize,
                        stepSize = 0.5.sp,
                    ),
            )
        }
    }
}

@Composable
private fun Wattage(
    watts: Double?,
    style: TextStyle,
    color: Color = MaterialTheme.colorScheme.onSurface,
    unitColor: Color = color,
    modifier: Modifier = full,
) {
    val label = buildAnnotatedString {
        append(watts?.f() ?: "—")
        append(" ")
        withStyle(SpanStyle(color = unitColor, fontSize = 0.74.em)) { append("W") }
    }
    BasicText(
        label,
        modifier,
        style =
            style.copy(
                color = color,
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
                textAlign = TextAlign.Start,
            ),
        maxLines = 1,
        softWrap = false,
        autoSize =
            TextAutoSize.StepBased(
                minFontSize = (style.fontSize.value * 0.72f).sp,
                maxFontSize = style.fontSize,
                stepSize = 0.5.sp,
            ),
    )
}

@Composable
private fun Metric(
    label: String,
    watts: Double?,
    detailLabel: String,
    detail: @Composable () -> Unit,
    accent: Color = MaterialTheme.colorScheme.onSurface,
) {
    Small(label)
    Wattage(watts, MaterialTheme.typography.headlineMedium, accent)
    Spacer(Modifier.height(6.dp))
    Small(detailLabel)
    detail()
}

// Only mask live efficiency. Standby consumption still contributes to measured loss.
internal fun liveEfficiencyText(row: Row?, average: Pair<Double, Double>?): String =
    if (row != null && (row.one.w > 0 || row.two.w > 0) && average != null)
        average.first.f() + "%"
    else "—%"

internal fun liveLossText(average: Pair<Double, Double>?): String =
    (average?.second?.f(2) ?: "—") + " W"

@Composable
fun Dashboard(visible: Boolean = true) {
    val m = model()
    val r = m.radio
    val live = m.live
    if (!m.demo && !r.active) Connect()
    if (m.saveError)
        Text(
            "Storage error. Recording retained in memory. Free space and retry.",
            color = MaterialTheme.colorScheme.error,
        )
    if (!m.demo && !r.active) {
        if (r.running || live.rows.isEmpty()) return
        // Idle detection can leave a standby trace after the last recording closes.
        if (!live.hasOutput && m.pref("idleEnabled", true) && m.pref("idleDiscard", true)) return
        Small("Last session")
    }
    val last = live.rows.lastOrNull()
    val fresh = last?.takeIf { m.demo || r.active && tick() - it.tick < 15000 }
    val ratio = if (fresh == null) null else live.rolling(tick(), if (m.demo) 0 else r.ratioStart)
    val input = fresh?.input
    var reset by remember(live.id) { mutableStateOf(false) }
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        BoxWithConstraints(full.padding(horizontal = 16.dp, vertical = 14.dp)) {
            val outputMetric: @Composable () -> Unit = {
                Metric(
                    "Combined output",
                    fresh?.w,
                    "Combined session energy",
                    {
                        Reading(
                            live.total.f(3) + " Wh",
                            full,
                            MaterialTheme.typography.titleMedium,
                            energyInk(),
                            align = TextAlign.Start,
                        )
                    },
                    outputInk(),
                )
            }
            val inputMetric: @Composable () -> Unit = {
                Metric(
                    "Input",
                    input?.w,
                    "Voltage / Current",
                    { InputElectrical(input, MaterialTheme.typography.titleMedium) },
                    inputInk(),
                )
            }
            if (maxWidth < scaled(320)) {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    outputMetric()
                    HorizontalDivider()
                    inputMetric()
                }
            } else {
                Row(
                    full.height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) { outputMetric() }
                    VerticalDivider()
                    Column(Modifier.weight(1.05f)) { inputMetric() }
                }
            }
        }
    }
    BoxWithConstraints {
        if (
            maxWidth >= scaled(320) &&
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
    if (live.rows.isNotEmpty()) {
        Surface(shape = RoundedCornerShape(24.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(full.padding(horizontal = 14.dp, vertical = 8.dp)) {
                Chart(live, visible=visible, onReset = { reset = true })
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
    Group("Combined session energy", preference = "Session energy") {
        if (r.active || m.demo) {
            EnergyBlock("Live · 5 s average") {
                Line {
                    Column(Modifier.weight(1f)) {
                        Small("Efficiency")
                        Title(liveEfficiencyText(fresh, ratio))
                    }
                    Column(Modifier.weight(1f)) {
                        Small("Power loss")
                        Title(liveLossText(ratio))
                    }
                }
            }
        }
        Stats(live, showOutputs = false)
    }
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
        modifier
            .clip(RoundedCornerShape(22.dp))
            .then(
                if (id != null) Modifier.clickable(onClickLabel = "Rename device") { edit = true }
                else Modifier
            ),
        shape = RoundedCornerShape(22.dp),
        color = c.copy(alpha = .09f).compositeOver(MaterialTheme.colorScheme.surfaceContainer),
    ) {
        Column(Modifier.padding(13.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Row(full, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "OUT${index+1}",
                    color = c,
                    style = MaterialTheme.typography.labelLarge,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.weight(1f))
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
                        Reading(
                            "$level%",
                            Modifier.width(scaled(36)),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
            }
            val electrical = MaterialTheme.typography.labelLarge
            val slot = scaled(49)
            Row(full, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Wattage(p?.w, MaterialTheme.typography.headlineSmall, unitColor = c,
                    modifier = Modifier.weight(1f).alignByBaseline())
                Reading("${p?.v?.f() ?: "—"} V", Modifier.width(slot).alignByBaseline(),
                    electrical, voltageInk())
            }
            Row(full, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Reading(wh.f(3) + " Wh", Modifier.weight(1f).alignByBaseline(),
                    MaterialTheme.typography.titleMedium, c, TextAlign.Start)
                Reading("${p?.a?.f(2) ?: "—"} A", Modifier.width(slot).alignByBaseline(),
                    electrical, currentInk())
            }
            Row(full.heightIn(min = 24.dp), verticalAlignment = Alignment.CenterVertically) {
                if (id != null)
                    Reading(
                        m.alias(id),
                        Modifier.weight(1f),
                        MaterialTheme.typography.bodyMedium,
                        align = TextAlign.Start,
                    )
                else
                    Text(
                        if (p == null) "—"
                        else if (s.attached == false || p.w == 0.0) "No device" else "Unidentified",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                if (id != null) Icon(Icons.Default.Edit, "Rename", Modifier.size(16.dp))
            }
        }
    }
    if (edit && id != null) DeviceNameDialog(id) { edit = false }
}

@Composable
internal fun DeviceNameDialog(id: String, close: () -> Unit) {
    val m = model()
    val original = rememberSaveable(id) { m.alias(id) }
    var text by rememberSaveable(id) { mutableStateOf(original) }
    val hasAlias = m.text("alias.$id").isNotBlank()
    val draft = text.trim()
    val canSave = draft != original && if (draft.isEmpty()) hasAlias else draft != m.alias(id)
    AlertDialog(
        onDismissRequest = close,
        title = { Title("Name device · $id") },
        text = {
            Column {
                OutlinedTextField(text, { if (it.length <= 40) text = it }, singleLine = true,
                    label = { Text("Device name") })
                Small("Applies to both outputs and all recordings with this USB product ID. Synology sync shares changes and resets. Individual recording names are kept.")
                if (hasAlias) {
                    TextButton({ m.nameProduct(id, ""); close() }) { Text("Reset device name") }
                }
            }
        },
        confirmButton = {
            TextButton({ m.nameProduct(id, draft); close() }, enabled = canSave) {
                Text(if (text.isBlank()) "Reset" else "Save")
            }
        },
        dismissButton = { TextButton(close) { Text("Cancel") } },
    )
}

@Composable
private fun ChargingCell(key: Int?, width: Dp) {
    val radio = model().radio
    Box(Modifier.width(width).heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        if (key == null) {
            Text("—", Modifier.clearAndSetSemantics { contentDescription = "OUT1 SCP unavailable" })
            return@Box
        }
        val label = settings.getValue(key)
        val value = radio.values[key]
        if (value != null) {
            Switch(
                checked = value == 1,
                onCheckedChange = { radio.change(key, if (it) 1 else 0) },
                enabled = !radio.busy,
                modifier = Modifier.semantics { contentDescription = label },
            )
        } else {
            // Only a fresh cable reading can enable writes.
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                radio.cached(key)?.let { Small("Last · $it") }
                TextButton(
                    onClick = { radio.refresh(key) },
                    enabled = !radio.busy,
                    modifier = Modifier.semantics { contentDescription = "Read $label" },
                    contentPadding = PaddingValues(horizontal = 4.dp),
                ) { Text("Read") }
            }
        }
    }
}

@Composable
private fun ChargingModes() {
    BoxWithConstraints(full) {
        val cell = (maxWidth * 0.26f).coerceIn(64.dp, 108.dp)
        Column {
            Row(full, verticalAlignment = Alignment.CenterVertically) {
                Text("Charging mode", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                repeat(2) { port ->
                    Reading("OUT${port + 1}", Modifier.width(cell), MaterialTheme.typography.titleSmall,
                        ink(port), TextAlign.Center)
                }
            }
            @Composable
            fun mode(label: String, first: Int?, second: Int) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                Row(full, verticalAlignment = Alignment.CenterVertically) {
                    Text(label, Modifier.weight(1f).padding(vertical = 6.dp))
                    ChargingCell(first, cell)
                    ChargingCell(second, cell)
                }
            }
            mode("Safe charging", 306, 406)
            mode("UFCS", 307, 407)
            mode("SCP", null, 408)
        }
    }
}

@Composable
private fun RotationMenu(interval: Int, enabled: Boolean, change: (Int) -> Unit) {
    Text(if(interval==0) "Rotation interval · Off" else "Rotation interval")
    SingleChoiceSegmentedButtonRow(full) {
        listOf(2,5,8,10).forEachIndexed { i,seconds ->
            SegmentedButton(selected=interval==seconds,enabled=enabled,
                onClick={ if(interval!=seconds) change(seconds) },
                shape=SegmentedButtonDefaults.itemShape(i,4),icon={}) {
                Text("${seconds}s",maxLines=1)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrightnessSlider(value: Float, enabled: Boolean, change: (Float) -> Unit) {
    val sun = androidx.compose.ui.res.painterResource(R.drawable.brightness_sun)
    val scheme = MaterialTheme.colorScheme
    val interaction = remember { androidx.compose.foundation.interaction.MutableInteractionSource() }
    // Keep horizontal drags on the slider from switching Monitor tabs.
    Row(
        full.pointerInput(Unit) { detectHorizontalDragGestures { _, _ -> } },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(sun, null, Modifier.size(18.dp), scheme.onSurfaceVariant.copy(alpha = 0.65f))
        Slider(
            value = value,
            onValueChange = change,
            modifier = Modifier.weight(1f).heightIn(min = 48.dp).semantics {
                contentDescription = "Cable brightness"
                stateDescription = "${value.roundToInt()}%"
            },
            valueRange = 10f..100f,
            enabled = enabled,
            interactionSource = interaction,
            thumb = {
                SliderDefaults.Thumb(
                    interactionSource = interaction,
                    enabled = enabled,
                    thumbSize = DpSize(5.dp, 24.dp),
                )
            },
            track = {
                SliderDefaults.Track(
                    sliderState = it,
                    modifier = Modifier.height(8.dp),
                    enabled = enabled,
                    colors = SliderDefaults.colors(inactiveTrackColor = scheme.outlineVariant),
                    drawStopIndicator = null,
                    thumbTrackGapSize = 4.dp,
                    trackInsideCornerSize = 4.dp,
                )
            },
        )
        Icon(sun, null, Modifier.size(22.dp), scheme.onSurface)
    }
}

@Composable
fun Controls() {
    val m = model()
    val r = m.radio
    val inline = with(LocalDensity.current) {
        androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width.toDp() >= 402.dp && fontScale <= 1.1f
    }
    val count = "${settings.keys.count { r.values[it]!=null }} settings available"
    Group("Cable settings", headerAction = {
        if(inline && !m.demo) Small(count)
        if (!m.demo) IconButton({ r.loadSettings() }, Modifier.padding(end = 12.dp), enabled = !r.busy) {
            Icon(Icons.Default.Refresh, "Refresh cable settings", Modifier.size(20.dp),
                tint = if (r.busy) LocalContentColor.current else MaterialTheme.colorScheme.primary)
        }
    }) {
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if(m.demo) Small("Simulated controls")
            else {
                if(!inline) Small(count)
                if(r.note.isNotBlank() && r.note!="Available") Small(r.note)
            }
            Small("Changing charging modes can briefly interrupt power.")
        }
        ChargingModes()
        Column(full.clip(MaterialTheme.shapes.large).background(MaterialTheme.colorScheme.surfaceContainerHigh).padding(12.dp),
            verticalArrangement=Arrangement.spacedBy(6.dp)) {
        for (k in listOf(201, 202, 203, 213, 214)) {
            if (k == 214 && r.values[213] != 1 || k == 203 && r.values[213] == 1) continue
            val v = r.values[k]
            if (k in 213..214 && v == null) continue
            val label = settings.getValue(k)
            val enabled = !r.busy
            when {
                v == null -> {
                    Line {
                        Text(label, Modifier.weight(1f))
                        Small(r.cached(k)?.let { "Last · $it" } ?: "—")
                        TextButton({ r.refresh(k) }, enabled = enabled) { Text("Read") }
                    }
                    // Match the second row of the brightness control.
                    if (k == 202) Spacer(Modifier.height(48.dp))
                }
                k == 202 -> {
                    var draft by remember(v) { mutableFloatStateOf(v.toFloat()) }
                    Line {
                        Text(buildAnnotatedString {
                            append("Brightness  ")
                            withStyle(SpanStyle(color = MaterialTheme.colorScheme.primary,
                                fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")) {
                                append("${draft.roundToInt()}%")
                            }
                        }, Modifier.weight(1f))
                        FilledTonalButton(
                            { r.change(k, draft.roundToInt()) },
                            enabled = enabled && draft.roundToInt() != v,
                        ) {
                            Text("Apply")
                        }
                    }
                    BrightnessSlider(draft, enabled) { draft = it }
                }
                k == 201 -> Row(full, verticalAlignment = Alignment.CenterVertically) {
                    Icon(androidx.compose.ui.res.painterResource(R.drawable.cable_screen), null,
                        tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(8.dp))
                    Toggle(label, v == 1, enabled) { r.change(k, if (it) 1 else 0) }
                }
                k == 203 -> RotationMenu(v, enabled) { r.change(k, it) }
                k == 214 -> {
                    Text(label)
                    Choose(listOf("Main", "OUT1 + OUT2"), v) { if (enabled) r.change(k, it) }
                }
                else -> Toggle(label, v == 1, enabled) { r.change(k, if (it) 1 else 0) }
            }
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
private fun EnergyBlock(label: String?, content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = full,
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (label != null) Text(
                label,
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
            content()
        }
    }
}

@Composable
fun Stats(rec: Recording, showOutputs: Boolean = true) {
    val m = model()
    var expanded by remember(rec.id) { mutableStateOf(!showOutputs && m.pref("monitorSampling")) }
    fun setSampling(open: Boolean) {
        expanded = open
        if (!showOutputs) m.set("monitorSampling", open)
    }
    val host = LocalHost.current
    val paired = rec.pairedTime > 0
    EnergyBlock(if (rec.demo) "Demo session · both outputs" else "Session totals · both outputs") {
        Line {
            Column(Modifier.weight(1f)) {
                Small("Session input")
                Title(if (paired) rec.input.f(3) + " Wh" else "— Wh")
            }
            Column(Modifier.weight(1f)) {
                Small("Conversion loss")
                Title(if (paired) (rec.input - rec.paired).f(3) + " Wh" else "— Wh")
            }
        }
        Line {
            Column(Modifier.weight(1f)) {
                Small("Efficiency")
                Title(sessionEfficiency(rec.input, rec.paired)?.let { it.f() + "%" } ?: "—%")
            }
            Column(Modifier.weight(1f).heightIn(min = 48.dp)
                .clickable(enabled = rec.samples > 1, onClickLabel = "Open sampling details") { setSampling(true) }) {
                Small("Coverage")
                Title(rec.coverage.f() + "%")
            }
        }

        HorizontalDivider()
        StatLine("Energy estimated during gaps", rec.estimated.f(3) + " Wh")
        Small(
            "Output totals already include estimates for gaps over 2 seconds and up to 5 seconds."
        )
        if (rec.input < rec.paired)
            Small("Output exceeds measured input. Check the timing of the readings.")
    }
    if (showOutputs)
        EnergyBlock("Energy by output") {
            Line {
                listOf(rec.wh1, rec.wh2).forEachIndexed { index, wh ->
                    Column(Modifier.weight(1f)) {
                        Small("OUT${index+1}")
                        Reading(
                            wh.f(3) + " Wh",
                            full,
                            MaterialTheme.typography.titleMedium,
                            ink(index),
                            TextAlign.Start,
                        )
                    }
                }
            }
        }
    if (rec.samples > 1) {

        Column(full.animateContentSize()) {
            Row(full.heightIn(min=48.dp).clickable { setSampling(!expanded) },verticalAlignment=Alignment.CenterVertically) {
                Title("Sampling",Modifier.weight(1f))
                Icon(if(expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,if(expanded) "Collapse sampling" else "Expand sampling")
            }
            if (expanded) EnergyBlock(null) {
                Line {
                    SampleMetric("Samples", rec.samples.toString(), outputInk(), Modifier.weight(1f))
                    SampleMetric("Duration", recordingDuration(rec.seconds), inputInk(), Modifier.weight(1f))
                }
                Line {
                    SampleMetric("Paired time", recordingDuration(rec.pairedTime), inputInk(), Modifier.weight(1f))
                    SampleMetric(
                        "Average interval",
                        if (rec.intervals > 0) (rec.seconds / rec.intervals).f(3) + " s" else "— s",
                        inputInk(), Modifier.weight(1f),
                    )
                }
                SampleMetric(
                    "Min / max interval",
                    if (rec.intervals > 0) rec.min.f(3) + " / " + rec.max.f(3) + " s" else "— s",
                    inputInk(), full,
                )
                HorizontalDivider()
                Line {
                    SampleMetric("Estimated intervals", "${rec.gaps} · ${(rec.seconds - rec.covered - rec.excluded).coerceAtLeast(0.0).f()} s", energyInk(), Modifier.weight(1f))
                    SampleMetric("Excluded intervals", "${rec.skipped} · ${rec.excluded.f()} s",
                        currentInk(), Modifier.weight(1f).clickable(enabled = rec.skipped > 0,
                            onClickLabel = "Review excluded intervals") { host.reviewGaps(rec) })
                }
                if (rec.skipped > 0) TextButton({ host.reviewGaps(rec) }) { Text("Review excluded intervals") }
                Small("Coverage counts intervals up to 2 s. Intervals over 2 s through 5 s are estimated. Longer gaps and marked interruptions are excluded.")
            }
        }
    }
}

@Composable
private fun SampleMetric(label: String, value: String, tint: Color, modifier: Modifier) {
    Column(modifier.semantics(mergeDescendants = true) {}) {
        Small(label)
        Text(value, style = MaterialTheme.typography.titleMedium.copy(fontFeatureSettings = "tnum"),
            fontWeight = FontWeight.SemiBold, color = tint)
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Line {
        Small(label, Modifier.weight(1f))
        Reading(value, Modifier.weight(1f), color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

internal data class Point(
    val time: Long,
    val a: Double,
    val b: Double?,
    val interrupted: Boolean = false,
    val reading: Row? = null,
)

internal fun List<Point>.gapAt(target: Double, prefix: Int): GapDetail? {
    val right = -binarySearch { it.time.toDouble().compareTo(target) } - 1
    // Summarized history can skip ordinary samples. Never classify those as gaps.
    if (right !in (prefix + 1)..lastIndex) return null
    val a = this[right - 1].reading ?: return null
    val b = this[right].reading ?: return null
    val dt = b.tick - a.tick
    if (dt <= 0 || (!b.interrupted && dt <= 2000)) return null
    val wh = if (b.interrupted || dt > 5000) null else (a.w + b.w) * dt / 7200000.0
    return GapDetail(a.time, b.time, dt, wh)
}

internal fun List<Point>.closest(target: Double): Point? {
    if (isEmpty()) return null
    var low = 0
    var high = size
    while (low < high) {
        val mid = (low + high) ushr 1
        if (this[mid].time < target) low = mid + 1 else high = mid
    }
    if (low == 0) return first()
    if (low == size || target - this[low - 1].time <= this[low].time - target) return this[low - 1]
    return this[low]
}

// Keep first, last and both traces' extrema within each pixel and each continuous run.
// Mark breaks before thinning so sparse retained points never create artificial gaps.
internal fun plotPoints(rows: List<Point>, start: Long, duration: Long, width: Int,
                        prefix: Int, maxInterval: Long): List<Point> {
    val output = ArrayList<Point>()
    val indices = IntArray(6)
    fun breaks(i: Int) = rows[i].interrupted ||
        (i > prefix && rows[i].time - rows[i-1].time > maxInterval)
    fun pixel(i: Int) = ((rows[i].time-start).toDouble() * width / duration).toInt()
    var i = 0
    while (i < rows.size) {
        val bin = pixel(i)
        indices.fill(i)
        var end = i + 1
        while (end < rows.size && pixel(end) == bin && !breaks(end)) {
            val p = rows[end]
            if (p.a < rows[indices[1]].a) indices[1] = end
            if (p.a > rows[indices[2]].a) indices[2] = end
            if (p.b != null) {
                if (p.b < rows[indices[3]].b!!) indices[3] = end
                if (p.b > rows[indices[4]].b!!) indices[4] = end
            }
            end++
        }
        indices[5] = end - 1
        indices.sort()
        var previous = -1
        for (j in indices) {
            if (previous == j) continue
            previous = j
            val row = rows[j]
            output.add(if (j == i && breaks(i)) row.copy(interrupted = true) else row)
        }
        i = end
    }
    return output
}

private class TracePaths {
    val path = Path()
    val area = Path()
    val dots = mutableListOf<Offset>()
}

private class ChartFrame(
    val rows: List<Point>,
    val beginning: Long,
    val start: Long,
    val last: Long?,
    val prefix: Int,
)

internal fun historyRanges(durationMs: Long) =
    listOf(1, 5, 15).filter { it * 60000L < durationMs } + 0

internal fun sessionEfficiency(inputWh: Double, outputWh: Double): Double? =
    if (inputWh >= 0.0005) 100 * outputWh / inputWh else null

internal fun chartCeiling(kind: Int, peak: Double, waiting: Boolean): Double {
    if (kind == 4) return ceil(peak / 5) * 5
    val minimum = when {
        kind == 0 && waiting -> 5.0
        kind == 1 -> 0.001
        else -> 1.0
    }
    val target = maxOf(minimum, peak * 1.12)
    val decade = 10.0.pow(floor(log10(target)))
    return decade * when (target / decade) {
        in 0.0..1.0 -> 1.0
        in 1.0..1.5 -> 1.5
        in 1.5..2.0 -> 2.0
        in 2.0..2.5 -> 2.5
        in 2.5..3.0 -> 3.0
        in 3.0..4.0 -> 4.0
        in 4.0..5.0 -> 5.0
        in 5.0..6.0 -> 6.0
        in 6.0..8.0 -> 8.0
        else -> 10.0
    }
}

// Average the visible power trace using the recorder's integration and gap rules.
internal fun averagePower(rows: List<Point>): Pair<Double, Double>? {
    var elapsed = 0L
    var one = 0.0
    var two = 0.0
    for (i in 1 until rows.size) {
        val left = rows[i - 1]
        val right = rows[i]
        val dt = right.time - left.time
        if (right.interrupted || dt !in 1L..5000L) continue
        elapsed += dt
        one += (left.a + right.a) * dt / 2
        two += (requireNotNull(left.b) + requireNotNull(right.b)) * dt / 2
    }
    return if (elapsed > 0) one / elapsed to two / elapsed else null
}

private val plots = listOf("Power", "Accumulated energy", "Voltage", "Current", "Bluetooth signal")

private const val GRAPH_EXPANDED = "liveGraphExpanded"

// Measure the actual controls so changing font size or graph type never clips a preset.
@Composable
private fun LiveGraphHeader(
    selector: @Composable () -> Unit,
    presets: @Composable () -> Unit,
    collapse: @Composable () -> Unit,
) {
    Layout(content = { selector(); presets(); collapse() }, modifier = full) { children, constraints ->
        val loose = constraints.copy(minWidth = 0, minHeight = 0)
        val (type, ranges, arrow) = children.map { it.measure(loose) }
        val width = constraints.maxWidth
        val space = width - type.width - ranges.width - arrow.width
        val inline = space >= 8.dp.roundToPx()
        val rowHeight = maxOf(type.height, arrow.height, if (inline) ranges.height else 0)
        layout(width, rowHeight + if (inline) 0 else ranges.height) {
            type.placeRelative(0, (rowHeight - type.height) / 2)
            arrow.placeRelative(width - arrow.width, (rowHeight - arrow.height) / 2)
            if (inline) ranges.placeRelative(type.width + space / 2, (rowHeight - ranges.height) / 2)
            else ranges.placeRelative(0, rowHeight)
        }
    }
}

@Composable
private fun RecordingBadge(rec: Recording) {
    val m = model()
    val fresh = m.radio.active && rec.rows.lastOrNull()?.let { tick() - it.tick < 15000 } == true
    val label =
        when {
            m.demo -> "Demo"
            fresh && m.resumeAddress == null -> m.activityLabel
            m.radio.running -> "Waiting"
            else -> "Stopped"
        }
    val tint =
        if (label == "Recording") (if(LocalDark.current) Color(0xff51e6ad) else Color(0xff197344)) else if (label.startsWith("Waiting")) MaterialTheme.colorScheme.onSurface
        else MaterialTheme.colorScheme.onSurfaceVariant
    val t = rec.seconds.toLong().coerceAtLeast(0)
    val elapsed = remember(t) { recordingDuration(rec.seconds) }
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(7.dp).background(tint, CircleShape))
        Text(
            if (!m.demo && !m.recordingActive) label else "$label  $elapsed",
            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
            color = tint,
        )
    }
}

@Composable
private fun SeriesKey(tint: Color, label: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(8.dp).background(tint, CircleShape))
        Text(label, style = MaterialTheme.typography.labelMedium)
    }
}

// A wall-clock correction can invalidate ordering even when elapsed time increases.
internal inline fun <T> List<T>.windowPoints(start: Long, ordered: Boolean,
    time: (T) -> Long, transform: (T) -> Point): List<Point> {
    var lo = 0
    var hi = size
    if (ordered) while (lo < hi) {
        val mid = (lo + hi) ushr 1
        if (time(this[mid]) < start) lo = mid + 1 else hi = mid
    }
    val result = ArrayList<Point>(if (ordered) size - lo else 0)
    for (i in lo until size) if (ordered || time(this[i]) >= start) result.add(transform(this[i]))
    return result
}

@Composable
fun Chart(rec: Recording, history: Boolean = false, visible: Boolean = true, onReset: (() -> Unit)? = null) {
    val m = model()
    val kind = plots.indexOf(m.text("chart")).coerceAtLeast(0)
    val unit = listOf("W", "Wh", "V", "A", "dBm")[kind]
    val places = if (kind == 1) 3 else if (kind == 4) 0 else 2
    var menu by remember { mutableStateOf(false) }
    var historyMinutes by remember(rec.id) { mutableIntStateOf(0) }
    val range = if (history) historyMinutes else m.text("window", "1").toInt()
    var span by remember(rec.id, range) {
        val stored = if (history) null else m.text("monitorSpan").toDoubleOrNull()
        mutableDoubleStateOf(stored?.takeIf { it == 0.0 || it in 10.0..3600.0 } ?: (range * 60.0))
    }
    if (!history && !m.pref(GRAPH_EXPANDED, true)) {
        Row(
            full.heightIn(min = 48.dp).clickable { m.set(GRAPH_EXPANDED, true) },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.SpaceBetween) {
                Title("Live graph")
                RecordingBadge(rec)
            }
            Icon(
                Icons.Default.KeyboardArrowDown,
                "Expand live graph",
                Modifier.padding(horizontal = 10.dp),
            )
        }
        return
    }
    val all = span == 0.0
    val seconds = span.roundToInt()
    val scale =
        if (all) "All" else if (seconds % 60 == 0) "${seconds/60} min"
        else if (seconds < 60) "$seconds s" else "${seconds/60}m ${seconds%60}s"
    // Only retain the plotted window. Incoming samples still update the recorder and dashboard.
    var held by remember(rec.id, kind, range, history, visible) { mutableStateOf<ChartFrame?>(null) }
    val frame = held ?: run {
        val (powerRows, signalRows) =
            remember(rec, history, all, rec.samples, rec.signals.lastOrNull()) {
                if (history) rec.historySeries() else if (all) rec.allRows() to rec.allSignals() else rec.rows to rec.signals
            }
        val beginning =
            listOfNotNull(powerRows.firstOrNull()?.time, signalRows.firstOrNull()?.time).minOrNull()
                ?: 0L
        val last =
            if (history || all)
                listOfNotNull(powerRows.lastOrNull()?.time, signalRows.lastOrNull()?.time).maxOrNull()
            else if (kind == 4) signalRows.lastOrNull()?.time else powerRows.lastOrNull()?.time
        val start = if (all) beginning else (last ?: 0L) - seconds * 1000L
        // Cursor motion and unrelated UI updates can reuse the same time window.
        val prefix = if (!history && all) (if (kind == 4) signalRows.size - rec.signals.size else powerRows.size - rec.rows.size) else 0
        val rows =
            remember(rec, kind, start, last, rec.samples, signalRows.size, all) {
                if (kind == 4)
                    signalRows.windowPoints(start, !history && !all && rec.orderedSignal, { it.time }) {
                        Point(it.time, it.dbm.toDouble(), null, it.interrupted)
                    }
                else
                    powerRows.windowPoints(start, !history && !all && rec.orderedPower, { it.time }) {
                            when (kind) {
                                1 -> Point(it.time, it.wh1, it.wh2, it.interrupted, it)
                                2 -> Point(it.time, it.one.v, it.two.v, it.interrupted, it)
                                3 -> Point(it.time, it.one.a, it.two.a, it.interrupted, it)
                                else -> Point(it.time, it.one.w, it.two.w, it.interrupted, it)
                            }
                        }
            }
        ChartFrame(rows, beginning, start, last, prefix)
    }
    val rows = frame.rows
    val beginning = frame.beginning
    val start = frame.start
    val last = frame.last
    val prefix = frame.prefix
    val options = if (history) historyRanges((last ?: beginning) - beginning) else listOf(1, 5, 15, 0)
    val zoomBase by rememberUpdatedState(maxOf(10.0, ((last ?: beginning)-beginning)/1000.0))
    val a = ink(0)
    val b = ink(1)
    var cursor by remember(rec.id, kind, range, history, visible) { mutableStateOf<Float?>(null) }
    // Gesture handlers outlive individual frames. Capture the latest display on first inspection.
    val display by rememberUpdatedState(frame)
    fun inspectAt(position: Float?) {
        if (position == null) held = null
        else if (!history && held == null) held = display
        cursor = position?.coerceIn(0f, 1f)
    }
    val first = if (last != null) start else 0L
    val duration = ((last ?: first) - first).coerceAtLeast(1L)
    // Wall-clock corrections can reverse live timestamps. Keep exact inspection there too.
    val ordered = remember(rows) { (1 until rows.size).all { rows[it - 1].time <= rows[it].time } }
    val gap = if (ordered && kind != 4) cursor?.let { rows.gapAt(first + duration * it.toDouble(), prefix) } else null
    val selected =
        cursor?.let { x ->
            val target = first + duration * x.toDouble()
            if (ordered) rows.closest(target) else rows.minByOrNull { abs(it.time - target) }
        }
            ?: rows.lastOrNull()
    val average = if (history && kind == 0) remember(rows) { averagePower(rows) } else null
    val showingAverage = cursor == null && average != null
    val legendA = if (showingAverage) average!!.first else selected?.a
    val legendB = if (showingAverage) average!!.second else selected?.b
    val grid = MaterialTheme.colorScheme.outlineVariant
    run {
        val narrow = LocalDensity.current.fontScale > 1.15f
        val selector: @Composable () -> Unit = {
            Box {
                TextButton({ menu = true }, contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text(
                        when (kind) {
                            1 -> "Energy"
                            4 -> "Signal"
                            else -> plots[kind]
                        },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Icon(Icons.Default.ArrowDropDown, "Graph type")
                }
                DropdownMenu(menu, { menu = false }) {
                    plots.forEachIndexed { index, s ->
                        DropdownMenuItem(
                            text = { Text(s) },
                            leadingIcon = {
                                val icon = when (index) {
                                    0 -> R.drawable.bolt
                                    1 -> R.drawable.metric_energy
                                    2 -> R.drawable.metric_voltage
                                    3 -> R.drawable.metric_current
                                    else -> R.drawable.settings_bluetooth
                                }
                                Icon(androidx.compose.ui.res.painterResource(icon), null)
                            },
                            trailingIcon = { if (index == kind) Icon(Icons.Default.Check, "Selected") },
                            onClick = {
                                m.set("chart", s)
                                menu = false
                            },
                        )
                    }
                }
            }
        }
        val presets: @Composable () -> Unit = {
            Row(
                Modifier.widthIn(min = 162.dp).heightIn(min = 48.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.border(1.dp, MaterialTheme.colorScheme.outline, CircleShape)
                        .padding(2.dp)
                ) {
                    options.forEach { minutes ->
                        val picked = seconds == minutes * 60
                        Box(
                            Modifier.widthIn(min = if (history) 52.dp else 48.dp)
                                .heightIn(min = 36.dp)
                                .clip(CircleShape)
                                .background(
                                    if (picked) MaterialTheme.colorScheme.primary
                                    else Color.Transparent
                                )
                                .clickable {
                                    span = minutes * 60.0
                                    inspectAt(null)
                                    if (history) historyMinutes = minutes
                                    else {
                                        m.set("monitorSpan",span.toString())
                                        m.set("window", minutes.toString())
                                    }
                                }
                                .semantics {
                                    this.selected = picked
                                    contentDescription =
                                        if (minutes == 0) "All" else "$minutes minutes"
                                }
                                .padding(horizontal = 6.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                if (minutes == 0) "All" else "${minutes}m",
                                style = MaterialTheme.typography.labelLarge,
                                color =
                                    if (picked) MaterialTheme.colorScheme.onPrimary
                                    else MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                }
            }
        }
        if (!history) {
            LiveGraphHeader(selector, presets) {
                IconButton({ m.set(GRAPH_EXPANDED, false) }) {
                    Icon(Icons.Default.KeyboardArrowUp, "Collapse live graph")
                }
            }
        } else LiveGraphHeader(selector, presets) { Spacer(Modifier.size(0.dp)) }
        Row(full, verticalAlignment = Alignment.CenterVertically) {
            if (!history) {
                FlowRow(
                    Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (selected == null)
                        Small(
                            if (kind == 4) "No signal readings recorded" else "Waiting for samples"
                        )
                    else if (kind == 4) SeriesKey(a, "Signal")
                    else {
                        SeriesKey(a, "OUT1")
                        SeriesKey(b, "OUT2")
                    }
                    RecordingBadge(rec)
                }
            } else if (gap != null) {
                Small(gap.label)
            } else if (selected != null) {
                BoxWithConstraints(Modifier.weight(1f)) {
                    val stacked = narrow || showingAverage && maxWidth < 296.dp || maxWidth < 253.dp || kind == 1 && maxWidth < 293.dp
                    val labels: @Composable (Modifier) -> Unit = { slot ->
                        Legend(
                            a,
                            if (kind == 4) "Signal" else if (showingAverage) "OUT1 avg" else "OUT1",
                            legendA!!.f(places) + " $unit",
                            slot,
                        )
                        legendB?.let { Legend(b, if (showingAverage) "OUT2 avg" else "OUT2", it.f(places) + " $unit", slot) }
                    }
                    if (stacked) Column { labels(full) }
                    else
                        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                            labels(Modifier.weight(1f))
                        }
                }
            } else
                Small(
                    if (kind == 4) "No signal readings recorded" else "Waiting for samples",
                    Modifier.weight(1f),
                )
            if (!history && m.segment.rows.isNotEmpty() && (m.radio.running || m.demo)) {
                val host = LocalHost.current
                IconButton({
                    val recording = m.segment
                    if (recording.rows.isNotEmpty()) {
                        val title = m.graphTitle(recording)
                        host.viewSession(java.io.File(m.files, recording.id + ".bin"), title, recording)
                    }
                }) { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Open recording graph") }
            }
            if (onReset != null)
                IconButton(
                    onClick = onReset,
                    enabled =
                        (m.radio.active || m.demo) &&
                            (rec.rows.isNotEmpty() || rec.signals.isNotEmpty()),
                ) {
                    Icon(Icons.Default.Refresh,"Reset session", tint=LocalContentColor.current)
                }
        }
    }
    val screenHeight = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
    val height = if (history) 126.dp else (100 + (screenHeight - 700) / 4).coerceIn(100,220).dp
    val footerHeight = maxOf(52.dp, scaled(36))
    if (selected == null) {
        if (history)
            Small(
                if (kind == 4) "No Bluetooth signal samples in this range"
                else "No measurements in this range"
            )
        else Spacer(full.height(height + 20.dp + footerHeight))
        return
    }
    val max = remember(rows) { rows.maxOf { maxOf(it.a, it.b ?: it.a) } }
    val neutral = MaterialTheme.colorScheme.onSurfaceVariant
    val idle = kind != 4 && max == 0.0
    val hi = chartCeiling(kind, max, !history && !m.demo && !m.recordingActive)
    val lo = if (kind == 4) floor(remember(rows) { rows.minOf { it.a } } / 5) * 5 - 5 else 0.0
    val description = if (gap != null) gap.label + " · " + gap.impact else
        "${plots[kind]} · " + (if (showingAverage) "Average " else "") + "${legendA!!.f(places)} $unit" +
            (legendB?.let { " · ${it.f(places)} $unit" } ?: "")
    val inspect =
        Modifier.pointerInput(rec.id, history, range, kind) {
                if (!history)
                    awaitEachGesture {
                        awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                        var pinching = false
                        do {
                            val event = awaitPointerEvent(PointerEventPass.Initial)
                            if (event.changes.count { it.pressed } >= 2) {
                                pinching = true
                                inspectAt(null)
                                val zoom = event.calculateZoom()
                                if (zoom.isFinite() && zoom > 0)
                                    span = ((if (span == 0.0) zoomBase else span) / zoom).coerceIn(10.0, 3600.0)
                            }
                            if (pinching) event.changes.forEach { it.consume() }
                        } while (event.changes.any { it.pressed })
                        if (pinching && !history) m.set("monitorSpan",span.toString())
                    }
            }
            .pointerInput(rec.id, history, range, kind) {
                detectTapGestures(
                    onTap = { inspectAt(it.x / size.width) },
                    onDoubleTap = { inspectAt(null) },
                )
            }
            .pointerInput(rec.id, history, range, kind) {
                detectHorizontalDragGestures { change, _ ->
                    inspectAt(change.position.x / size.width)
                }
            }
    Row(full, verticalAlignment = Alignment.CenterVertically) {
        Column(
            Modifier.width(scaled(if (kind == 1) 90 else 68))
                .height(height + 16.dp)
                .padding(end = 9.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            val mid = (hi + lo) / 2
            val digits = when {
                kind == 1 -> if (abs(mid * 1000 - round(mid * 1000)) > 1e-6) 5 else 3
                mid == round(mid) -> 0
                mid * 10 == round(mid * 10) -> 1
                else -> 2
            }
            for (v in listOf(hi, (hi + lo) / 2, lo)) Reading(
                v.f(digits) + " $unit",
                full,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        // Rebuild geometry only for a different viewport, scale, sample set or canvas size.
        val geometry = remember(rows, first, duration, prefix, kind, hi, lo) {
            mutableMapOf<androidx.compose.ui.geometry.Size, List<TracePaths>>()
        }
        Box(Modifier.weight(1f).height(height).then(inspect)) {
            Canvas(
                Modifier.fillMaxSize().semantics {
                    contentDescription = description
                    if (!history) stateDescription = scale
                }
            ) {
                fun x(p: Point) = size.width * ((p.time - first).toDouble() / duration).toFloat()
                fun y(value: Double) = size.height * ((hi - value) / (hi - lo)).toFloat()

                for (i in 0..2) {
                    val height = size.height * i / 2
                    drawLine(
                        grid,
                        Offset(0f, height),
                        Offset(size.width, height),
                        1.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(7f, 10f)),
                    )
                }
                val traces = geometry.getOrPut(size) {
                    geometry.clear()
                    val points = plotPoints(rows, first, duration, size.width.toInt(), prefix,
                        if (kind == 4) 12000L else 5000L)
                    List(if (kind == 4) 1 else 2) { port ->
                        TracePaths().apply {
                            var left = 0f
                            points.forEachIndexed { idx, p ->
                                val px = x(p)
                                val py = y(if (port == 0) p.a else p.b!!)
                                if (idx == 0 || p.interrupted) {
                                    left = px
                                    path.moveTo(px, py)
                                    area.moveTo(px, size.height)
                                } else path.lineTo(px, py)
                                area.lineTo(px, py)
                                if (idx == points.lastIndex || points[idx + 1].interrupted) {
                                    area.lineTo(px, size.height)
                                    area.close()
                                    if (px == left) dots.add(Offset(px, py))
                                }
                            }
                        }
                    }
                }
                for ((i, trace) in traces.withIndex()) {
                    if (idle && i == 1) continue
                    val color = if (idle) neutral else if (i == 0) a else b
                    fun value(p: Point) = if (i == 0) p.a else p.b!!
                    val area = trace.area
                    val path = trace.path
                    trace.dots.forEach { drawCircle(color, 2.dp.toPx(), it) }
                    drawPath(
                        area,
                        Brush.verticalGradient(
                            listOf(color.copy(alpha = .22f), color.copy(alpha = .015f))
                        ),
                    )
                    drawPath(
                        path,
                        color,
                        style =
                            androidx.compose.ui.graphics.drawscope.Stroke(
                                width = 2.dp.toPx(),
                                cap = StrokeCap.Round,
                            ),
                    )
                    if (!showingAverage && gap == null) drawCircle(color, 4.dp.toPx(), Offset(x(selected), y(value(selected))))
                }
                if (cursor != null)
                    (if (gap == null) x(selected) else size.width * (cursor ?: 0f)).let { at ->
                        drawLine(grid, Offset(at, 0f), Offset(at, size.height))
                    }
            }
            if ((!history || gap != null) && cursor != null) {
                Surface(
                    modifier =
                        Modifier.align(
                                if ((cursor ?: 0f) < .5f) Alignment.TopEnd else Alignment.TopStart
                            )
                            .padding(4.dp)
                            .widthIn(max = if (gap != null) 200.dp else 148.dp),
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                ) {
                    if (gap != null) Column(Modifier.padding(8.dp)) {
                        Small(date(gap.start, "HH:mm:ss") + " – " + date(gap.end, "HH:mm:ss"))
                        Small(gap.label)
                        Small(gap.impact)
                    } else Column(Modifier.padding(8.dp)) {
                        Small(date(selected.time, "HH:mm:ss"))
                        SeriesKey(
                            a,
                            (if (kind == 4) "Signal" else "OUT1") +
                                "  " +
                                selected.a.f(places) +
                                " " +
                                unit,
                        )
                        selected.b?.let { SeriesKey(b, "OUT2  " + it.f(places) + " " + unit) }
                    }
                }
            }
        }
    }
    run {
        Row(
            full.padding(bottom = 4.dp).height(footerHeight),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (cursor != null) {
                Column(Modifier.weight(1f)) {
                    if(!history) Small("Viewing history")
                    Small(gap?.label ?: date(selected.time, "HH:mm:ss"))
                }
                FilledTonalButton({ inspectAt(null) }) {
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight,null,Modifier.size(18.dp))
                    Text(if (average != null) "Average" else if (history) "Latest" else "Go live")
                }
            } else {
                Small(date(first, "HH:mm:ss"))
                if (!history) {
                    if (m.radio.active && rec.rows.lastOrNull()?.let { tick() - it.tick < 15000 } == true)
                        Text("Live · $scale", color = if (LocalDark.current) Color(0xff51e6ad) else Color(0xff197344),
                            style = MaterialTheme.typography.labelSmall)
                    else Small(scale)
                }
                Small(date(last ?: rows.last().time, "HH:mm:ss"))
            }
        }
    }
}

@Composable
private fun Legend(color: Color, name: String, value: String, slot: Modifier) {
    Row(
        slot,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(9.dp).background(color, CircleShape))
        Text(name, style = MaterialTheme.typography.labelMedium, maxLines = 1)
        Reading(
            value,
            Modifier.weight(1f),
            MaterialTheme.typography.labelMedium,
            align = TextAlign.Start,
        )
    }
}
