package app.cuktech.viewer

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.*

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AxisEditor(
    fields: Array<String>,
    axes: List<TraceAxis>,
    dismiss: () -> Unit,
    apply: (Array<String>) -> Unit,
) {
    var draft by rememberSaveable { mutableStateOf(fields.copyOf()) }
    val valid = axes.all { draft.limits(it)?.valid() != false }
    ModalBottomSheet(
        onDismissRequest = dismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = Color(0xff192330),
        contentColor = Color(0xffc6d1df),
        dragHandle = { BottomSheetDefaults.DragHandle(color = Color(0xff8898ab)) },
    ) {
        Column(Modifier.fillMaxWidth().imePadding().padding(horizontal = 18.dp, vertical = 10.dp)) {
            Text(
                "Y-axis limits",
                fontSize = 21.sp,
                color = Color.White,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(vertical = 6.dp),
            )
            Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(
                    "Leave either limit blank for Auto. Use − and + to zoom vertically.",
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                )
                for (axis in axes) {
                    val m = axis.metric
                    val index = m.column * 2
                    val manual = draft.limits(axis)
                    val error = manual?.valid() == false
                    fun set(range: AxisLimits?) {
                        draft =
                            draft.copyOf().apply {
                                this[index] = range?.let { axisNumber(it.low) }.orEmpty()
                                this[index + 1] = range?.let { axisNumber(it.high) }.orEmpty()
                            }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                m.title + " · " + m.unit,
                                color = m.tint,
                                lineHeight = 18.sp,
                                fontWeight = FontWeight.SemiBold,
                                fontSize = 14.sp,
                            )
                            if (manual == null)
                                Text(
                                    displayNumber(axis.bottom, axis.step) +
                                        " – " +
                                        displayNumber(axis.top, axis.step),
                                    color = Color(0xffb2c0d2),
                                    fontSize = 12.sp,
                                    lineHeight = 16.sp,
                                )
                        }
                        for (zoom in listOf(false, true)) {
                            val base = manual ?: AxisLimits(axis.bottom, axis.top)
                            val next = base.resized(if (zoom) .5 else 2.0)
                            IconButton(
                                onClick = { set(next) },
                                enabled = !error && next.valid(),
                                modifier =
                                    Modifier.size(44.dp).semantics {
                                        contentDescription =
                                            (if (zoom) "Zoom in " else "Zoom out ") + m.title
                                    },
                            ) {
                                Text(if (zoom) "+" else "−", fontSize = 20.sp, color = m.tint)
                            }
                        }
                        TextButton(
                            onClick = { set(null) },
                            contentPadding = PaddingValues(0.dp),
                            modifier =
                                Modifier.width(48.dp).semantics {
                                    contentDescription = "Auto " + m.title
                                },
                        ) {
                            Text("Auto", color = if (manual == null) Color.LightGray else m.tint)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (j in 0..1) {
                            val label = if (j == 0) "Minimum" else "Maximum"
                            val hint =
                                "Auto (" +
                                    displayNumber(
                                        if (j == 0) manual?.low ?: axis.bottom
                                        else manual?.high ?: axis.top,
                                        axis.step,
                                    ) +
                                    ")"
                            Column(Modifier.weight(1f)) {
                                Text(label, fontSize = 12.sp, color = Color(0xffbfccdc))
                                OutlinedTextField(
                                    value = draft[index + j],
                                    onValueChange = { input ->
                                        draft = draft.copyOf().apply { this[index + j] = input }
                                    },
                                    modifier =
                                        Modifier.fillMaxWidth().semantics {
                                            contentDescription = m.title + " " + label
                                        },
                                    placeholder = { Text(hint, fontSize = 12.sp, maxLines = 1) },
                                    singleLine = true,
                                    isError = error,
                                    keyboardOptions =
                                        KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                    colors =
                                        OutlinedTextFieldDefaults.colors(
                                            focusedTextColor = Color.White,
                                            unfocusedTextColor = Color.White,
                                            errorTextColor = Color.White,
                                            focusedBorderColor = m.tint,
                                            focusedLabelColor = m.tint,
                                            cursorColor = m.tint,
                                            unfocusedBorderColor = Color(0xff69798c),
                                            unfocusedLabelColor = Color(0xffbfccdc),
                                            unfocusedPlaceholderColor = Color(0xff9cabbc),
                                            focusedPlaceholderColor = Color(0xff9cabbc),
                                            errorBorderColor = Color(0xffff9b98),
                                            errorLabelColor = Color(0xffff9b98),
                                        ),
                                )
                            }
                        }
                    }
                    if (error)
                        Text(
                            "Use valid numbers or leave blank. Maximum must exceed minimum.",
                            color = Color(0xffffaba5),
                            fontSize = 12.sp,
                            lineHeight = 16.sp,
                        )
                    Spacer(Modifier.height(6.dp))
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { draft = automaticAxes() }) {
                    Text("Auto all", color = Color(0xff76efd1))
                }
                Spacer(Modifier.weight(1f))
                TextButton(onClick = dismiss) { Text("Cancel", color = Color.LightGray) }
                Button(
                    onClick = { apply(draft) },
                    enabled = valid,
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    colors =
                        ButtonDefaults.buttonColors(
                            containerColor = Color(0xff76efd1),
                            contentColor = Color(0xff102124),
                        ),
                ) {
                    Text("Apply")
                }
            }
        }
    }
}
