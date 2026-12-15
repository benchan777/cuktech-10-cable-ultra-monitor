package app.cuktech

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class SignalSpacingTest {
    @get:Rule val ui = createComposeRule()

    @Test
    fun compactStableSignal() {
        val m = RuntimeEnvironment.getApplication() as Monitor
        val port = Port(5.0, 1.0)
        m.live.add(Row(now(), tick(), port, port, null))
        m.radio.rssi = -45
        ui.setContent {
            CompositionLocalProvider(LocalApp provides m, LocalPulse provides m.revision) {
                MaterialTheme { ConnectionMenu() }
            }
        }
        fun position(dbm: Int): Float {
            val status =
                ui.onNodeWithText("Connected", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .boundsInRoot
            val signal =
                ui.onNodeWithText("$dbm dBm", useUnmergedTree = true)
                    .fetchSemanticsNode()
                    .boundsInRoot
            assertEquals(with(ui.density) { 6.dp.toPx() }, signal.left - status.right, 1f)
            return signal.left
        }
        val initial = position(-45)
        ui.runOnIdle {
            m.radio.rssi = -101
            m.changed()
        }
        assertEquals(initial, position(-101), 0f)
    }
}
