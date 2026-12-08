package com.github.kusl.myslots.feedback

import android.content.Context
import android.media.AudioAttributes
import android.media.SoundPool
import com.github.kusl.myslots.core.Logger
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

/**
 * Plays the synthesised effects through a [SoundPool] with game audio attributes, so they follow
 * the media volume. The WAV files are written to the cache folder on first launch; their names
 * carry a version, so changing a sound makes a fresh file.
 */
class SoundEngine(private val context: Context, scope: CoroutineScope) {
    private val log = Logger("Sound")
    private val ids = ConcurrentHashMap<Sfx, Int>()
    private val loaded = ConcurrentHashMap.newKeySet<Int>()

    @Volatile
    private var pool: SoundPool? = null

    init {
        scope.launch(Dispatchers.IO) {
            try {
                val started = System.nanoTime()
                val p = SoundPool.Builder()
                    .setMaxStreams(10)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_GAME)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                            .build(),
                    )
                    .build()
                p.setOnLoadCompleteListener { _, id, status -> if (status == 0) loaded += id }
                for (sfx in Sfx.entries) ids[sfx] = p.load(file(sfx).path, 1)
                pool = p
                log.i { "Sounds ready in ${(System.nanoTime() - started) / 1_000_000} ms" }
            } catch (e: Exception) {
                log.e(e) { "Sounds are unavailable" }
            }
        }
    }

    /** [volume] is the player's master volume, 0–1. [rate] shifts the pitch, 0.5–2. */
    fun play(sfx: Sfx, volume: Float, rate: Float = 1f) {
        val p = pool ?: return
        val id = ids[sfx] ?: return
        if (id !in loaded) return
        val v = (sfx.volume * volume).coerceIn(0f, 1f)
        p.play(id, v, v, if (sfx == Sfx.JACKPOT || sfx == Sfx.WIN) 2 else 1, 0, rate.coerceIn(0.5f, 2f))
    }

    private fun file(sfx: Sfx): File {
        val file = File(context.cacheDir, "sfx-$VERSION-${sfx.name.lowercase()}.wav")
        if (!file.isFile || file.length() <= 44) file.writeBytes(Synth.wav(Synth.render(sfx)))
        return file
    }

    private companion object {
        /** Bump when any sound in [Synth] changes. */
        const val VERSION = 1
    }
}
