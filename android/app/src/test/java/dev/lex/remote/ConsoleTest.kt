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
        model.live.value = Live("Study PC", "Local", 15, screenV2 = true, presenter = true)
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

    @Test fun precisionStatsQuickTypingAndPrivacy() {
        showSession()
        ui.onNodeWithText("Screen").performClick()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("High detail").performClick()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("Stream stats").performClick()
        ui.onNodeWithText("1280 × 720").assertExists()
        ui.onNodeWithText("Touch").performClick()
        ui.onNodeWithText("Precision").performClick()
        ui.onNodeWithText("Drag to aim", substring = true).assertIsDisplayed()
        ui.onRoot().performTouchInput { swipe(center, center + Offset(120f, 35f)) }
        ui.onNodeWithText("Precision").performClick()
        ui.onNodeWithText("Quick keyboard").performClick()
        ui.onNodeWithText("Type on PC").performTextInput("Résumé")
        ui.onNodeWithText("Send text").assertIsEnabled().performClick()
        ui.onNodeWithText("Precision").performClick()
        ui.onNodeWithText("View only").performClick()
        ui.onNodeWithText("View only").performClick()
        ui.onNodeWithText("Quick keyboard").assertIsNotEnabled()
        ui.onNodeWithText("Touch").performClick()
        ui.runOnIdle { model.screenPaused.value = true }
        ui.onNodeWithText("Screen sharing paused on the PC").assertIsDisplayed()
        ui.onNodeWithText("1280 × 720").assertDoesNotExist()
        ui.onNodeWithText("View only").assertIsNotEnabled()
    }

    @Test fun filterSortAndSelectAcrossQueries() {
        showSession()
        ui.runOnIdle {
            model.files.listing.value = listOf(Listing("1", "Plan.pdf", 4000), Listing("2", "Sales.PDF", 8000),
                Listing("3", "Notes.txt", 60))
        }
        ui.onNodeWithText("Files").performClick()
        ui.onNodeWithContentDescription("Sort PC files").performClick()
        ui.onNodeWithText("Largest first").performClick()
        ui.onNodeWithText("Select").performClick()
        ui.onNodeWithText("Search PC files").performTextInput("pdf")
        ui.onNodeWithText("Notes.txt").assertDoesNotExist()
        ui.onNodeWithText("Select shown").performClick()
        ui.onNodeWithText("Retrieve 2", substring = true).assertIsEnabled()
        ui.onNodeWithText("Search PC files").performTextClearance()
        ui.onNodeWithText("Notes.txt").performClick()
        ui.onNodeWithText("Retrieve 3", substring = true).assertIsEnabled()
        ui.onNodeWithText("Clear shown").performClick()
        ui.onNodeWithText("Retrieve 0").assertIsNotEnabled()
    }

    @Test fun presenterAndReadOnlySession() {
        showSession()
        ui.onNodeWithText("Controls").performClick()
        ui.onNodeWithText("Presentation remote").performClick()
        ui.onNodeWithText("Start show").performClick()
        ui.onNodeWithText("Pause timer").performClick()
        ui.onNodeWithText("Reset timer").performClick()
        ui.onNodeWithText("00:00").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.runOnIdle { model.live.value = Live("Study PC", "Local", 8) }
        ui.onNodeWithText("Presentation remote").assertDoesNotExist()
        ui.onNodeWithText("Screen").performClick()
        ui.onNodeWithText("View only").assertIsNotEnabled()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("High detail").assertDoesNotExist()
        ui.onNodeWithText("Standard").assertExists()
    }
}
