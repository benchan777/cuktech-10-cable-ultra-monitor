package app.cuktech

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
private fun recordingGreen() = if (LocalDark.current) Color(0xff51e6ad) else Color(0xff197344)

@Composable
private fun RecordingLock(active: Boolean) {
    Box {

    Icon(
        Icons.Default.Lock,
        if (active) "Active · locked" else "Earlier segment · locked",
        Modifier.size(18.dp),
        tint =
            if (active) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant,
    )
        if(active) Box(Modifier.align(Alignment.TopEnd).size(7.dp).background(
            recordingGreen(),
            androidx.compose.foundation.shape.CircleShape))
    }
}

@Composable
private fun RenameEditor(id: String, hint: RecordingTitle?, cancel: () -> Unit, saved: () -> Unit) {
    val m = model()
    val original = m.recordingName(id)
    val fallback by produceState<RecordingTitle?>(null, id, hint == null, m.historyVersion) {
        if (hint == null) value = withContext(Dispatchers.IO) {
            runCatching { m.previews.load(java.io.File(m.files, "$id.bin"), m::load).titleInfo }.getOrNull()
        }
    }
    val info = hint ?: fallback
    val automatic = info?.automatic(m::alias)
    var product by rememberSaveable(id) { mutableStateOf<String?>(null) }
    var draft by rememberSaveable(id) { mutableStateOf(original) }
    androidx.activity.compose.BackHandler(onBack = cancel)
    OutlinedTextField(
        value = draft,
        onValueChange = { draft = it },
        singleLine = true,
        label = { Text("Recording name") },
        placeholder = { Text(automatic ?: "Enter a name", maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingText = { Text("Clear the name to restore the automatic title.") },
        modifier = full,
    )
    info?.products()?.forEach { usb ->
        TextButton({ product = usb }) { Text("Name device for all recordings · $usb") }
    }
    product?.let { DeviceNameDialog(it) { product = null } }
    Row(full, horizontalArrangement = Arrangement.End) {
        TextButton(cancel) { Text("Cancel") }
        Button(
            {
                m.renameRecording(id, draft, automatic)
                saved()
            },
            enabled = !m.merging && draft.trim() != original,
        ) {
            Text("Save")
        }
    }
}

internal class LibrarySummary(summary:CardSummary) {
    val seconds = summary.seconds
    val wh1 = summary.wh1
    val wh2 = summary.wh2
    val total = summary.total
    val titleInfo = summary.titleInfo
}

@OptIn(ExperimentalLayoutApi::class, ExperimentalFoundationApi::class)
@Composable
fun History(scroll: LazyListState) {
    val measure = androidx.compose.ui.text.rememberTextMeasurer()
    val m = model()
    val host = LocalHost.current
    val locked = if (m.radio.running || m.demo || m.saveError) m.segment.id else null
    val library by produceState<List<java.io.File>>(m.lastHistory, m.historyVersion, locked) {
        value = withContext(Dispatchers.IO) { m.orderedHistory(locked) }
    }
    var query by rememberSaveable { mutableStateOf("") }
    var order by rememberSaveable { mutableStateOf(m.text("library.order","Newest")) }
    var favorites by rememberSaveable { mutableStateOf(false) }
    var unsynced by rememberSaveable { mutableStateOf(false) }
    var port by rememberSaveable { mutableIntStateOf(0) }
    var searching by rememberSaveable { mutableStateOf(false) }
    var filters by remember { mutableStateOf(false) }
    val indexed = query.isNotBlank() || port != 0 || order in listOf("Duration","Energy")
    val index by produceState<Map<String,LibrarySummary>>(m.lastIndex,library,indexed,m.historyVersion) {
        value = if (!indexed) emptyMap() else withContext(Dispatchers.IO) {
            library.mapNotNull { file ->
                runCatching { file.nameWithoutExtension to LibrarySummary(m.previews.load(file,m::load)) }.getOrNull()
            }.toMap()
        }
        if (indexed) m.lastIndex = value
    }
    // Derive membership from observable filters and sync badges. A new live
    // sample only matters when a label changes or the selected port first delivers energy.
    val liveTitle = if (query.isBlank()) null else m.segment.titleInfo()
    val liveMatches = when (port) { 1 -> m.segment.wh1 > 0; 2 -> m.segment.wh2 > 0; else -> true }
    val files by remember(locked, indexed, liveTitle, liveMatches, m.libraryMetadataVersion,
        m.historyVersion, m.parts.toSet(), m.sealedSegments.toSet()) {
        derivedStateOf {
            if (!indexed && order == "Newest" && !favorites && !unsynced) library else {
                val filtered = library.filter { file ->
                    val id = file.nameWithoutExtension
                    val row = index[id]
                    val live = id == locked
                    val info = if (live) liveTitle else row?.titleInfo
                    val name = if (query.isBlank()) "" else info?.automatic(m::alias).orEmpty()
                    (!favorites || m.pref("favorite.$id")) &&
                        (!unsynced || !m.sync.enabled || m.sync.badge(id,id==locked || id in m.parts)!="Synced") &&
                        (if (live) liveMatches else when (port) { 1 -> (row?.wh1 ?: 0.0)>0; 2 -> (row?.wh2 ?: 0.0)>0; else -> true }) &&
                        (query.isBlank() || m.partTitle(id, m.recordingName(id).ifBlank { name }).contains(query.trim(),true) || name.contains(query.trim(),true) || info?.labels?.any { it.contains(query.trim(),true) } == true || m.recordingName(id).contains(query.trim(),true))
                }
                val ordered = when(order) {
                    "Oldest" -> filtered.asReversed()
                    "Energy" -> filtered.sortedByDescending { index[it.nameWithoutExtension]?.total }
                    "Duration" -> filtered.sortedByDescending { index[it.nameWithoutExtension]?.seconds }
                    else -> filtered
                }
                ordered.sortedByDescending { it.nameWithoutExtension == locked }
            }
        }
    }
    val filterSummary = listOfNotNull(order, if (port != 0) "OUT$port" else null,
        if (favorites) "Favourites" else null, if (unsynced && m.sync.enabled) "Unsynced" else null,
        query.trim().takeIf { it.isNotEmpty() }?.let { "“$it”" }).joinToString(" · ")
    val eligible =
        remember(files, locked, m.parts.toSet()) {
            files.map { it.nameWithoutExtension }.filter { it != locked && it !in m.parts }.toSet()
        }
    var chosen by remember { mutableStateOf(setOf<String>()) }
    var confirm by remember { mutableStateOf(false) }
    val selected = remember(chosen, eligible) { chosen.intersect(eligible) }
    var renameId by rememberSaveable { mutableStateOf<String?>(null) }

    var mergeRequest by remember { mutableStateOf(setOf<String>()) }
    val scope = rememberCoroutineScope()
    var selecting by remember { mutableStateOf(false) }
    val sync = m.sync
    var requested by remember(sync.enabled) { mutableStateOf(false) }
    var prompt by remember(sync.enabled) { mutableStateOf(false) }
    val available = !sync.busy && !m.merging
    LaunchedEffect(requested, sync.busy, sync.status) {
        if (requested && !sync.busy && sync.status == "Sync complete") {
            kotlinx.coroutines.delay(3000)
            requested = false
        }
    }
    fun cancelSelection() {
        renameId = null
        chosen = emptySet()
        selecting = false
    }
    androidx.activity.compose.BackHandler(enabled = selecting) { cancelSelection() }
    HistoryLayout(if (requested) sync.status else "", sync.busy, { requested = false }) {
        if (!selecting && searching) Row(full,verticalAlignment=Alignment.CenterVertically) {
            val focus = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(Unit) {
                focus.requestFocus()
                keyboard?.show()
            }
            OutlinedTextField(query,{query=it},singleLine=true,modifier=Modifier.weight(1f).focusRequester(focus),
                placeholder={ Text("Name or device") },trailingIcon={
                    IconButton({ query=""; searching=false }) { Icon(Icons.Default.Close,"Close search") }
                })
            Box {
                TextButton({filters=true}, Modifier.semantics { stateDescription = filterSummary }) { Text(order) }
                DropdownMenu(filters,{filters=false}) {
                    listOf("Newest","Oldest","Duration","Energy").forEach { option ->
                        DropdownMenuItem({Text(if (order == option) "✓ $option" else option)},{
                            order=option; m.set("library.order",option); filters=false
                        })
                    }
                    HorizontalDivider()
                    listOf("Any output","OUT1","OUT2").forEachIndexed { i,label ->
                        DropdownMenuItem({Text(if (port==i) "✓ $label" else label)},{port=i;filters=false})
                    }
                    DropdownMenuItem({Text(if (favorites) "✓ Favourites only" else "Favourites only")},{favorites=!favorites;filters=false})
                    if (m.sync.enabled) DropdownMenuItem({Text(if (unsynced) "✓ Unsynced only" else "Unsynced only")},{unsynced=!unsynced;filters=false})
                    DropdownMenuItem({Text("Clear filters")},{query=""; favorites=false; unsynced=false; port=0;filters=false})
                }
            }
        }
        if (!selecting) {
            BoxWithConstraints(full) {
                val title = if(files.size==1) "1 recording" else "${files.size} recordings"
                val scheme = MaterialTheme.colorScheme
                val select = { prompt = false; renameId = null; selecting = true }
                val canSelect = eligible.isNotEmpty()
                val titleStyle = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = androidx.compose.ui.text.font.FontWeight.SemiBold
                )
                val titleWidth = measure.measure(title, titleStyle, softWrap = false).size.width
                val labels = if (canSelect) listOf("Open CSV", "Select") else listOf("Open CSV")
                val buttonWidth = labels.sumOf {
                    measure.measure(it, MaterialTheme.typography.labelLarge, softWrap = false).size.width
                }
                val padding = 48 + (if (sync.enabled) 48 else 0) + (if (canSelect) 52 else 20)
                val compact = titleWidth + buttonWidth + with(androidx.compose.ui.platform.LocalDensity.current) {
                    (padding + 24).dp.roundToPx()
                } > constraints.maxWidth
                Row(full.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                    val iconSpace = 48.dp * (1 + (if (sync.enabled) 1 else 0) + labels.size)
                    Text(title, Modifier.widthIn(max = (this@BoxWithConstraints.maxWidth - iconSpace).coerceAtLeast(0.dp)), style = titleStyle,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    IconButton({searching=!searching}) {
                        Icon(Icons.Default.Search,"Search and filter recordings",tint=scheme.primary)
                    }
                    if (sync.enabled) {
                        IconButton({
                            if (sync.trusted) {
                                requested = true
                                sync.manual("")
                            } else prompt = !prompt
                        }, enabled = available, colors = IconButtonDefaults.iconButtonColors(contentColor = scheme.primary)) {
                            if (sync.busy) CircularProgressIndicator(
                                Modifier.size(18.dp).semantics { contentDescription = "Syncing" },
                                color = scheme.primary, strokeWidth = 2.dp)
                            else Icon(painterResource(R.drawable.sync_arrows), "Sync now", Modifier.size(18.dp))
                        }
                    }
                    Spacer(Modifier.weight(1f))
                    if (compact) {
                        IconButton({ host.openCsv() }) {
                            Icon(painterResource(R.drawable.open_folder), "Open CSV", Modifier.size(20.dp), scheme.primary)
                        }
                        if (canSelect) FilledTonalIconButton(select) {
                            Icon(painterResource(R.drawable.select_recording), "Select", Modifier.size(20.dp))
                        }
                    } else {
                        TextButton({ host.openCsv() }, contentPadding = PaddingValues(horizontal = 8.dp)) {
                            Icon(painterResource(R.drawable.open_folder), null, Modifier.size(18.dp))
                            Spacer(Modifier.width(6.dp))
                            Text("Open CSV", maxLines = 1)
                        }
                        if (canSelect) FilledTonalButton(select, contentPadding = PaddingValues(horizontal = 14.dp)) {
                            Text("Select", maxLines = 1)
                        }
                    }
                }
            }
        } else {
            val editing = renameId != null && selected.singleOrNull() == renameId
            val all = selected == eligible && eligible.isNotEmpty()
            val bulkLabel = if (all) "Deselect all" else "Select all"
            val toggleAll: () -> Unit = { chosen = if (all) emptySet() else eligible }
            BoxWithConstraints(full) {
                val overflow = maxWidth < 144.dp + scaled(154)
                val count = "${selected.size} of ${files.size} selected"
                Row(full.heightIn(min = 48.dp).background(
                    MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.55f),
                    RoundedCornerShape(16.dp),
                ), verticalAlignment = Alignment.CenterVertically) {
                    IconButton({ cancelSelection() }) {
                        Icon(Icons.Default.Close, "Exit selection", Modifier.size(20.dp))
                    }
                    BoxWithConstraints(Modifier.weight(1f)) {
                        val style = MaterialTheme.typography.titleMedium
                        val measurer = rememberTextMeasurer()
                        val label = listOf(count, "${selected.size} selected").firstOrNull {
                            measurer.measure(it, style, softWrap = false).size.width <= constraints.maxWidth
                        } ?: selected.size.toString()
                        Text(
                            label,
                            modifier = if (label == count) Modifier else
                                Modifier.clearAndSetSemantics { contentDescription = count },
                            style = style,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!editing) {
                        if (overflow) {
                            var menu by remember { mutableStateOf(false) }
                            Box {
                                IconButton({ menu = true }, enabled = !m.merging) {
                                    Icon(Icons.Default.MoreVert, "Selection actions")
                                }
                                DropdownMenu(menu, { menu = false }) {
                                    DropdownMenuItem(
                                        text = { Text(bulkLabel) },
                                        enabled = eligible.isNotEmpty(),
                                        onClick = {
                                            menu = false
                                            toggleAll()
                                        },
                                    )
                                    if (selected.size >= 2)
                                        DropdownMenuItem(
                                            text = { Text("Merge") },
                                            onClick = {
                                                menu = false
                                                mergeRequest = selected
                                            },
                                        )
                                }
                            }
                        } else {
                            TextButton(
                                toggleAll,
                                enabled = !m.merging && eligible.isNotEmpty(),
                                contentPadding = PaddingValues(horizontal = 8.dp),
                            ) {
                                Text(bulkLabel)
                            }
                            if (selected.size >= 2)
                                FilledTonalButton(
                                    { mergeRequest = selected },
                                    enabled = !m.merging,
                                    contentPadding = PaddingValues(horizontal = 8.dp),
                                ) {
                                    Text("Merge")
                                }
                        }
                        if (selected.size == 1)
                            IconButton({ renameId = selected.single() }, enabled = !m.merging) {
                                Icon(painterResource(R.drawable.edit_recording), "Rename", Modifier.size(20.dp),
                                    if (m.merging) LocalContentColor.current else MaterialTheme.colorScheme.primary)
                            }
                        IconButton(
                            { confirm = true },
                            enabled = !m.merging && selected.isNotEmpty(),
                            colors =
                                IconButtonDefaults.iconButtonColors(
                                    contentColor = MaterialTheme.colorScheme.error
                                ),
                        ) {
                            Icon(painterResource(R.drawable.delete_recording), "Delete", Modifier.size(20.dp))
                        }
                    }
                }
            }
            if (editing)
                RenameEditor(
                    selected.single(),
                    null,
                    { renameId = null },
                    { cancelSelection() },
                )
        }
        if (prompt && sync.enabled && !sync.trusted) {
            var code by remember { mutableStateOf("") }
            androidx.activity.compose.BackHandler { prompt = false }
            NasField("Six-digit verification code", code, available, KeyboardType.NumberPassword) {
                code = it.filter { digit -> digit in '0'..'9' }.take(6)
            }
            Line {
                Spacer(Modifier.weight(1f))
                TextButton({ prompt = false }) { Text("Cancel") }
                FilledTonalButton({
                    requested = true
                    sync.manual(code)
                    prompt = false
                }, enabled = available && code.length == 6) { Text("Sync now") }
            }
        }
        if (!selecting && (favorites || (unsynced && sync.enabled) || port != 0 || order != "Newest" || (!searching && query.isNotEmpty())))
            TextButton({ if (searching) filters=true else searching=true }) {
                Text("$filterSummary · Edit filters", maxLines=2, overflow=TextOverflow.Ellipsis)
            }
        if (files.isEmpty()) Small(if (library.isEmpty()) "Cable sessions save automatically." else "No matching recordings")
        LazyColumn(
            state = scroll,
            verticalArrangement = Arrangement.spacedBy(8.dp),
            contentPadding = PaddingValues(bottom = 16.dp),
        ) {
            items(files, key = { it.name }) { file ->
                val id = file.nameWithoutExtension
                val active = id == locked
                var open by rememberSaveable(id) { mutableStateOf(false) }
                var failed by remember { mutableStateOf(false) }
                val live = if (active) model().segment else null
                val summary by produceState<CardSummary?>(m.previews.peek(file), id, active, m.historyVersion) {
                    if (!active) {
                        value = withContext(Dispatchers.IO) {
                            runCatching { m.previews.load(file, m::load) }.getOrNull()
                        }
                        failed = value == null
                    }
                }
                val rec = if (live != null) remember(live, live.samples) { CardSummary(live) } else summary
                val protected = active || id in m.parts
                val time = rec?.time ?: remember(file) { file.lastModified() }
                val timestamp = remember(time) { recordingTimeLabel(time) }
                val custom = model().recordingName(id).trim()
                val automatic = when {
                    failed -> "Unable to read session"
                    rec == null -> "Loading recording"
                    else -> rec.titleInfo.automatic(m::alias)
                }
                val name = m.partTitle(id, if (rec == null) automatic else custom.ifBlank { automatic })
                val expanded = !selecting && open && rec != null
                val surface = MaterialTheme.colorScheme.surfaceContainer
                val teal = ink(0)
                Surface(
                    modifier = Modifier.padding(bottom = if (expanded) 12.dp else 0.dp).animateContentSize(),
                    shape = RoundedCornerShape(16.dp),
                    color = if(selecting && id in selected) MaterialTheme.colorScheme.secondaryContainer else if (expanded) teal.copy(alpha = 0.07f).compositeOver(surface) else surface,
                    border = if (expanded) BorderStroke(1.5.dp, teal.copy(alpha = 0.55f)) else null,
                ) {
                    Column {
                        Row(full, verticalAlignment = Alignment.CenterVertically) {
                            if (protected && selecting)
                                Box(
                                    Modifier.padding(start = 6.dp).size(48.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    RecordingLock(active)
                                }
                            else if (selecting)
                                Checkbox(
                                    id in selected,
                                    {
                                        renameId = null
                                        chosen = if (it) chosen + id else chosen - id
                                    },
                                    enabled = !m.merging,
                                    modifier = Modifier.padding(start = 6.dp),
                                )
                            Row(
                                Modifier.weight(1f)
                                    .combinedClickable(
                                        enabled =
                                            if (selecting) !protected && !m.merging
                                            else rec != null,
                                        onLongClick =
                                            if (m.merging || selecting && protected) null
                                            else if (protected) ({ renameId = id })
                                            else {
                                                {
                                                    renameId = null
                                                    selecting = true
                                                    chosen = chosen + id
                                                }
                                            },
                                        onLongClickLabel = if (protected) "Rename recording" else "Select recording",
                                        onClickLabel =
                                            if (selecting) "Toggle selection"
                                            else if (open) "Collapse session" else "Expand session",
                                        onClick = {
                                            if (selecting) {
                                                renameId = null
                                                chosen =
                                                    if (id in selected) chosen - id else chosen + id
                                            } else {
                                                renameId = null
                                                open = !open
                                            }
                                        },
                                    )
                                    .padding(
                                        start = if (selecting) 4.dp else 16.dp,
                                        end = 16.dp,
                                        top = 10.dp,
                                        bottom = 10.dp,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(
                                    Modifier.weight(1f),
                                    verticalArrangement = Arrangement.spacedBy(2.dp),
                                ) {
                                    val total = rec?.let { it.total.f(3) + " Wh" } ?: "—"
                                    val duration =
                                        rec?.let { recordingDuration(it.seconds) } ?: "—"
                                    val first = "OUT1  " + (rec?.let { it.wh1.f(3) + " Wh" } ?: "—")
                                    val second =
                                        "OUT2  " + (rec?.let { it.wh2.f(3) + " Wh" } ?: "—")
                                    val muted = MaterialTheme.colorScheme.onSurfaceVariant
                                    val small = MaterialTheme.typography.bodySmall
                                    val title = MaterialTheme.typography.titleMedium
                                    BoxWithConstraints(full) {
                                        val narrow = maxWidth < scaled(260)
                                        val stackOutputs = maxWidth < scaled(216)
                                        val stackedTime = maxWidth < scaled(310)
                                        val combinedWidth = minOf(scaled(94), maxWidth * 0.46f)
                                        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                            val heading: @Composable () -> Unit = {
                                                Row(
                                                    full,
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement =
                                                        Arrangement.spacedBy(4.dp),
                                                ) {
                                                    if (m.sync.enabled) {
                                                        val state = m.sync.badge(id, protected)
                                                        val drawable = when (state) {
                                                            "Synced" -> R.drawable.sync_verified
                                                            "Syncing" -> R.drawable.sync_arrows
                                                            "Sync failed" -> R.drawable.sync_error
                                                            "Pending sync" -> R.drawable.sync_pending
                                                            else -> R.drawable.sync_waiting
                                                        }
                                                        val tint = when (state) {
                                                            "Synced" -> recordingGreen()
                                                            "Sync failed" -> MaterialTheme.colorScheme.error
                                                            else -> muted
                                                        }
                                                        Icon(painterResource(drawable), state, Modifier.size(18.dp), tint = tint)
                                                    }
                                                    if (m.pref("favorite.$id")) Icon(Icons.Default.Star,"Favourite",Modifier.size(16.dp),tint=ink(1))
                                                    Text(
                                                        name,
                                                        Modifier.weight(1f, fill = false),
                                                        style = title,
                                                        maxLines = 2,
                                                        overflow = TextOverflow.Ellipsis,
                                                    )
                                                    if (!selecting) {
                                                        if (protected) RecordingLock(active)
                                                        Icon(
                                                            if (open) Icons.Default.KeyboardArrowUp
                                                            else Icons.Default.KeyboardArrowDown,
                                                            if (open) "Collapse session"
                                                            else "Expand session",
                                                            Modifier.size(18.dp),
                                                            tint = muted,
                                                        )
                                                    }
                                                }
                                            }
                                            // Keep the original two-column layout when the name or total needs more space.
                                            val available = this@BoxWithConstraints.maxWidth
                                            val showPreview = !selecting && !stackedTime && rec != null && rec.samples > 1 &&
                                                with(androidx.compose.ui.platform.LocalDensity.current) {
                                                    val nameWidth = measure.measure(name, title, maxLines = 1).size.width.toDp()
                                                    val icons = 22.dp + (if (protected) 22.dp else 0.dp) +
                                                        (if (m.sync.enabled) 22.dp else 0.dp)
                                                    nameWidth + icons + scaled(150) + 8.dp <= available &&
                                                        measure.measure(timestamp, small.copy(fontFeatureSettings = "tnum"))
                                                            .size.width.toDp() <= scaled(114)
                                                }
                                            val cardSpacing = Arrangement.spacedBy(4.dp)
                                            if (showPreview) {
                                                Column(verticalArrangement = cardSpacing) {
                                                    Line {
                                                        Box(Modifier.weight(1f)) { heading() }
                                                        Row(Modifier.width(scaled(150)),
                                                            horizontalArrangement = Arrangement.End,
                                                            verticalAlignment = Alignment.CenterVertically) {
                                                            Reading("Combined", style = small, color = muted)
                                                            Spacer(Modifier.width(5.dp))
                                                            Reading(total, style = title)
                                                        }
                                                    }
                                                    Box(full) {
                                                        Line {
                                                            Reading(timestamp, Modifier.weight(1f), small, muted, TextAlign.Start)
                                                            Reading(duration, Modifier.width(scaled(76)), small, muted)
                                                        }
                                                        // Only the text determines the height of this row.
                                                        Box(Modifier.matchParentSize().padding(start = maxOf(scaled(120), available / 2 + 14.dp), end = scaled(84)),
                                                            contentAlignment = Alignment.Center) {
                                                            RecordingSparkline(rec.points,
                                                                Modifier.widthIn(max = 100.dp).fillMaxWidth().heightIn(max = 14.dp).fillMaxHeight()
                                                                    .semantics {
                                                                        contentDescription = "Power preview for $name"
                                                                        if (rec.points.any { it.gap }) stateDescription = "Contains recording interruptions"
                                                                    }
                                                                    .then(if (selecting || rec.samples == 0) Modifier else Modifier.combinedClickable(
                                                                        onClickLabel="View graph for $name",
                                                                        onLongClickLabel=if (protected) "Rename recording" else "Select recording",
                                                                        onLongClick={
                                                                            if (!m.merging) {
                                                                                if (protected) renameId=id
                                                                                else { renameId=null; selecting=true; chosen=chosen+id }
                                                                            }
                                                                        }
                                                                    ) {
                                                                        host.viewSession(file,"$timestamp · $name",live)
                                                                    }))
                                                        }
                                                    }
                                                }
                                            } else {
                                                if (narrow) heading()
                                                Row(full, verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                                    Column(Modifier.weight(1f), verticalArrangement = cardSpacing) {
                                                        if (!narrow) heading()
                                                        if (stackedTime) {
                                                            Reading(timestamp, full, small, muted, TextAlign.Start)
                                                            Reading(duration, full, small, muted, TextAlign.Start)
                                                        } else Line {
                                                            Reading(timestamp, Modifier.weight(1f), small, muted, TextAlign.Start)
                                                            Reading(duration, Modifier.width(scaled(76)), small, muted)
                                                        }
                                                    }
                                                    Column(Modifier.width(combinedWidth), verticalArrangement = cardSpacing,
                                                        horizontalAlignment = Alignment.End) {
                                                        Reading("Combined", full, small, muted)
                                                        Reading(total, full, title)
                                                    }
                                                }
                                            }
                                            if (stackOutputs) {
                                                Reading(first, full, small, ink(0), TextAlign.Start)
                                                Reading(
                                                    second,
                                                    full,
                                                    small,
                                                    ink(1),
                                                    TextAlign.Start,
                                                )
                                            } else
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
                            }
                        }
                        if (protected && !active) {
                            Column(full.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                                Text("Previous segment", style = MaterialTheme.typography.labelMedium)
                                if (expanded) Small("Part of the current session. Selection and deletion unlock when recording ends.")
                            }
                        }
                        // Keep the editor keyed to this ID even if a checkpoint or rollover
                        // changes the card from active to saved while the user is typing.
                        if (!selecting && renameId == id) {
                            Column(full.padding(horizontal = 16.dp).padding(bottom = 12.dp)) {
                                RenameEditor(id, rec?.titleInfo, { renameId = null }, { renameId = null })
                            }
                        }
                        if (expanded) {
                            val detail by produceState<Recording?>(null, id, active, m.historyVersion) {
                                if (!active) value = withContext(Dispatchers.IO) {
                                    runCatching { m.load(file) }.getOrNull()
                                }
                                if (!active && value == null) failed = true
                            }
                            val recording = live ?: detail
                            if (recording == null) {
                                Small(if (failed) "Unable to read recording" else "Loading recording…")
                            } else Column(
                                full.padding(horizontal = 16.dp).padding(bottom = 12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                HorizontalDivider()
                                FlowRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Button(
                                        contentPadding = PaddingValues(horizontal = 12.dp),
                                        onClick = {
                                            host.viewSession(file, "$timestamp · $name", recording)
                                        },
                                        modifier = Modifier.semantics { contentDescription = "View graph for $name" },
                                        enabled = recording.rows.isNotEmpty(),
                                    ) { Text("View graph") }
                                    FilledTonalButton({ host.export(if (active) recording.snapshot() else recording) }, Modifier.semantics { contentDescription = "Export $name as CSV" }, contentPadding = PaddingValues(horizontal = 12.dp)) {
                                        Text("Export CSV")
                                    }
                                    val favorite=m.pref("favorite.$id")
                                    Row {
                                        IconToggleButton(favorite, { m.set("favorite.$id", it) }) {
                                            Icon(Icons.Default.Star, if (favorite) "Unfavourite" else "Favourite",
                                                tint = if (favorite) ink(1) else MaterialTheme.colorScheme.onSurfaceVariant)
                                        }
                                        if (renameId != id) IconButton({ renameId = id }, enabled = !m.merging) {
                                            Icon(painterResource(R.drawable.edit_recording), "Rename", Modifier.size(20.dp))
                                        }
                                        Box {
                                            var showing by remember(id) { mutableStateOf(false) }
                                            fun copy(label: String, value: String) {
                                                showing = false
                                                m.getSystemService(ClipboardManager::class.java)
                                                    .setPrimaryClip(ClipData.newPlainText(label, value))
                                                if (android.os.Build.VERSION.SDK_INT < 33) host.toast("$label copied")
                                            }
                                            IconButton({ showing = true }) {
                                                Icon(Icons.Default.MoreVert, "Recording options")
                                            }
                                            DropdownMenu(showing, { showing = false }) {
                                                DropdownMenuItem(
                                                    text = { Text("Copy Recording ID") },
                                                    onClick = { copy("Recording ID", id.lowercase()) },
                                                )
                                                DropdownMenuItem(
                                                    text = {
                                                        Column(Modifier.widthIn(max = 224.dp)) {
                                                            Text("Copy Synology Filename")
                                                            if (sync.syncedFilename(id) == null) Small(when {
                                                                !sync.enabled -> "Recording sync is disabled"
                                                                active -> "Available after recording finishes and syncs"
                                                                sync.badge(id, protected) == "Sync failed" -> "Available after a successful retry"
                                                                else -> "Waiting for synchronization"
                                                            })
                                                        }
                                                    },
                                                    enabled = sync.syncedFilename(id) != null,
                                                    onClick = {
                                                        showing = false
                                                        sync.syncedFilename(id)?.let { copy("Synology filename", it) }
                                                    },
                                                )
                                            }
                                        }
                                    }
                                }
                                Chart(recording, history = true)
                                Stats(recording)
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
            if (m.sync.enabled)
                "Delete from this phone, the NAS and all synced devices? Offline devices apply the deletion when they sync."
            else "This permanently removes the selected recordings from this phone.",
            "Delete",
            { confirm = false },
        ) {
            m.delete(selected)
            cancelSelection()
        }
}

@Composable
private fun HistoryLayout(status: String, busy: Boolean, dismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    Box(Modifier.widthIn(max = 840.dp).fillMaxSize().padding(horizontal = 16.dp)) {
        Column(Modifier.fillMaxSize(), content = content)
        if (status.isNotBlank()) {
            Snackbar(
                modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = 12.dp)
                    .semantics { liveRegion = LiveRegionMode.Polite },
                dismissAction = if (busy) null else {
                    { IconButton(dismiss) { Icon(Icons.Default.Close, "Dismiss sync status") } }
                },
            ) { Text(status) }
        }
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
private fun PreferenceCard(content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer, modifier = full) {
        Column(content = content)
    }
}

@Composable
private fun PreferenceGroup(
    title: String,
    icon: Int,
    summary: String,
    openPage: (() -> Unit)? = null,
    body: @Composable ColumnScope.() -> Unit,
) {
    val m = model()
    val key = "drawer.inline"
    val expanded = openPage == null && m.text(key) == title
    val colors = MaterialTheme.colorScheme
    Column {
        ListItem(
            modifier =
                full
                    .clickable(
                        role = Role.Button,
                        onClickLabel =
                            if (openPage != null) "Open"
                            else if (expanded) "Collapse" else "Expand",
                    ) {
                        if (openPage != null) openPage()
                        else m.set(key, if (expanded) "" else title)
                    }
                    .semantics {
                        if (openPage == null)
                            stateDescription = if (expanded) "Expanded" else "Collapsed"
                    },
            colors = ListItemDefaults.colors(containerColor = colors.surfaceContainer),
            leadingContent = { Icon(painterResource(icon), null, tint = colors.primary) },
            headlineContent = { Text(title, style = MaterialTheme.typography.titleMedium) },
            supportingContent = {
                Text(
                    summary,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            trailingContent = {
                Icon(
                    if (openPage != null) Icons.AutoMirrored.Filled.KeyboardArrowRight
                    else if (expanded) Icons.Default.KeyboardArrowUp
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

@Composable
private fun BackgroundRecording() {
    val m = model()
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainerHigh,
        modifier = full,
    ) {
        Column(full.padding(horizontal = 16.dp, vertical = 6.dp)) {
            Toggle("Background recording", m.backgroundEnabled, detail = m.recordingStatus()) {
                m.allowBackground(it)
            }
            if (!m.backgroundEnabled) {
                Small("Leaving the app saves the recording and disconnects Bluetooth.")
            }
            if (m.canStop) {
                FilledTonalButton(onClick = { m.radio.stop() }, modifier = full,colors=ButtonDefaults.filledTonalButtonColors(containerColor=colors.errorContainer,contentColor=colors.onErrorContainer)) {
                    Text("Stop recording & disconnect")
                }
                Small("Saves and disconnects. Charging continues.")
            }
            if (m.saveError)
                Text(
                    "Could not save the recording. Free up space and retry before closing the app.",
                    color = colors.error,
                )
        }
    }
}

enum class SettingsPage(val title: String) {
    Activity("Recording activity"),
    Sync("Recording sync"),
}

private fun activitySummary(m: Monitor): String {
    val threshold = ActivitySetting.Threshold
    val timeout = ActivitySetting.Timeout
    return if (m.pref("idleEnabled", true))
        "${threshold.display(m.setting(threshold))} · ${timeout.display(m.setting(timeout))} idle"
    else "Continuous recording"
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsDetail(page: SettingsPage, close: () -> Unit, back: () -> Unit) {
    androidx.activity.compose.BackHandler(onBack = back)
    Scaffold(
        modifier = Modifier.fillMaxSize().semantics { paneTitle = page.title },
        topBar = {
            TopAppBar(
                title = { Text(page.title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    if (page == SettingsPage.Sync) {
                        NasMenu(LocalHost.current.nas)
                        IconButton(close) { Icon(Icons.Default.Close, "Close settings") }
                    }
                },
                navigationIcon = {
                    IconButton(back) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to settings")
                    }
                },
            )
        },
    ) { padding ->
        Box(
            Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding).imePadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                Modifier.widthIn(max = 640.dp)
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp, 8.dp, 16.dp, 32.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (page == SettingsPage.Sync) NasSettings(LocalHost.current.nas)
                else {
                    val m = model()
                    val enabled = m.pref("idleEnabled", true)
                    ActivityDetail(activitySummary(m))
                    Panel {
                    SettingsHeading("Automatic recording")
                    Toggle(
                        "Automatic idle detection",
                        enabled,
                        activityDetail = true,
                        detail =
                            if (enabled) "Start and stop recordings based on power use."
                            else "Record continuously, even when both outputs are idle.",
                    ) {
                        m.set("idleEnabled", it)
                    }
                    if(enabled) IdleOption(ActivitySetting.Threshold)
                    }
                    if (enabled) {
                        Panel {
                        SettingsHeading("Timing")
                        IdleOption(ActivitySetting.Confirmation)
                        IdleOption(ActivitySetting.Timeout)
                        }
                        Panel {
                        Text(
                            "Recording buffers",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.semantics { heading() },
                        )
                        IdleOption(ActivitySetting.Before)
                        IdleOption(ActivitySetting.After)
                        if (m.policy().after > m.policy().timeout)
                            ActivityDetail(
                                "Live recording ends at the idle timeout."
                            )
                        Toggle(
                            "Discard idle-only recordings",
                            m.pref("idleDiscard", true),
                            activityDetail = true,
                            detail = "Skip recordings that never reach confirmed activity.",
                        ) {
                            m.set("idleDiscard", it)
                        }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun Preferences(navigate: (SettingsPage) -> Unit) {
    val m = model()
    val r = m.radio
    val host = LocalHost.current
    var forget by remember { mutableStateOf(false) }
    SettingsHeading("Recording")
    BackgroundRecording()
    PreferenceCard {
        PreferenceGroup(
            "Recording activity",
            R.drawable.settings_auto_record,
            activitySummary(m),
            { navigate(SettingsPage.Activity) },
        ) {}
        val nas = host.nas
        val sync = nas.sync
        val summary = when {
            sync.enabled -> sync.summaryLabel()
            nas.hasSaved -> "Sync off"
            else -> "Set up Synology NAS"
        }
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        PreferenceGroup(
            "Recording sync",
            R.drawable.settings_nas,
            summary,
            { navigate(SettingsPage.Sync) },
        ) {}
    }
    SettingsHeading("Preferences")
    val theme = m.text("theme", "System")
    val dynamic = m.pref("dynamic", true)
    PreferenceCard {
        PreferenceGroup(
            "Appearance",
            R.drawable.settings_theme,
            theme + " · " + if (dynamic) "Wallpaper colors" else "Cuktech colors",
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
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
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
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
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
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        PreferenceGroup("Storage", R.drawable.settings_report, "Recording previews") {
            val cacheScope = rememberCoroutineScope()
            var clearing by remember { mutableStateOf(false) }
            var result by remember { mutableStateOf("") }
            Small("Clears generated previews and summaries. Recordings and sync settings are kept.")
            TextButton({
                clearing = true
                result = ""
                cacheScope.launch {
                    m.lastIndex = emptyMap()
                    val cleared = withContext(Dispatchers.IO) { m.previews.clear() }
                    result = if (cleared) "Cache cleared" else "Could not clear all previews"
                    clearing = false
                }
            }, enabled = !clearing) { Text(if (clearing) "Clearing…" else "Clear cache") }
            if (result.isNotEmpty()) Small(result)
        }
    }
    SettingsHeading("Help")
    PreferenceCard {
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
        HorizontalDivider(Modifier.padding(horizontal = 16.dp))
        PreferenceGroup("About", R.drawable.settings_about_app, "Version ${BuildConfig.VERSION_NAME}") {
            Title("Cuktech for Android")
            Small("For CUKTECH 10 Cable Ultra · C2C615U")
        }
    }

}

@Composable
private fun IdleOption(option: ActivitySetting) {
    val m = model()
    var open by remember { mutableStateOf(false) }
    var draft by rememberSaveable(option.key) { mutableStateOf<String?>(null) }
    val description =
        when (option) {
            ActivitySetting.Threshold -> "Either output counts as active above this wattage."
            ActivitySetting.Confirmation ->
                "Power must stay above the threshold this long to start recording."
            ActivitySetting.Timeout -> "End the recording after both outputs stay idle this long."
            ActivitySetting.Before -> "Keep this much time before the first active reading."
            ActivitySetting.After -> "Keep this much time after the last active reading."
        }
    val current = m.setting(option)
    val raw = draft
    if (raw != null) {
        val parsed = option.parse(raw)
        val watts = option == ActivitySetting.Threshold
        androidx.activity.compose.BackHandler { draft = null }
        Column(full, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            ActivityDetail(description)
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
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(option.label, style = MaterialTheme.typography.bodyLarge)
                ActivityDetail(description)
            }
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
