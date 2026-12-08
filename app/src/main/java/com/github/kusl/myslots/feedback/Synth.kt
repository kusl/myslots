package com.github.kusl.myslots.feedback

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.sin
import kotlin.random.Random

/** The machine's sound effects, as names for [SoundEngine]. */
enum class Sfx(val volume: Float) {
    TICK(0.30f),
    TICK_SLOW(0.55f),
    STOP(0.85f),
    TEASE(0.55f),
    WIN(0.9f),
    JACKPOT(1.0f),
    COIN(0.55f),
    PRESS(0.6f),
    DENY(0.6f),
}

/**
 * A small additive synthesiser that makes every sound the app plays, so the APK carries no
 * audio files. Pure Kotlin, 16-bit mono at [RATE] Hz, and deterministic (noise is seeded).
 */
object Synth {
    const val RATE = 22_050

    fun render(sfx: Sfx): ShortArray = when (sfx) {
        Sfx.TICK -> tick(2_900.0, 0.010)
        Sfx.TICK_SLOW -> tick(1_700.0, 0.018)
        Sfx.STOP -> thunk()
        Sfx.TEASE -> tease()
        Sfx.WIN -> win()
        Sfx.JACKPOT -> jackpot()
        Sfx.COIN -> coin()
        Sfx.PRESS -> press()
        Sfx.DENY -> deny()
    }

    /** A reel symbol clicking past the pawl: a ping over a burst of noise. */
    private fun tick(freq: Double, seconds: Double): ShortArray {
        val noise = Random(1)
        return samples(seconds) { t ->
            val env = exp(-t / (seconds / 4))
            (sin(2 * PI * freq * t) * 0.6 + (noise.nextDouble() * 2 - 1) * 0.4) * env
        }
    }

    /** A reel locking in place: a falling low thud with a click on top. */
    private fun thunk(): ShortArray {
        val noise = Random(2)
        return samples(0.16) { t ->
            val freq = 70 + 140 * exp(-t * 30)
            val body = sin(2 * PI * freq * t) * exp(-t * 22)
            val click = (noise.nextDouble() * 2 - 1) * exp(-t * 400) * 0.5
            body * 0.9 + click
        }
    }

    /** Suspense while the last reels crawl in: a rising tone with tremolo. */
    private fun tease(): ShortArray = samples(1.1) { t ->
        val freq = 330 * Math.pow(2.0, t * 1.2)
        val tremolo = 0.6 + 0.4 * sin(2 * PI * 9 * t)
        val fade = minOf(1.0, t * 8) * minOf(1.0, (1.1 - t) * 6)
        (sin(2 * PI * freq * t) + 0.3 * sin(4 * PI * freq * t)) / 1.3 * tremolo * fade * 0.7
    }

    /** A win: a bright bell arpeggio up a major chord. */
    private fun win(): ShortArray = arpeggio(doubleArrayOf(523.25, 659.25, 783.99, 1046.5, 1318.5), step = 0.085, ring = 0.55)

    /** A jackpot: a fast fanfare climbing two octaves, then a held chord with vibrato. */
    private fun jackpot(): ShortArray {
        val run = doubleArrayOf(392.0, 523.25, 659.25, 783.99, 1046.5, 1318.5, 1568.0)
        val step = 0.07
        val chordAt = run.size * step
        val chord = doubleArrayOf(1046.5, 1318.5, 1568.0, 2093.0)
        val length = chordAt + 1.6
        return samples(length) { t ->
            var v = 0.0
            run.forEachIndexed { k, f ->
                val start = k * step
                if (t >= start) v += bell(f, t - start) * exp(-(t - start) * 7)
            }
            if (t >= chordAt) {
                val u = t - chordAt
                val vibrato = 1 + 0.006 * sin(2 * PI * 5.5 * u)
                val swell = minOf(1.0, u * 10) * exp(-u * 1.6)
                chord.forEach { f -> v += 0.55 * swell * (sin(2 * PI * f * vibrato * u) + 0.25 * sin(4 * PI * f * vibrato * u)) }
            }
            v / 3.2
        }
    }

    /** A coin landing in the tray: a few inharmonic partials that die quickly. */
    private fun coin(): ShortArray = samples(0.32) { t ->
        val partials = doubleArrayOf(2_093.0, 3_312.0, 4_801.0, 6_270.0)
        var v = 0.0
        partials.forEachIndexed { k, f -> v += sin(2 * PI * f * t) * exp(-t * (14 + k * 9)) / (k + 1) }
        v * 0.8
    }

    /** The big button going down. */
    private fun press(): ShortArray = samples(0.05) { t ->
        (sin(2 * PI * 220 * t) * 0.7 + sin(2 * PI * 880 * t) * 0.3) * exp(-t * 90)
    }

    /** "Not now": two low buzzes. */
    private fun deny(): ShortArray = samples(0.22) { t ->
        val on = if (t < 0.08 || t in 0.12..0.20) 1.0 else 0.0
        val square = if (sin(2 * PI * 150 * t) >= 0) 1.0 else -1.0
        square * on * 0.35
    }

    private fun arpeggio(notes: DoubleArray, step: Double, ring: Double): ShortArray =
        samples(step * notes.size + ring) { t ->
            var v = 0.0
            notes.forEachIndexed { k, f ->
                val start = k * step
                if (t >= start) v += bell(f, t - start) * exp(-(t - start) * 5)
            }
            v / 2.2
        }

    /** A bell-like tone: the fundamental plus the slightly sharp partials real bells have. */
    private fun bell(freq: Double, t: Double): Double =
        sin(2 * PI * freq * t) + 0.45 * sin(2 * PI * freq * 2.01 * t) * exp(-t * 4) + 0.2 * sin(2 * PI * freq * 3.02 * t) * exp(-t * 8)

    private inline fun samples(seconds: Double, crossinline wave: (Double) -> Double): ShortArray {
        val n = (RATE * seconds).toInt()
        val fadeOut = (RATE * 0.004).toInt() // Avoids a click where the sound ends.
        return ShortArray(n) { i ->
            val t = i.toDouble() / RATE
            var v = wave(t)
            if (i > n - fadeOut) v *= (n - i).toDouble() / fadeOut
            (v.coerceIn(-1.0, 1.0) * 0.92 * Short.MAX_VALUE).toInt().toShort()
        }
    }

    /** 16-bit mono PCM WAV. */
    fun wav(samples: ShortArray): ByteArray {
        val data = samples.size * 2
        val buf = ByteBuffer.allocate(44 + data).order(ByteOrder.LITTLE_ENDIAN)
        buf.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray())
        buf.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1)
            .putInt(RATE).putInt(RATE * 2).putShort(2).putShort(16)
        buf.put("data".toByteArray()).putInt(data)
        for (s in samples) buf.putShort(s)
        return buf.array()
    }
}
