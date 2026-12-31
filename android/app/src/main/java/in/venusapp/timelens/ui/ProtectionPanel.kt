package `in`.venusapp.timelens.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import `in`.venusapp.timelens.platform.*
import kotlinx.coroutines.*

@Composable
internal fun ProtectionPanel(model: AppModel, guard: (() -> Unit) -> Unit, permissions: () -> Unit) {
    val context = LocalContext.current
    val controller = remember { RemovalProtection(context.applicationContext) }
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<RemovalStatus?>(null) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf<String?>(null) }
    var confirm by remember { mutableStateOf(false) }
    var release by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { revision++ }
    LaunchedEffect(revision) {
        status = withContext(Dispatchers.IO) { runCatching { controller.status() }.getOrNull() }
    }
    val activation =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            revision++
        }
    fun update(action: () -> Unit) {
        scope.launch {
            busy = true
            error = null
            try {
                status =
                    withContext(Dispatchers.IO) {
                        action()
                        controller.status()
                    }
            } catch (_: Exception) {
                error =
                    "Android could not apply this change. Open its administration settings to review protection."
            } finally {
                busy = false
            }
        }
    }
    @Composable
    fun Status(label: String, on: Boolean, yes: String, no: String) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Icon(if (on) Icons.Outlined.CheckCircle else Icons.Outlined.Info, null,
                Modifier.size(19.dp), tint = if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
            Text(if(on) yes else no, style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    var usage by remember { mutableStateOf(false) }
    LaunchedEffect(revision) {
        usage = withContext(Dispatchers.IO) {
            `in`.venusapp.timelens.data.UsageRepository(context.applicationContext, model.preferences).use { it.hasAccess() }
        }
    }
    SettingsGroup("Protection status") {
        Status("Blocking", model.preferences.blocksEnabled, "On", "Off")
        Status("Accessibility", AppBlockService.connected, "Connected", "Off")
        Status("Usage access", usage, "Allowed", "Off")
        if (!usage || !AppBlockService.connected)
            FilledTonalButton(permissions, Modifier.fillMaxWidth()) { Text("Review permissions") }
    }
    val policy = status
    if (policy != null && !busy) OwnerPanel(model.preferences, policy) { revision++ }
    SettingsGroup(if (policy?.managed == true) "Device policies" else "Removal protection") {
        if (policy == null)
            Text("Checking Android protection…", style = MaterialTheme.typography.bodySmall)
        else if (policy.managed) {
            if (policy.deviceOwner) {
                SettingSwitch("Allow new app installs", "Android policy for this managed user",
                    !policy.installsBlocked) { allow ->
                    if (!allow && model.preferences.pinHash.isEmpty()) error = "Set a blocking PIN first."
                    else guard { if (!busy) update { controller.restrictInstalls(!allow) } }
                }
            }
            if (policy.deviceOwner && android.os.Build.VERSION.SDK_INT >= 30) {
                SettingSwitch("Protect clock and time zone",
                    "Prevent manual clock changes.",
                    policy.clockProtected) { enabled ->
                    guard { if (!busy) update { controller.protectClock(enabled) } }
                }
            }
            Text(if (policy.deviceOwner) "Fully managed device" else "Managed profile only", style = MaterialTheme.typography.titleMedium)
            Text(
                "TimeLens is an authorized device or profile owner. Android can enforce uninstall blocking in this managed scope. Your administrator also controls removal.",
                style = MaterialTheme.typography.bodySmall,
            )
            SettingSwitch(
                "Prevent uninstall",
                "Enforced by Android device policy",
                policy.uninstallBlocked,
            ) { enabled ->
                guard {
                    if (enabled) confirm = true else update { controller.setManagedBlock(false) }
                }
            }
            if (policy.uninstallBlocked)
                OutlinedButton(
                    enabled = !busy,
                    onClick = { guard { update { controller.setManagedBlock(false) } } },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Release uninstall policy")
                }
            Text(
                "Turning this policy off does not remove device or profile ownership. The provisioning administrator may still need to release the device before uninstalling.",
                style = MaterialTheme.typography.bodySmall,
            )
        } else {
            Status("Device admin", policy.administrator, "On", "Off")
            Text("Adds a confirmation before uninstalling. You can turn it off in Android settings.",
                style = MaterialTheme.typography.bodySmall)
            if (policy.administrator)
                OutlinedButton(
                    enabled = !busy,
                    onClick = { guard { update { controller.removePersonalAdministrator() } } },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Turn off device admin")
                }
            else
                OutlinedButton(
                    enabled = !busy,
                    onClick = {
                        guard {
                            runCatching { activation.launch(controller.activationIntent()) }
                                .onFailure {
                                    error =
                                        "This Android version does not expose the administration flow."
                                }
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Outlined.Security, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Enable device admin")
                }
        }
        if (policy != null && !policy.managed)
            Text("Install and uninstall restrictions need a managed device.", style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        TextButton(onClick = { runCatching { context.startActivity(Intent(Settings.ACTION_SECURITY_SETTINGS)) } }) {
            Text("Android security settings")
        }
    }
    OutlinedButton(onClick = { guard { release = true } }, enabled = !busy,
        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
        modifier = Modifier.fillMaxWidth()) { Text("Stop limits and release policies") }
    if (release) LensDialog(DialogMark.Shield, onDismissRequest = { release = false },
        title = { Text("Stop all TimeLens limits?") },
        text = { Text("Stops focus, app, web, media and call limits. Releases TimeLens install, clock and uninstall restrictions. Keeps your PIN, saved rules, analytics, backups and Android enrollment.") },
        confirmButton = { TextButton(onClick = {
            release = false
            model.edit {
                it.preferences.apply {
                    blocksEnabled = false
                    focusEnd = 0
                    focusPausedMs = 0
                    blockPauseUntil = 0
                }
                val calls = `in`.venusapp.timelens.data.CallSettings(context)
                calls.save(false, calls.policy)
                context.stopService(android.content.Intent(context, `in`.venusapp.timelens.platform.DashboardService::class.java))
                `in`.venusapp.timelens.platform.ManagedApps.select(context, emptySet())
            }
            update {
                val current = controller.status()
                if (current.installsBlocked) controller.restrictInstalls(false)
                if (current.uninstallBlocked) controller.setManagedBlock(false)
                if (current.clockProtected && android.os.Build.VERSION.SDK_INT >= 30) controller.protectClock(false)
            }
        }) { Text("Stop limits") } },
        dismissButton = { TextButton(onClick = { release = false }) { Text("Cancel") } })
    error?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
    if (confirm)
        LensDialog(DialogMark.Shield,
            onDismissRequest = { confirm = false },
            title = { Text("Block uninstall on this managed device?") },
            text = {
                Text(
                    "Android will reject uninstalling TimeLens in this managed scope. Release protection here or through your authorized administrator before removal. This action does not factory-reset or enroll the device."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        update { controller.setManagedBlock(true) }
                    }
                ) {
                    Text("Enable protection")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("Cancel") } },
        )
}
