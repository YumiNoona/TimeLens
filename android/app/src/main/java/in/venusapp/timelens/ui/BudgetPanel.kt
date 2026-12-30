package `in`.venusapp.timelens.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import `in`.venusapp.timelens.data.*
import `in`.venusapp.timelens.domain.*
import java.time.LocalDate
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.time.ZonedDateTime

private fun clockMinute(value: Int) = "%02d:%02d".format(java.util.Locale.ROOT, value / 60, value % 60)
private fun parseMinute(value: String): Int? {
    if (value == "24:00") return 1440
    return runCatching { java.time.LocalTime.parse(value).toSecondOfDay() / 60 }.getOrNull()
}

@Composable
internal fun BudgetPanel(model: AppModel, state: UiState, safe: Set<String>, guard: (() -> Unit) -> Unit) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var familyRevision by remember { mutableIntStateOf(0) }
    DisposableEffect(context) {
        val store = context.getSharedPreferences("family", 0)
        val listener = android.content.SharedPreferences.OnSharedPreferenceChangeListener { _, name ->
            if (name == null || name == "last" || name == "telegramRevision") {
                familyRevision++
                model.refresh(force = true)
            }
        }
        store.registerOnSharedPreferenceChangeListener(listener)
        onDispose { store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val budgets = remember(state.revision, familyRevision) { model.preferences.budgets }
    val effective = remember(state.revision, familyRevision, LocalDate.now()) { model.preferences.effectiveBudgets.associateBy { it.id } }
    var editing by remember { mutableStateOf<SharedBudget?>(null) }
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Shared time limits", style = MaterialTheme.typography.titleMedium)
            Text("Phone time counts every unlocked minute except allowed apps.",
                style = MaterialTheme.typography.bodySmall)
            if (budgets.isNotEmpty() && (!model.preferences.blocksEnabled || state.day?.hasAccess != true ||
                    !`in`.venusapp.timelens.platform.AppBlockService.connected))
                Text("Enable Blocking, Accessibility and Usage access for limits to work.", color = MaterialTheme.colorScheme.error)
            budgets.forEach { original ->
                val b = effective[original.id] ?: original
                val used = state.budgetUsage[b.id]
                HorizontalDivider()
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(b.name, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                    TextButton(onClick = { guard { editing = original } }) { Text("Edit") }
                }
                val scope = if (b.phone) "Phone · ${b.packages.size} exceptions" else "${b.packages.size} apps"
                Text("$scope · ${b.strength} · ${b.minutes} min", style = MaterialTheme.typography.bodySmall)
                if (b.minutes > original.minutes) Text("+${b.minutes - original.minutes} min today · Parent approval")
                if (!b.phone && b.countPlayback) {
                    val c = androidx.compose.ui.platform.LocalContext.current
                    val manager = c.getSystemService(android.app.NotificationManager::class.java)
                    val component = android.content.ComponentName(c, `in`.venusapp.timelens.platform.PlaybackService::class.java)
                    Text(if (manager.isNotificationListenerAccessGranted(component)) "Includes background playback"
                        else "Playback access needed · Edit to enable", style = MaterialTheme.typography.bodySmall)
                }
                if(!b.phone && b.continueAfterPhone)
                    Text("Available after phone time runs out",style=MaterialTheme.typography.bodySmall)
                if(b.alertMinutes.isNotEmpty())
                    Text("Alerts · "+b.alertMinutes.sortedDescending().joinToString(", ")+" min left",style=MaterialTheme.typography.bodySmall)
                LinearProgressIndicator(progress = { ((used ?: 0) / (b.minutes * 60000f)).coerceIn(0f,1f) },
                    modifier = Modifier.fillMaxWidth())
                Text(when {
                    !b.enabled && original.enabled -> "Paused by parent until midnight"
                    !b.enabled -> "Disabled"
                    b.window(ZonedDateTime.now()) == null -> "Outside scheduled hours"
                    used == null -> "Usage unavailable"
                    else -> usage((b.minutes * 60000L - used).coerceAtLeast(0)) + " left until " + clockMinute(b.end)
                }, style = MaterialTheme.typography.bodySmall)
            }
            if (budgets.any { it.phone }) {
                val context = androidx.compose.ui.platform.LocalContext.current
                val store = context.getSharedPreferences("timelens", 0)
                var edge by remember { mutableStateOf(store.getBoolean("edge", true)) }
                SettingSwitch("Time remaining", "Show a side tab", edge) { value ->
                    edge = value
                    store.edit().putBoolean("edge", value).apply()
                    `in`.venusapp.timelens.platform.AppBlockService.changed(context)
                }
            }
            FilledTonalButton(onClick = { guard { editing = SharedBudget() } }, Modifier.fillMaxWidth()) {
                Text("Add shared limit")
            }
        }
    }
    editing?.let { original ->
        BudgetEditor(original, state.installed.filter { it.app !in safe }, budgets.contains(original),
            model.preferences.pinHash.isNotEmpty(), { editing = null }) { updated ->
            model.edit { repo ->
                val rules = repo.preferences.budgets.filterNot { it.id == original.id }
                repo.preferences.budgets = if (updated == null) rules else rules + updated
            }
            editing = null
        }
    }
}

