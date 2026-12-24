package app.cuktech.viewer

import androidx.compose.material3.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import java.util.Locale
import kotlin.math.*
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h892dp-xxhdpi")
class ViewerTest {
    @get:Rule val rule = createAndroidComposeRule<androidx.activity.ComponentActivity>()

    @Test fun tapInsideGapThenReturnToSample() {
        val rec = app.cuktech.Recording()
        val port = app.cuktech.Port(9.0, 1.0)
        for (time in listOf(0L, 1000L, 9000L, 10000L))
            rec.add(app.cuktech.Row(time, time, port, port, null))
        val profiles = openRecording(rec, "Gap")
        rule.setContent { MaterialTheme { GraphViewer(profiles.first(), views = profiles) {} } }
        val plot = rule.onNodeWithContentDescription("Measurement plot")
        plot.performTouchInput { click(center) }
        rule.onNodeWithText("No sample").assertExists()
        rule.onNodeWithText("Excluded from energy totals", substring = true).assertExists()
        plot.performTouchInput { click(Offset(1f, center.y)) }
        rule.onNodeWithText("Sample 1 of 4").assertExists()
        rule.onNodeWithText("No sample").assertDoesNotExist()
    }

    @Test fun reviewExcludedIntervalsAndStats() {
        val rec = app.cuktech.Recording()
        val port = app.cuktech.Port(9.0, 1.0)
        for (time in listOf(0L, 1000L, 9000L, 10000L, 18000L))
            rec.add(app.cuktech.Row(time, time, port, port, null))
        val profiles = openRecording(rec, "Gaps")
        rule.setContent { MaterialTheme { GraphViewer(profiles.first(), views = profiles, reviewGaps = true) {} } }
        rule.onNodeWithText("Gap 1 of 2").assertExists()
        rule.onNodeWithText("Next").performClick()
        rule.onNodeWithText("Gap 2 of 2").assertExists()
        rule.onNodeWithText("Previous").performClick()
        rule.onNodeWithText("Gap 1 of 2").assertExists()
        rule.onNodeWithText("Range stats").performClick()
        rule.onNodeWithText("Time-weighted", substring = true).assertExists()
        rule.onNodeWithText("Done").performClick()
    }

    @Test fun liveInspectionAndResume() {
        val first = sampleData()
        rule.setContent { MaterialTheme { GraphViewer(first, streaming = true) {} } }
        val last = "Sample ${first.rows.size} of ${first.rows.size}"
        rule.onNodeWithText(last).assertExists()
        rule.onNodeWithContentDescription("Zoom in").performClick()
        rule.onNodeWithText("Go live").performClick()
        rule.onNodeWithText(last).assertExists()
        rule.onNodeWithText("Live").assertExists()
    }

    @Test fun precision() {
        Assert.assertEquals("50",graphReadout(50.0,"%"))
        Assert.assertEquals("0",graphReadout(0.0,"W"))
        Assert.assertEquals("0.123",graphReadout(0.123,"Wh"))
        Assert.assertEquals("—",graphReadout(Double.NaN,"V"))
    }

