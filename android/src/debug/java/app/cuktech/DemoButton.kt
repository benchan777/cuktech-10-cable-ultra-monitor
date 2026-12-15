package app.cuktech

import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable

@Composable
internal fun DemoButton(m: Monitor) {
    if (m.live.rows.isEmpty())
        TextButton(onClick = { m.demo(true) }, modifier = full) { Text("Explore demo") }
}
