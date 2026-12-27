package app.cuktech

import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import java.io.File
import org.junit.*
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.*

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [35], qualifiers = "w412dp-h915dp-xxhdpi")
class DrawerTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()

    @Test
    fun clearRecordingPreviews() {
        val app = ui.activity.m
        val target = File(app.cacheDir, "recording-previews-v1").apply { mkdirs() }
        val preview = File(target, "sample").apply { writeText("preview") }
        val unrelated = File(app.cacheDir, "other").apply { writeText("preserve") }
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Storage").performScrollTo().performClick()
        ui.onNodeWithText("Clear cache").performScrollTo().performClick()
        ui.waitUntil(5000) { ui.onAllNodesWithText("Cache cleared").fetchSemanticsNodes().isNotEmpty() }
        Assert.assertFalse(preview.exists())
        Assert.assertEquals("preserve", unrelated.readText())
    }

    private fun save(tag: String) {
        ui.waitForIdle()
        val bitmap =
            ui.runOnIdle {
                val v = ui.activity.window.decorView
                android.graphics.Bitmap.createBitmap(
                        v.width,
                        v.height,
                        android.graphics.Bitmap.Config.ARGB_8888,
                    )
                    .also { v.draw(android.graphics.Canvas(it)) }
            }
        File("build/settings-screens")
            .apply { mkdirs() }
            .resolve("$tag.png")
            .outputStream()
            .use { bitmap.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun compactDrawer() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Appearance").performScrollTo().performClick()
        ui.onNodeWithText("Dark").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithContentDescription("Close settings").performClick()
        ui.onNodeWithText("Explore demo").assertIsDisplayed()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun compactActivityDescriptions() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Recording activity").performScrollTo().performClick()
        for (text in
            listOf(
                "Start and stop recordings",
                "Either output counts",
                "Power must stay",
                "End the recording",
                "before the first active",
                "after the last active",
                "Skip recordings",
            )) {
            ui.onNodeWithText(text, substring = true).performScrollTo().assertIsDisplayed()
        }
        ui.onNodeWithText("Automatic idle detection").performScrollTo().performClick()
        ui.onNodeWithText("Record continuously", substring = true).assertExists()
        ui.onNodeWithText("Start confirmation").assertDoesNotExist()
        ui.onNodeWithText("Idle timeout").assertDoesNotExist()
        ui.onNodeWithText("Discard idle-only recordings").assertDoesNotExist()
    }

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun compactEnergyLabelPreservesExpansion() {
        ui.runOnIdle { ui.activity.m.set("group.Session energy", true) }
        ui.onNodeWithText("Explore demo").performClick()
        ui.onAllNodesWithText("Combined session energy")[0].assertIsDisplayed()
        ui.onNodeWithText("Live · 5 s average").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun inlineLiveGraphRanges() = checkLiveGraphHeader(true)

    @Test
    @Config(qualifiers = "w320dp-h720dp-xhdpi")
    fun compactLiveGraphRanges() = checkLiveGraphHeader(false)

    private fun checkLiveGraphHeader(inline: Boolean) {
        ui.onNodeWithText("Explore demo").performClick()
        val type = ui.onNodeWithContentDescription("Graph type")
        val collapse = ui.onNodeWithContentDescription("Collapse live graph")
        ui.onNodeWithText("1m").performScrollTo()
        val typeBounds = type.fetchSemanticsNode().boundsInRoot
        val arrowBounds = collapse.fetchSemanticsNode().boundsInRoot
        val ranges = listOf("1m", "5m", "15m", "All").map {
            ui.onAllNodesWithText(it)[0].fetchSemanticsNode().boundsInRoot
        }
        Assert.assertTrue(ranges.zipWithNext().all { (a, b) -> a.right <= b.left })
        if (inline) {
            Assert.assertTrue(typeBounds.right <= ranges.first().left)
            Assert.assertTrue(ranges.last().right <= arrowBounds.left)
            ranges.forEach { Assert.assertEquals(typeBounds.center.y, it.center.y, 1f) }
            save("inline-graph")
        } else Assert.assertTrue(ranges.first().top >= typeBounds.bottom)
        ui.onNodeWithText("15m").performClick().assertIsSelected()
        collapse.performClick()
        ui.onNodeWithText("15m").assertDoesNotExist()
    }

    @Test
    fun savedSyncControls() {
        val vm = ui.activity.nas
        val sync = vm.sync
        ui.runOnIdle {
            val dest = NasTarget("192.0.2.1", "5001", "alex", "/home/Recordings", "")
            vm.edit(dest)
            NasModel::class.java.getDeclaredMethod("setSaved", NasTarget::class.java)
                .apply { isAccessible = true }.invoke(vm, dest)
            fun setFlag(key: String, value: Boolean) {
                SyncController::class.java.getDeclaredMethod(key, Boolean::class.javaPrimitiveType)
                    .apply { isAccessible = true }.invoke(sync, value)
            }
            Assert.assertEquals("Sync off", sync.summaryLabel())
            setFlag("setEnabled", true)
            Assert.assertEquals("Sign-in required", sync.summaryLabel())
            setFlag("setTrusted", true)
            SyncController::class.java.getDeclaredMethod("setLast", Long::class.javaPrimitiveType)
                .apply { isAccessible = true }.invoke(sync, now())
            Assert.assertEquals("Up to date", sync.summaryLabel())
        }
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Recording sync").performScrollTo().performClick()
        ui.onNodeWithText("Up to date").assertIsDisplayed()
        ui.onNodeWithText("Last synced · Today at", substring = true).assertIsDisplayed()
        ui.onNodeWithText("Sync complete").assertDoesNotExist()
        ui.onNodeWithText("alex").assertDoesNotExist()
        save("sync-enabled")
        ui.onNodeWithText("Connection details").performClick()
        ui.onNodeWithText("alex").assertDoesNotExist()
        ui.onNodeWithText("/home/Recordings").assertDoesNotExist()
        ui.onNodeWithText("Hide connection details").performClick()
        ui.onNodeWithText("Connection details").performClick()
        ui.onNodeWithText("Connection details").performClick()
        ui.onNodeWithText("alex").assertIsDisplayed()
        ui.onNodeWithText("/home/Recordings").assertIsDisplayed()
        ui.onNodeWithContentDescription("Sync intervals").performScrollTo().performClick()
        ui.onNodeWithText("60 seconds", substring = true).assertIsDisplayed()
        ui.onNodeWithText("OK").performClick()
        ui.onNodeWithContentDescription("Connection options").performClick()
        ui.onNodeWithText("Forget connection…").performClick()
        ui.onNodeWithText("Forget connection?").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle { Assert.assertTrue(vm.hasSaved && sync.enabled) }
    }

    @Test
    fun nasTestIsOptIn() {
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Recording sync").performScrollTo().performClick()
        ui.onNodeWithText("5001").performScrollTo().assertIsDisplayed()
        ui.onNodeWithText("/Cuktech/Recordings").assertExists()
        ui.onNodeWithText("Remember connection").performScrollTo().assertIsOff()
        ui.onNodeWithText("Test connection").performScrollTo().assertIsNotEnabled()
        ui.onNodeWithText("NAS IPv4 address").performScrollTo().assertIsDisplayed()
        save("nas")
        ui.onNodeWithText("Retrieve certificate").performScrollTo().performClick()
        ui.onNodeWithText("Enter the NAS IPv4 address without https:// or a port.")
            .performScrollTo()
            .assertIsDisplayed()
        val vm = ui.activity.nas
        val dest = NasTarget("192.0.2.1", "5001", "", "", "aa".repeat(32))
        val cert = CertificatePreview(dest.endpoint(), "bb".repeat(32), "2030")
        fun showPreview() {
            ui.runOnIdle {
                vm.edit(dest)
                NasModel::class
                    .java
                    .getDeclaredMethod("setPreview", CertificatePreview::class.java)
                    .apply { isAccessible = true }
                    .invoke(vm, cert)
            }
        }
        showPreview()
        ui.onNodeWithText("Certificate changed").assertIsDisplayed()
        ui.onNodeWithText("Cancel").performClick()
        ui.runOnIdle { Assert.assertEquals(dest, vm.target) }
        showPreview()
        ui.onNodeWithText("I verified the replacement").performClick()
        ui.runOnIdle { Assert.assertEquals(cert.hash, vm.target.pin) }
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithContentDescription("Close settings").assertIsDisplayed()
        ui.onNodeWithText("NAS IPv4 address").assertDoesNotExist()
    }

    @Test
    fun averageReturnsAfterInspection() {
        ui.runOnIdle {
            val m = ui.activity.m
            val part = Recording()
            for (t in 0L..12L) {
                val amps = if (t == 12L) 0.0 else 1.0
                part.add(Row(1700000000000L + t * 1000, t * 1000, Port(5.0, amps), Port(0.0, 0.0), null))
            }
            m.segment = part
            Assert.assertTrue(m.save())
            m.segment = Recording()
        }
        ui.onNodeWithText("Recordings").performClick()
        ui.waitUntil(10000) {
            ui.onAllNodesWithContentDescription("Expand session").fetchSemanticsNodes().isNotEmpty()
        }
        ui.onNodeWithContentDescription("Expand session").performClick()
        ui.waitUntil(10000) { ui.onAllNodesWithText("OUT1 avg").fetchSemanticsNodes().isNotEmpty() }
        ui.onNodeWithContentDescription("Favourite").performClick()
        ui.onNodeWithContentDescription("Unfavourite").assertIsOn()
        val graph = ui.onNode(hasContentDescription("Power · Average 4.79 W", substring = true))
        graph.performScrollTo().assertIsDisplayed()
        save("expanded-average")
        graph.performTouchInput { click(center) }
        ui.mainClock.advanceTimeBy(500)
        ui.onNode(hasContentDescription("Power · 5.00 W", substring = true)).assertExists()
        ui.onNodeWithText("Average").performScrollTo().performClick()
        graph.assertExists()
    }

    @Test
    fun recordingCardMargins() {
        ui.runOnIdle {
            val m = ui.activity.m
            m.set("theme", "Dark")
            m.set("dynamic", false)
            for ((i, title) in
                listOf(
                        "Prime power bank full charge",
                        "iPad Mini A20 Pro",
                        "Google Pixel charging test",
                    )
                    .withIndex()) {
                val part = Recording()
                val start = 1700000000000L + i * 200000L
                for (t in 0L..120L) part.add(
                    Row(start + t * 1000, t * 1000, Port(5.0, 1.0), Port(9.0, 2.0), null)
                )
                m.segment = part
                m.renameRecording(part.id, title)
                Assert.assertTrue(m.save())
            }
            m.parts.add(m.segment.id)
            m.segment = Recording()
        }
        ui.onNodeWithText("Recordings").performClick()
        ui.waitUntil(15000) {
            ui.onAllNodes(hasContentDescription("Expand session") and isEnabled())
                .fetchSemanticsNodes()
                .size == 3
        }
        val title = ui.onNodeWithText("Prime power bank full charge", useUnmergedTree = true)
        val locked = ui.onNodeWithText("Google Pixel charging test", useUnmergedTree = true)
        val left = title.fetchSemanticsNode().boundsInRoot.left
        Assert.assertEquals(left, locked.fetchSemanticsNode().boundsInRoot.left, 1f)
        Assert.assertEquals(
            left,
            ui.onAllNodesWithText("OUT1  ", substring = true, useUnmergedTree = true)[0]
                .fetchSemanticsNode()
                .boundsInRoot
                .left,
            1f,
        )
        save("cards")
        ui.onNodeWithText("Prime power bank full charge").performTouchInput { longClick() }
        ui.onNodeWithContentDescription("Rename").assertIsDisplayed()
        Assert.assertEquals(
            title.fetchSemanticsNode().boundsInRoot.left,
            locked.fetchSemanticsNode().boundsInRoot.left,
            1f,
        )
        save("cards-selected")
    }

    @Test
    fun settingsInBothThemes() {
        ui.runOnIdle {
            ui.activity.m.set("dynamic", false)
            ui.activity.m.set("theme", "Dark")
        }
        ui.onNodeWithText("Explore demo").performClick()
        val menu = ui.onNodeWithContentDescription("Settings").fetchSemanticsNode().boundsInRoot
        val title = ui.onNodeWithText("Cuktech").fetchSemanticsNode().boundsInRoot
        Assert.assertTrue(menu.right <= title.left)
        save("monitor")
        ui.onNodeWithContentDescription("Settings").performClick()
        ui.onNodeWithText("Background recording").assertIsDisplayed()
        val sections =
            listOf(
                "Background recording",
                "Recording activity",
                "Recording sync",
                "Appearance",
                "Connection",
                "Device",
                "Diagnostics",
                "About",
            )
        val tops = sections.map { ui.onNodeWithText(it).fetchSemanticsNode().positionInRoot.y }
        Assert.assertTrue(tops.zipWithNext().all { (a, b) -> a < b })
        save("dark")
        ui.onNodeWithText("Appearance").performScrollTo().performClick()
        ui.onNodeWithText("Light").performScrollTo().performClick()
        ui.onNodeWithText("Recording activity").performScrollTo().performClick()
        ui.onNodeWithText("After activity").performScrollTo().assertIsDisplayed()
        save("light")
        ui.onNodeWithContentDescription("Back to settings").performClick()
        ui.onNodeWithText("Light").assertExists()
        ui.onNodeWithText("Connection").performScrollTo().performClick()
        ui.onNodeWithText("Connect on launch").performScrollTo().performClick().assertIsOff()
        ui.onNodeWithText("About").performScrollTo().performClick()
        ui.onNodeWithText("Cuktech for Android").performScrollTo().assertIsDisplayed()
        save("tools")
    }
}