    private fun save(tag: String) {
        rule.waitForIdle()
        val bitmap =
            rule.runOnIdle {
                val v = rule.activity.window.decorView
                android.graphics.Bitmap.createBitmap(
                        v.width,
                        v.height,
                        android.graphics.Bitmap.Config.ARGB_8888,
                    )
                    .also { v.draw(android.graphics.Canvas(it)) }
            }
        File("build/graph-screens/sdk-${android.os.Build.VERSION.SDK_INT}")
            .apply { mkdirs() }
            .resolve(tag + ".png")
            .outputStream()
            .use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun sampleData(): GraphData {
        val file = File("src/test/resources/optional-a04.csv")
        if (file.exists()) return file.bufferedReader().use { readGraph(it, "A04-converted.csv") }
        val csv = buildString {
            appendLine(
                "Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)"
            )
            for (i in 0..4375) {
                val v = if (i >= 4373) .003 else (14666 + i % 27) / 1000.0
                appendLine("" + v + ",1,15,15," + i * .004 + "," + i * .00028 + "," + i * 1000)
            }
        }
        return readGraph(csv.reader(), "Test.csv")
    }

    @Test
    fun adjustYAxis() {
        val d = sampleData()
        rule.setContent { MaterialTheme { GraphViewer(d) {} } }
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Edit limits…").performClick()
        save("Limits")
        rule.onNodeWithContentDescription("Voltage Minimum").performTextReplacement("14.67")
        rule.onNodeWithText("Apply").assertIsEnabled()
        rule.onNodeWithContentDescription("Voltage Maximum").performTextReplacement("14.65")
        rule.onNodeWithText("Apply").assertIsNotEnabled()
        rule.onNodeWithContentDescription("Voltage Maximum").performTextReplacement("14.68")
        rule.onNodeWithText("Apply").performClick()
        rule.onNodeWithText("Y-axis •").assertIsDisplayed()
        save("YAxis")
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Fit all").performClick()
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Restore limits").performClick()
        rule.onNodeWithText("Y-axis •").assertIsDisplayed()
        rule.onNodeWithContentDescription("Zoom in").performClick()
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Edit limits…").performClick()
        rule.onNodeWithContentDescription("Voltage Minimum").assertTextContains("14.67")
        rule.onNodeWithContentDescription("Zoom in Voltage").performClick()
        rule.onNodeWithText("Cancel").performClick()
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Edit limits…").performClick()
        rule.onNodeWithContentDescription("Voltage Minimum").assertTextContains("14.67")
        rule.onNodeWithContentDescription("Auto Voltage").performClick()
        rule.onNodeWithContentDescription("Zoom out Current").performClick()
        rule.onNodeWithText("Auto all").performClick()
        rule.onNodeWithText("Apply").performClick()
        rule.onNodeWithText("Auto").assertIsDisplayed()
    }

    @Test
    fun focused() {
        var saved = 0
        val d = sampleData()
        rule.setContent { MaterialTheme { GraphViewer(d, save = { saved++ }) {} } }
        rule.onNodeWithText("3 off scale").assertIsDisplayed()
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Off-scale details").performClick()
        rule.onNodeWithText("Fit all samples").performClick()
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Auto").performClick()
        rule.onNodeWithText("Voltage").assertIsSelected()
        rule.onNodeWithText("Current").assertIsSelected()
        rule.onNodeWithText("Capacity").assertIsNotSelected()
        rule.onNodeWithText("Smooth").performClick().assertIsSelected()
        Assert.assertTrue(rule.activity.getSharedPreferences("graph",0).getBoolean("smooth",false))
        rule.onNodeWithText("Raw").performClick().assertIsSelected()
        save("A04")
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Fit all").performClick()
        rule.onNodeWithText("Fit all").assertIsDisplayed()
        save("A04full")
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Auto").performClick()
        rule.onNodeWithContentDescription("Measurement plot").performTouchInput {
            click(centerRight - Offset(3f, 0f))
        }
        rule.onNodeWithText("Sample 4376 of 4376").assertExists()
        rule.onNodeWithText("0.003 V").assertExists()
        rule.onNodeWithContentDescription("Graph options").performClick()
        rule.onNodeWithText("Save CSV").performClick()
        Assert.assertEquals(1, saved)
        rule.onNodeWithText("Capacity").performClick()
        rule.onNodeWithText("Resistance").performClick()
        rule.onNodeWithText("Power").assertIsSelected()
        save("A04six")
        rule.onNodeWithText("Voltage").performTouchInput { longClick() }
        rule.onNodeWithText("Current").assertIsNotSelected()
        rule.onNodeWithText("Voltage").assertIsSelected()
        rule.onNodeWithText("Voltage").performTouchInput { longClick() }
        rule.onNodeWithText("Current").assertIsSelected()
        rule.onNodeWithText("Resistance").assertIsSelected()
        rule.onNodeWithContentDescription("Recording timeline").performTouchInput {
            swipe(Offset(width * .22f, center.y), Offset(width * .73f, center.y), 300)
        }
        rule.onNodeWithText("Reset").assertIsEnabled()
        rule.onNodeWithText("Width").assertIsDisplayed()
        save("A04range")
        rule.onNodeWithText("Reset").performClick()
        rule.onNodeWithText("Reset").assertIsNotEnabled()
    }

    @Test
    @Config(qualifiers = "w892dp-h412dp-land-xxhdpi")
    fun landscape() {
        val d = sampleData()
        rule.setContent { MaterialTheme { GraphViewer(d, save = {}) {} } }
        rule.onNodeWithText("Voltage").assertIsDisplayed()
        rule.onNodeWithContentDescription("Graph options").assertIsDisplayed()
        rule.onNodeWithContentDescription("Recording timeline").assertIsDisplayed()
        save("landscape")
        rule.onNodeWithText("Capacity").performClick()
        rule.onNodeWithText("Resistance").performClick()
        save("landscapeSix")
        rule.onNodeWithContentDescription("Zoom in").performClick()
        rule.onNodeWithText("Width").assertIsDisplayed()
        rule.onNode(hasText("Width") and hasText("36m 28s")).assertIsDisplayed()
        save("landscapeSpan")
    }

    @Test
    fun viewer() {
        val csv = buildString {
            appendLine(
                "Voltage(V),Current(A),Power(W),Resistance(R),Energy(Wh),Capacity(Ah),Time(ms)"
            )
            var wh = 0.0
            var ah = 0.0
            for (i in 0..600) {
                val v = 11.987 + .02 * cos(i * .035)
                val a =
                    1 +
                        .13 * sin(i * .101) +
                        .055 * cos(i * .37) +
                        (if (i > 150 && i < 380) 1.05 else 0.0) +
                        .5 * exp(-((i - 279) / 12.0).pow(2))
                if (i > 0) {
                    wh += v * a / 3600
                    ah += a / 3600
                }
                appendLine(
                    String.format(
                        Locale.US,
                        "%.3f,%.3f,%.4f,%.4f,%.6f,%.6f,%d",
                        v,
                        a,
                        v * a,
                        v / a,
                        wh,
                        ah,
                        i * 1000,
                    )
                )
            }
        }
        val d = readGraph(csv.reader(), "Bench test.csv")
        rule.setContent {
            MaterialTheme(
                colorScheme =
                    lightColorScheme(
                        background = Color(0xfff1f5f4),
                        surface = Color.White,
                        onSurface = Color(0xff13292b),
                        onSurfaceVariant = Color(0xff506466),
                        primary = Color(0xff00695f),
                        onPrimary = Color.White,
                        primaryContainer = Color(0xffd5f4e9),
                    )
            ) {
                GraphViewer(d) {}
            }
        }
        fun checkTime(label: String, time: String) =
            rule.onNode(hasText(label) and hasText(time)).assertIsDisplayed()
        checkTime("Start", "0s")
        checkTime("End", "10m 0s")
        checkTime("Width", "10m 0s")
        rule.onNodeWithContentDescription("Zoom in").performClick()
        checkTime("Width", "5m 0s")
        rule.onNodeWithContentDescription("Zoom in").performClick()
        checkTime("Width", "2m 30s")
        rule.onNodeWithText("Reset").performClick()
        checkTime("Start", "0s")
        checkTime("End", "10m 0s")
        checkTime("Width", "10m 0s")
        save("viewer")
        fun sample() =
            rule
                .onNodeWithText("Sample ", substring = true)
                .fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                .first()
                .text
        val before = sample()
        val canvasY =
            rule.onNodeWithContentDescription("Zoom in").fetchSemanticsNode().boundsInRoot.bottom +
                250f
        rule.onRoot().performTouchInput { swipe(Offset(420f, canvasY), Offset(990f, canvasY), 400) }
        val after = sample()
        Assert.assertNotEquals(before, after)
        rule
            .onNodeWithText(
                graphDuration((d.rows[after.split(' ')[1].toInt() - 1].ms + 500) / 1000)
            )
            .assertIsDisplayed()
        val pos = after.split(' ')[1].toInt() - 1
        rule.onNodeWithText(String.format(Locale.US,"%.3f",d.rows[pos].values[1]) + " A").assertExists()
        rule.onNodeWithText("Current").performClick()
        rule.onNodeWithContentDescription("Reset").assertDoesNotExist()
        rule.onNodeWithText("Reset").assertIsNotEnabled()
        rule.onRoot().performTouchInput {
            down(0, Offset(520f, canvasY))
            down(1, Offset(760f, canvasY))
            for (i in 1..10) {
                updatePointerTo(0, Offset(520f - i * 20, canvasY))
                updatePointerTo(1, Offset(760f + i * 20, canvasY))
                move()
            }
            up(0)
            up(1)
        }
        rule.onNodeWithText("Reset").assertIsEnabled()
        rule.onNodeWithContentDescription("Previous sample").assertDoesNotExist()
        rule.onNodeWithContentDescription("Next sample").assertDoesNotExist()
        rule.onNodeWithContentDescription("Zoom in").performClick()
        save("viewerZoom")
        rule.onRoot().performTouchInput {
            down(0, Offset(345f, canvasY))
            down(1, Offset(535f, canvasY))
            for (i in 1..8) {
                updatePointerTo(0, Offset(345f + i * 50, canvasY))
                updatePointerTo(1, Offset(535f + i * 50, canvasY))
                move()
            }
            up(0)
            up(1)
        }
        save("viewerPan")
        rule.onNodeWithText("Reset").performClick()
        rule.onNodeWithText("Reset").assertIsNotEnabled()
    }

    private fun cable(tag: String) {
        val csv = buildString {
            appendLine(CABLE_HEADER)
            var a = 0.0
            var b = 0.0
            for (i in 0..600) {
                val v = 14.91 + .045 * cos(i * .033) + .005 * sin(i * .32)
                val current =
                    1.18 +
                        .24 * sin(i * .027) +
                        .06 * cos(i * .08) +
                        .019 * sin(i * .65) +
                        (if (i in 215..290) .45 else 0.0)
                val p = v * current
                val q = 12 + 1.6 * cos(i * .021)
                if (i > 0) {
                    a += p / 3600
                    b += q / 3600
                }
                appendLine(
                    String.format(
                        Locale.US,
                        "cable,%s,%.3f,%.3f,%.3f,9.0,%.3f,%.3f,%.3f,19.8,%.3f,%.3f,%d,%s,1,1,%.6f,%.6f,62,51",
                        java.time.Instant.ofEpochSecond(1700000000L + i),
                        v,
                        current,
                        p,
                        q / 9,
                        q,
                        p + q,
                        (p + q + 1) / 19.8,
                        p + q + 1,
                        i,
                        if (i == 0) "start" else "regular",
                        a,
                        b,
                    )
                )
            }
        }
        File("build/graph-screens").mkdirs()
        File("build/graph-screens/demo.csv").writeText(csv)
        val pages = openRecording(csv.reader(), "Charging session")
        rule.setContent {
            MaterialTheme(
                colorScheme =
                    darkColorScheme(primary = Color(0xff99ccff), surface = Color(0xff131314))
            ) {
                GraphViewer(pages.first(), views = pages, openCsv = {}, save = {}) {}
            }
        }
        rule.onAllNodesWithText("OUT1").onFirst().performClick()
        rule.onNodeWithText("Voltage").assertIsSelected()
        val d = rule.density.density
        val bands = pages[1].bands(pages[1].rows.indices, DEFAULT_TRACES)
        rule.onNodeWithContentDescription("Measurement plot").performTouchInput {
            val axes =
                bands.items.map {
                    it.axis(DEFAULT_TRACES, false, plotDivisions(height.toFloat(), d))
                }
            val area = PlotArea(axes, width.toFloat(), height.toFloat(), d)
            click(Offset(area.x(.5f), center.y))
        }
        fun sample() =
            rule
                .onNodeWithText("Sample ", substring = true)
                .fetchSemanticsNode()
                .config[androidx.compose.ui.semantics.SemanticsProperties.Text]
                .first()
                .text
        val clicked = sample()
        Assert.assertEquals("Sample 301 of 601", clicked)
        rule.onNodeWithContentDescription("Zoom in").performClick()
        save(tag)
        fun limit(metric: String, lo: String, hi: String) {
            rule.onNodeWithContentDescription("Y-axis menu").performClick()
            rule.onNodeWithText("Edit limits…").performClick()
            rule.onNodeWithContentDescription("$metric Minimum").performTextReplacement(lo)
            rule.onNodeWithContentDescription("$metric Maximum").performTextReplacement(hi)
            rule.onNodeWithText("Apply").performClick()
        }
        limit("Voltage", "14.9", "15")
        rule.onNodeWithText("OUT2").performClick()
        rule.onNodeWithText("Y-axis •").assertDoesNotExist()
        limit("Voltage", "8", "10")
        rule.onNodeWithText("OUT1").performClick()
        rule.onNodeWithContentDescription("Y-axis menu").performClick()
        rule.onNodeWithText("Edit limits…").performClick()
        rule.onNodeWithContentDescription("Voltage Minimum").assertTextContains("14.9")
        rule.onNodeWithText("Cancel").performClick()
        Assert.assertEquals(clicked, sample())
        rule.onNode(hasText("Width") and hasText("5m 0s")).assertExists()
    }

    @Test fun portraitCable() = cable("phone")

    @Test @Config(qualifiers = "w892dp-h412dp-land-xxhdpi") fun wideCable() = cable("wide")
}
