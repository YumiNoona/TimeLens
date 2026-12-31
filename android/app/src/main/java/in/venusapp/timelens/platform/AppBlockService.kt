package `in`.venusapp.timelens.platform

import android.accessibilityservice.AccessibilityService
import android.content.*
import android.graphics.Color
import android.graphics.PixelFormat
import android.os.Handler
import android.os.Looper
import android.view.*
import android.view.accessibility.AccessibilityEvent
import android.widget.*
import androidx.core.content.ContextCompat
import `in`.venusapp.timelens.R
import `in`.venusapp.timelens.data.*
import `in`.venusapp.timelens.domain.BlockDecision
import `in`.venusapp.timelens.domain.BlockPolicy
import `in`.venusapp.timelens.domain.BlockRule
import `in`.venusapp.timelens.domain.PinSecurity
import `in`.venusapp.timelens.domain.WebAddress
import `in`.venusapp.timelens.domain.ThemeMode
import `in`.venusapp.timelens.domain.SharedBudget
import `in`.venusapp.timelens.domain.Strength
import java.time.LocalDate
import java.time.ZonedDateTime
import kotlinx.coroutines.*

/** App switches plus opt-in, fixed-ID browser address bars. Never traverses page content. */
class AppBlockService : AccessibilityService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val phoneEdge by lazy { PhoneEdge(this, scope) }
    private val handler = Handler(Looper.getMainLooper())
    private var overlay: View? = null
    private var foreground = ""
        set(value) {
            field = value
            updateEdgeVisibility()
        }

    private fun updateEdgeVisibility() {
        phoneEdge.setPaymentVisible(foreground.isBlank() || isPaymentApp(foreground) ||
            foreground == "com.android.systemui" || foreground == "android")
    }

    private var payments = emptySet<String>()
    private fun isPaymentApp(app: String) = app in payments
    private var overlayApp = ""
    private var overlayTarget = ""
    private var overlayReason = ""
    private var coveredAt = 0L
    private var host = ""
    private var observedAt = 0L
    private var sample: Signal? = null
    private var lastActivity = 0L
    private var signalsEnabled = false
    private val sampleTask = Runnable { sampleActivity() }

    private fun sampleActivity(stop: Boolean = false) {
        handler.removeCallbacks(sampleTask)
        val now = System.currentTimeMillis()
        sample?.let { old ->
            if (now - old.start in 1..15000) scope.launch(Dispatchers.IO) {
                runCatching {
                    synchronized(ActivityStore.lock) {
                        val prefs = Preferences(applicationContext)
                        if (prefs.activitySignals && old.app !in prefs.excluded &&
                            old.start >= maxOf(prefs.since, prefs.appSince(old.app)) &&
                            prefs.pausedSpans.none { it.first < now && it.second > old.start })
                            ActivityStore(applicationContext).use { it.signal(old.copy(end = now)) }
                    }
                }
            }
        }
        sample = null
        if (stop || !signalsEnabled || !interactive() || foreground.isBlank() || isPaymentApp(foreground) || foreground in safePackages()) return
        handler.postDelayed(sampleTask, 10_000)
        if (overlay != null) return
        val keyboard = runCatching {
            windows.any { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_INPUT_METHOD }
        }.getOrNull() ?: return
        val flags = (if (keyboard) 1 else 0) or (if (now - lastActivity >= 60000) 2 else 0) or
            (if (Preferences(applicationContext).blocksEnabled) 4 else 0)
        sample = Signal(now, now, foreground, flags)
    }

    private var browserTask: Job? = null
    private val browserPoll =
        object : Runnable {
            override fun run() {
                if (
                    interactive() && !isPaymentApp(foreground) && BrowserAddressReader.supported(foreground) &&
                        Preferences(applicationContext).websiteTracking
                ) {
                    pollBrowser()
                    handler.postDelayed(this, 1000)
                }
            }
        }
    private var task: Job? = null
    private val recheck = Runnable { evaluate(foreground) }
    internal fun interactive() = getSystemService(android.os.PowerManager::class.java).isInteractive &&
        !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
    private val screenChanges = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            foreground = ""
            phoneEdge.start()
            sampleActivity(stop = true)
            handler.removeCallbacks(browserPoll)
            handler.removeCallbacks(recheck)
            browserTask?.cancel()
            task?.cancel()
            host = ""
            websiteHost = ""
            observedAt = 0
            removeOverlay()
            if (intent.action != Intent.ACTION_SCREEN_OFF && interactive()) {
                runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()?.let { foreground=it }
                lastActivity = System.currentTimeMillis()
                sampleActivity()
                pollBrowser()
                if (Preferences(applicationContext).websiteTracking && BrowserAddressReader.supported(foreground))
                    handler.postDelayed(browserPoll, 1000)
                evaluate(foreground)
            }
        }
    }
    private val settingsChanged =
        object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                task?.cancel()
                // A transient window can take focus while a block is dismissed.
                // Reconcile the active package before applying changed exemptions.
                if (interactive() && overlay == null) {
                    val active = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
                    if (!active.isNullOrBlank() && active != foreground) {
                        browserTask?.cancel()
                        host = ""
                        websiteHost = ""
                        observedAt = 0
                        foreground = active
                    }
                }
                configureBrowserAccess()
                removeOverlay()
                handler.removeCallbacks(browserPoll)
                pollBrowser()
                if (
                    interactive() && Preferences(applicationContext).websiteTracking &&
                        BrowserAddressReader.supported(foreground)
                )
                    handler.postDelayed(browserPoll, 1000)
                evaluate(foreground)
            }
        }

    override fun onServiceConnected() {
        connected = true
        ContextCompat.registerReceiver(
            this,
            settingsChanged,
            IntentFilter(ACTION_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        configureBrowserAccess()
        ContextCompat.registerReceiver(this, screenChanges,
            IntentFilter(Intent.ACTION_SCREEN_OFF).apply { addAction(Intent.ACTION_USER_PRESENT); addAction(Intent.ACTION_SCREEN_ON) },
            ContextCompat.RECEIVER_NOT_EXPORTED)
        BackgroundTasks.setup(this)
        // Re-evaluate the already open app if Android restarts the service mid-session.
        if (interactive()) {
            val current = runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull()
            if (foreground.isEmpty() && current != null) {
                foreground = current
                lastActivity = System.currentTimeMillis()
                sampleActivity()
                evaluate(current)
            }
        }
    }

    private fun configureBrowserAccess() {
        payments = AppSafety.paymentApps(this)
        updateEdgeVisibility()
        phoneEdge.start()
        val preferences = Preferences(applicationContext)
        val enabled = preferences.websiteTracking
        signalsEnabled = preferences.activitySignals
        serviceInfo = serviceInfo.apply {
            // Content-change events were discarded by onAccessibilityEvent anyway. Browser
            // address polling already handles SPA navigation without subscribing to page churn.
            eventTypes = AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED or
                (if (preferences.tapHistory || signalsEnabled) AccessibilityEvent.TYPE_VIEW_CLICKED else 0) or
                (if (signalsEnabled) AccessibilityEvent.TYPE_VIEW_SCROLLED else 0)
            val windowFlag = android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
            flags = if (signalsEnabled || overlay != null) flags or windowFlag else flags and windowFlag.inv()
            if (overlay != null) eventTypes = eventTypes or AccessibilityEvent.TYPE_WINDOWS_CHANGED
            flags =
                if (enabled)
                    flags or
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                else
                    flags and
                        android.accessibilityservice.AccessibilityServiceInfo.FLAG_REPORT_VIEW_IDS
                            .inv()
        }
        sampleActivity()
        if (!enabled) {
            host = ""
            websiteHost = ""
            observedAt = 0
            handler.removeCallbacks(browserPoll)
        }
    }

    // A focusable blocking window can stay focused when Android switches to Home.
    // Check only the top application package while the overlay is on screen.
    private fun watchHome(showing: Boolean) {
        if (!connected) return
        val flag = android.accessibilityservice.AccessibilityServiceInfo.FLAG_RETRIEVE_INTERACTIVE_WINDOWS
        serviceInfo = serviceInfo.apply {
            eventTypes = if (showing) eventTypes or AccessibilityEvent.TYPE_WINDOWS_CHANGED
                else eventTypes and AccessibilityEvent.TYPE_WINDOWS_CHANGED.inv()
            flags = if (showing || signalsEnabled) flags or flag else flags and flag.inv()
        }
    }

    private val checkHome = Runnable {
        if (overlay == null || !interactive()) return@Runnable
        val top = runCatching {
            windows.firstOrNull { it.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION }
                ?.root?.packageName?.toString()
        }.getOrNull() ?: return@Runnable
        if (top == overlayApp) return@Runnable
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)
            ?.activityInfo?.packageName
        if (top == home || isPaymentApp(top)) {
            task?.cancel()
            handler.removeCallbacks(browserPoll)
            browserTask?.cancel()
            host = ""
            websiteHost = ""
            observedAt = 0
            foreground = top
            sampleActivity(stop = true)
            removeOverlay()
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null || !interactive()) return
        if (event.eventType == AccessibilityEvent.TYPE_WINDOWS_CHANGED) {
            if (overlay != null && !handler.hasCallbacks(checkHome)) handler.postDelayed(checkHome, 180)
            return
        }
        val app = event.packageName?.toString() ?: return
        if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED || event.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) {
            if (app == foreground) lastActivity = System.currentTimeMillis()
            if (event.eventType == AccessibilityEvent.TYPE_VIEW_SCROLLED || !Preferences(applicationContext).tapHistory) return
            if (app != foreground || overlay != null || event.isPassword || isPaymentApp(app) || app in safePackages()) return
            val at = System.currentTimeMillis()
            scope.launch(Dispatchers.IO) {
                runCatching {
                    synchronized(ActivityStore.lock) {
                        val prefs = Preferences(applicationContext)
                        if (prefs.tapHistory && prefs.pauseTrackingUntil <= at && at >= prefs.since &&
                            app !in prefs.excluded && at >= prefs.appSince(app))
                            ActivityStore(applicationContext).use { it.recordTap(at, app) }
                    }
                }
            }
            return
        }
        if (event.eventType != AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) return
        val keyboard =
            android.provider.Settings.Secure.getString(
                    contentResolver,
                    android.provider.Settings.Secure.DEFAULT_INPUT_METHOD,
                )
                ?.substringBefore('/')
        if (app == keyboard) {
            host = ""
            websiteHost = ""
            observedAt = 0
            return
        }
        // The non-focusable timer also emits window changes. It must never
        // replace the app underneath or cancel its pending expiry check.
        if (app == packageName && (overlay != null || phoneEdge.ownsWindow(event.windowId))) return
        val switched = foreground != app
        if (switched) {
            lastActivity = System.currentTimeMillis()
            handler.removeCallbacks(browserPoll)
            browserTask?.cancel()
            host = ""
            websiteHost = ""
            observedAt = 0
        }
        foreground = app
        if(switched)phoneEdge.changed()
        if (app != overlayApp || isPaymentApp(app)) removeOverlay()
        if (isPaymentApp(app)) {
            task?.cancel()
            handler.removeCallbacks(recheck)
            sampleActivity(stop = true)
            return
        }
        if (switched && signalsEnabled) sampleActivity()
        if (
            Preferences(applicationContext).websiteTracking && BrowserAddressReader.supported(app)
        ) {
            handler.removeCallbacks(browserPoll)
            pollBrowser()
            handler.postDelayed(browserPoll, 1000)
        }
        evaluate(app)
    }

    internal fun verifyDrawerApp(app: String) {
        if (app.isBlank() || foreground == app || overlay != null || !interactive()) return
        // A window event can be coalesced with the drawer opening. Confirm
        // the foreground package with Android before correcting the timer.
        if (runCatching { rootInActiveWindow?.packageName?.toString() }.getOrNull() != app) return
        foreground = app
        host = ""
        websiteHost = ""
        observedAt = 0
        evaluate(app)
    }

    private fun pollBrowser() {
        if (browserTask?.isActive == true) return
        val prefs = Preferences(applicationContext)
        if (isPaymentApp(foreground) || !prefs.websiteTracking || !BrowserAddressReader.supported(foreground)) return
        val now = System.currentTimeMillis()
        val interactive =
            getSystemService(android.os.PowerManager::class.java).isInteractive &&
                !getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked
        if (!interactive) {
            host = ""
            websiteHost = ""
            observedAt = 0
            removeOverlay()
            return
        }
        if (overlay != null) {
            observedAt = now
            return
        }
        val next = runCatching {
            val root = rootInActiveWindow
            if (root != null) BrowserAddressReader.host(root, foreground).orEmpty() else ""
        }
            .getOrDefault("")
        val previous = host
        val from = observedAt
        host = next
        websiteHost = next
        observedAt = now
        browserTask = scope.launch {
            try {
                if (
                    next.isNotEmpty() &&
                        previous == next &&
                        from > 0 &&
                        now - from in 1..5000 &&
                        prefs.pauseTrackingUntil <= now
                ) {
                    withContext(Dispatchers.IO) {
                        SiteStore(applicationContext).use { it.observe(next, from, now) }
                    }
                }
                evaluate(foreground)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                host = ""
                websiteHost = ""
                observedAt = 0
            }
        }
    }

    private fun safePackages(): Set<String> {
        return AppSafety.protectedPackages(this)
    }

    private fun evaluate(app: String) {
        handler.removeCallbacks(recheck)
        task?.cancel()
        if (!interactive() || app.isEmpty() || isPaymentApp(app) || app in safePackages()) {
            removeOverlay()
            return
        }
        task = scope.launch {
            var guarded: Pair<String, Preferences>? = null
            try {
                val prefs = Preferences(applicationContext)
                val now = System.currentTimeMillis()
                checkpointCoverage(now)
                if (!prefs.blocksEnabled) {
                    removeOverlay()
                    return@launch
                }
                val local = java.time.Instant.ofEpochMilli(now).atZone(java.time.ZoneId.systemDefault())
                val family=getSharedPreferences("family",0)
                val remaining=family.getLong("familyLock",0)-now
                if (remaining in 1..7200000L && FamilyService.active && family.getBoolean("allowLock",false)
                    && prefs.budgets.none { it.phone && it.enabled && !it.includes(app) }) {
                    val strict=SharedBudget(id="familyLock",name="Family break")
                    val opening=overlayTarget!="familyLock" || overlay==null
                    showOverlay(app,"Family break · ${(remaining+59999)/60000} min left",prefs,"familyLock",strict)
                    handler.postDelayed(recheck,minOf(remaining,60000L))
                    if(opening)withContext(Dispatchers.IO){
                        UsageRepository(applicationContext,prefs).use {it.recordBlock(app,"Family break")}
                    }
                    return@launch
                }
                val matching = prefs.effectiveBudgets.filter { it.enabled && it.includes(app) }
                val active = matching.filter { it.window(local) != null }
                if (active.isNotEmpty()) guarded = app to prefs
                val usage = if (active.isEmpty()) emptyMap() else withContext(Dispatchers.IO) {
                    UsageRepository(applicationContext, prefs).use { it.budgetUsage(active, now) }
                }
                val decisions = active.associateWith {
                    val used = usage[it.id]
                    val reached = prefs.reached(it, it.window(local)!!.first, used)
                    it.decision(if (reached) it.minutes * 60000L else used, now)
                }
                val exhausted = SharedBudget.blockingRule(decisions, usage)
                val appRule = prefs.blockRules.firstOrNull { it.app == app && it.enabled }
                val siteRules =
                    if (prefs.websiteTracking && host.isNotEmpty())
                        WebAddress.matchingRules(prefs.blockRules, host)
                    else emptyList()
                val candidate = appRule?.takeIf { it.mode in listOf("strict", "comfort") }
                    ?: siteRules.firstOrNull { it.mode in listOf("strict", "comfort") }
                guarded = candidate?.let { it.app to prefs } ?: guarded
                val websiteUsage = if (siteRules.any { it.mode == "comfort" })
                    withContext(Dispatchers.IO) {
                        SiteStore(applicationContext).use { it.read(now - 86_400_000L, now) }
                    } else emptyList()
                suspend fun decide(rule: BlockRule?): BlockDecision {
                    if (rule == null) return BlockDecision(false)
                    val used: Long? =
                        if (rule.mode == "comfort")
                            withContext(Dispatchers.IO) {
                                if (rule.app.startsWith("web:"))
                                    websiteUsage
                                            .filter {
                                                WebAddress.matches(
                                                    it.app,
                                                    rule.app.removePrefix("web:"),
                                                )
                                            }
                                            .sumOf { it.milliseconds }
                                else
                                    UsageRepository(applicationContext, prefs).use {
                                        it.allowanceUsage(app, now)
                                    }
                            }
                        else if (rule.mode == "budget")
                            withContext(Dispatchers.IO) {
                                UsageRepository(applicationContext, prefs).use {
                                    it.forceArchive()
                                    it.load(LocalDate.now())
                                        .apps
                                        .firstOrNull { row -> row.app == app }
                                        ?.milliseconds ?: 0
                                }
                            }
                        else 0L
                    if (used == null)
                        return BlockDecision(
                            true,
                            "Usage access is needed to measure the Comfort allowance",
                        )
                    return BlockPolicy.evaluate(
                        rule,
                        java.time.ZonedDateTime.now(),
                        prefs.focusEnd > now,
                        used,
                        prefs.limit(app),
                        prefs.blockPauseUntil > now,
                    )
                }
                val appDecision = decide(appRule)
                val siteDecisions = siteRules.map { it to decide(it) }
                if (foreground != app) return@launch
                val blockedSite = siteDecisions.firstOrNull { it.second.blocked }
                val rule = if (appDecision.blocked) appRule else blockedSite?.first
                val decision = if (appDecision.blocked) appDecision else blockedSite?.second ?: BlockDecision(false)
                if (exhausted != null) {
                    val target = "budget:" + exhausted.id
                    val opening = overlay == null || overlayTarget != target
                    val reason = decisions.getValue(exhausted).reason
                    showOverlay(app, reason, prefs, target, exhausted)
                    if (opening && overlay != null) withContext(Dispatchers.IO) {
                        UsageRepository(applicationContext, prefs).use { it.recordBlock(app, reason) }
                    }
                } else if (decision.blocked && rule != null) {
                    val newOpening = overlay == null || overlayTarget != rule.app
                    showOverlay(app, decision.reason, prefs, rule.app)
                    if (newOpening && overlay != null)
                        withContext(Dispatchers.IO) {
                            UsageRepository(applicationContext, prefs).use {
                                it.recordBlock(rule.app, decision.reason)
                            }
                        }
                } else removeOverlay()
                var next =
                    minOf(appDecision.reevaluateInMs, siteDecisions.minOfOrNull { it.second.reevaluateInMs } ?: 60_000)
                        .coerceIn(250, 60_000)
                if (matching.isNotEmpty()) {
                    next = minOf(next, 60_000 - now % 60_000 + 50,
                        decisions.values.minOfOrNull { it.reevaluateInMs } ?: 60_000).coerceAtLeast(250)
                }
                if (appRule?.mode == "focus" && prefs.focusEnd > now)
                    next = minOf(next, prefs.focusEnd - now + 50)
                if (appRule?.mode == "schedule") next = minOf(next, 60_000 - now % 60_000 + 50)
                if (prefs.blockPauseUntil > now)
                    next = minOf(next, prefs.blockPauseUntil - now + 50)

                handler.postDelayed(recheck, next)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                // A transient measurement/database error must not silently open a protected app.
                val fallback = guarded
                if (fallback != null && foreground == app && interactive()) {
                    runCatching { showOverlay(app, "Unable to verify allowance · retrying", fallback.second, fallback.first, fallback.second.budgets.firstOrNull { it.includes(app) && it.window(ZonedDateTime.now()) != null }?.copy(strength = Strength.Strict)) }
                    handler.postDelayed(recheck, 2000)
                } else removeOverlay()
            }
        }
    }

    private fun showOverlay(app: String, reason: String, prefs: Preferences, target: String = app, budget: SharedBudget? = null) {
        if (app != foreground || isPaymentApp(app)) return
        if (overlay != null && overlayApp == app && overlayTarget == target && overlayReason == reason) return
        overlayReason = reason
        removeOverlay()
        val dark = ThemeMode.isDark(prefs.theme,
            resources.configuration.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK ==
                android.content.res.Configuration.UI_MODE_NIGHT_YES)
        val label =
            if (target.startsWith("web:")) target.removePrefix("web:")
            else
                try {
                    packageManager
                        .getApplicationLabel(packageManager.getApplicationInfo(app, 0))
                        .toString()
                } catch (_: Exception) {
                    app
                }
        val panel =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                setPadding(dp(28), dp(48), dp(28), dp(32))
                setBackgroundColor(
                    if (!dark) Color.WHITE else Color.rgb(11, 11, 11)
                )
            }
        fun text(value: String, size: Float, color: Int): TextView =
            TextView(this).apply {
                text = value
                typeface =
                    androidx.core.content.res.ResourcesCompat.getFont(
                        this@AppBlockService,
                        R.font.space_grotesk,
                    )
                textSize = size
                setTextColor(color)
                gravity = Gravity.CENTER
                setPadding(0, dp(10), 0, dp(10))
            }
        val ink = if (!dark) Color.BLACK else Color.WHITE
        val muted = if (!dark) Color.DKGRAY else Color.LTGRAY
        panel.addView(text("TIMELENS / BLOCK", 13f, muted))
        if (target.startsWith("web:")) panel.addView(text("◎", 52f, ink))
        else
            runCatching { packageManager.getApplicationIcon(app) }
                .getOrNull()
                ?.let { icon ->
                    panel.addView(
                        ImageView(this).apply {
                            setImageDrawable(icon)
                            if (prefs.grayIcons)
                                colorFilter =
                                    android.graphics.ColorMatrixColorFilter(
                                        android.graphics.ColorMatrix().apply { setSaturation(0f) }
                                    )
                        },
                        LinearLayout.LayoutParams(dp(68), dp(68)).apply {
                            gravity = Gravity.CENTER
                            topMargin = dp(28)
                            bottomMargin = dp(20)
                        },
                    )
                }
        panel.addView(text(prefs.blockTitle, 30f, ink))
        panel.addView(text(prefs.blockMessage.replace("{app}", label), 17f, muted))
        panel.addView(text(reason, 13f, muted))
        fun button(labelText: String, action: () -> Unit) {
            panel.addView(
                Button(this).apply {
                    text = labelText
                    typeface =
                        androidx.core.content.res.ResourcesCompat.getFont(
                            this@AppBlockService,
                            R.font.space_grotesk,
                        )
                    setTextColor(if (!dark) Color.WHITE else Color.BLACK)
                    backgroundTintList = android.content.res.ColorStateList.valueOf(ink)
                    setOnClickListener { action() }
                },
                LinearLayout.LayoutParams(-1, dp(56)).apply { topMargin = dp(12) },
            )
        }
        button("Back to home") {
            foreground = ""
            performGlobalAction(GLOBAL_ACTION_HOME)
            removeOverlay()
        }
        if (target.startsWith("web:"))
            button("Go back in browser") {
                performGlobalAction(GLOBAL_ACTION_BACK)
                removeOverlay()
                host = ""
                websiteHost = ""
                observedAt = 0
            }
        val legacyPause =
            prefs.blockRules.firstOrNull { it.app == target }?.mode !in listOf("strict", "comfort")
        if (budget?.strength == Strength.Medium && prefs.pinHash.isEmpty())
            panel.addView(text("Set a blocking PIN in TimeLens to allow breaks.", 14f, muted))
        if ((budget == null && legacyPause) || budget?.strength == Strength.Normal ||
            (budget?.strength == Strength.Medium && prefs.pinHash.isNotEmpty())) {
            var pin: EditText? = null
            if (prefs.pinHash.isNotEmpty()) {
                pin =
                    EditText(this).apply {
                        hint = "Blocking PIN"
                        setHintTextColor(Color.GRAY)
                        setTextColor(ink)
                        inputType =
                            android.text.InputType.TYPE_CLASS_NUMBER or
                                android.text.InputType.TYPE_NUMBER_VARIATION_PASSWORD
                    }
                panel.addView(pin, LinearLayout.LayoutParams(-1, dp(56)))
            }
            val status = text("", 13f, Color.rgb(240, 170, 140))
            panel.addView(status)
            button(if (budget == null) "Pause blocking for 5 minutes" else "Take a 5-minute break") {
                if (System.currentTimeMillis() < prefs.pinRetryAt) {
                    status.setText(R.string.pin_wait)
                    return@button
                }
                val entered = pin?.text?.toString().orEmpty()
                scope.launch {
                    val allowed =
                        prefs.pinHash.isEmpty() ||
                            withContext(Dispatchers.Default) {
                                PinSecurity.verify(entered, prefs.pinHash)
                            }
                    if (allowed) {
                        prefs.pinFailures = 0
                        if (budget != null) {
                            prefs.budgets = prefs.budgets.map {
                                if (it.id == budget.id) it.copy(breakUntil = System.currentTimeMillis() + 300_000L) else it
                            }
                            removeOverlay()
                            evaluate(foreground)
                            return@launch
                        }
                        prefs.blockPauseUntil = System.currentTimeMillis() + 5 * 60_000L
                        removeOverlay()
                        handler.removeCallbacks(recheck)
                        handler.postDelayed(recheck, 5 * 60_000L)
                    } else {
                        prefs.pinFailures += 1
                        if (prefs.pinFailures >= 5) {
                            prefs.pinRetryAt = System.currentTimeMillis() + 60_000
                            prefs.pinFailures = 0
                        }
                        status.setText(R.string.incorrect_pin)
                    }
                }
            }
        }
        panel.addView(
            text(
                "You can always manage this service in Android Accessibility settings.",
                12f,
                Color.GRAY,
            )
        )
        val scroll =
            ScrollView(this).apply {
                isFillViewport = true
                addView(panel)
            }
        overlay = scroll
        phoneEdge.changed()
        overlayApp = app
        overlayTarget = target
        coveredAt = System.currentTimeMillis()
        runCatching {
            getSystemService(WindowManager::class.java)
                .addView(
                    scroll,
                    WindowManager.LayoutParams(
                        -1,
                        -1,
                        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                        PixelFormat.TRANSLUCENT,
                    ),
                )
        }
            .onSuccess {
                blockedApp = app
                blockedTarget = target
                watchHome(true)
                handler.postDelayed(checkHome, 250)
            }
            .onFailure {
                overlay = null
                overlayApp = ""
            }
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()

    private fun checkpointCoverage(now: Long) {
        if (overlay != null && overlayApp.isNotEmpty() && coveredAt > 0 && now > coveredAt) {
            runCatching {
                SiteStore(applicationContext).use { it.cover(overlayApp, coveredAt, now) }
            }
            coveredAt = now
        }
    }

    private fun removeOverlay() {
        handler.removeCallbacks(checkHome)
        if (overlay != null) watchHome(false)
        if(overlay!=null && connected)phoneEdge.changed()
        checkpointCoverage(System.currentTimeMillis())
        overlay?.let { runCatching { getSystemService(WindowManager::class.java).removeView(it) } }
        overlay = null
        overlayApp = ""
        overlayTarget = ""
        coveredAt = 0
        blockedApp = ""
        blockedTarget = ""
    }

    override fun onInterrupt() {
        removeOverlay()
    }

    override fun onDestroy() {
        phoneEdge.stop()
        connected = false
        CoroutineScope(Dispatchers.IO).launch { runCatching { LensTile.refresh(applicationContext,true) } }
        handler.removeCallbacksAndMessages(null)
        sample = null
        task?.cancel()
        browserTask?.cancel()
        scope.cancel()
        runCatching { unregisterReceiver(settingsChanged) }
        runCatching { unregisterReceiver(screenChanges) }
        removeOverlay()
        super.onDestroy()
    }

    companion object {
        const val ACTION_CHANGED = "in.venusapp.timelens.BLOCK_SETTINGS_CHANGED"
        @Volatile var connected = false
        @Volatile var blockedApp = ""
        @Volatile var websiteHost = ""
        @Volatile var blockedTarget = ""

        fun changed(context: Context) {
            context.sendBroadcast(Intent(ACTION_CHANGED).setPackage(context.packageName))
        }
    }
}
