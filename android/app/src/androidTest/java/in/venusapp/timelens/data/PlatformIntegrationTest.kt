package `in`.venusapp.timelens.data

import android.app.UiAutomation
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.provider.Settings
import androidx.test.platform.app.InstrumentationRegistry
import `in`.venusapp.timelens.domain.BlockRule
import `in`.venusapp.timelens.platform.*
import org.junit.Assert.*
import org.junit.Test

/**
 * Run on a dedicated emulator: temporarily enables the actual blocking service via the test shell.
 */
class PlatformIntegrationTest {
    @Test
    fun expiryNotificationWithoutAccessibility() {
        val prefs = Preferences(context)
        val old = prefs.budgets
        val manager = context.getSystemService(android.app.NotificationManager::class.java)
        val rule = `in`.venusapp.timelens.domain.SharedBudget(name = "QA allowance", minutes = 1)
        val spent = UsageRepository(context, prefs).use { it.budgetUsage(listOf(rule), System.currentTimeMillis()) }
        org.junit.Assume.assumeTrue(manager.areNotificationsEnabled() && (spent[rule.id] ?: 0L) >= 60000L)
        check(!AppBlockService.connected)
        fun alerts() = manager.activeNotifications.filter {
            it.notification.extras.getString(android.app.Notification.EXTRA_TEXT) == rule.name
        }
        try {
            prefs.budgets = listOf(rule)
            BudgetAlerts.check(context, prefs, includeExpiry = true)
            await("Display expiry even without warning thresholds") { alerts().isNotEmpty() }
            assertEquals("Time limit reached", alerts().first().notification.extras.getString(android.app.Notification.EXTRA_TITLE))
            alerts().forEach { manager.cancel(it.id) }
            await("Dismiss alert") { alerts().isEmpty() }
            BudgetAlerts.check(context, prefs, includeExpiry = true)
            SystemClock.sleep(500)
            assertTrue(alerts().isEmpty())
        } finally {
            prefs.budgets = old
            alerts().forEach { manager.cancel(it.id) }
        }
    }

    @Test
    fun dashboardWithoutAccessibility() {
        val prefs = Preferences(context)
        val old = prefs.budgets
        val blocking = prefs.blocksEnabled
        val lock = AppLock(context)
        fun render(live: Boolean): android.view.View {
            val (remote, left) = DashboardTile.render(context, next = false, live = live)
            if (live) assertTrue("Clock needs an unlocked phone with usage access", (left ?: 0) > 0)
            lateinit var root: android.view.View
            instrumentation.runOnMainSync { root = remote.apply(context, android.widget.FrameLayout(context)) }
            return root
        }
        check(!lock.enabled && !AppBlockService.connected)
        try {
            prefs.blocksEnabled = false
            prefs.budgets = listOf(`in`.venusapp.timelens.domain.SharedBudget(minutes = 1440))
            val root = render(true)
            if (!ManagedApps.available(context)) {
                assertTrue(runCatching { ManagedApps.select(context, setOf("com.android.chrome")) }.isFailure)
                assertTrue(ManagedApps.selected(context).isEmpty())
            }
            val liveButton = render(false).findViewById<android.view.View>(`in`.venusapp.timelens.R.id.live)
            instrumentation.runOnMainSync { assertTrue(liveButton.performClick()) }
            await("Start live from the widget") { DashboardService.running }
            instrumentation.runOnMainSync {
                assertTrue(root.findViewById<android.view.View>(`in`.venusapp.timelens.R.id.live).performClick())
            }
            await("Stop live from the widget") { !DashboardService.running }
            val clock = root.findViewById<android.widget.Chronometer>(`in`.venusapp.timelens.R.id.countdown)
            assertTrue(clock.isCountDown)
            assertEquals(android.view.View.VISIBLE, clock.visibility)
            assertTrue(root.findViewById<android.widget.TextView>(`in`.venusapp.timelens.R.id.summary).text.contains("Monitor only"))
            assertEquals(android.view.View.GONE, render(false).findViewById<android.view.View>(`in`.venusapp.timelens.R.id.countdown).visibility)
            prefs.budgets = emptyList()
            assertEquals("No active phone limit", render(false).findViewById<android.widget.TextView>(`in`.venusapp.timelens.R.id.summary).text)
            lock.set("123456")
            assertEquals("Locked", render(false).findViewById<android.widget.TextView>(`in`.venusapp.timelens.R.id.amount).text)
            lock.store.edit().putBoolean("dashboardVisible", true).apply()
            assertEquals("No active phone limit", render(false).findViewById<android.widget.TextView>(`in`.venusapp.timelens.R.id.summary).text)
        } finally {
            context.stopService(android.content.Intent(context, DashboardService::class.java))
            lock.set(null)
            prefs.budgets = old
            prefs.blocksEnabled = blocking
        }
    }

