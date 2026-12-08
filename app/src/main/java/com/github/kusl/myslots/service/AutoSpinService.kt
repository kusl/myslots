package com.github.kusl.myslots.service

import android.Manifest
import android.annotation.SuppressLint
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.github.kusl.myslots.MainActivity
import com.github.kusl.myslots.MySlotsApp
import com.github.kusl.myslots.R
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.MachineEvent
import com.github.kusl.myslots.core.MachineState
import com.github.kusl.myslots.core.Odds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the process alive while auto spin runs with the app in the background, the way the web
 * version kept spinning in a background tab. It does no work itself: the machine lives in the
 * application. The ongoing notification shows the count and has a Stop button. A jackpot while
 * the app is hidden gets its own notification.
 */
class AutoSpinService : Service() {
    private val log = Logger("AutoSpinService")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val container get() = (application as MySlotsApp).container

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createChannels(this)
        goForeground(container.machine.state.value)
        scope.launch {
            container.machine.state
                .map { Triple(it.autoSpin, it.autoRunSpins, it.last?.id) }
                .distinctUntilChanged()
                .collect {
                    val state = container.machine.state.value
                    if (!state.autoSpin) {
                        log.i { "Auto spin stopped; leaving the foreground" }
                        stopSelf()
                    } else {
                        notify(this@AutoSpinService, ONGOING_ID, ongoing(state))
                    }
                }
        }
        scope.launch {
            container.machine.events.collect { event ->
                if (event is MachineEvent.Finished && event.spin.outcome.isJackpot && !container.visible.value) {
                    val spin = event.spin
                    notify(
                        this@AutoSpinService,
                        spin.id.hashCode(),
                        NotificationCompat.Builder(this@AutoSpinService, JACKPOT_CHANNEL)
                            .setSmallIcon(R.drawable.ic_notification)
                            .setContentTitle("JACKPOT! ${spin.outcome.title}")
                            .setContentText("${spin.reels} · ${Odds.oneIn(spin.outcome)}")
                            .setContentIntent(openApp(this@AutoSpinService))
                            .setAutoCancel(true)
                            .setCategory(NotificationCompat.CATEGORY_EVENT)
                            .build(),
                    )
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            log.i { "Stop pressed in the notification" }
            container.machine.setAutoSpin(false)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun goForeground(state: MachineState) {
        val notification = ongoing(state)
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(ONGOING_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(ONGOING_ID, notification)
        }
    }

    private fun ongoing(state: MachineState) = NotificationCompat.Builder(this, ONGOING_CHANNEL)
        .setSmallIcon(R.drawable.ic_notification)
        .setContentTitle("Auto spin is on")
        .setContentText(
            buildString {
                append(Odds.count(state.autoRunSpins.toLong())).append(if (state.autoRunSpins == 1) " spin" else " spins")
                state.last?.let { append(" · last ").append(it.reels).append(" ").append(it.outcome.title.lowercase()) }
            },
        )
        .setOngoing(true)
        .setOnlyAlertOnce(true)
        .setSilent(true)
        .setCategory(NotificationCompat.CATEGORY_SERVICE)
        .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
        .setContentIntent(openApp(this))
        .addAction(
            R.drawable.ic_stop,
            "Stop",
            PendingIntent.getService(
                this,
                1,
                Intent(this, AutoSpinService::class.java).setAction(ACTION_STOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            ),
        )
        .build()

    companion object {
        private const val ACTION_STOP = "com.github.kusl.myslots.STOP_AUTO_SPIN"
        private const val ONGOING_CHANNEL = "auto_spin"
        private const val JACKPOT_CHANNEL = "jackpots"
        private const val ONGOING_ID = 1

        /** Starts the service. Only works while the app is visible, which is when auto spin is switched on. */
        fun start(context: Context) {
            try {
                ContextCompat.startForegroundService(context, Intent(context, AutoSpinService::class.java))
            } catch (e: Exception) {
                // Android 12+ refuses from the background; auto spin then runs only while visible.
                Logger("AutoSpinService").w(e) { "Could not start the auto spin service" }
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AutoSpinService::class.java))
        }

        fun createChannels(context: Context) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(ONGOING_CHANNEL, "Auto spin", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Shown while auto spin keeps going in the background"
                    setShowBadge(false)
                },
            )
            manager.createNotificationChannel(
                NotificationChannel(JACKPOT_CHANNEL, "Jackpots", NotificationManager.IMPORTANCE_DEFAULT).apply {
                    description = "A jackpot landed while My Slots was in the background"
                },
            )
        }

        private fun openApp(context: Context): PendingIntent = PendingIntent.getActivity(
            context,
            0,
            Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        @SuppressLint("MissingPermission") // Checked on the first line.
        private fun notify(context: Context, id: Int, notification: android.app.Notification) {
            if (Build.VERSION.SDK_INT >= 33 &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
            ) {
                return
            }
            val manager = NotificationManagerCompat.from(context)
            if (!manager.areNotificationsEnabled()) return
            try {
                manager.notify(id, notification)
            } catch (e: SecurityException) {
                Logger("AutoSpinService").w(e) { "Notification refused" }
            }
        }
    }
}
