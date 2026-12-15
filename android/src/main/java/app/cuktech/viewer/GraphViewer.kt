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
        when (column) {
            0 -> Color(0xff4be2a0)
            1 -> Color(0xffff6589)
            2 -> Color(0xff54b1ff)
            4 -> Color(0xffffb34e)
            5 -> Color(0xffba99ff)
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
            remember(reading, m) { displayNumber(reading.values[m.column]) } + " " + m.unit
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
    close: () -> Unit,
) {
    var page by rememberSaveable(initial) { mutableIntStateOf(0) }
    val data = views[page]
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
    var mask by
        rememberSaveable(initial) {
            val savedMask =
                prefs.getInt("traces", DEFAULT_TRACES).takeIf { it in 1..ALL_TRACES }
                    ?: DEFAULT_TRACES
            mutableIntStateOf(savedMask)
        }
    var previous by rememberSaveable(initial) { mutableIntStateOf(0) }
    var selected by rememberSaveable(initial) { mutableIntStateOf(initial.peak) }
    var window by rememberSaveable(initial, stateSaver = windowSaver) { mutableStateOf(data.full) }
    // Share horizontal navigation, but keep independent scales for each series.
    val ranges = List(views.size) { rememberSaveable(initial) { mutableStateOf(false) } }
    var fullRange by ranges[page]
    fun inspect(index: Int) {
        if (index != selected) tick()
        selected = index
    }
    val point = data.rows[selected]
    val visible = remember(data, window) { data.visible(window) }
    val fullBands = data.allBands
    val automatic =
        remember(data, visible, mask) {
            if (visible == data.rows.indices && mask == ALL_TRACES) fullBands
            else data.bands(visible, mask)
        }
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
            window = w
            selected = selected.coerceIn(data.visible(w))
        }
    }
    fun zoom(by: Float) {
        val at = window.fraction(data.rows[selected].ms)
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
        prefs.edit().putInt("traces", mask).apply()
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
                if (point.ms % 1000L == 0L) graphDuration(point.ms / 1000) else elapsed(point.ms),
                color = MaterialTheme.colorScheme.primary,
                fontWeight = FontWeight.SemiBold,
                fontSize = with(density) { 15.dp.toSp() },
                lineHeight = with(density) { 18.dp.toSp() },
                maxLines = 1,
            )
            Text(
                "Sample " + (selected + 1) + " of " + data.rows.size,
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
                                fullRange -> "Full range"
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
                                fullRange -> "Y-axis: Full"
                                custom -> "Y-axis •"
                                else -> "Y-axis"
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
                            color = MaterialTheme.colorScheme.primary,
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
                DropdownMenuItem(
                    text = {
                        Text(
                            when {
                                !fullRange -> "Full range"
                                custom -> "Restore limits"
                                else -> "Focus scale"
                            },
                            color = PaleText,
                        )
                    },
                    onClick = {
                        expanded = false
                        fullRange = !fullRange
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
                val height = maxHeight.coerceAtLeast(if (compact) 368.dp else 596.dp)
                val scroll = rememberScrollState()
                Column(
                    Modifier.fillMaxWidth()
                        .verticalScroll(scroll)
                        .height(height)
                        .padding(horizontal = if (compact) 8.dp else 12.dp)
                ) {
                    Row(
                        Modifier.fillMaxWidth().height(if (compact) 48.dp else 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = close, enabled = !saving) {
                            Icon(
                                Icons.AutoMirrored.Filled.ArrowBack,
                                "Back to recordings",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                data.name,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = if (compact) 15.sp else 17.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (!compact)
                                Text(
                                    if (save != null) "Session graph" else "CSV graph",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    lineHeight = 15.sp,
                                )
                        }
                        if (compact) controls(true)
                        if (openCsv != null)
                            TextButton(
                                onClick = openCsv,
                                enabled = !saving,
                                contentPadding = PaddingValues(horizontal = 5.dp),
                            ) {
                                Text(
                                    "Open CSV",
                                    color = MaterialTheme.colorScheme.primary,
                                    maxLines = 1,
                                )
                            }
                        if (save != null)
                            TextButton(
                                onClick = save,
                                colors = ButtonDefaults.filledTonalButtonColors(),
                                enabled = !saving,
                                contentPadding = PaddingValues(horizontal = 8.dp),
                            ) {
                                Text(
                                    if (saving) "Busy…"
                                    else if (saved != null) "Saved ✓" else "Save CSV",
                                    maxLines = 1,
                                )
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
                    if (!compact)
                        Row(
                            Modifier.fillMaxWidth().height(54.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            controls(false)
                        }
                    else Spacer(Modifier.height(5.dp))
                    Plot(
                        data,
                        window,
                        selected,
                        mask,
                        bands,
                        fullRange,
                        Modifier.weight(1f)
                            .fillMaxWidth()
                            .clip(MaterialTheme.shapes.medium)
                            .background(Night)
                            .onSizeChanged {
                                divisions = plotDivisions(it.height.toFloat(), density.density)
                            },
                        { inspect(it) },
                        ::change,
                    )
                    Timeline(data, fullBands, mask, window, selected, ::change) { inspect(it) }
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
                                            if (i == 2 && zoomed) MaterialTheme.colorScheme.primary
                                            else MaterialTheme.colorScheme.onSurface,
                                        fontWeight = FontWeight.SemiBold,
                                        fontSize = with(density) { 13.dp.toSp() },
                                        lineHeight = with(density) { 17.dp.toSp() },
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                        if (compact) Spacer(Modifier.width(24.dp))
                        if (compact)
                            Text("Drag the timeline to zoom", fontSize = 12.sp, color = Pale)
                    }
                    if (!compact && height >= 658.dp) {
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
            }
        }
        if (editing) {
            val axes =
                remember(automatic, mask, divisions, fullRange) {
                    automatic.items.map { it.axis(mask, false, divisions) }
                }
            AxisEditor(fields, axes, { editing = false }) {
                fields = it
                editing = false
                fullRange = false
            }
        }
    }
}

internal class PlotArea(val axes: List<TraceAxis>, width: Float, height: Float, val d: Float) {
    val split = (axes.size + 1) / 2
    val paint =
        Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = (if (width / d < 500) 10f else 11f) * d }
    val top = 24 * d
    val bottom = max(top + 1, height - 28 * d)
    val gap = (if (width / d < 500) 5 else 10) * d
    val widths =
        axes.map { a ->
            max(
                paint.measureText(a.metric.unit) + 3 * d,
                a.labels.maxOf { paint.measureText(it) } + d,
            )
        }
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

private class Line(val path: Path, val marks: Path, val color: Color)

private fun buildLines(
    data: GraphData,
    window: Viewport,
    axes: List<TraceAxis>,
    r: Rect,
    d: Float,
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
            val row = data.rows[i]
            if (!row.values[col].isFinite()) return@traceIndices
            val x = r.left + (if (data.rows.size == 1) .5f else window.fraction(row.ms)) * r.width
            val y = r.top + a.y(row.values[col]) * r.height
            val side = a.side(row.values[col])
            if (
                i == visible.first ||
                    row.gap ||
                    !data.rows[i - 1].values[col].isFinite() ||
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
        Line(path, marks, a.metric.tint)
    }
}

internal fun plotDivisions(height: Float, density: Float) =
    ((height / density - 52) / 40).toInt().coerceIn(3, 12)

@Composable
private fun Plot(
    data: GraphData,
    window: Viewport,
    selected: Int,
    mask: Int,
    bands: Bands,
    full: Boolean,
    modifier: Modifier,
    select: (Int) -> Unit,
    change: (Viewport) -> Unit,
) {
    BoxWithConstraints(modifier.semantics { contentDescription = "Measurement plot" }) {
        val d = LocalDensity.current.density
        val width = constraints.maxWidth.toFloat()
        val height = constraints.maxHeight.toFloat()
        val area =
            remember(bands, full, width, height, d) {
                val n = plotDivisions(height, d)
                PlotArea(bands.items.map { it.axis(mask, full, n) }, width, height, d)
            }
        val bg =
            remember(data, area, window) {
                val lines =
                    buildLines(
                        data,
                        window,
                        area.axes,
                        Rect(area.left, area.top, area.right, area.bottom),
                        d,
                    )
                Modifier.drawWithCache {
                    val stroke =
                        Stroke(
                            (if (lines.size == 1) 1.65f else 1.18f) * d,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                        )
                    onDrawBehind {
                        drawGrid(area, data.visibleTimes(window))
                        lines.forEach { drawPath(it.path, it.color, style = stroke) }
                        lines.forEach { drawPath(it.marks, Cursor) }
                    }
                }
            }
        val latestArea by rememberUpdatedState(area)
        val latestWindow by rememberUpdatedState(window)
        val latestSelected by rememberUpdatedState(selected)
        val gestures =
            Modifier.pointerInput(data) {
                awaitEachGesture {
                    val first = awaitFirstDown(requireUnconsumed = false)
                    first.consume()
                    val original = latestSelected
                    var working = latestWindow
                    fun pick(x: Float) {
                        select(
                            data
                                .nearest(working.time(latestArea.fraction(x)))
                                .coerceIn(data.visible(working))
                        )
                    }
                    pick(first.position.x)
                    var multi = false
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2) {
                            if (!multi) select(original)
                            multi = true
                            val from = event.calculateCentroid(useCurrent = false)
                            val to = event.calculateCentroid(useCurrent = true)
                            if (from.isSpecified && to.isSpecified) {
                                working =
                                    data.transform(
                                        working,
                                        event.calculateZoom(),
                                        latestArea.fraction(from.x),
                                        latestArea.fraction(to.x),
                                    )
                                change(working)
                            }
                        } else if (!multi && fingers == 1)
                            pick(event.changes.first { it.pressed }.position.x)
                        event.changes.forEach { it.consume() }
                    } while (event.changes.any { it.pressed })
                }
            }
        Canvas(Modifier.fillMaxSize().then(gestures).then(bg)) {
            val row = data.rows[selected]
            val x =
                area.x(if (data.rows.size == 1) .5f else window.fraction(row.ms).coerceIn(0f, 1f))
            drawLine(
                PaleText.copy(alpha = .85f),
                Offset(x, area.top),
                Offset(x, area.bottom),
                1.dp.toPx(),
            )
            area.axes.forEach { a ->
                if (!row.values[a.metric.column].isFinite()) return@forEach
                val p = Offset(x, area.y(a.y(row.values[a.metric.column])))
                drawCircle(Night, 5 * d, p)
                drawCircle(a.metric.tint, 3.3f * d, p)
            }
        }
    }
}

@Composable
private fun Timeline(
    data: GraphData,
    all: Bands,
    mask: Int,
    window: Viewport,
    selected: Int,
    change: (Viewport) -> Unit,
    select: (Int) -> Unit,
) {
    val current by rememberUpdatedState(window)
    val latest by rememberUpdatedState(change)
    val overview =
        remember(data, mask) {
            val axes =
                all.items.filter { mask.shows(it.metric) }.map { it.axis(ALL_TRACES, true, 8) }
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
    val touch =
        Modifier.pointerInput(data) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                down.consume()
                val w = current
                val px = size.width.toDouble()
                val x0 = (down.position.x / px).coerceIn(0.0, 1.0)
                val a = (w.start - data.full.start) / data.full.width
                val b = a + w.width / data.full.width
                val handle = min(14.dp.toPx() / px, (b - a) * .23)
                val minWidth = data.minSpan / data.full.width
                val mode =
                    when {
                        w == data.full -> 0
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
                                    1 -> data.section(min(x, b - minWidth), b)
                                    2 -> data.section(a, max(x, a + minWidth))
                                    3 -> {
                                        val start =
                                            (a + x - x0).coerceIn(0.0, max(0.0, 1 - (b - a)))
                                        data.section(start, start + (b - a))
                                    }
                                    else -> data.section(x0, x)
                                }
                            latest(next)
                        }
                    }
                    event.changes.forEach { it.consume() }
                } while (event.changes.any { it.pressed })
                if (!dragged) {
                    val index = data.nearest(data.full.start + x0 * data.full.width)
                    latest(data.centered(index, w))
                    select(index)
                }
            }
        }
    Canvas(
        Modifier.fillMaxWidth()
            .height(49.dp)
            .semantics { contentDescription = "Recording timeline" }
            .clip(RoundedCornerShape(6.dp))
            .then(touch)
            .then(overview)
    ) {
        val left = ((window.start - data.full.start) / data.full.width).toFloat() * size.width
        val right = left + (window.width / data.full.width).toFloat() * size.width
        val x =
            if (data.rows.size == 1) center.x
            else data.full.fraction(data.rows[selected].ms) * size.width
        drawLine(Color.White, Offset(x, 0f), Offset(x, size.height), 1.dp.toPx())
        if (window.width < data.full.width) {
            drawRect(Night.copy(alpha = .76f), size = Size(left, size.height))
            drawRect(
                Night.copy(alpha = .76f),
                Offset(right, 0f),
                Size(max(0f, size.width - right), size.height),
            )
            drawRect(
                Color(0xffabd5ff),
                Offset(left, 0f),
                Size(right - left, size.height),
                style = Stroke(1.6.dp.toPx()),
            )
            for (edge in listOf(left, right)) drawLine(
                PaleText,
                Offset(edge, size.height * .28f),
                Offset(edge, size.height * .72f),
                4.dp.toPx(),
                StrokeCap.Round,
            )
        } else drawRect(Mesh, style = Stroke(2.dp.toPx()))
    }
}
