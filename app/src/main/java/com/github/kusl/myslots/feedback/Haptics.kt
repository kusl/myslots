package com.github.kusl.myslots.feedback

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RequiresApi
import com.github.kusl.myslots.core.Logger

/**
 * Haptic patterns for the machine. Uses the richest effects the phone supports: composed
 * primitives (Android 12+, when the motor supports them), then predefined effects (Android 10+),
 * then plain timed pulses.
 */
class Haptics(context: Context) {
    private val log = Logger("Haptics")

    private val vibrator: Vibrator? = if (Build.VERSION.SDK_INT >= 31) {
        context.getSystemService(VibratorManager::class.java)?.defaultVibrator
    } else {
        context.getSystemService(Vibrator::class.java)
    }

    private val usable: Boolean = vibrator?.hasVibrator() == true

    private val primitives: Boolean = Build.VERSION.SDK_INT >= 31 && usable && supportsPrimitives()

    init {
        log.d { "Vibrator present: $usable, composed effects: $primitives" }
    }

    @RequiresApi(31)
    private fun supportsPrimitives(): Boolean = vibrator!!.areAllPrimitivesSupported(
        VibrationEffect.Composition.PRIMITIVE_CLICK,
        VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
        VibrationEffect.Composition.PRIMITIVE_THUD,
        VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
        VibrationEffect.Composition.PRIMITIVE_SLOW_RISE,
    )

    /** A symbol passing on a slowing reel. */
    fun tick() = vibrate {
        when {
            Build.VERSION.SDK_INT >= 31 && primitives -> compose { it.addPrimitive(VibrationEffect.Composition.PRIMITIVE_LOW_TICK, 0.5f) }
            Build.VERSION.SDK_INT >= 29 -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            else -> VibrationEffect.createOneShot(6, 60)
        }
    }

    /** A reel locking into place. */
    fun stop() = vibrate {
        when {
            Build.VERSION.SDK_INT >= 31 && primitives -> compose { it.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 0.8f) }
            Build.VERSION.SDK_INT >= 29 -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_HEAVY_CLICK)
            else -> VibrationEffect.createOneShot(22, 200)
        }
    }

    fun press() = vibrate {
        when {
            Build.VERSION.SDK_INT >= 31 && primitives -> compose { it.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.9f) }
            Build.VERSION.SDK_INT >= 29 -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            else -> VibrationEffect.createOneShot(15, 160)
        }
    }

    /** The press didn't count: the reels were still spinning. */
    fun deny() = vibrate {
        if (Build.VERSION.SDK_INT >= 29) {
            VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
        } else {
            VibrationEffect.createWaveform(longArrayOf(0, 20, 80, 20), -1)
        }
    }

    fun win() = vibrate {
        if (Build.VERSION.SDK_INT >= 31 && primitives) {
            compose {
                it.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.7f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 60)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 0.8f, 90)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, 1f, 90)
            }
        } else {
            waveform(longArrayOf(0, 40, 70, 40, 70, 80), intArrayOf(0, 180, 0, 180, 0, 255))
        }
    }

    fun jackpot() = vibrate {
        if (Build.VERSION.SDK_INT >= 31 && primitives) {
            compose { c ->
                c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_SLOW_RISE, 1f)
                    .addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1f, 40)
                repeat(8) { k -> c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, if (k % 2 == 0) 1f else 0.6f, 70) }
                c.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, 1f, 120)
            }
        } else {
            waveform(
                longArrayOf(0, 120, 60, 60, 60, 60, 60, 60, 60, 60, 60, 200),
                intArrayOf(0, 255, 0, 200, 0, 220, 0, 240, 0, 255, 0, 255),
            )
        }
    }

    @RequiresApi(31)
    private inline fun compose(build: (VibrationEffect.Composition) -> Unit): VibrationEffect =
        VibrationEffect.startComposition().also(build).compose()

    private fun waveform(timings: LongArray, amplitudes: IntArray): VibrationEffect =
        if (vibrator?.hasAmplitudeControl() == true) {
            VibrationEffect.createWaveform(timings, amplitudes, -1)
        } else {
            VibrationEffect.createWaveform(timings, -1)
        }

    private inline fun vibrate(effect: () -> VibrationEffect) {
        if (!usable) return
        try {
            vibrator?.vibrate(effect())
        } catch (e: RuntimeException) {
            log.w(e) { "Vibration failed" }
        }
    }
}
