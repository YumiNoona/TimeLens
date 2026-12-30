package `in`.venusapp.timelens.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import `in`.venusapp.timelens.data.*
import `in`.venusapp.timelens.domain.PinSecurity
import `in`.venusapp.timelens.platform.*
import kotlinx.coroutines.*

@Composable
internal fun SettingsScreen(
    model: AppModel,
    page: SettingsPage?,
    openPage: (SettingsPage) -> Unit,
    onAccess: () -> Unit,
    onExport: (Boolean, Int) -> Unit,
    onImport: () -> Unit,
    exportEnabled: Boolean,
) {
    val state by model.state.collectAsStateWithLifecycle()
    val prefs = model.preferences
    val context = LocalContext.current
    var budget by rememberSaveable { mutableStateOf(prefs.budget.toString()) }
    var deleteSites by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    var range by rememberSaveable { mutableIntStateOf(1) }
    var pinSetup by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    fun guard(action: () -> Unit) {
        if (prefs.pinHash.isEmpty()) action() else pending = action
    }
    fun open(action: String, data: Uri? = null) {
        runCatching { context.startActivity(Intent(action, data)) }
    }

    Column(verticalArrangement = Arrangement.spacedBy(if (page == null) 12.dp else 18.dp)) {
        when (page) {
            null -> { WidgetShelf(); SettingsMenu(openPage) }
            SettingsPage.Lock -> AppLockSettings()
            SettingsPage.Reports -> {
                CallReportSettings()
                DailyReportSettings(state.day?.hasAccess == true, onAccess)
            }
            SettingsPage.Family -> FamilySettings(model, openPage)
            SettingsPage.Access -> PermissionSettings(model, ::guard, openPage)
            SettingsPage.Online -> {
                DriveSettings(model)
                OnlineBackupSettings()
            }
            SettingsPage.Appearance -> {
                SettingsGroup("Display options") {
                    SettingSwitch(
                        "Grayscale icons",
                        "Use monochrome app icons",
                        prefs.grayIcons,
                        { value ->
                            model.edit(refreshActivity = false) { it.preferences.grayIcons = value }
                        },
                    )
                    SettingSwitch(
                        "Compact cards",
                        "Fit more on the screen",
                        prefs.compact,
                        { value -> model.edit(refreshActivity = false) { it.preferences.compact = value } },
                    )
                    SettingSwitch(
                        "24-hour clock",
                        "Use 00:00–23:59 in timelines",
                        prefs.use24Hour,
                        { value ->
                            model.edit(refreshActivity = false) { it.preferences.use24Hour = value }
                        },
                    )
                    SettingSwitch(
                        "Show seconds",
                        "Detailed durations in cards and app views",
                        prefs.showSeconds,
                        { value ->
                            model.edit(refreshActivity = false) { it.preferences.showSeconds = value }
                        },
                    )
                }
                SettingsGroup("Dashboard") { DashboardSettings(model) }
            }
            SettingsPage.Goals -> {
                SettingsGroup("Daily goals & categories") {
                    OutlinedTextField(
                        budget,
                        { budget = it.filter(Char::isDigit).take(4) },
                        label = { Text("Daily screen budget · 15–1440 minutes") },
                        keyboardOptions =
                            KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
                        keyboardActions = dismissKeyboardActions(),
                        isError = budget.toIntOrNull()?.let { it in 15..1440 } != true,
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(
                        enabled = budget.toIntOrNull()?.let { it in 15..1440 } == true,
                        onClick = { model.edit { it.preferences.budget = budget.toInt() } },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("Save daily budget")
                    }
                    Text("Productive categories", fontWeight = FontWeight.Medium)
                    Text(
                        "Selected categories count toward your focus score.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Preferences.categories.chunked(2).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            row.forEach { name ->
                                FilterChip(
                                    name in prefs.productiveCategories,
                                    onClick = {
                                        model.edit {
                                            it.preferences.productiveCategories =
                                                if (name in prefs.productiveCategories)
                                                    prefs.productiveCategories - name
                                                else prefs.productiveCategories + name
                                        }
                                    },
                                    label = { Text(name) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }
                    }
                }
            }
            SettingsPage.Privacy -> {
                SettingsGroup("Privacy & exclusions") {
                    Text(
                        if (prefs.websiteTracking) "Website tracking is on" else "Website tracking is off",
                        fontWeight = FontWeight.Medium,
                    )
                    Text(
                        "Manage website tracking in Block → Web.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    if (prefs.websiteTracking)
                        OutlinedButton(
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            onClick = { guard { model.edit { it.preferences.websiteTracking = false } } }
                        ) {
                            Text("Turn website tracking off")
                        }
                    OutlinedButton(
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error),
                        onClick = { guard { deleteSites = true } },
                    ) {
                        Text("Delete saved website history")
                    }
                    val paused = prefs.pauseTrackingUntil > System.currentTimeMillis()
                    Text(
                        if (paused) "Tracking is paused" else "Tracking is active",
                        fontWeight = FontWeight.Medium,
                    )
                    OutlinedButton(
                        onClick = {
                            guard {
                                model.edit {
                                    if (paused) it.preferences.resumeTracking()
                                    else it.preferences.pauseTracking(30)
                                    it.forceArchive()
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (paused) "Resume tracking" else "Pause tracking for 30 minutes")
                    }
                    Text(
                        "Paused time stays out of history.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    prefs.excluded.sorted().forEach { app ->
                        TextButton(onClick = { model.edit { it.preferences.restore(app) } }) {
                            Text("Restore: ${state.installed.firstOrNull {it.app==app}?.label ?: app}")
                        }
                    }
                }
            }
            SettingsPage.Protection -> {
                SettingsGroup("Blocking PIN") {
                    Button(
                        onClick = { guard { pinSetup = true } },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Icon(Icons.Outlined.Lock, null)
                        Spacer(Modifier.width(10.dp))
                        Text(if (prefs.pinHash.isEmpty()) "Set a blocking PIN" else "Change blocking PIN")
                    }
                    if (prefs.pinHash.isNotEmpty())
                        TextButton(onClick = { guard { model.edit { it.preferences.pinHash = "" } } }) {
                            Text("Remove PIN")
                        }
                    Text(
                        "Protects rule edits and pauses.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                SettingsGroup("Protection & removal") {
                    ProtectionPanel(model, ::guard)
                }
            }
            SettingsPage.Storage -> {
                HistoryBackupPanel(model)
                SettingsGroup("Tracking & storage") {
                    SettingSwitch("Keyboard & idle estimates", "Keyboard visibility and estimated idle time. No typing recorded.", prefs.activitySignals) { enabled ->
                        model.edit { it.preferences.activitySignals = enabled }
                    }
                    SettingSwitch("Tap history", "Saves app and tap time only.", prefs.tapHistory) { enabled ->
                        model.edit { it.preferences.tapHistory = enabled }
                    }
                    SettingSwitch(
                        "Background archival",
                        "About every 15 minutes",
                        prefs.backgroundArchive,
                        { value -> model.edit { it.preferences.backgroundArchive = value } },
                    )
                    Text(
                        if (prefs.lastArchive > 0) "Last saved: ${timeLabel(prefs.lastArchive)}"
                        else "No successful archive yet",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    OutlinedButton(onClick = { model.archiveNow() }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.Sync, null)
                        Spacer(Modifier.width(10.dp))
                        Text("Archive recent activity now")
                    }
                    Text("Keep activity for", style = MaterialTheme.typography.titleSmall)
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(7, 30, 90, 365, 501).forEach { value ->
                            FilterChip(
                                prefs.retention == value,
                                onClick = { model.edit { it.preferences.retention = value } },
                                label = { Text(if(value==501)"500 days + today" else "${value} days") },
                            )
                        }
                    }
                    Text(
                        "Exported files stay in your folder.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                SettingsGroup("Export app activity") {
                    Text(
                        "App activity through ${state.date} · Private file",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(
                        Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(1, 7, 30, 90).forEach { value ->
                            FilterChip(
                                range == value,
                                onClick = { range = value },
                                label = { Text(if (value == 1) "Selected day" else "${value} days") },
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        OutlinedButton(
                            enabled = exportEnabled,
                            onClick = { onExport(true, range) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save JSON")
                        }
                        OutlinedButton(
                            enabled = exportEnabled,
                            onClick = { onExport(false, range) },
                            modifier = Modifier.weight(1f),
                        ) {
                            Text("Save CSV")
                        }
                    }
                }
                SettingsGroup("Restore & delete") {
                    OutlinedButton(onClick = onImport, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Icon(Icons.Outlined.Restore, null)
                        Spacer(Modifier.width(10.dp))
                        Text("Restore Android JSON export")
                    }
                    OutlinedButton(onClick = { guard { delete = true } }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                        Text("Delete all saved phone activity", color = MaterialTheme.colorScheme.error)
                    }
                }
            }
        }
    }
    if (deleteSites) AlertDialog(
        onDismissRequest = { deleteSites = false },
        title = { Text("Delete website history?") },
        text = { Text("This clears recorded domains on this phone. Previously exported reports stay in your folder.") },
        confirmButton = {
            TextButton(onClick = {
                model.edit { SiteStore(context).use { it.clear() } }
                deleteSites = false
            }) { Text("Delete history") }
        },
        dismissButton = { TextButton(onClick = { deleteSites = false }) { Text("Cancel") } },
    )
    if (pending != null)
        PinChallenge(
            prefs,
            onVerified = {
                val action = pending
                pending = null
                action?.invoke()
            },
            onDismiss = { pending = null },
        )
    if (pinSetup) {
        var pin by remember { mutableStateOf("") }
        var confirmation by remember { mutableStateOf("") }
        var busy by remember { mutableStateOf(false) }
        val scope = rememberCoroutineScope()
        AlertDialog(
            onDismissRequest = { if (!busy) pinSetup = false },
            title = { Text("Set blocking PIN") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    OutlinedTextField(
                        pin,
                        { pin = it.filter { c -> c in '0'..'9' }.take(12) },
                        label = { Text("4–12 digit PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.NumberPassword,
                                imeAction = ImeAction.Next,
                            ),
                        singleLine = true,
                    )
                    OutlinedTextField(
                        confirmation,
                        { confirmation = it.filter { c -> c in '0'..'9' }.take(12) },
                        label = { Text("Confirm PIN") },
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.NumberPassword,
                                imeAction = ImeAction.Done,
                            ),
                        keyboardActions = dismissKeyboardActions(),
                        singleLine = true,
                    )
                    Text(
                        "Keep your PIN safe.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    enabled = !busy && pin.length >= 4 && pin == confirmation,
                    onClick = {
                        busy = true
                        scope.launch {
                            val hash = withContext(Dispatchers.Default) { PinSecurity.hash(pin) }
                            model.edit { it.preferences.pinHash = hash }
                            pinSetup = false
                        }
                    },
                ) {
                    Text(if (busy) "Saving…" else "Save PIN")
                }
            },
            dismissButton = {
                TextButton(enabled = !busy, onClick = { pinSetup = false }) { Text("Cancel") }
            },
        )
    }
    if (delete)
        AlertDialog(
            onDismissRequest = { delete = false },
            title = { Text("Delete saved phone activity?") },
            text = {
                Text(
                    "This deletes saved app and website activity and block logs, and moves the import boundary to now. Deleted history will not return on refresh. Rules, app preferences, Android system history and previously exported files remain."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        model.edit { it.clear() }
                        delete = false
                    }
                ) {
                    Text("Delete activity")
                }
            },
            dismissButton = { TextButton(onClick = { delete = false }) { Text("Cancel") } },
        )
}

@Composable
internal fun PermissionRow(
    title: String,
    enabled: Boolean,
    description: String,
    onOpen: () -> Unit,
) {
    Row(
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            if (enabled) Icons.Outlined.CheckCircle else Icons.Outlined.Info,
            null,
            tint =
                if (enabled) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.Medium)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        FilledTonalButton(onClick = onOpen, contentPadding = PaddingValues(horizontal = 16.dp)) { Text(if (enabled) "Manage" else "Enable") }
    }
}

@Composable
internal fun SettingsGroup(titleText: String, content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(
            Modifier.fillMaxWidth().padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(titleText, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}