@Composable
private fun BudgetEditor(original: SharedBudget, installed: List<InstalledApp>, existing: Boolean,
    hasPin: Boolean, close: () -> Unit, save: (SharedBudget?) -> Unit) {
    var b by remember { mutableStateOf(original) }
    val context=androidx.compose.ui.platform.LocalContext.current
    val notifications=context.getSystemService(android.app.NotificationManager::class.java)
    val listener = android.content.ComponentName(context, `in`.venusapp.timelens.platform.PlaybackService::class.java)
    var access by remember { mutableStateOf(notifications.isNotificationListenerAccessGranted(listener)) }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        access = notifications.isNotificationListenerAccessGranted(listener)
        onPauseOrDispose {}
    }
    var permitted by remember {mutableStateOf(notifications.areNotificationsEnabled())}
    val request=androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.RequestPermission()){permitted=it}
    fun ask(){
        if(!notifications.areNotificationsEnabled() && android.os.Build.VERSION.SDK_INT>=33)
            request.launch(android.Manifest.permission.POST_NOTIFICATIONS)
    }
    var extra by remember {mutableStateOf("")}
    fun select(value:Int){
        val adding=value !in b.alertMinutes
        b=b.copy(alertMinutes=if(adding)b.alertMinutes+value else b.alertMinutes-value)
        if(adding)ask()
    }
    var minutes by remember { mutableStateOf(b.minutes.toString()) }
    var start by remember { mutableStateOf(clockMinute(b.start)) }
    var end by remember { mutableStateOf(clockMinute(b.end)) }
    var query by remember { mutableStateOf("") }
    var deleting by remember { mutableStateOf(false) }
    val from = parseMinute(start)
    val until = parseMinute(end)
    val valid = from != null && until != null && from < until && b.days.isNotEmpty() &&
        minutes.toIntOrNull() in 1..1440 && (b.phone || b.packages.isNotEmpty()) &&
        (b.strength != Strength.Medium || hasPin)
    Dialog(close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.safeDrawingPadding().imePadding().padding(horizontal = 20.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = close) { Text("Cancel") }
                    Spacer(Modifier.weight(1f))
                    if (existing) TextButton(onClick = { deleting = true }) { Text("Delete") }
                    Button(enabled = valid, onClick = {
                        save(b.copy(name = b.name.trim().ifEmpty { if (b.phone) "Whole phone" else "App group" },
                            minutes = minutes.toInt(), start = from!!, end = until!!, breakUntil = 0,
                            alertMinutes = b.alertMinutes.filter { it in 1 until minutes.toInt() }.toSet()))
                    }) { Text("Save") }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                    item {
                        Text("Daily allowance", style = MaterialTheme.typography.headlineSmall)
                        SettingSwitch("Enabled", "Counts earlier use today", b.enabled) { b = b.copy(enabled = it) }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(true, false).forEach { phone ->
                                FilterChip(b.phone == phone, { if (phone != b.phone) b = b.copy(phone = phone, packages = emptySet(), continueAfterPhone = !phone, countPlayback = !phone) },
                                    { Text(if (phone) "Whole phone" else "App group") })
                            }
                        }
                    }
                    item {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(b.name, { b = b.copy(name = it.take(36)) }, Modifier.weight(2f),
                                label = { Text("Name (optional)") }, singleLine = true)
                            OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(4) }, Modifier.weight(1f),
                                label = { Text("Minutes") }, singleLine = true, isError = minutes.toIntOrNull() !in 1..1440,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                    }
                    item {
                        if (!b.phone) {
                            SettingSwitch("Background playback", "Count audio and video with the screen off", b.countPlayback) {
                                b = b.copy(countPlayback = it)
                            }
                            if (b.countPlayback && !access) {
                                Text("Allow notification access to time and pause media. TimeLens ignores messages.",
                                    style = MaterialTheme.typography.bodySmall)
                                OutlinedButton({
                                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                                }) { Text("Allow playback access") }
                            }
                        }
                        if (!b.phone) SettingSwitch("Continue after phone limit","Use this group’s remaining minutes", b.continueAfterPhone) {
                            b=b.copy(continueAfterPhone=it)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(start, { start = it.take(5) }, Modifier.weight(1f), singleLine = true,
                                label = { Text("From · HH:mm") }, isError = from == null)
                            OutlinedTextField(end, { end = it.take(5) }, Modifier.weight(1f), singleLine = true,
                                label = { Text("Until · HH:mm") }, isError = until == null || from != null && from >= until)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            (1..7).forEach { d ->
                                Surface(onClick = { b = b.copy(days = if (d in b.days) b.days - d else b.days + d) },
                                    modifier = Modifier.weight(1f).padding(vertical = 8.dp), shape = MaterialTheme.shapes.small,
                                    color = if (d in b.days) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant) {
                                    Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                                        Text(java.time.DayOfWeek.of(d).name.take(2), style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        if (b.days.isEmpty()) Text("Choose at least one day.")
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Strength.entries.forEach { level ->
                                FilterChip(b.strength == level, { b = b.copy(strength = level) }, { Text(level.name) })
                            }
                        }
                        Text(when (b.strength) {
                            Strength.Normal -> "Five-minute breaks allowed. Your blocking PIN applies if set."
                            Strength.Medium -> if (hasPin) "Each five-minute break requires your PIN."
                                else "Set a blocking PIN in Settings first."
                            Strength.Strict -> "No breaks. Protect edits with a blocking PIN in Settings."
                        }, style = MaterialTheme.typography.bodySmall)
                    }
                    item {
                        val cap=minutes.toIntOrNull() ?: 0
                        if(cap>1){
                            Text("Warn me with time left", style=MaterialTheme.typography.titleMedium)
                            val options=(setOf(60,30,15,5)+b.alertMinutes).filter{it in 1 until cap}.sortedDescending()
                            options.chunked(4).forEach { row ->
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                    row.forEach { v ->
                                        FilterChip(v in b.alertMinutes,{select(v)},{Text(if(v%60==0)"${v/60}h" else "${v}m")})
                                    }
                                }
                            }
                            Row(verticalAlignment=Alignment.CenterVertically){
                                OutlinedTextField(extra,{extra=it.filter(Char::isDigit).take(4)},Modifier.weight(1f),singleLine=true,
                                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),label={Text("Custom minutes left")})
                                TextButton({select(extra.toInt());extra=""},enabled=extra.toIntOrNull() in 1 until cap && extra.toIntOrNull() !in b.alertMinutes){Text("Add")}
                            }
                            if(b.alertMinutes.any { it in 1 until cap }){
                                SettingSwitch("Vibrate","With each notification",b.vibrate){b=b.copy(vibrate=it)}
                                if(!permitted)TextButton({
                                    context.startActivity(android.content.Intent(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                                        .putExtra(android.provider.Settings.EXTRA_APP_PACKAGE,context.packageName))
                                }){Text("Enable notifications in Settings")}
                            }
                        }
                    }
                    item {
                        Text((if (b.phone) "Always allowed" else "Share this allowance") + " · ${b.packages.size}",
                            style = MaterialTheme.typography.titleMedium)
                        Text(if (b.phone) "Exceptions and essential apps stay available."
                            else "Choose at least one app. All selected apps stop together.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search apps") })
                    }
                    items(installed.filter { it.label.contains(query, true) || it.app.contains(query, true) }, key = { it.app }) { app ->
                        val checked = app.app in b.packages
                        Row(Modifier.fillMaxWidth().clickable {
                            b = b.copy(packages = if (checked) b.packages - app.app else b.packages + app.app)
                        }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            AppIcon(app.app, app.label)
                            Text(app.label, Modifier.weight(1f))
                            Checkbox(checked, null)
                        }
                    }
                }
            }
        }
    }
    if (deleting) AlertDialog({ deleting = false }, title = { Text("Delete this limit?") },
        confirmButton = { TextButton({ save(null) }) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } })
}
