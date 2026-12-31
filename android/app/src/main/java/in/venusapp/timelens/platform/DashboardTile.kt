package `in`.venusapp.timelens.platform

import android.app.*
import android.appwidget.*
import android.content.*
import android.os.*
import android.view.View
import android.widget.RemoteViews
import androidx.core.content.ContextCompat
import `in`.venusapp.timelens.R
import `in`.venusapp.timelens.data.*
import java.time.LocalDate
import android.util.Log
import kotlinx.coroutines.*

class DashboardTile : AppWidgetProvider() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            NEXT, REFRESH -> {
                val pending = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try { update(context, intent.action == NEXT) } finally { pending.finish() }
                }
            }
            STOP -> context.stopService(Intent(context, DashboardService::class.java))
            else -> super.onReceive(context, intent)
        }
    }

    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        onReceive(context, Intent(REFRESH))
    }

    override fun onDisabled(context: Context) {
        context.stopService(Intent(context, DashboardService::class.java))
    }

    companion object {
        const val STOP = "timelens.stopDashboard"
        private const val NEXT = "timelens.nextApps"
        internal const val REFRESH = "timelens.refreshDashboard"
        private var page = 0
        private val entries = listOf(
            Triple(R.id.entry1, R.id.name1, R.id.used1),
            Triple(R.id.entry2, R.id.name2, R.id.used2),
            Triple(R.id.entry3, R.id.name3, R.id.used3),
        )
        internal fun action(c: Context, name: String) = PendingIntent.getBroadcast(c, 0,
            Intent(c, DashboardTile::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)

        private fun duration(ms: Long): String {
            val m = ms / 60000
            return when {
                ms in 1..59999 -> "<1 min"
                m < 60 -> "$m min"
                m % 60 == 0L -> "${m/60}h"
                else -> "${m/60}h ${m%60}m"
            }
        }

        @Synchronized fun update(c: Context, next: Boolean = false): Long? {
            val manager = AppWidgetManager.getInstance(c)
            val ids = manager.getAppWidgetIds(ComponentName(c, DashboardTile::class.java))
            if (ids.isEmpty()) return null
            val (remote, remaining) = render(c, next, DashboardService.running)
            manager.updateAppWidget(ids, remote)
            return remaining
        }

        internal fun render(c: Context, next: Boolean, live: Boolean): Pair<RemoteViews, Long?> {
            val remote = RemoteViews(c.packageName, R.layout.tl_dashboard)
            fun text(id: Int, value: String) = remote.setTextViewText(id, value)
            fun visible(id: Int, show: Boolean) = remote.setViewVisibility(id, if (show) View.VISIBLE else View.GONE)
            val lock = AppLock(c)
            val locked = lock.enabled && !lock.store.getBoolean("dashboardVisible", false)
            val prefs = Preferences(c)
            val day = if (locked) null else runCatching {
                UsageRepository(c, prefs).use { it.load(LocalDate.now()) }
            }.getOrNull()
            val ready = day?.hasAccess == true
            val limit = if (ready) runCatching { phoneAllowance(c, dashboard = true) }.getOrNull() else null
            val left = limit?.left
            val ticking = live && limit?.counting() == true
            text(R.id.kicker, when {
                !ready -> "TIMELENS"
                left == null -> "SCREEN TIME TODAY"
                left == 0L -> "LIMIT REACHED"
                live && !ticking -> "PHONE TIME PAUSED"
                else -> "PHONE TIME LEFT"
            })
            text(R.id.amount, when {
                locked -> "Locked"
                day == null -> "Unavailable"
                !ready -> "Usage access"
                left == null -> duration(day.total)
                else -> clockTime(left)
            })
            visible(R.id.amount, !ticking)
            visible(R.id.countdown, ticking)
            remote.setChronometerCountDown(R.id.countdown, true)
            remote.setChronometer(R.id.countdown, SystemClock.elapsedRealtime() + (left ?: 0L), null, ticking)
            visible(R.id.tile_progress, left != null)
            text(R.id.summary, when {
                locked -> "App lock hides usage"
                !ready -> "Check permissions in TimeLens"
                left == null -> "No active phone limit"
                else -> {
                    val total = limit.rule.minutes.coerceAtLeast(1) * 60000L
                    remote.setProgressBar(R.id.tile_progress, 100, (left * 100 / total).coerceIn(0,100).toInt(), false)
                    val mode = when {
                        live && ManagedApps.failed(c) -> "  ·  Check limits"
                        live && ManagedApps.selected(c).isNotEmpty() && ManagedApps.available(c) -> "  ·  Selected apps"
                        prefs.blocksEnabled && AppBlockService.connected -> ""
                        else -> "  ·  Monitor only"
                    }
                    "${duration(limit.spent ?: 0)} of ${duration(total)} used$mode"
                }
            })
            val apps = day?.apps.orEmpty().filter { ready && it.milliseconds > 0 }.sortedByDescending { it.milliseconds }
            val pages = ((apps.size + 2) / 3).coerceAtLeast(1)
            page = (page + if (next) 1 else 0) % pages
            text(R.id.today, when {
                !ready -> ""
                apps.isEmpty() -> "No app usage yet"
                else -> "TODAY  ·  ${duration(day?.total ?: 0)}"
            })
            text(R.id.more, if (pages > 1) "${page + 1}/$pages   Next ›" else "Refresh")
            remote.setOnClickPendingIntent(R.id.more, action(c, if (pages > 1) NEXT else REFRESH))
            entries.forEachIndexed { index, (row, name, time) ->
                val app = apps.getOrNull(page * 3 + index)
                visible(row, app != null)
                text(name, app?.label.orEmpty())
                text(time, app?.let { duration(it.milliseconds) }.orEmpty())
            }
            remote.setOnClickPendingIntent(R.id.tile, action(c, REFRESH))
            visible(R.id.live, ready || live)
            text(R.id.live, if (live) "Stop live" else "Start live")
            remote.setOnClickPendingIntent(R.id.live, if (live) action(c, STOP) else
                PendingIntent.getForegroundService(c, 0, Intent(c, DashboardService::class.java), PendingIntent.FLAG_IMMUTABLE))
            return remote to left?.takeIf { ticking }
        }
    }
}

