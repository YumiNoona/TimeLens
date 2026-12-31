package `in`.venusapp.timelens.ui

import android.app.NotificationManager
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import `in`.venusapp.timelens.platform.*
import kotlinx.coroutines.delay

@Composable
internal fun LiveLimits(model: AppModel, state: UiState, safe: Set<String>, guard: (() -> Unit) -> Unit) {
    val context = LocalContext.current
    val service = Intent(context, DashboardService::class.java)
    val owner = remember(context) { ManagedApps.available(context) }
    val selected = ManagedApps.selected(context)
    var live by remember { mutableStateOf(DashboardService.running) }
    var failed by remember { mutableStateOf(ManagedApps.failed(context)) }
    var editing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf(false) }
    val usage = state.day?.hasAccess == true
    LaunchedEffect(Unit) {
        while (true) {
            live = DashboardService.running
            failed = ManagedApps.failed(context)
            delay(1000)
        }
    }
    val enforcing = AppBlockService.connected && model.preferences.blocksEnabled
    val detail = when {
        error -> "Could not start. Check Android background permissions."
        !usage -> "Allow Usage access in Settings to measure limits."
        failed && owner -> "Android could not apply every change. Check managed apps."
        live && owner && selected.isNotEmpty() -> "Android can pause ${selected.size} selected apps at their limits."
        enforcing -> "Accessibility enforces blocking. Live mode adds expiry alerts."
        else -> "Monitor only · Alerts can’t block apps on this phone."
    }
    Text(detail, style = MaterialTheme.typography.bodySmall)
    if (usage && !context.getSystemService(NotificationManager::class.java).areNotificationsEnabled())
        Text("Allow notifications in Settings to receive time warnings.", style = MaterialTheme.typography.bodySmall)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilledTonalButton(enabled = usage || live, onClick = {
            error = false
            if (live) context.stopService(service)
            else runCatching { context.startForegroundService(service) }.onFailure { error = true }
        }) { Text(if (live) "Stop live" else "Start live") }
        if (owner) OutlinedButton({ guard { editing = true } }) { Text("Managed apps") }
    }
    if (editing) {
        var chosen by remember { mutableStateOf(selected) }
        var search by remember { mutableStateOf("") }
        val sms = remember { android.provider.Telephony.Sms.getDefaultSmsPackage(context) }
        val apps = state.installed.filter {
            it.app !in safe && it.app != sms && it.app != "com.veilafk.timelens.parent" &&
                it.label.contains(search, true)
        }
        AlertDialog(
            onDismissRequest = { editing = false },
            title = { Text("Managed apps") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("While live, Android pauses selected apps and hides their notifications when a phone or group limit runs out. Stop live to release them.")
                    Text("Leave banking, medical and emergency apps unchecked.", style = MaterialTheme.typography.bodySmall)
                    OutlinedTextField(search, { search = it }, singleLine = true, label = { Text("Search") })
                    LazyColumn(Modifier.heightIn(max = 260.dp)) {
                        items(apps, key = { it.app }) { item ->
                            val checked = item.app in chosen
                            Row(Modifier.fillMaxWidth().clickable {
                                chosen = if (checked) chosen - item.app else chosen + item.app
                            }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                                Text(item.label, Modifier.weight(1f))
                                Checkbox(checked, null)
                            }
                        }
                    }
                    TextButton({ chosen = emptySet() }) { Text("Clear selection") }
                }
            },
            confirmButton = { Button({
                val appsToManage = chosen
                model.edit { ManagedApps.select(context.applicationContext, appsToManage) }
                editing = false
            }) { Text("Save (${chosen.size})") } },
            dismissButton = { TextButton({ editing = false }) { Text("Cancel") } },
        )
    }
}
