package com.github.kusl.myslots.feedback

import com.github.kusl.myslots.core.Cue
import com.github.kusl.myslots.core.Spin
import com.github.kusl.myslots.core.Tier
import com.github.kusl.myslots.data.Settings
import kotlin.random.Random
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Sound and touch for everything the machine does, each following its own switch in Settings.
 * The machine screen calls this as the reels move, so what you hear and feel lines up with what
 * you see. Nothing plays while the app is out of sight.
 */
class Feedback(
    private val sound: SoundEngine,
    private val haptics: Haptics,
    private val settings: () -> Settings,
    private val scope: CoroutineScope,
) {
    private var shower: Job? = null

    fun press() = play(Sfx.PRESS) { haptics.press() }

    fun deny() = play(Sfx.DENY) { haptics.deny() }

    fun cue(cue: Cue, spin: Spin) {
        when (cue) {
            is Cue.Tick -> if (cue.slow) {
                play(Sfx.TICK_SLOW, rate = 1f + cue.reel * 0.05f) { haptics.tick() }
            } else {
                play(Sfx.TICK, rate = 0.95f + cue.reel * 0.04f)
            }
            is Cue.Stop -> play(Sfx.STOP, rate = 1f + cue.reel * 0.035f) { haptics.stop() }
            is Cue.Tease -> play(Sfx.TEASE)
            Cue.Done -> result(spin)
        }
    }

    private fun result(spin: Spin) {
        when (spin.outcome.tier) {
            Tier.JACKPOT -> {
                play(Sfx.JACKPOT) { haptics.jackpot() }
                coinShower()
            }
            Tier.WIN -> play(Sfx.WIN) { haptics.win() }
            Tier.NONE -> Unit
        }
    }

    /** Coins clattering into the tray for a couple of seconds after a jackpot. */
    private fun coinShower() {
        shower?.cancel()
        shower = scope.launch {
            val random = Random(System.nanoTime())
            delay(450)
            repeat(16) {
                play(Sfx.COIN, rate = 0.85f + random.nextFloat() * 0.45f)
                delay(60L + random.nextLong(170))
            }
        }
    }

    /** Stops the coin shower, for example when the next spin starts. */
    fun quiet() {
        shower?.cancel()
    }

    private inline fun play(sfx: Sfx, rate: Float = 1f, haptic: () -> Unit = {}) {
        val s = settings()
        if (s.sound && s.volume > 0) sound.play(sfx, s.volume / 100f, rate)
        if (s.haptics) haptic()
    }
}
