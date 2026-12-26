package com.github.kusl.myslots.data

import android.content.Context
import androidx.datastore.core.CorruptionException
import androidx.datastore.core.DataStore
import androidx.datastore.core.DataStoreFactory
import androidx.datastore.core.Serializer
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.dataStoreFile
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.MachineOptions
import com.github.kusl.myslots.core.SpinSpeed
import com.github.kusl.myslots.share.ShareConfig
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/**
 * The player's settings. Every property has a default, so files written by older versions keep
 * loading; sound and haptics are on until the player turns them off.
 */
@Serializable
data class Settings(
    val sound: Boolean = true,
    /** 0–100. */
    val volume: Int = 80,
    val haptics: Boolean = true,
    /** Calmer celebrations: no flashes, fewer particles, shorter. */
    val reduceMotion: Boolean = false,
    val speed: SpinSpeed = SpinSpeed.NORMAL,
    val autoSpinInBackground: Boolean = true,
    val stopAutoOnJackpot: Boolean = false,
    val keepScreenOn: Boolean = true,
    /** Whether we've already asked for notification permission for auto spin. */
    val askedForNotifications: Boolean = false,
    val shareSpins: Boolean = false,
    val shareServer: String = "",
) {
    val machineOptions: MachineOptions
        get() = MachineOptions(speed = speed, autoSpinInBackground = autoSpinInBackground, stopAutoOnJackpot = stopAutoOnJackpot)

    val shareConfig: ShareConfig
        get() = ShareConfig(on = shareSpins, server = shareServer)
}

/** Lenient on read so files from older and newer versions of the app keep loading. */
internal val StoreJson = Json {
    ignoreUnknownKeys = true
    coerceInputValues = true
    encodeDefaults = true
    explicitNulls = false
}

private object SettingsSerializer : Serializer<Settings> {
    override val defaultValue = Settings()

    override suspend fun readFrom(input: InputStream): Settings = try {
        StoreJson.decodeFromString(Settings.serializer(), input.readBytes().decodeToString())
    } catch (e: SerializationException) {
        throw CorruptionException("Unreadable settings", e)
    } catch (e: IllegalArgumentException) {
        throw CorruptionException("Unreadable settings", e)
    }

    override suspend fun writeTo(t: Settings, output: OutputStream) {
        output.write(StoreJson.encodeToString(Settings.serializer(), t).encodeToByteArray())
    }
}

/** Settings in `files/datastore/settings.json`, written atomically by DataStore. */
class SettingsRepository(context: Context, private val scope: CoroutineScope) {
    private val log = Logger("Settings")

    private val store: DataStore<Settings> = DataStoreFactory.create(
        serializer = SettingsSerializer,
        // A damaged file would otherwise make every read throw; start fresh instead.
        corruptionHandler = ReplaceFileCorruptionHandler {
            log.w(it) { "Settings file was damaged; using defaults" }
            Settings()
        },
        scope = CoroutineScope(scope.coroutineContext + Dispatchers.IO),
        produceFile = { context.dataStoreFile("settings.json") },
    )

    /** Starts with defaults for the moment before the file has been read. */
    val state: StateFlow<Settings> = store.data.stateIn(scope, SharingStarted.Eagerly, Settings())

    suspend fun current(): Settings = store.data.first()

    fun edit(transform: (Settings) -> Settings) {
        scope.launch {
            store.updateData { old -> transform(old).also { if (it != old) log.d { "Settings changed: $it" } } }
        }
    }
}
