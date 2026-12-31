package `in`.venusapp.timelens.platform

import android.content.*
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.*
import android.service.notification.NotificationListenerService
import androidx.core.content.ContextCompat
import java.time.ZonedDateTime
import `in`.venusapp.timelens.data.PlaybackHistory
import `in`.venusapp.timelens.data.Preferences
import `in`.venusapp.timelens.data.UsageRepository

/** Android grants media-session access through a notification listener.
 * No notification contents are requested or inspected. */
class PlaybackService : NotificationListenerService() {
    private val worker = HandlerThread("TimeLensPlayback")
    private lateinit var handler: Handler
    private val sessions by lazy { getSystemService(MediaSessionManager::class.java) }
    private val component by lazy { ComponentName(this, PlaybackService::class.java) }
    private val prefs by lazy { Preferences(this) }
    private val wake by lazy {
        getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "TimeLens:PlaybackLimit"
        ).apply { setReferenceCounted(false) }
    }
    private var controllers = emptyList<MediaController>()
    private var connected = false
    private val pausedAt = mutableMapOf<String, Long>()
    private val tick = Runnable { measure() }
    private val callback = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = measure()
        override fun onAudioInfoChanged(info: MediaController.PlaybackInfo) = measure()
        override fun onSessionDestroyed() = reload()
    }
    private val listener = MediaSessionManager.OnActiveSessionsChangedListener { reload() }
    private val settings = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { handler.post { reload() } }
    }

    override fun onCreate() {
        super.onCreate()
        worker.start()
        handler = Handler(worker.looper)
        ContextCompat.registerReceiver(this, settings, IntentFilter(AppBlockService.ACTION_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        handler.post {
            if (!connected) {
                connected = true
                runCatching { sessions.addOnActiveSessionsChangedListener(listener, component, handler) }
                reload()
            }
        }
    }

    private fun reload() {
        controllers.forEach { it.unregisterCallback(callback) }
        val packages = if (connected && prefs.blocksEnabled)
            prefs.budgets.filter { it.enabled && !it.phone && it.countPlayback }.flatMap { it.packages }.toSet()
        else emptySet()
        controllers = if (packages.isEmpty()) emptyList() else runCatching {
            val payments = AppSafety.paymentApps(this)
            sessions.getActiveSessions(component).filter { it.packageName in packages && it.packageName !in payments }
        }.getOrDefault(emptyList())
        controllers.forEach { it.registerCallback(callback, handler) }
        measure()
    }

    private fun measure() {
        handler.removeCallbacks(tick)
        val playing = controllers.filter {
            it.playbackInfo?.playbackType == MediaController.PlaybackInfo.PLAYBACK_TYPE_LOCAL &&
                it.playbackState?.state == PlaybackState.STATE_PLAYING
        }
        val packages = playing.map { it.packageName }.toSet()
        pausedAt.keys.retainAll(packages)
        val now = ZonedDateTime.now()
        val ms = now.toInstant().toEpochMilli()
        val rules = if (connected && prefs.blocksEnabled) prefs.effectiveBudgets.filter {
            !it.phone && it.countPlayback && it.enabled && it.packages.any(packages::contains)
        } else emptyList()
        val active = rules.filter { it.window(now) != null }
        val tracked = packages.filterTo(mutableSetOf()) { app -> active.any { it.includes(app) } }
        PlaybackHistory.update(this, tracked, ms)
        if (tracked.isEmpty()) {
            if (wake.isHeld) wake.release()
            if (rules.isNotEmpty()) handler.postDelayed(tick, 60000L - ms % 60000L)
            return
        }

        // Active playback can outlast the display. Bound the lock even on failure.
        wake.acquire(30000L)
        var next = minOf(10000L, 60000L - ms % 60000L)
        try {
            val values = UsageRepository(this, prefs).use { it.budgetUsage(active, ms) }
            if (active.any { it.alertMinutes.isNotEmpty() })
                next = minOf(next, BudgetAlerts.check(this, prefs))
            val denied = active.filter { rule ->
                val spent = values[rule.id] ?: return@filter false
                val reached = prefs.reached(rule, rule.window(now)!!.first, spent)
                val decision = rule.decision(if (reached) rule.minutes * 60000L else spent, ms)
                next = minOf(next, decision.reevaluateInMs)
                decision.blocked
            }
            pausedAt.keys.removeAll { pkg -> denied.none { it.includes(pkg) } }
            for (player in playing) {
                if (denied.none { it.includes(player.packageName) }) continue
                val first = pausedAt.getOrPut(player.packageName) { ms }
                val actions = player.playbackState?.actions ?: 0L
                if (actions and PlaybackState.ACTION_STOP != 0L &&
                    (actions and PlaybackState.ACTION_PAUSE == 0L || ms - first >= 1500))
                    player.transportControls.stop()
                else player.transportControls.pause()
                next = minOf(next, 2000L)
            }
        } catch (e: RuntimeException) {
            android.util.Log.w("TimeLensPlayback", "Playback check unavailable", e)
        } finally {
            handler.postDelayed(tick, next.coerceAtLeast(250L))
        }
    }

    private fun disconnect() {
        if (!connected) return
        connected = false
        sessions.removeOnActiveSessionsChangedListener(listener)
        reload()
    }

    override fun onListenerDisconnected() {
        handler.post { disconnect() }
        super.onListenerDisconnected()
    }
    override fun onDestroy() {
        unregisterReceiver(settings)
        handler.post { disconnect(); worker.quitSafely() }
        super.onDestroy()
    }
}
