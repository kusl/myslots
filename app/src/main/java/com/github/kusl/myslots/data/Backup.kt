package com.github.kusl.myslots.data

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import com.github.kusl.myslots.core.ExportCodec
import com.github.kusl.myslots.core.ExportException
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.SpinStats
import com.github.kusl.myslots.core.SpinStatsBuilder
import com.github.kusl.myslots.core.SpinTable
import java.io.File
import java.io.IOException
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Where an import is up to. The import dialog shows whichever state this is in. */
sealed interface ImportState {
    data object Idle : ImportState
    data object Reading : ImportState
    data class Preview(val table: SpinTable, val stats: SpinStats, val source: String) : ImportState
    data class Importing(val done: Int, val total: Int) : ImportState
    data class Done(val result: ImportResult) : ImportState
    data class Failed(val message: String) : ImportState
}

/** What happened when copying an export. */
enum class CopyResult { COPIED, TOO_LARGE, FAILED }

/**
 * Export and import: the clipboard, the share sheet and files. Imports always merge: a spin
 * already on the phone (same ID) is skipped, so nothing is ever lost or doubled.
 */
class Backup(context: Context, private val store: SpinStore, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    private val log = Logger("Backup")
    private val _import = MutableStateFlow<ImportState>(ImportState.Idle)

    val importState: StateFlow<ImportState> = _import.asStateFlow()

    suspend fun exportText(): String = withContext(Dispatchers.Default) {
        val table = store.exportAll()
        ExportCodec.encode(table).also { log.i { "Export of ${table.size} spins is ${it.length} characters" } }
    }

    fun copy(text: String): CopyResult {
        if (text.length > CLIPBOARD_LIMIT) return CopyResult.TOO_LARGE
        return try {
            app.getSystemService(ClipboardManager::class.java)!!
                .setPrimaryClip(ClipData.newPlainText("My Slots export", text))
            CopyResult.COPIED
        } catch (e: RuntimeException) {
            // Over the Binder limit Android throws instead of copying.
            log.w(e) { "Copying ${text.length} characters failed" }
            CopyResult.FAILED
        }
    }

    fun clipboardText(): String? = try {
        app.getSystemService(ClipboardManager::class.java)?.primaryClip
            ?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(app)?.toString()
    } catch (e: RuntimeException) {
        log.w(e) { "Reading the clipboard failed" }
        null
    }

    /** A share-sheet intent: the text itself when it is small, otherwise a file attachment. */
    suspend fun shareIntent(text: String): Intent = withContext(Dispatchers.IO) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_SUBJECT, "My Slots export")
        if (text.length <= SHARE_TEXT_LIMIT) {
            send.putExtra(Intent.EXTRA_TEXT, text)
        } else {
            val dir = File(app.cacheDir, "exports").apply { mkdirs() }
            dir.listFiles()?.forEach { it.delete() }
            val file = File(dir, fileName())
            file.writeText(text)
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.files", file)
            send.putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        Intent.createChooser(send, "Share export")
    }

    suspend fun writeTo(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        val out = app.contentResolver.openOutputStream(uri, "wt") ?: throw IOException("Can't open $uri")
        out.bufferedWriter().use { it.write(text) }
        log.i { "Saved an export of ${text.length} characters" }
    }

    fun fileName(): String =
        "myslots-${LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd-HHmm", Locale.ROOT))}.txt"

    /** Decodes [text] and shows what it holds before anything is changed. */
    fun preview(text: String, source: String) {
        _import.value = ImportState.Reading
        scope.launch(Dispatchers.Default) {
            _import.value = try {
                val table = ExportCodec.decode(text)
                log.i { "Previewing ${table.size} spins from $source" }
                ImportState.Preview(table, SpinStatsBuilder.of(table), source)
            } catch (e: ExportException) {
                log.w { "Import from $source refused: ${e.message}" }
                ImportState.Failed(e.message ?: "The export can't be read.")
            } catch (e: OutOfMemoryError) {
                ImportState.Failed("The export is too large for this phone's memory.")
            }
        }
    }

    fun preview(uri: Uri, source: String) {
        _import.value = ImportState.Reading
        scope.launch(Dispatchers.IO) {
            val text = try {
                app.contentResolver.openInputStream(uri)?.use { input ->
                    val bytes = input.readNBytesCompat(MAX_FILE + 1)
                    if (bytes.size > MAX_FILE) null else bytes.decodeToString()
                }
            } catch (e: Exception) {
                log.w(e) { "Reading $uri failed" }
                null
            }
            if (text == null) {
                _import.value = ImportState.Failed("That file can't be read, or it's too large.")
            } else {
                preview(text, source)
            }
        }
    }

    fun confirm() {
        val preview = _import.value as? ImportState.Preview ?: return
        _import.value = ImportState.Importing(0, preview.table.size)
        scope.launch {
            _import.value = try {
                ImportState.Done(store.import(preview.table) { done -> _import.value = ImportState.Importing(done, preview.table.size) })
            } catch (e: Exception) {
                log.e(e) { "Import failed" }
                ImportState.Failed("The import stopped: ${e.message}. Spins added before the error were kept.")
            }
        }
    }

    fun dismiss() {
        if (_import.value !is ImportState.Importing) _import.value = ImportState.Idle
    }

    private fun java.io.InputStream.readNBytesCompat(limit: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buffer = ByteArray(64 * 1024)
        while (out.size() < limit) {
            val n = read(buffer, 0, minOf(buffer.size, limit - out.size()))
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        return out.toByteArray()
    }

    companion object {
        /**
         * Android moves clipboard text through a 1 MB Binder buffer, two bytes per character, shared
         * with everything else in flight. 250,000 characters (about 17,000 spins) stays well inside it.
         */
        const val CLIPBOARD_LIMIT = 250_000

        /** Larger shares go as a file, which every app that accepts attachments can take. */
        const val SHARE_TEXT_LIMIT = 100_000

        private const val MAX_FILE = 256 * 1024 * 1024
    }
}
