package `in`.venusapp.timelens.ui

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationManager
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import `in`.venusapp.timelens.data.UsageRepository
import `in`.venusapp.timelens.platform.AppBlockService

@Composable
internal fun PermissionSettings(model: AppModel, guard: (() -> Unit) -> Unit,
    openPage: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var consent by remember { mutableStateOf(false) }
    var accessConsent by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    fun open(action: String, data: Uri? = null) {
        runCatching { context.startActivity(Intent(action, data)) }.onFailure {
            error = "Open Android Settings → Apps → TimeLens to manage this permission."
        }
    }
    val packageUri = Uri.parse("package:${context.packageName}")
    val usage = remember(revision) { UsageRepository(context, model.preferences).use { it.hasAccess() } }
    val notification = remember(revision) { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }
    val battery = remember(revision) { context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }
    val alarm = remember(revision) { Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }

    val phoneRoles = context.getSystemService(android.app.role.RoleManager::class.java)
    val manager = context.getSystemService(NotificationManager::class.java)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    val appInfo = { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri) }
    SettingsGroup("Activity & websites") {
        PermissionRow("Usage access", usage, "Read app activity for your reports") { open(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
        PermissionRow("Accessibility service", AppBlockService.connected,
            "Required for app blocking and website observations") { accessConsent = true }
        SettingSwitch("Website tracking", "Allow known browser address bars to provide domain activity.",
            model.preferences.websiteTracking) { enabled ->
            if (enabled) consent = true else guard { model.edit { it.preferences.websiteTracking = false } }
        }
        if (model.preferences.websiteTracking && !AppBlockService.connected)
            Text("Website tracking also needs the Accessibility service.")
    }
    SettingsGroup("Background activity") {
        PermissionRow("Playback access", manager.isNotificationListenerAccessGranted(
            android.content.ComponentName(context, `in`.venusapp.timelens.platform.PlaybackService::class.java)),
            "Notification access for background media limits") {
            open(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
        }
        PermissionRow("Notifications", notification, "Focus reminders and time limits") {
            if (Build.VERSION.SDK_INT >= 33 && !notification) requestNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
            else runCatching {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }.onFailure { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri) }
        }
        if (Build.VERSION.SDK_INT >= 33 && !notification)
            TextButton(onClick = { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri) }) { Text("Open notification settings") }
        PermissionRow("Background battery access", battery, "Allow background archival and scheduled backups") {
            open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
        PermissionRow("Alarms & reminders", alarm, "Optional precise focus timers") {
            if (Build.VERSION.SDK_INT >= 31) open(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
        }
        Text("Android can defer report saves and backups while the phone sleeps.")
    }
    if (context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY)) {
        SettingsGroup("Phone calls · optional") {
            for ((id, title, description) in listOf(
                Triple(android.app.role.RoleManager.ROLE_CALL_SCREENING, "Incoming calls", "Screen new calls"),
                Triple(android.app.role.RoleManager.ROLE_CALL_REDIRECTION, "Outgoing calls", "Check new calls before dialing"),
                Triple(android.app.role.RoleManager.ROLE_DIALER, "Default Phone app", "Replaces your dialer to end active calls at the limit")
            )) if (phoneRoles.isRoleAvailable(id)) {
                val held = phoneRoles.isRoleHeld(id)
                PermissionRow(title, held, description) {
                    if (held) open(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                    else runCatching { context.startActivity(phoneRoles.createRequestRoleIntent(id)) }
                        .onFailure { open(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) }
                }
            }
            for ((id, title, description) in listOf(
                Triple(Manifest.permission.READ_CALL_LOG, "Call log", "Durations and optional call reports"),
                Triple(Manifest.permission.READ_CONTACTS, "Contacts", "Screen calls from known contacts"),
                Triple(Manifest.permission.READ_PHONE_STATE, "Phone state", "SIM selection"),
                Triple(Manifest.permission.CALL_PHONE, "Make calls", "Place calls from the TimeLens dial pad")
            )) {
                val granted = context.checkSelfPermission(id) == android.content.pm.PackageManager.PERMISSION_GRANTED
                PermissionRow(title, granted, description) {
                    if (granted) appInfo() else permission.launch(id)
                }
            }
            if (Build.VERSION.SDK_INT >= 34) PermissionRow("Full-screen calls", manager.canUseFullScreenIntent(),
                "Show incoming calls on the lock screen") { open(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, packageUri) }
        }
    }
    SettingsGroup("Family sharing") {
        val precise = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        PermissionRow("Precise location", precise, "Only while sharing with TimeJudge") {
            if (precise) appInfo() else openPage(SettingsPage.Family)
        }
        PermissionRow("Background location", `in`.venusapp.timelens.platform.FamilyService.background(context),
            "Optional · Resume after reboot") { appInfo() }
    }
    SettingsGroup("Device management") {
        val admin = remember(revision) { runCatching {
            `in`.venusapp.timelens.platform.RemovalProtection(context).status()
        }.getOrNull() }
        PermissionRow("Device admin", admin?.administrator == true,
            if (admin?.deviceOwner == true) "Fully managed device" else "Review removal and install policies") {
            openPage(SettingsPage.Protection)
        }
        OutlinedButton(onClick = appInfo, modifier = Modifier.fillMaxWidth()) { Text("All Android app permissions") }
    }
    SettingsGroup("Files, sharing & online access") {
        Text("Grant access to a report folder through Android’s picker. Sharing uses Android’s share sheet and needs no separate permission.")
        OutlinedButton(onClick = { openPage(SettingsPage.Reports) }, modifier = Modifier.fillMaxWidth()) { Text("Choose report folder") }
        OutlinedButton(onClick = { openPage(SettingsPage.Online) }, modifier = Modifier.fillMaxWidth()) { Text("Online backup access") }
        OutlinedButton(onClick = { openPage(SettingsPage.Family) }, modifier = Modifier.fillMaxWidth()) { Text("Family sharing") }
    }
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (accessConsent || consent) AlertDialog(
        onDismissRequest = { consent = false; accessConsent = false },
        title = { Text(if (consent) "Allow website observations?" else "Enable Accessibility service?") },
        text = { Text(if (consent)
            "TimeLens reads known browser address bars to record domains and visit time, including private tabs if exposed by the browser. Hidden address bars can leave gaps. Passwords, page contents, URL paths and queries are excluded. Online backup includes these saved domain observations only when you enable it."
            else "TimeLens uses Accessibility to detect app switches and enforce your blocking rules. Reading browser address bars requires the separate Website tracking switch. Android may require Allow restricted settings in App info before enabling a downloaded app’s service.") },
        confirmButton = { TextButton(onClick = {
            if (consent) model.edit { it.preferences.websiteTracking = true }
            else open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            consent = false
            accessConsent = false
        }) { Text(if (consent) "Allow website tracking" else "Open Android settings") } },
        dismissButton = { TextButton(onClick = { consent = false; accessConsent = false }) { Text("Cancel") } },
    )
}
