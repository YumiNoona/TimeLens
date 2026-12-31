package `in`.venusapp.timelens.ui

import androidx.core.net.toUri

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
internal fun PermissionSettings(model: AppModel,
    openPage: (SettingsPage) -> Unit) {
    val context = LocalContext.current
    var revision by remember { mutableIntStateOf(0) }
    var accessConsent by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    fun open(action: String, data: Uri? = null) {
        runCatching { context.startActivity(Intent(action, data)) }.onFailure {
            error = "Open Android Settings → Apps → TimeLens to manage this permission."
        }
    }
    val packageUri = "package:${context.packageName}".toUri()
    val usage = remember(revision) { UsageRepository(context, model.preferences).use { it.hasAccess() } }
    val notification = remember(revision) { context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() }
    val restricted = remember(revision) { context.getSystemService(android.app.ActivityManager::class.java).isBackgroundRestricted }
    val battery = remember(revision) { context.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(context.packageName) }
    val alarm = remember(revision) { Build.VERSION.SDK_INT < 31 || context.getSystemService(AlarmManager::class.java).canScheduleExactAlarms() }
    val requestNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }

    val phoneRoles = context.getSystemService(android.app.role.RoleManager::class.java)
    var requestedRole by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<String?>(null) }
    var declinedRole by remember { mutableStateOf<String?>(null) }
    val chooseRole = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        declinedRole = requestedRole?.takeUnless { phoneRoles.isRoleHeld(it) }
        requestedRole = null
        revision++
    }
    val location = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { revision++ }
    val manager = context.getSystemService(NotificationManager::class.java)
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { revision++ }
    val appInfo = { open(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, packageUri) }
    SettingsGroup("Activity") {
        PermissionRow("Usage access", usage, "Read app activity for your reports") { open(Settings.ACTION_USAGE_ACCESS_SETTINGS) }
        PermissionRow("Accessibility service", AppBlockService.connected,
            "Required for app blocking and website observations") { accessConsent = true }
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
        PermissionRow("Background activity", !restricted,
            if (restricted) "Restricted · Open Battery in App info" else "Allowed by Android", "Manage") { appInfo() }
        PermissionRow("Battery optimization", battery,
            if (battery) "Exempt from Doze" else "Android may delay work during sleep", "Manage") {
            open(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
        PermissionRow("Alarms & reminders", alarm, "Optional precise focus timers") {
            if (Build.VERSION.SDK_INT >= 31) open(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, packageUri)
        }

    }
    if (context.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TELEPHONY)) {
        SettingsGroup("Phone calls") {
            Text("Keep your current dialer. Choose TimeLens for incoming and outgoing calls and allow call log access for daily limits.", style = MaterialTheme.typography.bodySmall)
            for ((id, title, description) in listOf(
                Triple(android.app.role.RoleManager.ROLE_CALL_SCREENING, "Incoming calls", "Caller ID & spam · Filter new calls"),
                Triple(android.app.role.RoleManager.ROLE_CALL_REDIRECTION, "Outgoing calls", "Call redirection · Check before dialing"),
                Triple(android.app.role.RoleManager.ROLE_DIALER, "Default Phone app", "Optional · Replaces your dialer to end active calls")
            )) {
                if (!phoneRoles.isRoleAvailable(id)) {
                    Text("$title · Unavailable on this phone")
                    continue
                }
                val held = phoneRoles.isRoleHeld(id)
                PermissionRow(title, held, description, if (held) "Manage" else "Choose") {
                    if (held) open(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS)
                    else runCatching {
                        requestedRole = id
                        chooseRole.launch(phoneRoles.createRequestRoleIntent(id))
                    }.onFailure { requestedRole = null; declinedRole = id }
                }
                if (!held && declinedRole == id) {
                    Text("No change. Check whether Android lists TimeLens for this role.", style = MaterialTheme.typography.bodySmall)
                    TextButton({ open(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS) }) { Text("Open default apps") }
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
        if (notification && !`in`.venusapp.timelens.platform.FamilyService.allowed(context)) {
            PermissionRow("Sharing notification", false, "Turn on the Family sharing channel") {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_CHANNEL_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                        .putExtra(Settings.EXTRA_CHANNEL_ID, `in`.venusapp.timelens.platform.FamilyService.CHANNEL))
                }.onFailure { appInfo() }
            }
        }
        val precise = context.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
        Text("Start sharing separately in Family. TimeJudge can keep 500 days of locations.", style = MaterialTheme.typography.bodySmall)
        PermissionRow("Precise location", precise, "For live location while sharing") {
            if (precise) appInfo() else location.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION))
        }
        val background = `in`.venusapp.timelens.platform.FamilyService.background(context)
        PermissionRow("Background location", background,
            if (precise) "Allow all the time to resume sharing after reboot" else "Allow precise location first", "Manage") {
            if (precise && !background && Build.VERSION.SDK_INT == 29) permission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
            else appInfo()
        }
        TextButton(onClick = appInfo) { Text("Review location in App info") }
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
    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    if (accessConsent) LensDialog(DialogMark.Access,
        onDismissRequest = { accessConsent = false },
        title = { Text("Enable Accessibility service?") },
        text = { Text("TimeLens uses Accessibility to detect app switches and enforce blocking rules. Website tracking requires a separate opt-in in Block → Settings. Android may require Allow restricted settings in App info.") },
        confirmButton = { TextButton({
            accessConsent = false
            open(Settings.ACTION_ACCESSIBILITY_SETTINGS)
        }) { Text("Open Android settings") } },
        dismissButton = { TextButton({ accessConsent = false }) { Text("Cancel") } }
    )
}