    @Test
    fun revokingUsageAccessPreservesSavedHistory() {
        val automation =
            instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(command: String) =
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .bufferedReader()
                .use { it.readText() }
        val prefs = Preferences(context)
        val hadAccess = UsageRepository(context, prefs).use { it.hasAccess() }
        val midnight =
            java.time.LocalDate.now()
                .atStartOfDay(java.time.ZoneId.systemDefault())
                .toInstant()
                .toEpochMilli()
        val row =
            `in`.venusapp.timelens.domain.Session("saved.app", midnight + 1000, midnight + 2000)
        try {
            ActivityStore(context).use { it.restore(listOf(row)) }
            shell("appops set ${context.packageName} GET_USAGE_STATS ignore")
            UsageRepository(context, prefs).use { repo ->
                assertFalse(repo.hasAccess())
                assertTrue(repo.load(java.time.LocalDate.now()).sessions.contains(row))
            }
        } finally {
            shell(
                "appops set ${context.packageName} GET_USAGE_STATS ${if(hadAccess) "allow" else "default"}"
            )
        }
    }

    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    @Test
    fun strictBraveBlockingIgnoresLegacyPauseAndRecoversAfterScreenOff() {
        val automation = instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(command: String) = ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
            .bufferedReader().use { it.readText() }
        val prefs = Preferences(context)
        val oldServices = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        val oldEnabled = Settings.Secure.getInt(context.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0)
        val oldRules = prefs.blockRules
        val oldBlocks = prefs.blocksEnabled
        val oldPause = prefs.blockPauseUntil
        val browser = InstrumentationRegistry.getArguments().getString("strictBrowser") ?: "com.brave.browser"
        val store = context.getSharedPreferences("timelens", 0)
        val previous = store.getStringSet(AppSafety.PAYMENT_EXTRAS, emptySet()).orEmpty()
        fun protect(apps: Set<String>) {
            store.edit().putStringSet(AppSafety.PAYMENT_EXTRAS, apps).apply()
            AppBlockService.changed(context)
        }
        val service = "${context.packageName}/${AppBlockService::class.java.name}"
        try {
            assertNotNull("Install Brave on the isolated emulator first", context.packageManager.getLaunchIntentForPackage(browser))
            val automatic = AppSafety.protectedPackages(context)
            assertTrue("com.google.android.apps.nbu.paisa.user" in automatic)
            assertTrue("com.phonepe.app" in automatic)
            assertTrue("com.snapwork.hdfc" in automatic)
            assertFalse("com.phonepe.app.clone" in automatic)
            protect(previous - browser)
            prefs.blockRules = listOf(BlockRule(browser, "strict"))
            prefs.blocksEnabled = true
            prefs.blockPauseUntil = System.currentTimeMillis() + 300_000
            shell("settings put secure enabled_accessibility_services $service")
            shell("settings put secure accessibility_enabled 1")
            await("Accessibility must connect") { AppBlockService.connected }
            shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $browser")
            await("Strict must ignore the old global pause") { AppBlockService.blockedApp == browser }
            protect(previous + browser)
            await("Release an active block for a protected bank") { AppBlockService.blockedApp.isEmpty() }
            SystemClock.sleep(1500)
            assertTrue(AppBlockService.blockedApp.isEmpty())
            protect(previous - browser)
            await("Restore strict blocking after removing payment protection") { AppBlockService.blockedApp == browser }
            shell("input keyevent KEYCODE_SLEEP")
            await("Screen off must release overlays") { AppBlockService.blockedApp.isEmpty() }
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            shell("am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p $browser")
            await("Strict must enforce again after unlock") { AppBlockService.blockedApp == browser }
            shell("input keyevent KEYCODE_HOME")
            await("The launcher must remain available") { AppBlockService.blockedApp.isEmpty() }
        } finally {
            prefs.blockRules = oldRules
            prefs.blocksEnabled = oldBlocks
            prefs.blockPauseUntil = oldPause
            protect(previous)
            if (oldServices == null) shell("settings delete secure enabled_accessibility_services")
            else shell("settings put secure enabled_accessibility_services $oldServices")
            shell("settings put secure accessibility_enabled $oldEnabled")
            shell("input keyevent KEYCODE_WAKEUP")
            shell("wm dismiss-keyguard")
            shell("input keyevent KEYCODE_HOME")
        }
    }

