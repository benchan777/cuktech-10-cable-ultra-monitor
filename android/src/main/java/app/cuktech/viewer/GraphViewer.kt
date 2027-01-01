package app.cuktech.viewer

import android.graphics.Paint
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.input.pointer.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import kotlin.math.*

private val Night = Color(0xff111924)
private val Panel = Color(0xff192330)
private val PaleText = Color(0xffe8eef7)
private val Mesh = Color(0xff3a485a)
internal val Metric.tint
    get() =
        when {
            source == 4 -> Color(0xff38dce6)
            source == 7 -> Color(0xffffc043)
            source == 8 -> Color(0xffededf9)
            unit == "V" -> Color(0xff76ed91)
            unit == "A" -> Color(0xffff974a)
            unit == "W" || unit == "%" -> Color(0xff81afff)
            source == 17 -> Color(0xffe9a7ff)
            unit == "Wh" -> Color(0xffd5b4ff)
            else -> Color(0xff56dce8)
        }
private val Trace = Color(0xff76efd1)
private val Cursor = Color(0xffffc56b)
private val Pale = Color(0xffb2c0d2)
private val windowSaver =
    listSaver<Viewport, Double>({ listOf(it.start, it.width) }, { Viewport(it[0], it[1]) })

@Composable
fun TraceIcon(color: Color) {
    Canvas(Modifier.size(28.dp)) {
        val k = size.width / 28
        val path =
            Path().apply {
                moveTo(1 * k, 19 * k)
                lineTo(8 * k, 12 * k)
                lineTo(13 * k, 17 * k)
                lineTo(20 * k, 6 * k)
                lineTo(27 * k, 11 * k)
            }
        drawPath(
            path,
            color,
            style = Stroke(2.4f * k, cap = StrokeCap.Round, join = StrokeJoin.Round),
        )
        drawLine(color.copy(alpha = .4f), Offset(k, 24 * k), Offset(27 * k, 24 * k), 2 * k)
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun RowScope.Tile(
    m: Metric,
    reading: Reading,
    on: Boolean,
    compact: Boolean,
    toggle: () -> Unit,
    solo: () -> Unit,
) {
    val shape = RoundedCornerShape(11.dp)
    val value =
        if (reading.values[m.column].isFinite())
            remember(reading, m) {
                graphReadout(reading.values[m.column],m.unit)
            } + " " + m.unit
        else "—"
    val height = if (compact) 52.dp else 64.dp
    val density = LocalDensity.current
    BoxWithConstraints(
        Modifier.weight(1f)
            .height(height)
            .clip(shape)
            .background(if (on) m.tint.copy(alpha = .12f).compositeOver(Panel) else Panel)
            .border(1.dp, if (on) m.tint.copy(alpha = .74f) else Mesh, shape)
            .semantics { selected = on }
            .combinedClickable(
                role = Role.Button,
                onClickLabel = if (on) "Hide trace" else "Show trace",
                onLongClickLabel = "Isolate or restore traces",
                onLongClick = solo,
                onClick = toggle,
            )
            .padding(horizontal = 7.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val textSize = min(if (compact) 15f else 18f, maxWidth.value / (.58f * value.length))
        val labelSize = min(12f, (maxWidth.value - 15f) / (.53f * m.title.length))
        Column(verticalArrangement = Arrangement.spacedBy(if (compact) 1.dp else 3.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Canvas(Modifier.size(11.dp)) {
                    val k = size.width / 11
                    drawRoundRect(
                        if (on) m.tint else m.tint.copy(alpha = .7f),
                        cornerRadius = CornerRadius(3 * k),
                        style = if (on) Fill else Stroke(k),
                    )
                    if (on) {
                        drawLine(Night, Offset(k * 2, k * 5.5f), Offset(k * 4.6f, k * 8), 1.5f * k)
                        drawLine(Night, Offset(k * 4, k * 8), Offset(k * 9, k * 3), 1.5f * k)
                    }
                }
                Text(
                    m.title,
                    fontSize = with(density) { labelSize.dp.toSp() },
                    fontWeight = FontWeight.SemiBold,
                    lineHeight = with(density) { 15.dp.toSp() },
                    color = if (on) m.tint else Pale,
                    maxLines = 1,
                )
            }
            Text(
                value,
                fontSize = with(density) { textSize.dp.toSp() },
                fontWeight = FontWeight.SemiBold,
                lineHeight = with(density) { (textSize + 3).dp.toSp() },
                color = if (on) m.tint else Pale,
                maxLines = 1,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GraphViewer(
    initial: GraphData,
    save: (() -> Unit)? = null,
    saved: String? = null,
    saving: Boolean = false,
    error: String? = null,
    status: String? = null,
    openCsv: (() -> Unit)? = null,
    views: List<GraphData> = listOf(initial),
    streaming: Boolean = false,
    reviewGaps: Boolean = false,
    close: () -> Unit,
) {
    var page by rememberSaveable(initial) { mutableIntStateOf(0) }
    val data = views[page]
    val parts =
        remember(data.name, save != null) {
            if (save != null) data.name.split(" · ", limit = 3) else emptyList()
        }
    val haptics = androidx.compose.ui.platform.LocalView.current
    var lastTick by remember { mutableLongStateOf(0L) }
    fun tick() {
        val now = android.os.SystemClock.uptimeMillis()
        if (now - lastTick > 80) {
            haptics.performHapticFeedback(android.view.HapticFeedbackConstants.CLOCK_TICK)
            lastTick = now
        }
    }
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("graph", 0) }
    val cable = views.size > 1
    val energySource = if (cable) listOf(8, 4, 7, 11)[page] else 2
    val energy = remember(data, energySource) { data.energySeries(energySource) }
    val energyLabel = if (cable) listOf("Combined", "OUT1", "OUT2", "Input")[page] else "Energy"
    val ports = remember(views) { if (cable) views.first().activePorts() else 0 }
    fun keyFor(i: Int) = if (!cable) "traces" else "cable.$i." + if (i == 0) ports else if (i == 3) "input.$ports" else 0
    val masks =
        List(views.size) { i ->
            rememberSaveable(initial) {
                val fallback = if (cable) initialMask(i, ports) else DEFAULT_TRACES
                mutableIntStateOf(
                    prefs.getInt(keyFor(i), fallback).takeIf { it in 1..ALL_TRACES } ?: fallback
                )
            }
        }
    var mask by masks[page]
    val plotted = remember(data, mask) { data.plotMask(mask) }
    val idle =
        remember(data, plotted) {
            cable && (page in 1..2 || page == 0 && ports == 0) && !data.hasSignal(plotted)
        }
    var smooth by rememberSaveable(initial) { mutableStateOf(prefs.getBoolean("smooth", false)) }
    var clipping by remember { mutableStateOf(false) }
    val solos = List(views.size) { rememberSaveable(initial) { mutableIntStateOf(0) } }
    var previous by solos[page]
    var inspecting by rememberSaveable(initial) { mutableStateOf(!streaming || reviewGaps) }
    var cursor by rememberSaveable(initial) { mutableIntStateOf(initial.peak) }
    var viewport by rememberSaveable(initial, stateSaver = windowSaver) { mutableStateOf(data.full) }
    val selected = if (inspecting) cursor.coerceIn(data.rows.indices) else data.rows.lastIndex
    val window = if (inspecting) viewport else data.full
    // Share horizontal navigation, but keep independent scales for each series.
    val ranges = List(views.size) { rememberSaveable(initial) { mutableStateOf(ScaleMode.AUTO) } }
    var mode by ranges[page]
    val fullRange = mode != ScaleMode.AUTO
    val gaps = remember(data.samples) {
        (1..data.samples.lastIndex).filter { data.samples[it].gap && data.samples[it].ms - data.samples[it-1].ms > 1 }
    }
    fun middle(i: Int) = (data.samples[i-1].ms.toDouble() + data.samples[i].ms) / 2
    var gapTime by rememberSaveable(initial) {
        mutableStateOf(if (reviewGaps) gaps.firstOrNull()?.let(::middle) else null)
    }
    var stats by rememberSaveable { mutableStateOf(false) }
    if (stats) RangeStats(data, window, mask) { stats = false }
    val gap = gapTime?.let { data.gapAt(it) }
    val cursorMs = if (gap != null) requireNotNull(gapTime).roundToLong() else data.samples[selected].ms
    var tipEvent by remember(initial, page) { mutableIntStateOf(0) }
    fun inspect(index: Int) {
        tipEvent++
        gapTime = null
        if (index != selected) tick()
        viewport = window
        inspecting = true
        cursor = index
    }
    val point = remember(data, selected, gap) {
        if (gap == null) data.rows[selected] else Reading(gap.start, emptyList(), DoubleArray(6) { Double.NaN })
    }
    val visible = remember(data, window) { data.visible(window) }

    val automatic =
        remember(data, visible, plotted) { data.sharedPower(data.bands(visible, plotted), visible) }
    val limits = List(views.size) { rememberSaveable(initial) { mutableStateOf(automaticAxes()) } }
    var fields by limits[page]
    var editing by rememberSaveable(initial) { mutableStateOf(false) }
    var divisions by remember(data) { mutableIntStateOf(6) }
    val bands =
        remember(data, visible, automatic, fields, mask, divisions) {
            data.withLimits(automatic, visible, fields, mask, divisions)
        }
    val custom = bands.items.any { it.fixed }
    fun change(w: Viewport) {
        if (window != w) {
            gapTime = null
            viewport = w
            inspecting = true
            cursor = selected.coerceIn(data.visible(w))
        }
    }
    fun zoom(by: Float) {
        val at = window.fraction(cursorMs)
        change(data.transform(window, by, at, at))
    }
    fun switch(m: Metric, solo: Boolean) {
        if (solo && mask != m.bit) {
            if (previous == 0) previous = mask
            mask = m.bit
            return
        }
        mask = if (solo) previous.takeIf { it != 0 } ?: ALL_TRACES else toggleTrace(mask, m)
        previous = 0
        if (!solo) prefs.edit().putInt(keyFor(page), mask).apply()
    }
    val zoomed = window.width < data.full.width
    val times = data.visibleTimes(window)
    val off =
        when {
            fullRange -> ""
            bands.clipped > 0 -> "${bands.clipped} off scale"
            else -> ""
        }
    val density = LocalDensity.current
    val controls: @Composable RowScope.(Boolean) -> Unit = { compact ->
        Column(
            Modifier.weight(1f).padding(start = if (compact) 0.dp else 6.dp),
            horizontalAlignment = if (compact) Alignment.CenterHorizontally else Alignment.Start,
        ) {
            Text(
                gap?.label ?: if (point.ms % 1000L == 0L) graphDuration(point.ms / 1000) else elapsed(point.ms),
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                fontSize = with(density) { 15.dp.toSp() },
                lineHeight = with(density) { 18.dp.toSp() },
                maxLines = 1,
            )
            Text(
                if (gap != null) "No sample" else "Sample " + (selected + 1) + " of " + data.rows.size,
                fontSize = with(density) { 11.dp.toSp() },
                lineHeight = with(density) { 15.dp.toSp() },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
            )
        }
        var expanded by remember { mutableStateOf(false) }
        Box {
            TextButton(
                onClick = { expanded = true },
                modifier =
                    Modifier.width(96.dp).semantics {
                        contentDescription = "Y-axis menu"
                        stateDescription =
                            when {
                                fullRange -> mode.label
                                custom -> "Manual"
                                else -> "Automatic"
                            }
                    },
                contentPadding = PaddingValues(0.dp),
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            when {
                                fullRange -> mode.label
                                custom -> "Y-axis •"
                                else -> "Auto"
                            },
                            color = MaterialTheme.colorScheme.primary,
                            fontSize = 13.sp,
                            lineHeight = 17.sp,
                            maxLines = 1,
                        )
                        Icon(
                            Icons.Default.ArrowDropDown,
                            null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                    if (off.isNotEmpty() && !fullRange)
                        Text(
                            off,
                            modifier =
                                Modifier.background(Color(0xff553b15), RoundedCornerShape(10.dp))
                                    .padding(horizontal = 6.dp, vertical = 1.dp),
                            color = Cursor,
                            fontSize = 11.sp,
                            lineHeight = 14.sp,
                            maxLines = 1,
                        )
                }
            }
            DropdownMenu(
                expanded = expanded,
                onDismissRequest = { expanded = false },
                containerColor = Panel,
            ) {
                DropdownMenuItem(
                    text = { Text("Edit limits…", color = PaleText) },
                    onClick = {
                        expanded = false
                        editing = true
                    },
                )
                for (choice in ScaleMode.entries) DropdownMenuItem(
                    text = { Text(choice.label, color = PaleText) },
                    onClick = {
                        mode = choice
                        if (choice == ScaleMode.AUTO) fields = automaticAxes()
                        expanded = false
                    },
                )
                if (fullRange && custom)
                    DropdownMenuItem(
                        text = { Text("Restore limits", color = PaleText) },
                        onClick = {
                            mode = ScaleMode.AUTO
                            expanded = false
                        },
                    )
                if (off.isNotEmpty())
                    DropdownMenuItem(
                        text = { Text("Off-scale details", color = Cursor) },
                        onClick = {
                            expanded = false
                            clipping = true
                        },
                    )
            }
        }
        Row(
            Modifier.clip(RoundedCornerShape(12.dp)).background(Panel),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(
                onClick = { zoom(.5f) },
                enabled = zoomed,
                modifier = Modifier.semantics { contentDescription = "Zoom out" },
            ) {
                Canvas(Modifier.size(24.dp)) {
                    drawLine(
                        if (zoomed) Trace else Mesh,
                        Offset(5.dp.toPx(), center.y),
                        Offset(19.dp.toPx(), center.y),
                        2.dp.toPx(),
                    )
                }
            }
            Spacer(Modifier.size(1.dp, 20.dp).background(Mesh))
            IconButton(onClick = { zoom(2f) }, enabled = window.width > data.minSpan) {
                Icon(
                    Icons.Default.Add,
                    "Zoom in",
                    tint = if (window.width > data.minSpan) Trace else Mesh,
                )
            }
            Spacer(Modifier.size(1.dp, 20.dp).background(Mesh))
            TextButton(
                onClick = { change(data.full) },
                enabled = zoomed,
                contentPadding = PaddingValues(horizontal = 6.dp),
            ) {
                Text(
                    "Reset",
                    color = if (zoomed) Trace else Pale.copy(alpha = .55f),
                    fontSize = 13.sp,
                )
            }
        }
    }
    BackHandler(enabled = saving && !editing) {}
    BackHandler(enabled = !saving && !editing) { close() }
    Box(Modifier.fillMaxSize()) {
        Surface(
            if (editing) Modifier.fillMaxSize().clearAndSetSemantics {} else Modifier.fillMaxSize(),
            color = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ) {
            BoxWithConstraints(Modifier.safeDrawingPadding().fillMaxSize()) {
                val wide = maxWidth >= 660.dp
                val compact = wide && maxHeight < 540.dp
                val inlineSmoothing = !compact && maxWidth >= 370.dp && density.fontScale <= 1.15f
                var energyOpen by rememberSaveable(initial) { mutableStateOf(!compact) }
                val footer = if (idle) 0.dp else if (energyOpen) 156.dp else 48.dp
                val height = (maxHeight - footer).coerceAtLeast(if (compact) 368.dp else 596.dp)
                val scroll = rememberScrollState()
                Column(Modifier.fillMaxWidth().verticalScroll(scroll)
                    .padding(horizontal = if (compact) 8.dp else 12.dp)) {
                    Column(Modifier.fillMaxWidth().height(height)) {
                    Row(
                        Modifier.fillMaxWidth().height(if (compact) 48.dp else 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = close, enabled = !saving) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                "Back",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                parts.getOrNull(2) ?: data.name,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = if (compact) 15.sp else 17.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!compact)
                                Text(
                                    if (parts.size == 3) parts.take(2).joinToString(" · ")
                                    else if (save != null) "Session graph" else "CSV graph",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                )
                        }
                        if (streaming) TextButton({ gapTime = null; inspecting = false }, enabled = inspecting) {
                            Text(if (inspecting) "Go live" else "Live",
                                color = if (MaterialTheme.colorScheme.surface.luminance() < .5f) Trace else Color(0xff197344),
                                maxLines = 1)
                        }
                        if (compact && !idle) controls(true)
                        if (inlineSmoothing && !idle)
                            SingleChoiceSegmentedButtonRow(Modifier.width(158.dp)) {
                                listOf("Raw", "Smooth").forEachIndexed { i, label ->
                                    SegmentedButton(
                                        selected = smooth == (i == 1),
                                        onClick = {
                                            smooth = i == 1
                                            prefs.edit().putBoolean("smooth", smooth).apply()
                                        },
                                        shape = SegmentedButtonDefaults.itemShape(i, 2),
                                        icon = {},
                                    ) {
                                        Text(
                                            label,
                                            style = MaterialTheme.typography.labelMedium,
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                        if (openCsv != null || save != null || (!inlineSmoothing && !idle))
                            Box {
                                var menu by remember { mutableStateOf(false) }
                                IconButton({ menu = true }, enabled = !saving) {
                                    Icon(Icons.Default.MoreVert, "Graph options")
                                }
                                DropdownMenu(menu, { menu = false }) {
                                    if (!inlineSmoothing && !idle)
                                        DropdownMenuItem(
                                            text = {
                                                Text(
                                                    if (smooth) "Use raw samples"
                                                    else "Smooth traces"
                                                )
                                            },
                                            onClick = {
                                                smooth = !smooth
                                                prefs.edit().putBoolean("smooth", smooth).apply()
                                                menu = false
                                            },
                                        )
                                    if (openCsv != null)
                                        DropdownMenuItem(
                                            text = { Text("Open CSV") },
                                            onClick = {
                                                menu = false
                                                openCsv()
                                            },
                                        )
                                    if (save != null)
                                        DropdownMenuItem(
                                            text = { Text("Save CSV") },
                                            onClick = {
                                                menu = false
                                                save()
                                            },
                                        )
                                }
                            }
                    }
                    if (error != null || saved != null || status != null)
                        Text(
                            error ?: status ?: saved.orEmpty(),
                            color = if (error != null) Cursor else Trace,
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(start = 6.dp, bottom = 4.dp),
                        )
                    if (views.size > 1) {
                        SingleChoiceSegmentedButtonRow(
                            Modifier.align(Alignment.CenterHorizontally)
                                .widthIn(max = 460.dp)
                                .fillMaxWidth()
                        ) {
                            listOf("Both", "OUT1", "OUT2", "Input").forEachIndexed { i, label ->
                                SegmentedButton(
                                    selected = page == i,
                                    onClick = { page = i },
                                    shape = SegmentedButtonDefaults.itemShape(i, 4),
                                    icon = {},
                                ) {
                                    Text(
                                        label,
                                        maxLines = 1,
                                        style = MaterialTheme.typography.labelMedium,
                                    )
                                }
                            }
                        }
                        Spacer(Modifier.height(4.dp))
                    }
                    val cols = if (wide) 6 else 3
                    data.metrics.chunked(cols).forEachIndexed { index, group ->
                        if (index > 0) Spacer(Modifier.height(6.dp))
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            group.forEach { m ->
                                Tile(
                                    m,
                                    point,
                                    mask.shows(m),
                                    compact,
                                    {
                                        tick()
                                        switch(m, false)
                                    },
                                    {
                                        tick()
                                        switch(m, true)
                                    },
                                )
                            }
                        }
                    }
                    if (!compact && !idle)
                        Row(
                            Modifier.fillMaxWidth().height(54.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            controls(false)
                        }
                    else Spacer(Modifier.height(5.dp))
                    if (idle) {
                        val hidden = remember(data) { data.hasSignal(DEFAULT_TRACES) }
                        Box(
                            Modifier.weight(1f)
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .background(Night),
                            contentAlignment = Alignment.Center,
                        ) {
                            if ((page == 1 && ports == 2) || (page == 2 && ports == 1)) {
                                Column(horizontalAlignment=Alignment.CenterHorizontally) {
                                    Text("No activity on OUT$page",color=PaleText)
                                    Row {
                                        TextButton({ page = ports }) { Text("View OUT$ports",color=Trace) }
                                        TextButton({ page = 0 }) { Text("Both outputs",color=Trace) }
                                    }
                                }
                            } else Text(
                                if (hidden) "No activity in selected traces"
                                else if (page in 1..2) "No output activity on OUT$page"
                                else "No output activity recorded",
                                color = PaleText,
                            )
                        }
                    } else {
                        Plot(
                            data,
                            window,
                            selected,
                            mask,
                            bands,
                            fullRange,
                            mode == ScaleMode.ZERO,
                            smooth,
                            Modifier.weight(1f)
                                .fillMaxWidth()
                                .clip(MaterialTheme.shapes.medium)
                                .background(Night)
                                .onSizeChanged {
                                    divisions = plotDivisions(it.height.toFloat(), density.density)
                                },
                            gap, cursorMs, energy, energyLabel, cable && page == 0 && ports == 3, tipEvent,
                            { time ->
                                if (data.gapAt(time) != null) {
                                    viewport = window
                                    inspecting = true
                                    gapTime = time
                                } else inspect(data.nearest(time).coerceIn(visible))
                            },
                            ::change,
                        )
                        Timeline(data, plotted, window, cursorMs, ::change) { inspect(it) }
                    }
                    if (!idle)
                        Row(
                            Modifier.height(if (compact) 37.dp else 48.dp).fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Row(Modifier.weight(1f).padding(horizontal = 6.dp)) {
                                val fields =
                                    listOf(
                                        "Start" to times.start,
                                        "End" to times.end,
                                        "Width" to times.width,
                                    )
                                fields.forEachIndexed { i, (label, seconds) ->
                                    val alignment =
                                        when (i) {
                                            0 -> Alignment.Start
                                            1 -> Alignment.CenterHorizontally
                                            else -> Alignment.End
                                        }
                                    Column(
                                        Modifier.weight(1f).semantics(mergeDescendants = true) {},
                                        horizontalAlignment = alignment,
                                    ) {
                                        Text(
                                            label,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            fontSize = with(density) { 11.dp.toSp() },
                                            lineHeight = with(density) { 14.dp.toSp() },
                                            maxLines = 1,
                                        )
                                        Text(
                                            graphDuration(seconds),
                                            color =
                                                if (i == 2 && zoomed)
                                                    MaterialTheme.colorScheme.primary
                                                else MaterialTheme.colorScheme.onSurface,
                                            fontWeight = FontWeight.SemiBold,
                                            fontSize = with(density) { 13.dp.toSp() },
                                            lineHeight = with(density) { 17.dp.toSp() },
                                            maxLines = 1,
                                        )
                                    }
                                }
                            }
                            TextButton({ stats = true }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                                Text("Range stats", style = MaterialTheme.typography.labelMedium)
                            }
                        }
                    if (!idle && gaps.isNotEmpty()) {
                        val current = gaps.indexOfFirst { data.samples[it].ms == gap?.end }
                        fun jump(index: Int) {
                            val i = gaps[(index + gaps.size) % gaps.size]
                            val center = middle(i)
                            val span = maxOf(window.width, (data.samples[i].ms - data.samples[i-1].ms) * 1.25)
                                .coerceAtMost(data.full.width)
                            viewport = Viewport((center - span / 2).coerceIn(data.full.start,
                                maxOf(data.full.start, data.full.end - span)), span)
                            inspecting = true
                            cursor = i
                            gapTime = center
                            tick()
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly,
                            verticalAlignment = Alignment.CenterVertically) {
                            TextButton({ jump(if (current < 0) gaps.lastIndex else current - 1) }) { Text("Previous") }
                            Text(if (current < 0) "Excluded gaps · ${gaps.size}" else "Gap ${current+1} of ${gaps.size}",
                                style = MaterialTheme.typography.labelMedium)
                            TextButton({ jump(current + 1) }) { Text("Next") }
                        }
                    } else if (!idle && !compact && height >= 658.dp) {
                        Text(
                            "Tap a tile to toggle its trace. Hold to isolate or restore.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(
                            "Drag to inspect. Pinch to zoom. Slide two fingers to pan.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp),
                        )
                    }
                    }
                    if (!idle) EnergyPanel(data, energySource, energy, energyLabel,
                        selected, gap != null, energyOpen) { energyOpen = !energyOpen }
                }
            }
        }
        if (clipping)
            ModalBottomSheet(onDismissRequest = { clipping = false }) {
                Column(
                    Modifier.fillMaxWidth().padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Off-scale samples", style = MaterialTheme.typography.titleLarge)
                    Text(
                        "Each time is counted once, even when several readings are outside the scale."
                    )
                    for (b in bands.items) if (b.focus.outside > 0)
                        Text("${b.metric.title} · ${b.focus.below} below, ${b.focus.above} above")
                    Button({
                        mode = ScaleMode.FIT
                        clipping = false
                    }) {
                        Text("Fit all samples")
                    }
                }
            }
        if (editing) {
            val axes =
                remember(automatic, mask, divisions, fullRange) {
                    automatic.items.map { it.axis(mask, false, divisions) }.labelAxes()
                }
            AxisEditor(fields, axes, { editing = false }) {
                val watts = axes.firstOrNull { a -> a.metric.unit == "W" }?.metric
                if (watts != null)
                    for (m in data.metrics) if (m.unit == "W") {
                        for (j in 0..1) it[m.column * 2 + j] = it[watts.column * 2 + j]
                    }
                fields = it
                editing = false
                mode = ScaleMode.AUTO
            }
        }
    }
}

// At most one label set per column. Bounds change less often than the viewport.
internal class TickCache {
    private data class Entry(val axis: TraceAxis, val width: Float)
    private val entries = arrayOfNulls<Entry>(6)
    fun width(a: TraceAxis, paint: Paint, d: Float): Float {
        val col = a.metric.column
        val old = entries[col]
        if (old != null && old.axis.bottom == a.bottom && old.axis.top == a.top &&
            old.axis.divisions == a.divisions && old.axis.metric == a.metric &&
            old.axis.band.fixed == a.band.fixed && old.axis.full == a.full) {
            a.reuseLabels(old.axis.labels)
            return old.width
        }
        val result = max(paint.measureText(a.metric.unit) + 3*d, a.labels.maxOf { paint.measureText(it) } + d)
        entries[col] = Entry(a, result)
        return result
    }
}

internal class PlotArea(val traces: List<TraceAxis>, width: Float, height: Float, val d: Float, ticks: TickCache = TickCache()) {
    val axes = traces.labelAxes()
    val split = (axes.size + 1) / 2
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = (if (width / d < 500) 11f else 12f) * d }
    val top = 24 * d
    val bottom = max(top + 1, height - 28 * d)
    val gap = (if (width / d < 500) 5 else 10) * d
    val widths = axes.map { ticks.width(it, paint, d) }
    val squeeze =
        min(1f, (width * .48f - gap * (axes.size + 1) - 4 * d) / widths.sum()).coerceAtLeast(.25f)
    val left = 2 * d + widths.take(split).sum() * squeeze + gap * split
    val right =
        max(
            left + 1,
            width - 2 * d - widths.drop(split).sum() * squeeze - gap * (axes.size - split),
        )
    val span = right - left

    fun fraction(x: Float) = ((x - left) / span).coerceIn(0f, 1f)

    fun x(f: Float) = left + span * f

    fun y(f: Float) = top + (bottom - top) * f
}

private fun DrawScope.drawGrid(area: PlotArea, times: VisibleTimes) {
    val native = drawContext.canvas.nativeCanvas
    val p = area.paint
    val d = area.d
    val divisions = area.axes.first().divisions
    val dashed = PathEffect.dashPathEffect(floatArrayOf(3 * d, 3 * d))
    drawRect(Panel, Offset(area.left, area.top), Size(area.span, area.bottom - area.top))
    for (i in 0..divisions) {
        val y = area.y(i.toFloat() / divisions)
        drawLine(Mesh, Offset(area.left, y), Offset(area.right, y), .7f * d, pathEffect = dashed)
    }
    fun label(text: String, x: Float, y: Float, limit: Float, color: Color, align: Paint.Align) {
        p.textAlign = align
        p.color = color.toArgb()
        p.textScaleX = 1f
        p.textScaleX = min(1f, limit / p.measureText(text).coerceAtLeast(1f))
        native.drawText(text, x, y - (p.ascent() + p.descent()) / 2, p)
    }
    var pos = 2 * d
    area.axes.forEachIndexed { k, a ->
        val width = area.widths[k] * area.squeeze
        if (k == area.split) pos = area.right + area.gap
        val left = k < area.split
        val x = if (left) pos + width else pos
        val align = if (left) Paint.Align.RIGHT else Paint.Align.LEFT
        p.isFakeBoldText = true
        label(a.metric.unit, x, area.top - 15 * d, width, a.metric.tint, align)
        p.isFakeBoldText = false
        a.labels.forEachIndexed { i, value ->
            label(value, x, area.y(i.toFloat() / divisions), width, a.metric.tint, align)
        }
        pos += width + area.gap
    }
    val steps = min(max(1, (area.span / (72 * d)).toInt()), times.width.coerceAtMost(9).toInt())
    for (i in 0..steps) {
        val f = if (steps == 0) .5f else i.toFloat() / steps
        val x = area.x(f)
        drawLine(Mesh, Offset(x, area.top), Offset(x, area.bottom), .7f * d, pathEffect = dashed)
        val time = elapsed(times.tick(i, steps) * 1000, false)
        val limit = min(79 * d, area.span / max(1, steps) - d)
        val center = x.coerceIn(limit / 2, size.width - limit / 2)
        label(time, center, area.bottom + 17 * d, limit, Pale, Paint.Align.CENTER)
    }
    p.textScaleX = 1f
    drawRect(
        Mesh,
        Offset(area.left, area.top),
        Size(area.span, area.bottom - area.top),
        style = Stroke(.8f * d),
    )
}

private class Line(val path: Path, val marks: Path, val color: Color, val energy: Boolean)

private fun buildLines(
    data: GraphData,
    window: Viewport,
    axes: List<TraceAxis>,
    r: Rect,
    d: Float,
    smooth: Boolean = false,
): List<Line> {
    val visible = data.visible(window)
    return axes.map { a ->
        val col = a.metric.column
        val path = Path()
        val marks = Path()
        var lastX = -100f
        var lastSide = 0
        var previousSide = 0
        data.traceIndices(visible, window, col, r.width) { i ->
            val row = data.samples[i]
            if (!data.value(i, col).isFinite()) return@traceIndices
            val x = r.left + (if (data.rows.size == 1) .5f else window.fraction(row.ms)) * r.width
            val y = r.top + data.lineY(a, i, smooth) * r.height
            val side = a.side(data.value(i, col))
            if (
                i == visible.first ||
                    row.gap ||
                    !data.value(i - 1, col).isFinite() ||
                    (a.band.fixed && !a.full && side != 0 && side == previousSide)
            )
                path.moveTo(x, y)
            else path.lineTo(x, y)
            previousSide = side
            if (side != 0 && (side != lastSide || x - lastX >= 7 * d)) {
                marks.moveTo(x - 3 * d, y + 2 * d * side)
                marks.lineTo(x + 3 * d, y + 2 * d * side)
                marks.lineTo(x, y + 8 * d * side)
                marks.close()
                lastSide = side
                lastX = x
            }
        }
        Line(path, marks, a.metric.tint, a.metric.unit == "Wh")
    }
}

internal fun plotDivisions(height: Float, density: Float) =
    ((height / density - 52) / 54).toInt().coerceIn(3, 8)

@Composable
private fun Plot(
    data: GraphData,
    window: Viewport,
    selected: Int,
    mask: Int,
    bands: Bands,
    full: Boolean,
    zero: Boolean,
    smooth: Boolean,
    modifier: Modifier,
    gap: app.cuktech.GapDetail?,
    cursorMs: Long,
    energy: EnergySeries,
    energyLabel: String,
    bothActive: Boolean,
    tipEvent: Int,
    select: (Double) -> Unit,
    change: (Viewport) -> Unit,
) {
    BoxWithConstraints(modifier.semantics { contentDescription = "Measurement plot" }) {
        val d = LocalDensity.current.density
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val ticks = remember(width, d) { TickCache() }
        val area =
            remember(bands, full, zero, width, height, d, mask) {
                val n = plotDivisions(height, d)
                PlotArea(bands.items.map { it.axis(mask, full, n, zero) }, width, height, d, ticks)
            }
        // Compose conflates viewport state before drawing. Keep path building in
        // the draw cache so intermediate gesture states never allocate paths.
        val bg =
            remember(data, area, window, smooth) {
                Modifier.drawWithCache {
                    val lines =
                        buildLines(
                            data,
                            window,
                            area.traces,
                            Rect(area.left, area.top, area.right, area.bottom),
                            d,
                            smooth,
                        )
                    val stroke =
                        Stroke(
                            (if (lines.size == 1) 1.65f else 1.18f) * d,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        )
                    onDrawBehind {
                        drawGrid(area, data.visibleTimes(window))
                        lines.forEach {
                            drawPath(
                                it.path,
                                it.color,
                                style = if (it.energy) Stroke(2f * d) else stroke,
                            )
                        }
                        lines.forEach { drawPath(it.marks, Cursor) }
                    }
                }
            }
        var touching by remember { mutableStateOf(false) }
        var showTip by remember(energyLabel) { mutableStateOf(false) }
        LaunchedEffect(tipEvent, touching, energyLabel) {
            showTip = tipEvent != 0
            if (!touching && showTip) {
                kotlinx.coroutines.delay(2000)
                showTip = false
            }
        }
        val latestArea by rememberUpdatedState(area)
        val latestWindow by rememberUpdatedState(window)
        val latestSelected by rememberUpdatedState(selected)
        // A new immutable sample batch must not cancel a drag or pinch.
        val latestData by rememberUpdatedState(data)
        val latestSelect by rememberUpdatedState(select)
        val latestChange by rememberUpdatedState(change)
        val gestures =
            Modifier.pointerInput(Unit) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    first.consume()
                    val source = latestData
                    val original = latestSelected
                    var working = latestWindow
                    fun pick(x: Float) {
                        latestSelect(working.time(latestArea.fraction(x)))
                    }
                    touching = true
                    pick(first.position.x)
                    var multi = false
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2) {
                            if (!multi) latestSelect(source.samples[original].ms.toDouble())
                            multi = true
                            val from = event.calculateCentroid(useCurrent = false)
                            val to = event.calculateCentroid(useCurrent = true)
                            if (from.isSpecified && to.isSpecified) {
                                working =
                                    source.transform(
                                        working,
                                        event.calculateZoom(),
                                        latestArea.fraction(from.x),
                                        latestArea.fraction(to.x),
                                    )
                                latestChange(working)
                            }
                        } else if (!multi && fingers == 1)
                            pick(event.changes.first { it.pressed }.position.x)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                    touching = false
                }
            }
        // Leave navigation available when only the zoomed interval is quiet.
        val quiet = remember(data, window, mask) {
            data.metrics.any { it.source == 16 || it.source == 17 } &&
                !data.hasSignal(mask, data.visible(window))
        }
        Canvas(Modifier.fillMaxSize().then(gestures).then(bg)) {
            val x =
                area.x(if (data.rows.size == 1) .5f else window.fraction(cursorMs).coerceIn(0f, 1f))
            drawLine(
                PaleText.copy(alpha = .85f),
                Offset(x, area.top),
                Offset(x, area.bottom),
                1.dp.toPx(),
            )
            if (gap == null) area.traces.forEach { a ->
                if (!data.value(selected, a.metric.column).isFinite()) return@forEach
                val p = Offset(x, area.y(a.y(data.value(selected, a.metric.column))))
                drawCircle(Night, 5 * d, p)
                drawCircle(a.metric.tint, 3.3f * d, p)
            }
        }
        if (gap != null) Text(
            "${elapsed(gap.start)} – ${elapsed(gap.end)}\n${gap.label} · ${gap.impact}",
            modifier = Modifier.align(if (window.fraction(cursorMs) < .5f) Alignment.TopEnd else Alignment.TopStart)
                .padding(6.dp).widthIn(max = maxWidth * .68f).background(Night, MaterialTheme.shapes.small).padding(8.dp),
            color = PaleText, fontSize = 12.sp, lineHeight = 16.sp,
        ) else if (showTip && !quiet) {
            val lines = data.energyTooltip(selected, mask, energy, energyLabel, bothActive)
            if (lines.isNotEmpty()) Text(
                lines.joinToString("\n"),
                modifier = Modifier.align(if (window.fraction(cursorMs) < .5f) Alignment.TopEnd else Alignment.TopStart)
                    .padding(6.dp).widthIn(max = maxWidth * .74f)
                    .background(Night.copy(alpha = .95f), MaterialTheme.shapes.small)
                    .border(1.dp, Mesh, MaterialTheme.shapes.small).padding(8.dp),
                color = PaleText, fontSize = 12.sp, lineHeight = 17.sp,
            )
        } else if (quiet) Text(
            "No activity in this range",
            modifier = Modifier.align(Alignment.Center).background(Night, MaterialTheme.shapes.small).padding(8.dp),
            color = PaleText,
        )
    }
}

@Composable
private fun Timeline(
    data: GraphData,
    mask: Int,
    window: Viewport,
    cursorMs: Long,
    change: (Viewport) -> Unit,
    select: (Int) -> Unit,
) {
    val current by rememberUpdatedState(window)
    val latest by rememberUpdatedState(change)
    val overview =
        remember(data, mask) {
            val axes =
                data.sharedPower(data.bands(data.rows.indices, mask), data.rows.indices).items.map {
                    it.axis(mask, true, 8, navigator = true)
                }
            Modifier.drawWithCache {
                val lines =
                    buildLines(
                        data,
                        data.full,
                        axes,
                        Rect(0f, 4.dp.toPx(), size.width, size.height - 4.dp.toPx()),
                        density,
                    )
                val stroke = Stroke(.85.dp.toPx(), join = StrokeJoin.Round)
                onDrawBehind {
                    drawRect(Panel)
                    lines.forEach { drawPath(it.path, it.color.copy(alpha = .83f), style = stroke) }
                }
            }
        }
    val latestData by rememberUpdatedState(data)
    val latestSelect by rememberUpdatedState(select)
    val touch =
        Modifier.pointerInput(Unit) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val source = latestData
                val w = current
                val px = size.width.toDouble()
                val x0 = (down.position.x / px).coerceIn(0.0, 1.0)
                val a = (w.start - source.full.start) / source.full.width
                val b = a + w.width / source.full.width
                val handle = min(24.dp.toPx() / px, (b - a) * .28)
                val minWidth = source.minSpan / source.full.width
                val mode =
                    when {
                        w == source.full -> 0
                        abs(x0 - a) <= handle && (b - a) * px > 36.dp.toPx() -> 1
                        abs(x0 - b) <= handle && (b - a) * px > 36.dp.toPx() -> 2
                        x0 in (a - .012)..(b + .012) -> 3
                        else -> 0
                    }
                var dragged = false
                do {
                    val event = awaitPointerEvent()
                    val finger = event.changes.firstOrNull { it.id == down.id }
                    if (finger != null) {
                        val x = (finger.position.x / px).coerceIn(0.0, 1.0)
                        if (abs(x - x0) * px > 4.dp.toPx()) dragged = true
                        if (dragged) {
                            val next =
                                when (mode) {
                                    1 -> source.section(min(x, b - minWidth), b)
                                    2 -> source.section(a, max(x, a + minWidth))
                                    3 -> {
                                        val start =
                                            (a + x - x0).coerceIn(0.0, max(0.0, 1 - (b - a)))
                                        source.section(start, start + (b - a))
                                    }
                                    else -> source.section(x0, x)
                                }
                            latest(next)
                        }
                    }
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
                if (!dragged) {
                    val index = source.nearest(source.full.start + x0 * source.full.width)
                    latest(source.centered(index, w))
                    latestSelect(index)
                }
            }
        }
    Canvas(
        Modifier.fillMaxWidth()
            .height(56.dp)
            .semantics { contentDescription = "Recording timeline" }
            .clip(RoundedCornerShape(6.dp))
            .then(touch)
            .then(overview)
    ) {
        val left = ((window.start - data.full.start) / data.full.width).toFloat() * size.width
        val right = left + (window.width / data.full.width).toFloat() * size.width
        val x =
            if (data.rows.size == 1) center.x
            else data.full.fraction(cursorMs) * size.width
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        if (window.width < data.full.width) {
            drawRect(Night.copy(alpha = .76f), size = Size(left, size.height))
            drawRect(
                Night.copy(alpha = .76f),
                Offset(right, 0f),
                Size(max(0f, size.width - right), size.height),
            )
            drawRect(
                Color(0xff73e8f4),
                Offset(left, 0f),
                Size(right - left, size.height),
                style = Stroke(2.dp.toPx()),
            )
            for (edge in listOf(left, right)) drawLine(
                PaleText,
                Offset(edge, size.height * .21f),
                Offset(edge, size.height * .79f),
                4.dp.toPx(),
                StrokeCap.Round,
            )
        } else drawRect(Mesh, style = Stroke(2.dp.toPx()))
    }
}

@Composable
private fun EnergyPanel(data: GraphData, source: Int, series: EnergySeries, label: String,
                        selected: Int, gap: Boolean,
                        expanded: Boolean, toggle: () -> Unit) {
    var reference by rememberSaveable(source) { mutableIntStateOf(-1) }
    val accent = Color(0xff39dce5)
    Column(Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            TextButton(toggle, Modifier.weight(1f), contentPadding = PaddingValues(horizontal = 3.dp)) {
                Text(if (expanded) "▾ Energy stats" else "▸ Energy stats")
                Spacer(Modifier.weight(1f))
            }
            if (expanded) {
                TextButton({ reference = if (reference >= 0) -1 else selected },
                    enabled = reference >= 0 || !gap && data.samples[selected].values[source].isFinite(),
                    contentPadding = PaddingValues(horizontal = 4.dp)) {
                    Text(if (reference >= 0) "Clear reference" else "Set reference")
                }
            }
        }
        if (!expanded) return@Column
        val wh = if (gap) Double.NaN else series.wh[selected]
        val fraction = if (gap) null else series.fraction(selected)
        fun energy(v: Double) = if (v.isFinite()) String.format(java.util.Locale.US, "%.4f Wh", v) else "—"
        Text("$label   " + energy(wh) + (fraction?.let { "    " + energyPercent(it) + " of total" } ?: ""),
            color = accent, style = MaterialTheme.typography.titleSmall)
        Box(Modifier.fillMaxWidth().padding(vertical = 5.dp).height(5.dp)) {
            if (fraction != null) {
                Box(Modifier.fillMaxSize().clip(RoundedCornerShape(3.dp)).background(Mesh)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.toFloat().coerceIn(0f, 1f)).background(accent))
                }
            }
        }
        if (reference in series.wh.indices)
            Text("Δ " + energy(wh - series.wh[reference]) + " from " + elapsed(data.samples[reference].ms),
                style = MaterialTheme.typography.labelMedium)
        Text("Full recording   " + energy(series.wh.last()), style = MaterialTheme.typography.labelLarge)
        Text(graphReadout(series.average, "W") + " W avg    ·    " + graphReadout(series.peak, "W") + " W peak",
            style = MaterialTheme.typography.bodySmall)
    }
}
