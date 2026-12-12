package dev.lex.remote

import android.graphics.Bitmap
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w393dp-h852dp-port-xxhdpi")
class ConsoleTest {
    @get:Rule val ui = createAndroidComposeRule<MainActivity>()
    private val model get() = ViewModelProvider(ui.activity)[RemoteModel::class.java]

    // Exercise the real activity and its UI without opening a control session.
    private fun showSession() = ui.runOnIdle {
        model.live.value = Live("Study PC", "Local", 15)
        model.image.value = ScreenImage(Bitmap.createBitmap(1280, 720, Bitmap.Config.ARGB_8888),
            listOf("Monitor 1", "Monitor 2"), 0)
    }

    @Test fun guideManualEntryAndRelayOptions() {
        ui.onNodeWithText("Install guide").performClick()
        ui.onNodeWithText("Download Android APK").assertExists()
        ui.onNodeWithText("Download Windows companion").assertExists()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Enter IP").performClick()
        ui.onNodeWithText("PC IP address").performTextInput("192.168.1.52")
        ui.onNodeWithContentDescription("Connect locally").assertIsEnabled()
        ui.onNodeWithText("Enter IP").performClick()
        ui.runOnIdle {
            model.pcs.value = listOf(Pc("pin", "Study PC", listOf("192.168.1.52"), relay = "example.org"))
        }
        ui.onNodeWithContentDescription("More connection options").performClick()
        ui.onNodeWithText("Force relay").assertIsDisplayed()
        ui.onNodeWithText("Pair again").assertIsDisplayed()
    }

    @Test fun connectedPagesAndFileActions() {
        showSession()
        ui.runOnIdle {
            model.files.jobs.value = listOf(
                Transfer("1", "", "Photos.zip", true, size = 1048576, bytes = 40000, state = "Running",
                    bytesPerSecond = 12000, progressKnown = true),
                Transfer("2", "", "Notes.pdf", false, size = 12000, bytes = 12000, state = "Done")
            )
        }
        ui.onNodeWithContentDescription("Touchpad settings").performClick()
        ui.onNodeWithText("Sensitivity").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Keyboard").performClick()
        ui.onNodeWithText("Ctrl").performClick()
        ui.onNodeWithText("Ctrl").assertIsSelected()
        ui.onNodeWithText("Files").performClick()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Resume").assertIsDisplayed()
        ui.onNodeWithText("Show").performClick()
        ui.onNodeWithText("Notes.pdf").assertExists()
        ui.onNodeWithText("Controls").performClick()
        ui.onNodeWithText("Install guide").performClick()
        ui.onNodeWithText("Download Android APK").assertExists()
    }

    @Test fun displayOptionsAndBackRestoreNavigation() {
        showSession()
        ui.onNodeWithText("Screen").performClick()
        ui.onNodeWithText("Full screen").performClick()
        ui.onNodeWithText("Disconnect").assertDoesNotExist()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("Fill display").performClick()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("Low data").performClick()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("Monitor 2").performClick()
        ui.onNodeWithText("Exit full screen").performClick()
        ui.onNodeWithText("Disconnect").assertIsDisplayed()
        ui.onNodeWithText("Full screen").performClick()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithText("Full screen").assertIsDisplayed()
    }

    @Test @Config(qualifiers = "w852dp-h393dp-land-xxhdpi")
    fun twoFingerTapRestoresHiddenControlsInLandscape() {
        showSession()
        ui.onNodeWithContentDescription("Screen").performClick()
        ui.onNodeWithText("Full screen").performClick()
        ui.onNodeWithText("Disconnect").assertDoesNotExist()
        ui.mainClock.advanceTimeBy(6000)
        ui.onNodeWithText("Display").assertDoesNotExist()
        fun toggle() = ui.onRoot().performTouchInput {
            down(0, center - Offset(60f, 0f))
            down(1, center + Offset(60f, 0f))
            advanceEventTime(60)
            up(1)
            up(0)
        }
        toggle()
        ui.onNodeWithText("Display").assertIsDisplayed()
        toggle()
        ui.onNodeWithText("Display").assertDoesNotExist()
        toggle()
        ui.onNodeWithText("Exit full screen").performClick()
        ui.onNodeWithText("Disconnect").assertIsDisplayed()
    }
}
