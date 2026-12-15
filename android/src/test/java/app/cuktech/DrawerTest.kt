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
