package com.github.kusl.myslots.ui

import android.app.Application
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import com.github.kusl.myslots.core.Outcome
import com.github.kusl.myslots.core.Reels
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.SpinId
import com.github.kusl.myslots.core.SpinInProgress
import com.github.kusl.myslots.core.SpinPlan
import com.github.kusl.myslots.core.SpinSpeed
import com.github.kusl.myslots.core.SpinStats
import com.github.kusl.myslots.core.Symbols
import com.github.kusl.myslots.data.HistoryFilter
import com.github.kusl.myslots.data.Settings
import com.github.kusl.myslots.ui.detail.SpinDetail
import com.github.kusl.myslots.ui.history.HistoryContent
import com.github.kusl.myslots.ui.history.HistoryState
import com.github.kusl.myslots.ui.machine.MachineActions
import com.github.kusl.myslots.ui.machine.MachineContent
import com.github.kusl.myslots.ui.machine.MachineUi
import com.github.kusl.myslots.ui.settings.SettingsCards
import com.github.kusl.myslots.ui.stats.StatsContent
import com.github.kusl.myslots.ui.theme.MySlotsTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

// A plain Application keeps MySlotsApp (database, sounds, service) out of these screen tests.
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ScreensTest {

    @get:Rule
    val compose = createComposeRule()

    private fun spin(reels: String, auto: Boolean = false, seq: Long = 1): Spin {
        var v = 0L
        for (c in reels) v = v * Symbols.COUNT + Symbols.index(c)
        return Spin(SpinId.of(1_765_000_000_000L + seq, 1, v), auto, seq)
    }

    private val stats = SpinStats(
        total = 1234, auto = 1000, byOutcome = mapOf(Outcome.NOTHING to 1220L, Outcome.THREE_OF_A_KIND to 13L, Outcome.FOUR_OF_A_KIND to 1L),
    )

    @Test
    fun `the machine shows its counters and the spin button presses`() {
        var spins = 0
        compose.setContent {
            MySlotsTheme { MachineContent(MachineUi(stats = stats, last = spin("QQQXY")), { 0.0 }, MachineActions(onSpin = { spins++ })) }
        }
        compose.onNodeWithText("MY SLOTS").assertIsDisplayed()
        compose.onNodeWithText("1,234").assertIsDisplayed()
        compose.onNodeWithText("Three of a kind").assertIsDisplayed()
        compose.onNodeWithContentDescription("Spin").performScrollTo().performClick()
        assertEquals(1, spins)
    }

    @Test
    fun `while spinning the machine wishes luck and explains a refused press`() {
        val result = spin("KLMNP")
        val spinning = SpinInProgress(result, SpinPlan.create(Reels.START, result.reels, SpinSpeed.NORMAL), 0)
        compose.setContent {
            MySlotsTheme { MachineContent(MachineUi(spinning = spinning, denied = true), { 500.0 }, MachineActions()) }
        }
        compose.onNodeWithText("Good luck!").assertIsDisplayed()
        compose.onNodeWithText("Wait for the reels to stop").assertExists()
        compose.onNodeWithContentDescription("Reels spinning").assertExists()
    }

    @Test
    fun `auto spin shows its count and stops on a tap`() {
        var toggles = 0
        compose.setContent {
            MySlotsTheme { MachineContent(MachineUi(autoSpin = true, autoCount = 37), { 0.0 }, MachineActions(onAuto = { toggles++ })) }
        }
        compose.onNodeWithText("STOP · 37").performScrollTo().performClick()
        assertEquals(1, toggles)
    }

    @Test
    fun `history lists spins and switches filters`() {
        var filter: HistoryFilter? = null
        var opened: Spin? = null
        val rows = listOf(spin("QQQQ7", seq = 3), spin("ABCED", auto = true, seq = 2))
        compose.setContent {
            MySlotsTheme {
                HistoryContent(HistoryState(spins = rows, loading = false, end = true), stats, { filter = it }, {}, { opened = it })
            }
        }
        compose.onNodeWithText("Four of a kind").assertIsDisplayed()
        compose.onNodeWithText("Jackpots · 1").performClick()
        assertEquals(HistoryFilter.JACKPOTS, filter)
        compose.onNodeWithText("Four of a kind").performClick()
        assertEquals(rows[0], opened)
    }

    @Test
    fun `an empty jackpot list says how rare they are`() {
        compose.setContent {
            MySlotsTheme { HistoryContent(HistoryState(filter = HistoryFilter.JACKPOTS, loading = false, end = true), stats, {}, {}, {}) }
        }
        compose.onNodeWithText("No jackpots yet. They come about once in 9,460 spins; every one will be kept here.").assertIsDisplayed()
    }

    @Test
    fun `a winner's detail shows how rare it was and why`() {
        compose.setContent { MySlotsTheme { SpinDetail(spin("QQQQ7")) } }
        compose.onAllNodesWithText("1 in 9,598").onFirst().assertIsDisplayed()
        compose.onNodeWithText(Outcome.FOUR_OF_A_KIND.why).performScrollTo().assertIsDisplayed()
        compose.onNodeWithText("CHECK IT YOURSELF").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `stats compare what was seen with what was expected`() {
        compose.setContent { MySlotsTheme { StatsContent(stats) } }
        compose.onNodeWithText("1,234").assertIsDisplayed()
        compose.onNodeWithText("Rarest so far: Four of a kind (1 in 9,598)").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun `settings switches edit the settings`() {
        var settings = Settings()
        compose.setContent {
            MySlotsTheme {
                Column(Modifier.verticalScroll(rememberScrollState())) { SettingsCards(settings) { settings = it(settings) } }
            }
        }
        compose.onNodeWithText("Turbo").performScrollTo().performClick()
        assertEquals(SpinSpeed.TURBO, settings.speed)
    }
}