/** Started only by a tap on the launcher widget. Android animates the clock locally. */
class DashboardService : Service() {
    companion object {
        @Volatile var running = false
            private set
    }
    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private var job: Job? = null
    private val screen = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) = refresh()
    }
    private fun refresh() {
        job?.cancel()
        job = scope.launch {
            while (isActive) {
                val left = withContext(Dispatchers.IO) {
                    val alerts = runCatching {
                        BudgetAlerts.check(applicationContext, Preferences(applicationContext), includeExpiry = true)
                    }.getOrDefault(10000L)
                    runCatching { ManagedApps.reconcile(applicationContext) }
                        .onFailure { Log.w("TimeLensDashboard", "Managed app check failed", it) }
                    val remaining = runCatching { DashboardTile.update(applicationContext) }
                        .onFailure { Log.w("TimeLensDashboard", "Widget update failed", it) }.getOrNull()
                    minOf(alerts, remaining ?: 15000L)
                }
                if (!getSystemService(PowerManager::class.java).isInteractive) {
                    if (!ManagedApps.needsCleanup(applicationContext)) break
                    delay(60000L)
                } else delay(left.coerceIn(250L, 15000L))
            }
        }
    }
    override fun onBind(intent: Intent?) = null
    override fun onCreate() {
        super.onCreate()
        val channel = "dashboard"
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(channel, "Daily dashboard", NotificationManager.IMPORTANCE_LOW))
        val note = Notification.Builder(this, channel).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Daily dashboard is live").setContentText("Checking time limits and updating your widget")
            .setOngoing(true).setShowWhen(false)
            .addAction(Notification.Action.Builder(null, "Stop live", DashboardTile.action(this, DashboardTile.STOP)).build())
            .build()
        startForeground(8121, note)
        running = true
        ContextCompat.registerReceiver(this, screen, IntentFilter(Intent.ACTION_SCREEN_OFF).apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
            addAction(AppBlockService.ACTION_CHANGED)
            addAction(Intent.ACTION_DATE_CHANGED)
            addAction(Intent.ACTION_TIME_CHANGED)
            addAction(Intent.ACTION_TIMEZONE_CHANGED)
        }, ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int) = START_STICKY
    override fun onDestroy() {
        running = false
        scope.cancel()
        unregisterReceiver(screen)
        CoroutineScope(Dispatchers.IO).launch {
            ManagedApps.reconcile(applicationContext)
            DashboardTile.update(applicationContext)
        }
        super.onDestroy()
    }
}
