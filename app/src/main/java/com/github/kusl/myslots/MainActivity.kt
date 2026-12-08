package com.github.kusl.myslots

import android.content.Intent
import android.graphics.Color
import android.media.AudioManager
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.core.content.IntentCompat
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.ui.AppRoot
import com.github.kusl.myslots.ui.theme.MySlotsTheme

class MainActivity : ComponentActivity() {
    private val log = Logger("MainActivity")
    private val container: AppContainer get() = (application as MySlotsApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        super.onCreate(savedInstanceState)
        // The volume keys set the game's volume, not the ringer's.
        volumeControlStream = AudioManager.STREAM_MUSIC
        setContent {
            MySlotsTheme { AppRoot(container) }
        }
        if (savedInstanceState == null) handleShare(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleShare(intent)
    }

    override fun onStart() {
        super.onStart()
        container.setVisible(true)
    }

    override fun onStop() {
        container.setVisible(false)
        super.onStop()
    }

    /** An export shared to My Slots from another app, as text or as a file. */
    private fun handleShare(intent: Intent?) {
        intent ?: return
        when (intent.action) {
            Intent.ACTION_SEND -> {
                val text = intent.getStringExtra(Intent.EXTRA_TEXT)
                val uri = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)
                when {
                    text != null -> container.backup.preview(text, "shared text")
                    uri != null -> container.backup.preview(uri, "a shared file")
                }
                log.i { "Received a share to import" }
            }
            Intent.ACTION_VIEW -> intent.data?.let {
                log.i { "Opened a file to import" }
                container.backup.preview(it, "an opened file")
            }
        }
    }
}
