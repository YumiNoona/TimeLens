package `in`.venusapp.timelens.data

import androidx.core.content.edit

import android.app.AppOpsManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Process
import `in`.venusapp.timelens.domain.Observation
import `in`.venusapp.timelens.domain.Session
import `in`.venusapp.timelens.domain.UsageLedger
import `in`.venusapp.timelens.domain.PhoneLedger
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap

data class InstalledApp(val app: String, val label: String)

data class AppUsage(
    val app: String,
    val label: String,
    val milliseconds: Long,
    val sessions: Int,
    val category: String,
    val limit: Int,
)

data class DayUsage(
    val date: LocalDate,
    val sessions: List<Session>,
    val apps: List<AppUsage>,
    val hasAccess: Boolean,
    val taps: List<Tap> = emptyList(),
) {
    val total: Long
        get() = sessions.sumOf { it.milliseconds }
}

data class HistoryReport(
    val end: LocalDate,
    val days: Int,
    val daily: List<Pair<LocalDate, Long>>,
    val apps: List<AppUsage>,
    val total: Long,
    val previous: Map<String, Long> = emptyMap(),
    val tapCounts: Map<String, Int> = emptyMap(),
    val previousVisits: Int = 0,
    val longest: Map<String, Long> = emptyMap(),
)

class UsageRepository(private val context: Context, val preferences: Preferences) : AutoCloseable {
    private val store = ActivityStore(context)
    private val labels = ConcurrentHashMap<String, String>()