    @Test
    fun realChromeDomainTrackingAndBothWebsiteModes() {
        val browserPackage = InstrumentationRegistry.getArguments().getString("browserPackage") ?: "com.android.chrome"
        val automation =
            instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(command: String) =
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .bufferedReader()
                .use { it.readText() }
        val oldServices =
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        val oldEnabled =
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0,
            )
        val prefs = Preferences(context)
        val oldRules = prefs.blockRules
        val oldWeb = prefs.websiteTracking
        val oldBlocks = prefs.blocksEnabled
        val service = "${context.packageName}/${AppBlockService::class.java.name}"
        try {
            prefs.websiteTracking = true
            prefs.blocksEnabled = true
            prefs.blockRules = listOf(BlockRule("web:example.com", "strict"))
            shell("settings put secure enabled_accessibility_services $service")
            shell("settings put secure accessibility_enabled 1")
            await("Accessibility must connect") { AppBlockService.connected }
            AppBlockService.changed(context)
            shell(
                "am start -W -a android.intent.action.VIEW -d https://example.com -p $browserPackage"
            )
            await("The actual Chrome address bar must be recognized") {
                AppBlockService.websiteHost == "example.com"
            }
            await("A website Strict rule must cover Chrome") {
                AppBlockService.blockedTarget == "web:example.com"
            }
            prefs.blockRules = listOf(BlockRule("web:example.com", "comfort", allowanceMinutes = 1))
            SiteStore(context).use { it.clear() }
            AppBlockService.changed(context)
            await("Comfort must allow a site below its allowance") {
                AppBlockService.blockedApp.isEmpty()
            }
            await("The site must be observed again") {
                AppBlockService.websiteHost == "example.com"
            }
            SystemClock.sleep(2200)
            val now = System.currentTimeMillis()
            assertTrue(
                "Browser foreground time must be saved locally",
                SiteStore(context).use {
                    it.read(now - 60_000, now).any { row -> row.app == "example.com" }
                },
            )
            SiteStore(context).use { store ->
                for (i in 0..12) store.observe(
                    "example.com",
                    now - 120_000 + i * 5000,
                    now - 115_000 + i * 5000,
                )
            }
            AppBlockService.changed(context)
            await("Comfort must cover a site after its rolling allowance is used") {
                AppBlockService.blockedTarget == "web:example.com"
            }
            prefs.websiteTracking = false
            AppBlockService.changed(context)
            await("Turning website access off must clear the host and release website overlays") {
                AppBlockService.websiteHost.isEmpty() && AppBlockService.blockedApp.isEmpty()
            }
        } finally {
            prefs.blockRules = oldRules
            prefs.websiteTracking = oldWeb
            prefs.blocksEnabled = oldBlocks
            AppBlockService.changed(context)
            if (oldServices == null) shell("settings delete secure enabled_accessibility_services")
            else shell("settings put secure enabled_accessibility_services $oldServices")
            shell("settings put secure accessibility_enabled $oldEnabled")
            shell("input keyevent KEYCODE_HOME")
            SiteStore(context).use { it.clear() }
        }
    }

    private fun await(message: String, predicate: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 15_000
        while (SystemClock.elapsedRealtime() < deadline) {
            if (predicate()) return
            SystemClock.sleep(100)
        }
        assertTrue(message, predicate())
    }

    @Test
    fun scheduledAlarmDeliversNotificationWithoutVisibleActivity() {
        val automation =
            instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(command: String) =
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .bufferedReader()
                .use { it.readText() }
        val prefs = Preferences(context)
        val oldEnd = prefs.focusEnd
        val oldStart = prefs.focusStarted
        val notifications = context.getSystemService(android.app.NotificationManager::class.java)
        try {
            if (android.os.Build.VERSION.SDK_INT >= 33)
                automation.grantRuntimePermission(
                    context.packageName,
                    android.Manifest.permission.POST_NOTIFICATIONS,
                )
            if (android.os.Build.VERSION.SDK_INT >= 31)
                shell("appops set ${context.packageName} SCHEDULE_EXACT_ALARM allow")
            notifications.cancel(80402)
            prefs.focusStarted = System.currentTimeMillis()
            prefs.focusEnd = System.currentTimeMillis() + 4000
            BackgroundTasks.setup(context)
            shell("input keyevent KEYCODE_HOME")
            await("System alarm must finish the session and post a notification") {
                prefs.focusEnd == 0L && notifications.activeNotifications.any { it.id == 80402 }
            }
            assertEquals(
                "Focus session complete",
                notifications.activeNotifications
                    .first { it.id == 80402 }
                    .notification
                    .extras
                    .getString(android.app.Notification.EXTRA_TITLE),
            )
        } finally {
            notifications.cancel(80402)
            prefs.focusEnd = oldEnd
            prefs.focusStarted = oldStart
            BackgroundTasks.scheduleFocus(context)
        }
    }

    @Test
    fun androidScheduledJobArchivesWhileDashboardIsClosed() {
        val automation =
            instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(command: String) =
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .bufferedReader()
                .use { it.readText() }
        val prefs = Preferences(context)
        val oldBackground = prefs.backgroundArchive
        try {
            shell("appops set ${context.packageName} GET_USAGE_STATS allow")
            prefs.backgroundArchive = true
            prefs.lastArchive = 0
            BackgroundTasks.setup(context)
            shell("input keyevent KEYCODE_HOME")
            shell("cmd jobscheduler run -f ${context.packageName} ${BackgroundTasks.ARCHIVE_JOB}")
            await("Android background job must save a successful archive timestamp") {
                prefs.lastArchive > 0
            }
        } finally {
            prefs.backgroundArchive = oldBackground
            BackgroundTasks.setup(context)
        }
    }

    @Test
    fun realAccessibilityBlockingRechecksRelaunchAndCanBePaused() {
        val automation =
            instrumentation.getUiAutomation(UiAutomation.FLAG_DONT_SUPPRESS_ACCESSIBILITY_SERVICES)
        fun shell(command: String): String =
            ParcelFileDescriptor.AutoCloseInputStream(automation.executeShellCommand(command))
                .bufferedReader()
                .use { it.readText() }
        val oldServices =
            Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES,
            )
        val oldEnabled =
            Settings.Secure.getInt(
                context.contentResolver,
                Settings.Secure.ACCESSIBILITY_ENABLED,
                0,
            )
        val prefs = Preferences(context)
        val oldRules = prefs.blockRules
        val oldBlocks = prefs.blocksEnabled
        val oldPause = prefs.blockPauseUntil
        val oldFocusEnd = prefs.focusEnd
        val oldFocusStart = prefs.focusStarted
        val service = "${context.packageName}/${AppBlockService::class.java.name}"
        try {
            assertNotNull(
                "Chrome must be installed on the dedicated emulator",
                context.packageManager.getLaunchIntentForPackage("com.android.chrome"),
            )
            prefs.blockRules = listOf(BlockRule("com.android.chrome", "always"))
            prefs.blocksEnabled = true
            prefs.blockPauseUntil = 0
            shell("settings put secure enabled_accessibility_services $service")
            shell("settings put secure accessibility_enabled 1")
            await("Blocking service must connect") { AppBlockService.connected }
            shell(
                "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p com.android.chrome"
            )
            await("Actual Chrome window must be covered") {
                AppBlockService.blockedApp == "com.android.chrome"
            }
            shell("input keyevent KEYCODE_HOME")
            await("Home must always be usable") { AppBlockService.blockedApp.isEmpty() }
            shell(
                "am start -W -a android.intent.action.MAIN -c android.intent.category.LAUNCHER -p com.android.chrome"
            )
            await("Reopening blocked app must enforce again") {
                AppBlockService.blockedApp == "com.android.chrome"
            }
            prefs.blockPauseUntil = System.currentTimeMillis() + 300_000
            AppBlockService.changed(context)
            await("Pause must remove the overlay") { AppBlockService.blockedApp.isEmpty() }
            prefs.blockPauseUntil = 0
            AppBlockService.changed(context)
            await("Resuming must re-enforce the foreground app") {
                AppBlockService.blockedApp == "com.android.chrome"
            }
            prefs.blocksEnabled = false
            AppBlockService.changed(context)
            await("Turning blocking off must release the app") {
                AppBlockService.blockedApp.isEmpty()
            }
            prefs.blockRules = listOf(BlockRule("com.android.chrome", "focus"))
            prefs.blocksEnabled = true
            prefs.focusStarted = System.currentTimeMillis()
            prefs.focusEnd = System.currentTimeMillis() + 2500
            AppBlockService.changed(context)
            await("Focus rule must cover the active app") {
                AppBlockService.blockedApp == "com.android.chrome"
            }
            await("Focus rule must release at the session deadline without another app switch") {
                AppBlockService.blockedApp.isEmpty()
            }
            assertTrue(AppSafety.protectedPackages(context).contains(context.packageName))
            assertTrue(AppSafety.protectedPackages(context).contains("com.android.settings"))
        } finally {
            prefs.blockRules = oldRules
            prefs.blocksEnabled = oldBlocks
            prefs.blockPauseUntil = oldPause
            prefs.focusEnd = oldFocusEnd
            prefs.focusStarted = oldFocusStart
            BackgroundTasks.scheduleFocus(context)
            AppBlockService.changed(context)
            if (oldServices == null) shell("settings delete secure enabled_accessibility_services")
            else shell("settings put secure enabled_accessibility_services $oldServices")
            shell("settings put secure accessibility_enabled $oldEnabled")
            shell("input keyevent KEYCODE_HOME")
        }
    }

    @Test
    fun completionRecordsOnceAndStopsAlarmState() {
        val prefs = Preferences(context)
        val oldEnd = prefs.focusEnd
        val oldStart = prefs.focusStarted
        try {
            val before = UsageRepository(context, prefs).use { it.completedFocusToday() }
            prefs.focusStarted = System.currentTimeMillis() - 60_000
            prefs.focusEnd = System.currentTimeMillis() - 1000
            BackgroundTasks.finishFocus(context)
            BackgroundTasks.finishFocus(context)
            assertEquals(0L, prefs.focusEnd)
            assertEquals(
                before + 1,
                UsageRepository(context, prefs).use { it.completedFocusToday() },
            )
        } finally {
            prefs.focusEnd = oldEnd
            prefs.focusStarted = oldStart
            BackgroundTasks.scheduleFocus(context)
        }
    }
}
