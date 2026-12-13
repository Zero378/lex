package dev.lex.remote

import android.content.Intent
import androidx.activity.compose.setContent
import androidx.core.view.descendants
import android.view.ViewGroup
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import android.graphics.Bitmap
import android.view.TextureView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.ViewModelProvider
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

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

    @OptIn(ExperimentalTestApi::class)
    @Test fun physicalEnterSubmitsTheManualAddressOnlyOnce() {
        ui.onNodeWithText("Enter IP").performClick()
        val field = ui.onNodeWithText("PC IP address")
        field.performTextInput("127.0.0.1:99999")
        field.performKeyInput { keyDown(Key.Enter) }
        ui.onNodeWithText("Invalid port").assertDoesNotExist()
        field.performKeyInput { keyUp(Key.Enter) }
        ui.onNodeWithText("Invalid port").assertExists()
        ui.onNodeWithText("Download Android APK").assertDoesNotExist()
    }

    @Test fun nearbyAddressFollowsIdentityEvenWhenNamesMatch() {
        val pc = Pc("known", "Study PC", listOf("192.168.1.22"))
        val seen = Nearby("Study PC", "192.168.1.81", "known")
        val other = Nearby("Study PC", "192.168.1.51", "unknown")
        assertEquals(pc, pc.prefer(other))
        assertEquals(listOf(seen.host, pc.hosts.first()), pc.prefer(seen).prefer(seen).hosts)
        assertEquals("known", pc.prefer(seen).pin)
        ui.runOnIdle {
            model.pcs.value = listOf(pc)
            model.nearby.value = listOf(seen, other)
        }
        ui.onNodeWithText("Nearby · 192.168.1.81").assertIsDisplayed()
        ui.onNodeWithText(seen.host).assertDoesNotExist()
        ui.onNodeWithText(other.host).assertIsDisplayed()
    }

    @Test fun liveRouteAndPermissionChangesInDetails() {
        showSession()
        ui.runOnIdle { model.pingMs.value = 32 }
        ui.onNodeWithContentDescription("Connection details").performClick()
        ui.onNodeWithText("Local network · Encrypted").assertIsDisplayed()
        ui.onNodeWithText("32 ms").assertIsDisplayed()
        ui.onAllNodesWithText("Allowed").assertCountEquals(4)
        ui.runOnIdle {
            model.live.value = model.live.value?.copy(permissions = 8)
            model.pingMs.value = 65
        }
        ui.onAllNodesWithText("Off").assertCountEquals(3)
        ui.onNodeWithText("65 ms").assertIsDisplayed()
        ui.onNodeWithText("Done").performClick()
        ui.onNodeWithText("Allow access on your PC").assertIsDisplayed()
    }

    private fun share(text: String) = ui.runOnIdle {
        val intent = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
        InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(ui.activity, intent)
    }

    @Test fun sharedLinksWaitForReviewAndClipboardPermission() {
        val url = "https://example.org/a?q=résumé"
        share(url)
        ui.onNodeWithText("Connect to review your shared text.").assertIsDisplayed()
        ui.onNodeWithText(url).assertDoesNotExist()
        ui.runOnIdle { model.live.value = Live("Study PC", "Relayed", 1) }
        ui.onNodeWithText("Copy to Study PC?").assertIsDisplayed()
        ui.onNodeWithText(url).assertIsDisplayed()
        ui.onNodeWithText("Copy to PC").assertIsNotEnabled()
        ui.runOnIdle { model.live.value = model.live.value?.copy(permissions = 5) }
        ui.onNodeWithText("Copy to PC").assertIsEnabled().performClick()
        ui.onNodeWithText(url).assertDoesNotExist()
        share("Private")
        ui.onNodeWithText("Discard").performClick()
        ui.runOnIdle { assertNull(model.sharedText.value) }
        share("x".repeat(16001))
        ui.onNodeWithText("Copy to PC").assertDoesNotExist()
        ui.runOnIdle { assertNull(model.sharedText.value) }
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-xxhdpi")
    fun compactTouchpadPreferencesAndFileBadge() {
        showSession()
        ui.runOnIdle {
            model.files.jobs.value = listOf(Transfer("1", "other", "Elsewhere", true),
                Transfer("2", "", "Pending", true), Transfer("3", "", "Canceled", true, state = "Canceled"),
                Transfer("4", "", "Done", true, state = "Done"))
        }
        ui.onNode(hasStateDescription("1 pending transfer")).assertIsDisplayed()
        ui.onNodeWithContentDescription("Touchpad settings").performClick()
        ui.onNodeWithText("Reverse scrolling").assertIsOff().performClick()
        ui.onNodeWithText("Tap feedback").assertIsOff().performClick()
        ui.onNodeWithText("Pointer acceleration").assertIsOff().performClick()
        ui.onNodeWithText("Slide slowly", substring = true).assertExists()
        ui.onNodeWithText("Done").performClick()
        ui.runOnIdle {
            assertTrue(model.prefs.getBoolean("reverseScroll", false))
            assertTrue(model.prefs.getBoolean("tapFeedback", false))
            assertTrue(model.prefs.getBoolean("acceleration", false))
            model.live.value = model.live.value?.copy(permissions = 1)
        }
        ui.onNode(hasStateDescription("1 pending transfer")).assertDoesNotExist()
        ui.onNodeWithText("Controls").performClick()
        ui.onNodeWithContentDescription("Play / pause").assertIsDisplayed()
        ui.onNodeWithContentDescription("Volume up").assertIsDisplayed()
        ui.onNodeWithText("Phone to PC").assertDoesNotExist()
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
        ui.runOnIdle { model.prefs.edit().putBoolean("keepControls", false).apply() }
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

    @Test fun staticVideoFitsAndFillsWithoutASecondFrame() {
        ui.runOnIdle {
            val texture = TextureView(ui.activity)
            val overlay = MonitorView(ui.activity, model).also { it.video = texture }
            overlay.layout(0, 0, 540, 636)
            val video = ScreenImage(null, listOf("PC"), 0, width = 960, height = 540)
            overlay.display(video, false, 0, ScreenInput.Direct)
            assertEquals(1f, texture.scaleX, .001f)
            assertEquals(303.75f, texture.scaleY * 636, .001f)
            assertEquals(166.125f, texture.translationY, .001f)
            overlay.display(video, true, 1, ScreenInput.Direct)
            assertEquals(1f, texture.scaleY, .001f)
            assertEquals((540 - 636 * 16f / 9) / 2, texture.translationX, .001f)
            overlay.layout(0, 0, 960, 540)
            assertEquals(1f, texture.scaleX, .001f)
            assertEquals(0f, texture.translationX, .001f)
        }
    }

    @Test fun videoMenuUsesNegotiationAndKeepsLegacyQualityControls() {
        showSession()
        ui.runOnIdle { model.live.value = model.live.value?.copy(route = "Direct", video = true) }
        ui.onNodeWithText("Screen").performClick()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("Smooth · ", substring = true).assertExists()
        ui.onNodeWithText("Video · 30 FPS").assertExists()
        ui.onNodeWithText("Low data").performClick()
        ui.runOnIdle { model.live.value = model.live.value?.copy(video = false) }
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("Smooth · ", substring = true).assertDoesNotExist()
        ui.onNodeWithText("Auto").assertExists()
    }

    @OptIn(ExperimentalTestApi::class)
    @Test fun jumpToPageValidatesBoundsAndOffersTheLastPartialPage() {
        showSession()
        val page = FilePage(0, 48, 10_000)
        assertEquals(209, page.pages)
        assertEquals(9984, page.offset(209))
        assertNull(page.offset(210))
        ui.runOnIdle {
            model.live.value = model.live.value?.copy(paged = true)
            model.files.listing.value = List(48) { Listing("file$it", "Photo-$it.jpg", 1024) }
            model.files.page.value = page
        }
        ui.onNodeWithText("Files").performClick()
        ui.onNodeWithText("1–48 of 10000").performClick()
        ui.onNodeWithText("Page 1 of 209").assertIsDisplayed()
        ui.onNodeWithText("First page").assertIsNotEnabled()
        ui.onNodeWithText("Last page").assertIsEnabled()
        ui.onNodeWithText("Page number").performTextInput("210")
        ui.onNodeWithText("Go").assertIsNotEnabled()
        ui.onNodeWithText("Page number").performTextReplacement("209")
        ui.onNodeWithText("Go").assertIsEnabled()
        ui.onNodeWithText("Page number").performKeyInput { keyDown(Key.Enter) }
        ui.onNodeWithText("Page 1 of 209").assertExists()
        ui.onNodeWithText("Page number").performKeyInput { keyUp(Key.Enter) }
        ui.onNodeWithText("Page 1 of 209").assertDoesNotExist()
        ui.onNodeWithText("Access on this PC").assertDoesNotExist()
    }

    @Test fun remotePagesKeepSelectionsAndRespectResultBoundaries() {
        showSession()
        ui.runOnIdle {
            model.live.value = model.live.value?.copy(paged = true)
            model.files.listing.value = List(48) { Listing("id$it", "File-$it.txt", 1024) }
            model.files.page.value = FilePage(0, 48, 49)
        }
        ui.onNodeWithText("Files").performClick()
        ui.onNodeWithText("1–48 of 49").assertIsDisplayed()
        ui.onNodeWithText("Previous").assertIsNotEnabled()
        ui.onNodeWithText("Select").performClick()
        ui.onNodeWithText("File-0.txt").performClick()
        ui.onNodeWithText("Next").performClick()
        ui.runOnIdle {
            model.files.listing.value = listOf(Listing("id48", "Last.txt", 2048))
            model.files.page.value = FilePage(48, -1, 49)
        }
        ui.onNodeWithText("49–49 of 49").assertExists()
        ui.onNodeWithText("Next").assertIsNotEnabled()
        ui.onNodeWithText("Last.txt").performClick()
        ui.onNodeWithText("Retrieve 2", substring = true).assertIsEnabled()
        ui.onNodeWithText("Clear shown").performClick()
        ui.onNodeWithText("Retrieve 1", substring = true).assertIsEnabled()
        ui.onNodeWithText("Refresh").performClick()
        ui.onNodeWithText("Select shown").assertDoesNotExist()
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

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun customizePcByCertificateAndRespectPermissionsAndFileShares() {
        val desk = Pc("a".repeat(64), "Office", listOf("192.168.1.15"))
        val other = desk.copy(pin = "b".repeat(64), hosts = listOf("192.168.1.16"))
        ui.runOnIdle { model.pcs.value = listOf(desk, other) }
        ui.onAllNodesWithContentDescription("More connection options")[0].performClick()
        ui.onNodeWithText("Customize PC").performClick()
        ui.onNodeWithText("Nickname on this phone").performTextInput("Studio")
        ui.onNodeWithText("Touchpad").assertIsSelected()
        ui.onNodeWithText("Presentation").performScrollTo().performClick().assertIsSelected()
        ui.onNodeWithText("Share battery").assertIsOff().performClick()
        ui.onNodeWithText("Ring this phone").assertIsOff().performClick()
        ui.onNodeWithText("Save").assertIsDisplayed().performClick()
        ui.onNodeWithText("Studio").assertExists()
        ui.onNodeWithText("Opens Presentation").assertExists()
        ui.runOnIdle {
            val saved = PcOptions.read(model.prefs, desk.pin)
            assertEquals(PcOptions("Studio", Page.Presentation, true, true), saved)
            assertEquals(PcOptions(), PcOptions.read(model.prefs, other.pin))
            assertFalse(model.phone.ping(false, saved).has("canRing"))
            assertFalse(model.phone.ping(true, PcOptions()).has("battery"))
            assertFalse(model.phone.ping(true, PcOptions()).has("canRing"))
            model.startPage(desk.pin, 8)
            assertEquals(Page.Controls, model.page.value)
            model.showSharedFiles()
            model.startPage(desk.pin, 15)
            assertEquals(Page.Files, model.page.value)
            model.startPage(desk.pin, 15)
            model.live.value = Live("Office", "Local", 15, pin = desk.pin, presenter = true, phone = true)
        }
        ui.onNodeWithText("Start show").assertIsDisplayed()
        ui.onNodeWithText("Local · Studio").assertExists()
        ui.onNodeWithContentDescription("Connection details").performClick()
        ui.onNodeWithText("Customize PC").performScrollTo().performClick()
        ui.onNodeWithText("Ring this phone").assertIsOn()
    }

    @Test @Config(qualifiers = "w320dp-h640dp-port-xhdpi")
    fun seekBarSkipsRespectTrackBoundsAndReadOnlyAccess() {
        var requested = -1L
        var pressed = ""
        val track = Track("first", "Night train", "Piano", 5000, 120000, true, true)
        fun render(input: Boolean) = ui.runOnIdle {
            ui.activity.setContent {
                MaterialTheme(colorScheme = consoleColors) {
                    MediaDeck(track, input, null, null, { pressed = it }) { id, ms ->
                        assertEquals("first", id)
                        requested = ms
                    }
                }
            }
        }
        render(true)
        ui.onNodeWithText("0:05").assertIsDisplayed()
        ui.onNodeWithContentDescription("Back 10 seconds").performClick()
        ui.runOnIdle { assertEquals(0L, requested) }
        ui.onNodeWithContentDescription("Forward 10 seconds").assertIsDisplayed().performClick()
        ui.runOnIdle { assertEquals(15000L, requested) }
        ui.onNodeWithContentDescription("Playback position").performSemanticsAction(SemanticsActions.SetProgress) { it(.75f) }
        ui.onNodeWithContentDescription("Play / pause").performClick()
        ui.runOnIdle { assertEquals(90000L, requested); assertEquals("PlayPause", pressed) }
        render(false)
        ui.onNodeWithText("Night train").assertIsDisplayed()
        ui.onNodeWithContentDescription("Playback position").assertDoesNotExist()
        ui.onNodeWithContentDescription("Play / pause").assertDoesNotExist()
    }

    @Test @Config(qualifiers = "w640dp-h320dp-land-xhdpi")
    fun fullScreenPlayerKeepsSeekAndVolumeTogetherOnShortDisplays() {
        val track = Track("clip", "Night train", "Piano", 113000, 120000, true, true)
        var requested = -1L
        ui.runOnIdle {
            ui.activity.setContent {
                MaterialTheme(colorScheme = consoleColors) {
                    MediaDeck(track, true, null, null, {}, overlay = true) { _, ms -> requested = ms }
                }
            }
        }
        ui.onNodeWithText("Night train").assertIsDisplayed()
        ui.onNodeWithContentDescription("Playback position").assertIsDisplayed()
        ui.onNodeWithContentDescription("Volume up").assertIsDisplayed()
        ui.onNodeWithContentDescription("Forward 10 seconds").performClick()
        ui.runOnIdle { assertEquals(120000L, requested) }
    }

    @Test fun forgetRemovesOnlyTheConfirmedIdentityAndStopsAutomaticTransfers() {
        val old = Pc("a".repeat(64), "Office", listOf("192.168.1.15"), ticket = "old")
        val desk = old.copy(pin = "b".repeat(64), ticket = "new")
        val upload = Transfer("queued", old.pin, "file", true)
        val other = upload.copy(id = "other", pin = desk.pin)
        ui.runOnIdle {
            model.pcs.value = listOf(old, desk)
            model.customize(old.pin, PcOptions("Old PC", Page.Screen, true, true))
            model.customize(desk.pin, PcOptions("Current PC", Page.Files))
            model.prefs.edit().putBoolean("display." + old.pin + ".Local.fill", true)
                .putBoolean("display." + desk.pin + ".Local.fill", true).apply()
            model.files.jobs.value = listOf(upload, other)
        }
        fun ask() {
            ui.onAllNodesWithContentDescription("More connection options")[0].performClick()
            ui.onNodeWithText("Forget PC").performClick()
            ui.onNodeWithText("Forget Old PC?").assertIsDisplayed()
        }
        ask()
        ui.onNodeWithText("Cancel").performClick()
        ui.onNodeWithText("Old PC").assertExists()
        ask()
        ui.onNodeWithText("Forget").performClick()
        ui.onNodeWithText("Old PC").assertDoesNotExist()
        ui.onNodeWithText("Current PC").assertExists()
        ui.runOnIdle {
            assertEquals(listOf(desk), model.pcs.value)
            assertFalse(model.prefs.getString("pcs", "")!!.contains(old.pin))
            assertEquals(PcOptions(), PcOptions.read(model.prefs, old.pin))
            assertEquals("Current PC", PcOptions.read(model.prefs, desk.pin).nickname)
            assertFalse(model.prefs.contains("display." + old.pin + ".Local.fill"))
            assertTrue(model.prefs.contains("display." + desk.pin + ".Local.fill"))
            assertEquals(listOf(upload.copy(state = "Canceled"), other), model.files.jobs.value)
        }
    }

    @Test fun floatingScreenHidesTheControlsAndHonorsPrivacyPause() {
        ui.runOnIdle { model.prefs.edit().putBoolean("keepControls", false).apply() }
        showSession()
        ui.onNodeWithText("Screen").performClick()
        ui.onNodeWithText("Full screen").performClick()
        ui.onNodeWithText("Display").performClick()
        ui.onNodeWithText("Keep controls visible").performClick()
        ui.mainClock.advanceTimeBy(7000)
        ui.onNodeWithContentDescription("Playback controls").assertIsDisplayed().performClick()
        ui.onNodeWithContentDescription("Play / pause").assertIsDisplayed()
        ui.runOnIdle { ui.activity.onBackPressedDispatcher.onBackPressed() }
        ui.onNodeWithContentDescription("Play / pause").assertDoesNotExist()
        fun floating(enabled: Boolean) = ui.runOnIdle {
            ui.activity.onPictureInPictureModeChanged(enabled, ui.activity.resources.configuration)
        }
        floating(true)
        ui.onNodeWithText("Display").assertDoesNotExist()
        ui.onNodeWithText("Disconnect").assertDoesNotExist()
        ui.runOnIdle {
            val decor = ui.activity.window.decorView as ViewGroup
            val surface = decor.descendants.filterIsInstance<MonitorView>().single()
            assertFalse(surface.isClickable)
            assertTrue(surface.contentDescription.startsWith("Read-only monitor"))
        }
        ui.runOnIdle { model.screenPaused.value = true }
        ui.onNodeWithText("Screen sharing paused on the PC").assertIsDisplayed()
        ui.runOnIdle { model.screenPaused.value = false }
        floating(false)
        ui.onNodeWithText("Exit full screen").assertIsDisplayed()
    }
}