    fun hasAccess(): Boolean =
        context
            .getSystemService(AppOpsManager::class.java)
            .unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName,
            ) == AppOpsManager.MODE_ALLOWED

    fun label(app: String): String =
        labels.getOrPut(app) {
            try {
                context.packageManager
                    .getApplicationLabel(context.packageManager.getApplicationInfo(app, 0))
                    .toString()
            } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
                app.substringAfterLast('.')
            }
        }

    fun load(date: LocalDate): DayUsage =
        synchronized(ActivityStore.lock) {
            val now = System.currentTimeMillis()
            val access = hasAccess()
            val zone = ZoneId.systemDefault()
            val selectedFrom = date.atStartOfDay(zone).toInstant().toEpochMilli()
            if (access) archive()
            val retentionCutoff =
                LocalDate.now()
                    .minusDays(preferences.retention.toLong() - 1)
                    .atStartOfDay(zone)
                    .toInstant()
                    .toEpochMilli()
            store.prune(retentionCutoff)
            val from = maxOf(selectedFrom, retentionCutoff)
            val until = minOf(date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(), now)
            val excluded = preferences.excluded
            val sessions =
                if (from < until) store.read(from, until).filter { it.app !in excluded }
                else emptyList()
            val apps =
                sessions
                    .groupBy { it.app }
                    .map { (app, rows) ->
                        AppUsage(
                            app,
                            label(app),
                            rows.sumOf { it.milliseconds },
                            rows.size,
                            preferences.category(app),
                            preferences.limit(app),
                        )
                    }
                    .sortedByDescending { it.milliseconds }
            DayUsage(date, sessions, apps, access, store.taps(from, until).filter { it.app !in excluded })
        }

    internal fun dailyReport(date: LocalDate): DailyReport = synchronized(ActivityStore.lock) {
        val zone = ZoneId.systemDefault()
        val from = date.atStartOfDay(zone).toInstant().toEpochMilli()
        val until = date.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val day = load(date)
        val (blocks, focus) = store.dailyCounts(from, until)
        val sites = UsageLedger.subtract(websites(date, 1), preferences.pausedSpans)
        val events = buildList {
            store.readableDatabase.rawQuery("SELECT app,at,reason FROM block_events WHERE at>=? AND at<? ORDER BY at",
                arrayOf(from.toString(), until.toString())).use {
                while (it.moveToNext()) add(BlockEvent(it.getString(0),it.getLong(1),it.getString(2)))
            }
        }
        DailyReport(day, sites, blocks, focus, zone, store.signals(from, until), events,
            if (CallSettings(context).store.getBoolean("reports",false)) context.callHistory(date,zone) else null)
    }

    fun installedApps(): List<InstalledApp> =
        context.packageManager
            .queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                0,
            )
            .map {
                InstalledApp(
                    it.activityInfo.packageName,
                    it.loadLabel(context.packageManager).toString(),
                )
            }
            .distinctBy { it.app }
            .filter { it.app != context.packageName }
            .sortedBy { it.label.lowercase() }

    fun history(end: LocalDate, days: Int): List<Session> =
        synchronized(ActivityStore.lock) {
            val zone = ZoneId.systemDefault()
            val from = maxOf(
                end.minusDays(days.toLong() - 1).atStartOfDay(zone).toInstant().toEpochMilli(),
                LocalDate.now().minusDays(preferences.retention.toLong()-1)
                    .atStartOfDay(zone).toInstant().toEpochMilli())
            val until =
                minOf(
                    end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                    System.currentTimeMillis(),
                )
            val excluded = preferences.excluded
            if (from >= until) emptyList()
            else store.read(from, until).filter { it.app !in excluded }
        }

    fun blockHistory(): List<BlockEvent> =
        synchronized(ActivityStore.lock) {
            store.blocks(
                LocalDate.now()
                    .minusDays(6)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            )
        }

    /** Aggregate a long range on the I/O worker; keep only selected-day raw detail in the UI. */
    fun report(end: LocalDate, days: Int): HistoryReport {
        require(days in 1..501)
        val rows = history(end, days)
        val apps = rows.groupBy { it.app }.map { (app, sessions) ->
            AppUsage(app, label(app), sessions.sumOf { it.milliseconds }, sessions.size,
                preferences.category(app), preferences.limit(app))
        }.sortedByDescending { it.milliseconds }
        val previous = history(end.minusDays(days.toLong()), days)
        val zone = ZoneId.systemDefault()
        val taps = synchronized(ActivityStore.lock) {
            store.tapCounts(end.minusDays(days - 1L).atStartOfDay(zone).toInstant().toEpochMilli(),
                end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        }
        return HistoryReport(end, days,
            `in`.venusapp.timelens.domain.UsageAnalytics.daily(rows, end.minusDays(days.toLong()-1), days, ZoneId.systemDefault()),
            apps, rows.sumOf { it.milliseconds },
            previous.groupBy { it.app }.mapValues { (_, visits) -> visits.sumOf { it.milliseconds } },
            taps, previous.size, rows.groupBy { it.app }.mapValues { (_, visits) -> visits.maxOf { it.milliseconds } })
    }

    fun restoreActivity(rows: List<Session>) =
        synchronized(ActivityStore.lock) {
            val excluded = preferences.excluded
            store.restore(rows.filter { it.app !in excluded })
        }

    fun blockedCount(days: Int): Int =
        synchronized(ActivityStore.lock) {
            store.blockCount(
                LocalDate.now()
                    .minusDays(days.toLong() - 1)
                    .atStartOfDay(ZoneId.systemDefault())
                    .toInstant()
                    .toEpochMilli()
            )
        }

    fun recordBlock(app: String, reason: String) =
        synchronized(ActivityStore.lock) {
            if (app !in preferences.excluded)
                store.recordBlock(app, System.currentTimeMillis(), reason)
        }

    fun recordFocus(start: Long, end: Long, completed: Boolean) =
        synchronized(ActivityStore.lock) { store.recordFocus(start, end, completed) }

    fun completedFocusToday(): Int =
        synchronized(ActivityStore.lock) {
            store.focusCount(
                LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            )
        }

    fun archive(force: Boolean = false) =
        synchronized(ActivityStore.lock) {
            val now = System.currentTimeMillis()
            val zone = ZoneId.systemDefault()
            SiteStore(context).use { sites ->
                sites.prune(
                    LocalDate.now()
                        .minusDays(preferences.retention.toLong() - 1)
                        .atStartOfDay(zone)
                        .toInstant()
                        .toEpochMilli()
                )
            }
            store.prune(
                LocalDate.now()
                    .minusDays(preferences.retention.toLong() - 1)
                    .atStartOfDay(zone)
                    .toInstant()
                    .toEpochMilli()
            )
            if (!hasAccess() || (!force && now - preferences.lastArchive < 15_000))
                return@synchronized
            val earliest =
                LocalDate.now()
                    .minusDays(minOf(6, preferences.retention - 1).toLong())
                    .atStartOfDay(zone)
                    .toInstant()
                    .toEpochMilli()
            val rewind =
                if (preferences.lastArchive == 0L) earliest
                else
                    Instant.ofEpochMilli(preferences.lastArchive)
                        .atZone(zone)
                        .toLocalDate()
                        .minusDays(1)
                        .atStartOfDay(zone)
                        .toInstant()
                        .toEpochMilli()
            if (!importRange(maxOf(earliest, rewind, preferences.since), now)) return@synchronized
            preferences.lastArchive = now
        }

    fun forceArchive() {
        archive(true)
    }

    private fun importRange(from: Long, until: Long): Boolean {
        if (from >= until) return false
        val observations = observations(from, until) ?: return false
        if (observations.isEmpty() || !hasAccess()) return false
        val excluded = preferences.excluded
        val sessions =
            UsageLedger.build(observations, from, until)
                .filter { it.app !in excluded }
                .map { it.copy(start = maxOf(it.start, preferences.appSince(it.app))) }
                .filter { it.end > it.start }
        val unpaused = UsageLedger.subtract(sessions, preferences.pausedSpans)
        val visible = SiteStore(context).use { sites ->
            unpaused.groupBy { it.app }.flatMap { (app, visits) ->
                UsageLedger.subtract(visits, sites.covered(app, from, until))
            }.sortedBy { it.start }
        }
        store.replaceRange(from, until, visible)
        return true
    }

    private fun observations(from: Long, until: Long): List<Observation>? {
        val manager = context.getSystemService(UsageStatsManager::class.java)
        val events =
            manager.queryEvents((from - 86_400_000L).coerceAtLeast(0), until) ?: return null
        val observations = mutableListOf<Observation>()
        val event = UsageEvents.Event()
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val kind =
                when (event.eventType) {
                    UsageEvents.Event.ACTIVITY_RESUMED -> Observation.Kind.RESUME
                    UsageEvents.Event.ACTIVITY_PAUSED,
                    UsageEvents.Event.ACTIVITY_STOPPED -> Observation.Kind.PAUSE
                    UsageEvents.Event.SCREEN_INTERACTIVE -> Observation.Kind.SCREEN_ON
                    UsageEvents.Event.KEYGUARD_HIDDEN -> Observation.Kind.UNLOCK
                    UsageEvents.Event.SCREEN_NON_INTERACTIVE -> Observation.Kind.SCREEN_OFF
                    UsageEvents.Event.KEYGUARD_SHOWN -> Observation.Kind.LOCK
                    UsageEvents.Event.DEVICE_SHUTDOWN -> Observation.Kind.SHUTDOWN
                    UsageEvents.Event.DEVICE_STARTUP -> Observation.Kind.STARTUP
                    else -> null
                }
            if (kind != null)
                observations +=
                    Observation(
                        event.timeStamp,
                        kind,
                        event.packageName ?: "",
                        event.className ?: "",
                    )
        }

        return observations
    }

    /**
     * Safety budgets read Android directly, independent of archive exclusions, pauses and deletion.
     */
    fun budgetUsage(budgets: List<`in`.venusapp.timelens.domain.SharedBudget>, now: Long, onActive: (String?) -> Unit = {}): Map<String, Long> {
        if (budgets.isEmpty() || !hasAccess()) return emptyMap()
        val local = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault())
        val active = budgets.mapNotNull { b -> b.window(local)?.let { b to it } }
        val from = active.minOfOrNull { it.second.first } ?: return emptyMap()
        val events = observations(from, now) ?: return emptyMap()
        val unlocked = PhoneLedger.build(events, from, now)
        onActive(unlocked.lastOrNull()?.takeIf { it.end == now }?.app)
        val boot = android.provider.Settings.Global.getInt(context.contentResolver, android.provider.Settings.Global.BOOT_COUNT, -1)
        val checkpoints = context.getSharedPreferences("budget_checkpoints", Context.MODE_PRIVATE)
        fun measured(rule: `in`.venusapp.timelens.domain.SharedBudget, window: LongRange, count: (LongRange) -> Long): Long {
            val raw = count(window)
            if (boot < 0) return raw
            // Keep one checkpoint per rule. Changing the scheduled window or membership
            // invalidates it. Editing the allowance or bonus must preserve time already used.
            val key = rule.id
            val scope = "${window.first}:${window.last}:${rule.phone}:${rule.countPlayback}:${rule.packages.sorted().hashCode()}"
            synchronized(checkpoints) {
                val saved = checkpoints.getString(key, null)?.split('|')?.takeIf { it.size == 5 && it[0] == scope }
                val at = saved?.get(2)?.toLongOrNull() ?: 0L
                val rebooted = saved != null && saved[1] != boot.toString()
                val carry = when {
                    at > now || saved == null -> 0L
                    rebooted -> (saved[3].toLong() - count(window.first until at)).coerceAtLeast(0L)
                    else -> saved[4].toLong()
                }
                val used = (raw + carry).coerceAtMost(now - window.first)
                if (saved == null || rebooted || now - at >= 10000L || at - now > 60000L) {
                    checkpoints.edit { putString(key, "$scope|$boot|$now|$used|$carry") }
                }
                return used
            }
        }
        if (active.all { it.first.phone })
            return active.associate { (b, window) -> b.id to measured(b, window) { b.used(unlocked, it) } }
        val safe = `in`.venusapp.timelens.platform.AppSafety.protectedPackages(context)
        val rows = UsageLedger.build(events, from, now).filter { it.app !in safe }
        val visible = SiteStore(context).use { sites ->
            rows.groupBy { it.app }.flatMap { (app, visits) ->
                UsageLedger.subtract(visits, sites.covered(app, from, now))
            }
        }
        val playback = if (active.any { !it.first.phone && it.first.countPlayback })
            PlaybackHistory.read(context, from, now) else emptyList()
        return active.associate { (b, window) ->
            b.id to measured(b, window) { b.total(if (b.phone) unlocked else visible, playback, it) }
        }
    }

    fun allowanceUsage(app: String, now: Long = System.currentTimeMillis()): Long? {
        return allowanceUsages(setOf(app), now)[app]
    }

    /** One OS event query for all requested budgets; never reuse stale safety measurements. */
    fun allowanceUsages(apps: Set<String>, now: Long = System.currentTimeMillis()): Map<String, Long?> {
        if (apps.isEmpty()) return emptyMap()
        if (!hasAccess()) return apps.associateWith { null }
        val from = now - 86_400_000L
        val observations = observations(from, now) ?: return apps.associateWith { null }
        val rows = UsageLedger.build(observations, from, now).filter { it.app in apps }.groupBy { it.app }
        return SiteStore(context).use { sites ->
            apps.associateWith { app ->
                UsageLedger.subtract(rows[app].orEmpty(), sites.covered(app, from, now))
                    .sumOf { it.milliseconds }
            }
        }
    }

    fun websites(end: LocalDate, days: Int): List<Session> {
        val zone = ZoneId.systemDefault()
        val from = end.minusDays(days.toLong() - 1).atStartOfDay(zone).toInstant().toEpochMilli()
        val until =
            minOf(
                end.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli(),
                System.currentTimeMillis(),
            )
        return SiteStore(context).use {
            it.prune(
                LocalDate.now()
                    .minusDays(preferences.retention.toLong() - 1)
                    .atStartOfDay(zone)
                    .toInstant()
                    .toEpochMilli()
            )
            if (from < until) it.read(from, until) else emptyList()
        }
    }

    fun exclude(app: String) =
        synchronized(ActivityStore.lock) {
            preferences.excluded = preferences.excluded + app
            store.exclude(app)
        }

    fun clear() =
        synchronized(ActivityStore.lock) {
            // Keep the deletion boundary so the next refresh cannot re-import deleted OS history.
            preferences.since = System.currentTimeMillis()
            preferences.focusEnd = 0
            preferences.focusPausedMs = 0
            preferences.lastArchive = 0
            store.clear()
            SiteStore(context).use { it.clearAll() }
        }

    override fun close() {
        store.close()
    }
}
