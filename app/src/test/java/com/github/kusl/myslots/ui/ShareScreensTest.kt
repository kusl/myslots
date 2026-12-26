package com.github.kusl.myslots.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import com.github.kusl.myslots.core.BridgeProblem
import com.github.kusl.myslots.core.SharedSpin
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinStats
import com.github.kusl.myslots.core.SpinStatsBuilder
import com.github.kusl.myslots.core.TestSpins.T0
import com.github.kusl.myslots.core.TestSpins.spin
import com.github.kusl.myslots.core.TestSpins.table
import com.github.kusl.myslots.core.World
import com.github.kusl.myslots.data.Settings
import com.github.kusl.myslots.share.ShareState
import com.github.kusl.myslots.ui.detail.SpinDetail
import com.github.kusl.myslots.ui.settings.SHARE_NOTICE
import com.github.kusl.myslots.ui.settings.ServerDialog
import com.github.kusl.myslots.ui.settings.ShareCard
import com.github.kusl.myslots.ui.settings.ShareDialog
import com.github.kusl.myslots.ui.settings.shareLine
import com.github.kusl.myslots.ui.stats.EveryoneContent
import com.github.kusl.myslots.ui.stats.WhoseStats
import com.github.kusl.myslots.ui.theme.MySlotsTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ShareScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private val on = Settings(shareSpins = true)

    @Composable
    private fun Scrolling(content: @Composable () -> Unit) {
        MySlotsTheme { Column(Modifier.verticalScroll(rememberScrollState())) { content() } }
    }

    @Test
    fun `the status line is calm and says what happens next`() {
        val at = Format.shortTime(T0)
        val synced = ShareState(lastSyncMs = T0)
        assertEquals("Sharing is off: nothing is sent or fetched.", shareLine(false, ShareState(waiting = 5)))
        assertEquals("Looking for the server…", shareLine(true, ShareState()))
        assertEquals("Everything is shared. Last synced $at.", shareLine(true, synced))
        assertEquals("1 spin is waiting to be sent. Last synced $at.", shareLine(true, synced.copy(waiting = 1)))
        assertEquals("Syncing… 2 spins are waiting to be sent.", shareLine(true, synced.copy(syncing = true, waiting = 2, problem = BridgeProblem.AWAY)))
        assertEquals("No network. Sharing continues when it's back.", shareLine(true, synced.copy(online = false)))
        assertEquals("The server can't be reached right now. Next try $at.", shareLine(true, synced.copy(problem = BridgeProblem.AWAY, retryAtMs = T0)))
    }

    @Test
    fun `the card shows the server and its actions`() {
        val calls = ArrayList<String>()
        val state = ShareState(address = "https://a-b.trycloudflare.com", lastSyncMs = T0)
        compose.setContent {
            Scrolling { ShareCard(on, state, { calls += "switch $it" }, { calls += "sync" }, { calls += "find" }, { calls += "choose" }) }
        }
        compose.onNodeWithText("Default server: https://a-b.trycloudflare.com").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Sync now").performScrollTo().performClick()
        compose.onNodeWithText("Find the server again").performScrollTo().performClick()
        compose.onNodeWithText("Choose a server").performScrollTo().performClick()
        compose.onNode(isToggleable()).performScrollTo().performClick()
        assertEquals(listOf("sync", "find", "choose", "switch false"), calls)
    }

    @Test
    fun `while off or with a chosen server, only what makes sense is offered`() {
        val settings = mutableStateOf(Settings())
        val state = mutableStateOf(ShareState())
        compose.setContent { Scrolling { ShareCard(settings.value, state.value, {}, {}, {}, {}) } }
        compose.onNodeWithText("Default server, found through github.com/kusl/myblazorplayground").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Sync now").assertDoesNotExist()
        settings.value = on.copy(shareServer = "https://mine.example")
        state.value = ShareState(syncing = true)
        compose.onNodeWithText("Your server: https://mine.example").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("Find the server again").assertDoesNotExist()
        compose.onNodeWithText("Sync now").assertIsNotEnabled()
    }

    @Test
    fun `the notice names what is published and that it can't be undone`() {
        var accepted = false
        compose.setContent { MySlotsTheme { ShareDialog(onAccept = { accepted = true }, onDecline = {}) } }
        compose.onNodeWithText(SHARE_NOTICE).assertExists()
        for (part in listOf("imported ones included", "anyone can read it", "to the millisecond", "when you play", "internet address", "can't be taken back", "mobile data", "while the app is closed")) {
            assertTrue(part, part in SHARE_NOTICE)
        }
        assertEquals(false, accepted)
        compose.onNodeWithText("Share them").performClick()
        assertTrue(accepted)
    }

    @Test
    fun `a chosen address is checked before it is used`() {
        var saved: String? = null
        compose.setContent { MySlotsTheme { ServerDialog(current = "", onSave = { saved = it }, onDismiss = {}) } }
        compose.onNodeWithText("Use the default").assertDoesNotExist()
        compose.onNode(hasSetTextAction()).performTextReplacement("http://slots.example")
        compose.onNodeWithText("Use this server").performClick()
        compose.onNodeWithText("The address must start with https://.").assertExists()
        assertNull(saved)
        compose.onNode(hasSetTextAction()).performTextReplacement(" Slots.Example/ ")
        compose.onNodeWithText("Use this server").performClick()
        assertEquals("https://slots.example", saved)
    }

    @Test
    fun `everyone's page invites before sharing and shows nothing else`() {
        var asked = 0
        compose.setContent { MySlotsTheme { EveryoneContent(World(SpinStats()), on = false, ShareState(), onShare = { asked++ }, onOpenSpin = {}) } }
        compose.onNodeWithText("Share my spins").performScrollTo().performClick()
        assertEquals(1, asked)
        compose.onNodeWithText("SEEN AND EXPECTED").assertDoesNotExist()
    }

    @Test
    fun `everyone's page shows the totals and opens a winner`() {
        val jackpot = spin(1, "QQQQ7")
        val win = spin(2, "K1KJK", auto = true)
        val world = World(SpinStatsBuilder.of(table(jackpot, win, spin(3, "ABCED"))), listOf(SharedSpin(jackpot, mine = false)), listOf(SharedSpin(win, mine = true)))
        var opened: Spin? = null
        var everyone = true
        compose.setContent {
            MySlotsTheme {
                EveryoneContent(world, on = true, ShareState(lastSyncMs = T0), onShare = {}, onOpenSpin = { opened = it }) { WhoseStats(everyone = true) { everyone = it } }
            }
        }
        compose.onNodeWithText("2 by hand · 1 auto").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("${Format.shortTime(win.atMillis)} · you").performScrollTo().assertIsDisplayed()
        compose.onNodeWithText(Format.shortTime(jackpot.atMillis)).performScrollTo().performClick()
        assertEquals(jackpot, opened)
        compose.onNodeWithText("You").performScrollTo().performClick()
        assertEquals(false, everyone)
    }

    @Test
    fun `someone else's spin says so`() {
        compose.setContent { MySlotsTheme { SpinDetail(spin(1, "QQQQ7", auto = true), mine = false) } }
        compose.onNodeWithText("Another player's auto spin").performScrollTo().assertIsDisplayed()
    }
}
