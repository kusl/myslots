package com.github.kusl.myslots

import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.StrictMode
import android.os.SystemClock
import android.util.Log
import com.github.kusl.myslots.core.LogLevel
import com.github.kusl.myslots.core.LogSink
import com.github.kusl.myslots.core.Logger
import com.github.kusl.myslots.core.Logs
import com.github.kusl.myslots.core.RandomBits
import com.github.kusl.myslots.core.RecentLogs
import com.github.kusl.myslots.core.SlotMachine
import com.github.kusl.myslots.core.SpinIdFactory
import com.github.kusl.myslots.data.Backup
import com.github.kusl.myslots.data.SettingsRepository
import com.github.kusl.myslots.data.ShareStore
import com.github.kusl.myslots.data.SpinStore
import com.github.kusl.myslots.feedback.Feedback
import com.github.kusl.myslots.feedback.Haptics
import com.github.kusl.myslots.feedback.SoundEngine
import com.github.kusl.myslots.service.AutoSpinService
import com.github.kusl.myslots.share.HttpsTransport
import com.github.kusl.myslots.share.ServerFinder
import com.github.kusl.myslots.share.ShareConfig
import com.github.kusl.myslots.share.ShareController
import com.github.kusl.myslots.share.ShareJobService
import com.github.kusl.myslots.share.ShareSync
import java.security.SecureRandom
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Sends log lines to logcat as `MySlots.<tag>`. */
private object LogcatSink : LogSink {
    override fun write(level: LogLevel, tag: String, message: String, error: Throwable?) {
        val text = if (error == null) message else message + '\n' + Log.getStackTraceString(error)
        Log.println(level.priority, "MySlots.$tag", text)
    }
}

/** The app's singletons. Plain constructor wiring, no DI framework. */
class AppContainer(app: Application, val recentLogs: RecentLogs) {
    private val log = Logger("App")

    val scope = CoroutineScope(
        SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, e -> log.e(e) { "Uncaught error in a background task" } },
    )
    val settings = SettingsRepository(app, scope)
    val store = SpinStore(app, scope)

    /** Monotonic milliseconds; the machine and the reel animation share it. */
    val clock: () -> Long = SystemClock::elapsedRealtime

    val machine: SlotMachine = run {
        val random = SecureRandom()
        SlotMachine(
            recorder = store,
            ids = SpinIdFactory(RandomBits { random.nextLong() }, System::currentTimeMillis),
            options = { settings.state.value.machineOptions },
            scope = scope,
            now = clock,
        )
    }
    val feedback = Feedback(SoundEngine(app, scope), Haptics(app), { settings.state.value }, scope)
    val backup = Backup(app, store, scope)

    private val connectivity: ConnectivityManager? = app.getSystemService(ConnectivityManager::class.java)
    val shared = ShareStore(store, scope)
    private val finder = ServerFinder(shared, guarded = HttpsTransport(publicOnly = true), direct = HttpsTransport(publicOnly = false))
    private val shareSync = ShareSync(shared)
    val share = ShareController(
        ledger = shared,
        config = settings.state.map { it.shareConfig }.stateIn(scope, SharingStarted.Eagerly, ShareConfig()),
        changes = store.changes,
        open = finder::open,
        sync = { shareSync.run(it) },
        isOnline = ::isOnline,
        scheduleJob = { ShareJobService.schedule(app) },
        scope = scope,
        uptime = clock,
    )

    private val _visible = MutableStateFlow(false)

    /** Whether the app is on screen. */
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    fun setVisible(isVisible: Boolean) {
        _visible.value = isVisible
        machine.setVisible(isVisible)
        share.setVisible(isVisible)
    }

    init {
        store.start()
        shared.start()
        share.start()
        watchNetwork()
        scope.launch { machine.restore(store.latest()) }
        scope.launch { machine.state.map { it.autoSpin }.distinctUntilChanged().drop(1).collect { share.setSpinning(it) } }
        // The foreground service runs exactly while auto spin is on and allowed in the background.
        scope.launch {
            combine(
                machine.state.map { it.autoSpin }.distinctUntilChanged(),
                settings.state.map { it.autoSpinInBackground }.distinctUntilChanged(),
            ) { auto, background -> auto && background }
                .distinctUntilChanged()
                .drop(1)
                .collect { run -> if (run) AutoSpinService.start(app) else AutoSpinService.stop(app) }
        }
    }

    private fun isOnline(): Boolean = try {
        connectivity?.getNetworkCapabilities(connectivity.activeNetwork)?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    } catch (e: RuntimeException) {
        log.w(e) { "Can't tell whether there is a network; assuming there is" }
        true
    }

    private fun watchNetwork() {
        try {
            connectivity?.registerDefaultNetworkCallback(
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = share.networkReturned()
                },
            )
        } catch (e: RuntimeException) {
            log.w(e) { "Can't watch the network; sharing checks every minute instead" }
        }
    }
}

class MySlotsApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        val recent = RecentLogs()
        Logs.minLevel = if (BuildConfig.DEBUG) LogLevel.DEBUG else LogLevel.INFO
        Logs.install(LogcatSink)
        Logs.install(recent)
        val log = Logger("App")
        log.i { "My Slots ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}) starting" }

        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, error ->
            log.e(error) { "Crash on ${thread.name}" }
            previous?.uncaughtException(thread, error)
        }

        if (BuildConfig.DEBUG) {
            // Logs disk access on the main thread, so a jank regression shows up in logcat.
            StrictMode.setThreadPolicy(StrictMode.ThreadPolicy.Builder().detectAll().penaltyLog().build())
        }
        container = AppContainer(this, recent)
    }
}
