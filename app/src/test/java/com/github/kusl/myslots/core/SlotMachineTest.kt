package com.github.kusl.myslots.core

import java.util.Collections
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SlotMachineTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val recorded: MutableList<Spin> = Collections.synchronizedList(mutableListOf())
    private var options = MachineOptions(speed = SpinSpeed.TURBO)

    /** rand_b values to hand out, in order; after that, a counter. */
    private fun machine(vararg randB: Long): SlotMachine {
        val queue = ArrayDeque(randB.toList())
        val counter = AtomicLong(123_456_789)
        // The factory asks for rand_a first, then rand_b.
        var wantB = true
        val random = RandomBits {
            wantB = !wantB
            if (wantB) queue.removeFirstOrNull() ?: counter.addAndGet(9_876_543_211) else 0L
        }
        var clock = 1_765_000_000_000L
        return SlotMachine(
            recorder = { recorded += it },
            ids = SpinIdFactory(random) { clock++ },
            options = { options },
            scope = scope,
            now = { System.nanoTime() / 1_000_000 },
            timeScale = 0.01,
        )
    }

    private suspend fun awaitRecorded(count: Int) = withTimeout(5_000) { while (recorded.size < count) delay(5) }

    @After
    fun tearDown() = scope.cancel()

    @Test
    fun `nobody can press again until the reels stop`() = runBlocking {
        val m = machine(0)
        assertTrue(m.press())
        assertNotNull(m.state.value.spinning)
        assertFalse(m.press())
        withTimeout(5_000) { m.state.first { it.spinning == null } }
        assertEquals(Reels("AAAAA"), m.state.value.showing)
        assertEquals(Outcome.FIVE_OF_A_KIND, m.state.value.last!!.outcome)
        awaitRecorded(1)
        assertEquals(1, recorded.size)
        assertFalse(recorded.single().auto)
        assertTrue(m.press())
    }

    @Test
    fun `auto spin keeps pressing until stopped`() = runBlocking {
        val m = machine()
        m.setAutoSpin(true)
        withTimeout(10_000) { m.state.first { it.autoRunSpins >= 5 && it.spinning == null } }
        m.setAutoSpin(false)
        withTimeout(5_000) { m.state.first { it.spinning == null } }
        Thread.sleep(200)
        val count = recorded.size
        assertTrue(count >= 5)
        assertTrue(recorded.all { it.auto })
        Thread.sleep(200)
        assertEquals(count, recorded.size)
        assertEquals(0, m.state.value.autoRunSpins)
    }

    @Test
    fun `auto spin can stop itself on a jackpot`() = runBlocking {
        options = options.copy(stopAutoOnJackpot = true)
        val m = machine(1, 2, 0) // AAAAB (four of a kind) first: a jackpot.
        m.setAutoSpin(true)
        withTimeout(5_000) { m.state.first { !it.autoSpin && it.spinning == null } }
        awaitRecorded(1)
        assertEquals(1, recorded.size)
        assertEquals(Outcome.FOUR_OF_A_KIND, recorded.single().outcome)
    }

    @Test
    fun `auto spin waits while hidden if background spinning is off`() = runBlocking {
        options = options.copy(autoSpinInBackground = false)
        val m = machine()
        m.setVisible(false)
        m.setAutoSpin(true)
        Thread.sleep(300)
        assertEquals(0, recorded.size)
        m.setVisible(true)
        withTimeout(5_000) { m.state.first { it.autoRunSpins >= 2 } }
        m.setAutoSpin(false)
    }

    @Test
    fun `restore shows the last stored result`() {
        val m = machine()
        val last = Spin(SpinId.of(1000, 1, 2), auto = false)
        m.restore(last)
        assertEquals(last.reels, m.state.value.showing)
        assertEquals(last, m.state.value.last)
    }

    @Test
    fun `a failing store doesn't jam the machine`() = runBlocking {
        val m = SlotMachine(
            recorder = { error("disk full") },
            ids = SpinIdFactory({ 5L }) { 1000L },
            options = { options },
            scope = scope,
            now = { System.nanoTime() / 1_000_000 },
            timeScale = 0.01,
        )
        assertTrue(m.press())
        withTimeout(5_000) { m.state.first { it.spinning == null } }
        assertTrue(m.press())
    }
}
