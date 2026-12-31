package `in`.venusapp.timelens.platform

import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import androidx.core.content.edit
import family.commitChecked
import `in`.venusapp.timelens.domain.ManagedLimits
import `in`.venusapp.timelens.data.Preferences
import `in`.venusapp.timelens.data.UsageRepository
import java.time.ZonedDateTime

internal object ManagedApps {
    private fun store(c: Context) = c.getSharedPreferences("managed_limits", 0)
    fun available(c: Context) = c.getSystemService(DevicePolicyManager::class.java).isDeviceOwnerApp(c.packageName)
    fun selected(c: Context) = store(c).getStringSet("selected", emptySet()).orEmpty()
    private fun held(c: Context) = store(c).getStringSet("held", emptySet()).orEmpty()
    fun needsCleanup(c: Context) = selected(c).isNotEmpty() || held(c).isNotEmpty()
    fun failed(c: Context) = store(c).getBoolean("failed", false)

    @Synchronized fun select(c: Context, apps: Set<String>) {
        require(apps.isEmpty() || available(c))
        store(c).edit { putStringSet("selected", apps.toSet()) }
        BackgroundTasks.setup(c)
        reconcile(c)
    }

    private fun targets(c: Context): Set<String> {
        val apps = selected(c)
        if (!DashboardService.running || apps.isEmpty()) return emptySet()
        val now = ZonedDateTime.now()
        val prefs = Preferences(c)
        val rules = prefs.effectiveBudgets.filter { it.window(now) != null }
        if (rules.isEmpty()) return emptySet()
        val usage = UsageRepository(c, prefs).use { repo ->
            if (!repo.hasAccess()) return emptySet()
            repo.budgetUsage(rules, now.toInstant().toEpochMilli())
        }
        val safe = AppSafety.protectedPackages(c) + setOfNotNull(
            android.provider.Telephony.Sms.getDefaultSmsPackage(c), "com.veilafk.timelens.parent")
        return ManagedLimits.targets(apps, safe, rules, usage, now)
    }

    @Synchronized fun reconcile(c: Context) {
        if (!needsCleanup(c)) {
            if (failed(c)) store(c).edit { putBoolean("failed", false) }
            return
        }
        val policy = c.getSystemService(DevicePolicyManager::class.java)
        if (!available(c)) return
        val admin = ComponentName(c, TimeLensAdminReceiver::class.java)
        val previous = held(c)
        val requested = runCatching { targets(c) }
        val wanted = requested.getOrDefault(emptySet())
        fun apply(packages: Set<String>, suspend: Boolean): Set<String> {
            if (packages.isEmpty()) return emptySet()
            return runCatching {
                policy.setPackagesSuspended(admin, packages.toTypedArray(), suspend).toSet()
            }.getOrDefault(packages)
        }
        // Journal before suspension so a restart can release our packages.
        // An uninstalled package no longer has suspension state.
        val retry = apply(previous - wanted, false).filterTo(mutableSetOf()) { pkg ->
            runCatching { c.packageManager.isPackageSuspended(pkg) }.getOrElse {
                it !is android.content.pm.PackageManager.NameNotFoundException
            }
        }
        val added = wanted - previous
        val state = store(c)
        if (added.isNotEmpty() && !state.commitChecked { putStringSet("held", previous + added) }) {
            state.edit { putBoolean("failed", true) }
            return
        }
        val refused = apply(added, true)
        val incomplete = requested.isFailure || retry.isNotEmpty() || refused.isNotEmpty()
        val confirmed = wanted - refused + retry
        if (confirmed != held(c) || incomplete != failed(c)) state.edit {
            putStringSet("held", confirmed)
            putBoolean("failed", incomplete)
        }
    }
}
