package app.cuktech

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.em
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp")
class UiTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun disconnectedMonitorSkipsStandbyAndRetainsRealMeasurements() {
        val graph = ui.onNodeWithContentDescription("Collapse live graph")
        ui.onAllNodesWithText("Scan").assertCountEquals(1)
        ui.onNodeWithText("Scan").assertIsDisplayed().assertIsEnabled()
        ui.onNodeWithText("Scan for cable").assertDoesNotExist()
        ui.onNodeWithText("Last session").assertDoesNotExist()
        graph.assertDoesNotExist()
        fun sample(t: Long, amps: Double) = ui.runOnIdle {
            val m = ui.activity.m
            m.live.add(Row(1700000000000L + t, t, Port(5.0, amps), Port(0.0, 0.0), Port(20.0, 0.0)))
            m.changed()
        }
        sample(0, 0.0)
        sample(1000, 0.0)
        ui.onNodeWithText("Combined output").assertDoesNotExist()
        graph.assertDoesNotExist()
        sample(2000, 0.001)
        sample(3000, 0.0)
        ui.onNodeWithText("Last session").assertExists()
        ui.onNodeWithText("Combined output").assertExists()
        graph.assertExists()
        ui.onAllNodesWithText("Scan").assertCountEquals(1)
    }

    @Test
    fun recordingsManualSync() {
        ui.onNodeWithText("Recordings").performClick()
        ui.onNodeWithContentDescription("Sync now").assertDoesNotExist()
        // Simulate an enabled, untrusted connection without storing credentials.
        ui.runOnIdle {
            val sync = ui.activity.m.sync
            SyncController::class.java.getDeclaredMethod("setEnabled", Boolean::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(sync, true)
        }
        ui.onNodeWithContentDescription("Sync now").assertIsDisplayed().performClick()
        val submit = ui.onNodeWithText("Sync now")
        submit.assertIsNotEnabled()
        ui.onNode(hasSetTextAction()).performTextInput("001234")
        submit.assertIsEnabled()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithContentDescription("Sync now").performClick()
        submit.assertIsNotEnabled()
        ui.onNodeWithText("Cancel").performClick()
        val empty = ui.onNodeWithText("Cable sessions save automatically.")
        val before = empty.fetchSemanticsNode().boundsInRoot.top
        ui.onNodeWithContentDescription("Sync now").performClick()
        ui.onNode(hasSetTextAction()).performTextInput("001234")
        submit.performClick()
        ui.onNodeWithText("Check your saved NAS connection.").assertIsDisplayed()
        Assert.assertEquals(before, empty.fetchSemanticsNode().boundsInRoot.top, 0.5f)
        ui.onNodeWithContentDescription("Dismiss sync status").performClick()
        ui.onNodeWithText("Check your saved NAS connection.").assertDoesNotExist()
    }

    @Test
    fun recordingSettings() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Background recording").assertIsDisplayed()
        ui.onNodeWithText("Stopped").assertExists()
        ui.onNodeWithText("Stop recording & disconnect").assertDoesNotExist()
        val background = ui.onNodeWithText("Background recording")
        ui.onNodeWithText("Stop when removed from Recents").assertDoesNotExist()
        background.assertIsOn().performClick().assertIsOff().performClick().assertIsOn()
        ui.runOnIdle {
            ui.activity.m.radio.running = true
            ui.activity.m.changed()
        }
        ui.onNodeWithText("Stop recording & disconnect").performScrollTo().assertIsEnabled().performClick()
        ui.onNodeWithText("Stopped").assertExists()
        ui.onNodeWithText("Stop recording & disconnect").assertDoesNotExist()
    }

    @Test
    fun diagnosticsAndAbout() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Output calibration").assertDoesNotExist()
        ui.onNodeWithText("Troubleshooting").assertDoesNotExist()
        ui.onNodeWithText("Copy report").assertDoesNotExist()
        ui.runOnIdle {
            val m = ui.activity.m
            m.radio.target = Found("A1:B2:C3:D4:E5:F6", -50, 30415, 0x59)
            m.radio.counts["Verified test packet"] = 12
            m.record("Connection test")
            val report = m.radio.report()
            Assert.assertTrue(report.contains("Connection test"))
            Assert.assertFalse(report.contains("A1:B2:C3:D4:E5:F6"))
            Assert.assertFalse(report.contains("Verified test packet"))
            Assert.assertFalse(report.contains("0000fe95"))
        }
        ui.onNodeWithText("Diagnostics").performScrollTo().performClick()
        ui.onNodeWithText("Copy report").assertExists()
        ui.onNodeWithText("Clear log").performScrollTo().performClick()
        ui.runOnIdle { Assert.assertTrue(ui.activity.m.log.isEmpty()) }
        ui.onNodeWithText("About").performScrollTo().performClick()
        ui.onNodeWithText("Version ${BuildConfig.VERSION_NAME}").assertExists()
    }

    @Test
    fun demoFlow() {
        ui.onNodeWithText("Explore demo").performClick()
        ui.onNodeWithText("65%").assertExists()
        ui.onNodeWithText("Voltage / Current").assertIsDisplayed()
        ui.onNodeWithText("Live · 5 s average").assertDoesNotExist()
        ui.onNodeWithText("Cable settings").assertIsDisplayed()
        ui.onAllNodesWithText("Combined session energy").onLast().performScrollTo().performClick()
        ui.onNodeWithText("Live · 5 s average").assertExists()
        ui.onNodeWithText("Power loss").assertExists()
        ui.onNodeWithText("Energy by output").assertDoesNotExist()
        ui.onNodeWithText("Coverage").performScrollTo().performClick()
        listOf(
                "Demo session · both outputs",
                "Energy estimated during gaps",
                "Sampling",
                "Samples",
                "Duration",
                "Paired time",
                "Average interval",
                "Min / max interval",
                "Estimated intervals",
                "Excluded intervals",
            )
            .forEach { ui.onNodeWithText(it).assertExists() }
        ui.onAllNodesWithText("Combined session energy").onLast().performClick()
        ui.onNodeWithText("5m").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("Power").performScrollTo().performClick()
        ui.onNodeWithText("Accumulated energy").performClick()
        ui.onNodeWithContentDescription("Graph actions").assertDoesNotExist()
        ui.onNodeWithText("Export CSV").assertDoesNotExist()
        ui.onNodeWithContentDescription("Reset session").performClick()
        ui.onNodeWithText("Save and reset").performClick()
        ui.onNodeWithText("Recordings").performClick()
        ui.waitUntil(5000) {
            ui.onAllNodes(hasContentDescription("Expand session") and isEnabled())
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        val expand = ui.onNodeWithContentDescription("Expand session")
        ui.onNodeWithText("Combined").assertIsDisplayed()
        val collapsed = expand.fetchSemanticsNode().boundsInRoot.height
        ui.onNodeWithText("Export CSV").assertDoesNotExist()
        expand.performClick()
        // Opening a cached summary now loads the full recording asynchronously.
        ui.waitUntil(5000) { ui.onAllNodesWithText("Export CSV").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithText("Export CSV").assertExists()
        ui.onNodeWithContentDescription("Recording options").performScrollTo().performClick()
        ui.onNodeWithText("Copy Synology Filename").assertIsNotEnabled()
        ui.onNodeWithText("Copy Recording ID").performClick()
        ui.runOnIdle {
            val app = ui.activity.application as Monitor
            val clipboard = app.getSystemService(android.content.ClipboardManager::class.java)
            Assert.assertEquals(app.history().single().nameWithoutExtension, clipboard.primaryClip!!.getItemAt(0).text.toString())
        }
        ui.onNodeWithContentDescription("Rename").performScrollTo().performClick()
        ui.onNode(hasSetTextAction() and hasText("Recording name"))
            .performTextReplacement("  Overnight test  ")
        ui.onNodeWithText("Save").performScrollTo().performClick()
        ui.onAllNodesWithText("Overnight test").assertCountEquals(1)
        ui.onNodeWithContentDescription("Collapse session").performScrollTo().performClick()
        ui.onNodeWithText("Export CSV").assertDoesNotExist()
        Assert.assertEquals(collapsed, expand.fetchSemanticsNode().boundsInRoot.height, 1f)
        ui.onNodeWithText("Select").performClick()
        ui.onNodeWithText("Select all").performClick()
        ui.onNodeWithContentDescription("Delete").performClick()
        ui.onNode(hasText("Delete") and hasAnyAncestor(isDialog())).performClick()
        // The recording index refresh reads headers off the UI thread.
        ui.waitUntil(5000) { ui.onAllNodesWithText("0 recordings").fetchSemanticsNodes().size == 1 }
        ui.onNodeWithText("0 recordings").assertExists()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Appearance").performScrollTo().performClick()
        ui.onNodeWithText("Dark").performScrollTo().performClick()
        ui.onNodeWithText("Use wallpaper colors").assertExists()
    }

    @Test
    @Config(qualifiers = "w320dp-h740dp")
    fun cableSettingsComparePorts() {
        ui.onNodeWithText("Explore demo").performClick()
        ui.onNodeWithText("Cable settings").performScrollTo().performClick()
        val first = ui.onNodeWithContentDescription("OUT1 safe charging")
        val second = ui.onNodeWithContentDescription("OUT2 safe charging")
        first.performScrollTo().assertIsOff().performClick()
        first.assertIsOn()
        second.assertIsOff()
        ui.onNodeWithContentDescription("OUT1 UFCS").assertIsOff()
        ui.onNodeWithContentDescription("OUT2 UFCS").performScrollTo().performClick()
        ui.onNodeWithContentDescription("OUT2 UFCS").assertIsOn()
        ui.onNodeWithContentDescription("OUT1 SCP unavailable").assertHasNoClickAction()
        ui.onNodeWithContentDescription("OUT2 SCP").performScrollTo().performClick()
        ui.onNodeWithContentDescription("OUT2 SCP").assertIsOn()
        ui.onNodeWithText("5s").performScrollTo().performClick()
        ui.onNodeWithText("8s").performClick()
        ui.runOnIdle { Assert.assertEquals(8, ui.activity.m.radio.values[203]) }
        ui.onNodeWithText("Interface lock").performScrollTo().performClick()
        ui.onNodeWithText("Rotation interval").assertDoesNotExist()
        ui.onNodeWithText("Locked page").assertExists()
    }

    @Test
    fun dashboardWattsAlignWithLabelsAndUseSmallerUnits() {
        ui.onNodeWithText("Explore demo").performClick()
        ui.runOnIdle {
            val m = ui.activity.m
            m.foreground = false
            val last = m.live.rows.last()
            m.live.add(
                last.copy(
                    time = last.time + 1000,
                    tick = last.tick + 1000,
                    one = Port(5.0, 1.0),
                    two = Port(20.0, 5.0),
                    input = Port(22.0, 5.0),
                )
            )
            m.changed()
        }
        val colors =
            listOf(
                    "Combined output" to "105.0 W",
                    "Input" to "110.0 W",
                    "OUT1" to "5.0 W",
                    "OUT2" to "100.0 W",
                )
                .map { (label, value) ->
                    val heading = ui.onAllNodesWithText(label, useUnmergedTree = true)[0]
                    val reading = ui.onNodeWithText(value, useUnmergedTree = true)
                    Assert.assertEquals(
                        heading.fetchSemanticsNode().boundsInRoot.left,
                        reading.fetchSemanticsNode().boundsInRoot.left,
                        1f,
                    )
                    val results = mutableListOf<TextLayoutResult>()
                    reading.performSemanticsAction(SemanticsActions.GetTextLayoutResult) {
                        it(results)
                    }
                    val input = results.single().layoutInput
                    Assert.assertEquals(TextAlign.Start, input.style.textAlign)
                    Assert.assertEquals("tnum", input.style.fontFeatureSettings)
                    val unit = input.text.spanStyles.single { it.start == value.lastIndex }.item
                    Assert.assertEquals(0.74.em, unit.fontSize)
                    unit.color
                }
        Assert.assertNotEquals(colors[2], colors[3])
        fun readingBounds(label: String) =
            ui.onAllNodesWithText(label, useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
        val volts = readingBounds("5.0 V")
        Assert.assertTrue(readingBounds("5.0 W").right <= volts.left)
        Assert.assertEquals(volts.right, readingBounds("1.00 A").right, 1f)
        Assert.assertTrue(volts.bottom <= readingBounds("1.00 A").top)
        for ((voltage, current) in
            listOf("5.0 V" to "1.00 A", "20.0 V" to "5.00 A", "22.00 V" to "5.00 A")) {
            for ((text, align) in listOf(voltage to (if (voltage == "22.00 V") TextAlign.Start else TextAlign.End), current to TextAlign.End)) {
                val layouts = mutableListOf<TextLayoutResult>()
                ui.onAllNodesWithText(text, useUnmergedTree = true)[0].performSemanticsAction(
                    SemanticsActions.GetTextLayoutResult
                ) {
                    it(layouts)
                }
                Assert.assertEquals(align, layouts.single().layoutInput.style.textAlign)
            }
        }
    }

    @Test
    fun customPhoneNameOverridesBuiltInModel() {
        ui.runOnIdle {
            val m = ui.activity.m
            val id = "05AC:7519"
            Assert.assertEquals("iPhone 17 Pro", m.alias(id))
            m.set("alias.$id", "My phone")
            Assert.assertEquals("My phone", m.alias(id))
            m.set("alias.$id", "")
            Assert.assertEquals("iPhone 17 Pro", m.alias(id))
        }
    }

    @Test
    fun liveReadingsKeepGraphAndControlsInPlace() {
        ui.onNodeWithText("Explore demo").performClick()
        fun sample(port: Port, alias: String) {
            ui.runOnIdle {
                val m = ui.activity.m
                m.foreground = false
                m.set("alias.05AC:7522", alias)
                val last = m.live.rows.last()
                m.live.rows.clear()
                m.live.add(last.copy(one = port, two = Port(0.0, 0.0), input = port))
                m.changed()
            }
        }
        fun bounds() =
            listOf(
                    ui.onNode(hasContentDescription("Power ·", substring = true)),
                    ui.onAllNodesWithText("OUT2", useUnmergedTree = true)[1],
                    ui.onNodeWithText("Cable settings"),
                )
                .map { it.fetchSemanticsNode().boundsInRoot }
        sample(Port(5.0, 1.0), "Phone")
        val before = bounds()
        Assert.assertTrue(before.first().width > 0f)
        sample(Port(20.0, 5.0), "A very long device name across the card")
        ui.onNode(hasContentDescription("Power · 100.00 W", substring = true)).assertExists()
        Assert.assertEquals(before, bounds())
        ui.onNode(hasContentDescription("Power ·", substring = true)).performTouchInput {
            click(center)
        }
        ui.mainClock.advanceTimeBy(500) // Single tap waits for the double-tap window.
        ui.onNodeWithText("Go live").assertExists()
        Assert.assertEquals(before, bounds())
    }

    @Test
    fun liveGraphPreference() {
        ui.onNodeWithText("Explore demo").performClick()
        val graph = ui.onNode(hasContentDescription("Power ·", substring = true))
        graph.assertExists()
        val initial = ui.runOnIdle { ui.activity.m.live.id }
        ui.onNodeWithContentDescription("Collapse live graph").performClick()
        graph.assertDoesNotExist()
        ui.runOnIdle {
            val m = ui.activity.m
            Assert.assertFalse(m.pref("liveGraphExpanded", true))
            val last = m.live.rows.last()
            m.live.add(last.copy(time = last.time + 1000, tick = last.tick + 1000))
            m.changed()
        }
        ui.onNodeWithText("Recordings").performClick()
        ui.onNodeWithText("Monitor").performClick()
        graph.assertDoesNotExist()
        ui.onNodeWithContentDescription("Expand live graph").performClick()
        graph.assertExists()
        ui.runOnIdle {
            Assert.assertEquals(initial, ui.activity.m.live.id)
            Assert.assertTrue(ui.activity.m.pref("liveGraphExpanded"))
        }
    }

    @Test
    fun inspectLiveChartWhileRecording() {
        ui.onNodeWithText("Explore demo").performClick()
        ui.runOnIdle { ui.activity.m.foreground = false }
        val graph = ui.onNode(hasContentDescription("Power ·", substring = true))
        graph.performTouchInput { swipeLeft() }
        ui.onNodeWithText("Go live").assertExists()
        fun reading() = graph.fetchSemanticsNode().config[
            androidx.compose.ui.semantics.SemanticsProperties.ContentDescription].first()
        val held = reading()
        ui.runOnIdle {
            val m = ui.activity.m
            val last = m.live.rows.last()
            m.live.add(last.copy(time = last.time + 120000, tick = last.tick + 120000,
                one = Port(20.0, 4.0), two = Port(5.0, 2.0)))
            m.changed()
        }
        Assert.assertEquals(held, reading())
        ui.onNodeWithText("Go live").performClick()
        Assert.assertNotEquals(held, reading())
        graph.performTouchInput { swipeLeft() }
        ui.onNodeWithText("Viewing history").assertExists()
        ui.onNodeWithText("Recordings").performClick()
        ui.waitForIdle()
        ui.onNodeWithText("Monitor").performClick()
        ui.onNodeWithText("Viewing history").assertDoesNotExist()
        ui.onNodeWithText("Go live").assertDoesNotExist()
    }

    @Test
    fun renameActiveRecording() {
        val m = ui.activity.m
        val port = Port(5.0, 1.0)
        val active = m.segment
        fun append(t: Long) {
            active.add(Row(1700000000000L + t, t, port, port, null))
            Assert.assertTrue(m.save())
        }
        ui.runOnIdle {
            m.radio.running = true
            append(0)
        }
        ui.onNodeWithText("Recordings").performClick()
        ui.waitUntil(10000) {
            ui.onAllNodes(hasContentDescription("Expand session") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        val card = ui.onNodeWithContentDescription("Expand session")
        card.performTouchInput { longClick() }
        ui.onNodeWithContentDescription("Delete").assertDoesNotExist()
        ui.onNodeWithContentDescription("Merge").assertDoesNotExist()
        val editor = ui.onNode(hasSetTextAction() and hasText("Recording name"))
        editor.performTextReplacement("  Overnight test  ")
        ui.runOnIdle { append(1000) }
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Overnight test").assertExists()
        card.performClick()
        ui.onNodeWithContentDescription("Rename").performScrollTo().performClick()
        editor.performTextReplacement("Discard")
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle {
            append(2000)
            Assert.assertTrue(m.radio.running)
            m.radio.stop()
            Assert.assertEquals("Overnight test", m.recordingName(active.id))
            Assert.assertEquals(3, m.load(m.history().single()).rows.size)
        }
    }

    @Test
    fun activeGraphFollowsCurrentSegment() {
        val m = ui.activity.m
        val port = Port(10.0, 1.0)
        fun append(t: Long) {
            m.segment.add(Row(1700000000000L + t, t, port, port, null))
            Assert.assertTrue(m.save())
        }
        ui.runOnIdle {
            m.radio.running = true
            append(0)
            append(1000)
        }
        ui.onNodeWithText("Recordings").performClick()
        ui.waitUntil(10000) {
            ui.onAllNodes(hasContentDescription("Expand session") and isEnabled())
                .fetchSemanticsNodes().isNotEmpty()
        }
        ui.onAllNodesWithContentDescription("Expand session")[0].performClick()
        ui.onNodeWithText("View graph").performScrollTo().performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("of 2", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.runOnIdle {
            append(2000)
            val file = m.orderedHistory(m.segment.id).first { it.nameWithoutExtension == m.segment.id }
            Assert.assertEquals(3, m.load(file).rows.size)
        }
        ui.mainClock.advanceTimeBy(1200)
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Sample 3 of 3", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithText("Live").assertExists()
        ui.onAllNodesWithText("OUT2").onFirst().performClick()
        ui.onNodeWithContentDescription("Zoom in").performClick()
        ui.onNodeWithText("Go live").assertExists()
        ui.onNodeWithContentDescription("Back").performClick()
        ui.onNodeWithText("View graph").performScrollTo().performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Go live").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onAllNodesWithText("OUT2").onFirst().assertIsSelected()
        ui.onNodeWithText("Reset").assertIsEnabled()
        ui.onNodeWithText("Go live").performClick()
        ui.onNodeWithText("Sample 3 of 3").assertExists()
    }

    @Test
    fun pinchLiveChart() {
        ui.onNodeWithText("Explore demo").performClick()
        val graph = ui.onNode(hasContentDescription("Power ·", substring = true))
        val before = ui.runOnIdle { ui.activity.m.live.id }
        graph.performTouchInput {
            down(0, center.copy(x = width * 0.4f))
            down(1, center.copy(x = width * 0.6f))
            updatePointerTo(0, center.copy(x = width * 0.2f))
            updatePointerTo(1, center.copy(x = width * 0.8f))
            move()
            up(1)
            up(0)
        }
        ui.onNodeWithText("20 s").assertIsDisplayed()
        graph.performTouchInput {
            down(0, center.copy(x = width * 0.2f))
            down(1, center.copy(x = width * 0.8f))
            updatePointerTo(0, center.copy(x = width * 0.35f))
            updatePointerTo(1, center.copy(x = width * 0.65f))
            move()
            up(1)
            up(0)
        }
        ui.onNodeWithText("40 s").assertIsDisplayed()
        ui.onNodeWithText("1m").performClick().assertIsSelected()
        ui.onNodeWithText("1 min").assertExists()
        ui.onAllNodesWithText("All")[0].performClick().assertIsSelected()
        ui.onNodeWithText("5m").performClick().assertIsSelected()
        ui.onAllNodesWithText("All")[0].performClick().assertIsSelected()
        ui.runOnIdle { Assert.assertEquals(before, ui.activity.m.live.id) }
    }

    @Test
    fun gesturesAndBack() {
        ui.onNodeWithText("Explore demo").performClick()
        ui.onNode(hasContentDescription("Power ·", substring = true)).performTouchInput {
            swipeLeft()
        }
        ui.onNodeWithText("Go live").assertExists().performClick()
        ui.onRoot().performTouchInput {
            swipe(
                androidx.compose.ui.geometry.Offset(width * 0.90f, height * 0.20f),
                androidx.compose.ui.geometry.Offset(width * 0.1f, height * 0.20f),
            )
        }
        ui.onNodeWithText("0 recordings").assertIsDisplayed()
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithContentDescription("Close settings").performClick()
        ui.onNodeWithText("0 recordings").assertIsDisplayed()
        ui.onNodeWithText("Monitor").performClick()
        ui.onNodeWithText("Cable settings").performClick()
        ui.onNode(
                hasProgressBarRangeInfo(
                    androidx.compose.ui.semantics.ProgressBarRangeInfo(100f, 10f..100f)
                )
            )
            .performScrollTo()
            .performTouchInput {
                swipe(
                    androidx.compose.ui.geometry.Offset(width * 0.8f, center.y),
                    androidx.compose.ui.geometry.Offset(width * 0.2f, center.y),
                )
            }

        ui.onNodeWithText("Apply").assertIsEnabled()
        ui.onNode(
                SemanticsMatcher.keyIsDefined(
                    androidx.compose.ui.semantics.SemanticsProperties.ProgressBarRangeInfo
                )
            )
            .performTouchInput { swipeLeft() }
        ui.onNodeWithText("Apply").assertIsEnabled()
        ui.onNodeWithText("Recordings").performClick()
        ui.onNodeWithText("Monitor").performClick()
        ui.onNodeWithText("Apply").assertIsDisplayed()
    }

    @Test
    fun searchMatchesPeakAndCustomNameIndependently() {
        val m = ui.activity.m
        val id = m.segment.id
        ui.runOnIdle {
            val port = Port(5.0, 1.0)
            m.segment.add(Row(1700000000000L, 0L, port, port, null))
            Assert.assertTrue(m.save())
            m.segment = Recording()
            m.renameRecording(id, "Travel kit")
        }
        ui.onNodeWithText("Recordings").performClick()
        ui.onNodeWithContentDescription("Search and filter recordings").performClick()
        val field = ui.onNode(hasSetTextAction())
        field.assertIsFocused()
        field.performTextReplacement("unrelated")
        ui.waitUntil(10000) { ui.onAllNodesWithText("No matching recordings").fetchSemanticsNodes().isNotEmpty() }
        field.performTextReplacement("10 W charging")
        ui.waitUntil(10000) { ui.onAllNodesWithText("Travel kit").fetchSemanticsNodes().isNotEmpty() }
        field.performTextReplacement("travel")
        ui.onNodeWithText("Travel kit").assertExists()
        ui.runOnIdle { m.renameRecording(id, "") }
        ui.waitUntil(10000) { ui.onAllNodesWithText("No matching recordings").fetchSemanticsNodes().isNotEmpty() }
        field.performTextReplacement("")
        ui.waitUntil(10000) { ui.onAllNodesWithText("10 W charging session").fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun favouriteFilterRespondsToMetadataAndClear() {
        val m = ui.activity.m
        val id = m.segment.id
        ui.runOnIdle {
            val port = Port(5.0, 1.0)
            m.segment.add(Row(1700000000000L, 0L, port, port, null))
            Assert.assertTrue(m.save())
            m.segment = Recording()
        }
        ui.onNodeWithText("Recordings").performClick()
        val cards = ui.onAllNodes(hasContentDescription("Expand session"))
        ui.waitUntil(10000) { cards.fetchSemanticsNodes().size == 1 }
        ui.onNodeWithContentDescription("Search and filter recordings").performClick()
        ui.onNodeWithText("Newest").performClick()
        ui.onNodeWithText("Favourites only").performClick()
        ui.onNodeWithText("Newest · Favourites · Edit filters").assertExists()
        ui.onNodeWithText("No matching recordings").assertExists()
        ui.runOnIdle { m.set("favorite.$id", true) }
        ui.waitUntil(10000) { cards.fetchSemanticsNodes().size == 1 }
        ui.runOnIdle { m.set("favorite.$id", false) }
        ui.waitUntil(10000) { cards.fetchSemanticsNodes().isEmpty() }
        ui.onNodeWithText("Newest").performClick()
        ui.onNodeWithText("Clear filters").performClick()
        ui.waitUntil(10000) { cards.fetchSemanticsNodes().size == 1 }
    }

    @Test
    fun sparklineKeepsCardHeight() = checkPreviewCards(true)

    @Test
    @Config(qualifiers = "w320dp-h740dp")
    fun sparklineYieldsToNarrowLayout() = checkPreviewCards(false)

    private fun checkPreviewCards(expectPreview: Boolean) {
        ui.runOnIdle {
            val m = ui.activity.m
            val port = Port(10.0, 1.0)
            for (count in listOf(1, 3)) {
                m.segment = Recording()
                repeat(count) {
                    val t = it * 1000L
                    m.segment.add(Row(1700000000000L + count * 5000L + t, t, port, port, null))
                }
                Assert.assertTrue(m.save())
            }
            m.segment = Recording()
        }
        ui.onNodeWithText("Recordings").performClick()
        val cards = ui.onAllNodes(hasContentDescription("Expand session") and isEnabled())
        val previews = ui.onAllNodesWithTag("recording-sparkline", useUnmergedTree = true)
        ui.waitUntil(10000) {
            cards.fetchSemanticsNodes().size == 2 &&
                (!expectPreview || previews.fetchSemanticsNodes().size == 1)
        }
        val bounds = cards.fetchSemanticsNodes().map { it.boundsInRoot }
        Assert.assertEquals(bounds[0].height, bounds[1].height, 0f)
        if (!expectPreview) {
            previews.assertCountEquals(0)
            return
        }
        val plot = previews.fetchSemanticsNodes().single().boundsInRoot
        Assert.assertTrue(plot.width > 0 && plot.height > 0)
        ui.onNodeWithText("Select").performClick()
        previews.assertCountEquals(0)
    }

    @Test
    fun mergeFromHistory() {
        ui.runOnIdle {
            val m = ui.activity.m
            val port = Port(10.0, 1.0)
            for (start in listOf(0L, 3000L)) {
                m.segment = Recording()
                for (t in listOf(0L, 1000L)) m.segment.add(
                    Row(1700000000000L + start + t, t, port, port, null)
                )
                Assert.assertTrue(m.save())
            }
            m.segment = Recording()
        }
        ui.onNodeWithText("Recordings").performClick()
        ui.onNodeWithText("Merge").assertDoesNotExist()
        ui.waitUntil(10000) {
            ui.onAllNodes(hasContentDescription("Expand session") and isEnabled())
                .fetchSemanticsNodes()
                .size == 2
        }
        ui.onAllNodesWithContentDescription("Expand session")[0].performTouchInput { longClick() }
        ui.onNodeWithText("1 of 2 selected").assertExists()
        ui.onNodeWithText("Merge").assertDoesNotExist()
        ui.onNodeWithContentDescription("Delete").assertIsEnabled()
        val actions =
            listOf(
                    ui.onNodeWithContentDescription("Exit selection"),
                    ui.onNodeWithText("Select all"),
                    ui.onNodeWithContentDescription("Rename"),
                    ui.onNodeWithContentDescription("Delete"),
                )
                .map { it.fetchSemanticsNode().boundsInRoot }
        Assert.assertTrue(
            actions.all { kotlin.math.abs(it.center.y - actions.first().center.y) < 2f }
        )
        Assert.assertTrue(actions.zipWithNext().all { (a, b) -> a.right <= b.left })
        ui.onNodeWithContentDescription("Rename").performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("1 of 2 selected").assertExists()
        ui.onNodeWithContentDescription("Rename").performClick()
        ui.onNode(hasSetTextAction() and hasText("Recording name"))
            .performTextReplacement("Morning")
        ui.onNodeWithText("Save").performClick()
        ui.onNodeWithText("Morning").assertExists()
        ui.onNodeWithText("Export CSV").assertDoesNotExist()
        ui.onNodeWithText("Select").performClick()
        ui.onNodeWithText("Select all").performClick()
        ui.onNodeWithText("Deselect all").assertExists()
        ui.onNodeWithContentDescription("Rename").assertDoesNotExist()
        ui.onNodeWithText("Merge").performClick()
        ui.onNodeWithText("Merge 2 sessions?").assertExists()
        ui.onNodeWithText("Remove gaps").assertIsOff().performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Merge").performClick()
        ui.onNodeWithText("Remove gaps").assertIsOff().performClick()
        ui.onNode(hasText("Merge") and hasAnyAncestor(isDialog())).performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithText("Merged 2 sessions. Originals kept.")
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        ui.onNodeWithText("OK").performClick()
        ui.onNodeWithText("3 recordings").assertExists()
        val m = ui.activity.m
        Assert.assertEquals(2.0, m.history().map { m.load(it) }.single { it.merged }.seconds, 0.0)
    }

    @Test
    fun customTimeoutEditor() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("0.1 W · 2m00s idle").assertExists()
        ui.onNodeWithText("Recording activity").performScrollTo().performClick()
        val option = ui.onNodeWithContentDescription("Idle timeout options")
        option.performScrollTo().performClick()
        ui.onNodeWithText("Custom…").performClick()
        ui.onNode(hasSetTextAction() and hasText("Idle timeout (seconds)"))
            .performTextReplacement("0")
        ui.onNodeWithText("Save").assertIsNotEnabled()
        ui.onNode(hasSetTextAction() and hasText("Idle timeout (seconds)"))
            .performTextReplacement("95")
        ui.onNodeWithText("Save").performScrollTo().performClick()
        ui.runOnIdle { Assert.assertEquals(95000L, ui.activity.m.policy().timeout) }
        ui.onNodeWithText("0.1 W · 1m35s idle").assertExists()
        option.performScrollTo().performClick()
        ui.onNodeWithText("2m00s").performClick()
        ui.runOnIdle { Assert.assertEquals(120000L, ui.activity.m.policy().timeout) }
    }

    @Test
    fun settingsDrawerDismissal() {
        ui.onNodeWithText("Recordings").performClick()
        fun open() {
            ui.onNodeWithContentDescription("Settings").performClick()
            ui.onNodeWithText("Background recording").assertIsDisplayed()
        }
        open()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText("0 recordings").assertIsDisplayed()
        open()
        ui.onRoot().performTouchInput { click(center.copy(x = width - 5f)) }
        ui.onNodeWithText("0 recordings").assertIsDisplayed()
        open()
        ui.onRoot().performTouchInput { swipe(center.copy(x = width * 0.75f), center.copy(x = 5f)) }
        ui.onNodeWithText("0 recordings").assertIsDisplayed()
    }
}
