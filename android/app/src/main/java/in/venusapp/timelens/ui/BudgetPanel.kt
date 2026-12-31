package `in`.venusapp.timelens.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.clickable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.*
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
                Text("Usage access powers the dashboard. Turn on Blocking and Accessibility to enforce limits.", color = MaterialTheme.colorScheme.error)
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
    val permitted = notifications.areNotificationsEnabled()
    var customAlert by remember { mutableStateOf(false) }
    var extra by remember {mutableStateOf("")}
    fun select(value:Int){
        val adding=value !in b.alertMinutes
        b=b.copy(alertMinutes=if(adding)b.alertMinutes+value else b.alertMinutes-value)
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
                    IconButton(close) { Icon(Icons.Outlined.Close, "Cancel") }
                    Text("Daily allowance", style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                    if (existing) IconButton({ deleting = true }) { Icon(Icons.Outlined.DeleteOutline, "Delete limit") }
                    Button(contentPadding = PaddingValues(horizontal = 16.dp), enabled = valid, onClick = {
                        save(b.copy(name = b.name.trim().ifEmpty { if (b.phone) "Whole phone" else "App group" },
                            minutes = minutes.toInt(), start = from!!, end = until!!, breakUntil = 0,
                            alertMinutes = b.alertMinutes.filter { it in 1 until minutes.toInt() }.toSet()))
                    }) { Text("Save") }
                }
                LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(vertical = 12.dp)) {
                    item {
                        AllowanceCard {
                            SettingSwitch("Enabled", "Includes earlier use today", b.enabled) { b = b.copy(enabled = it) }
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                listOf(true, false).forEach { phone ->
                                    Option(if (phone) "Whole phone" else "App group",
                                        if (phone) Icons.Outlined.PhoneAndroid else Icons.Outlined.Apps,
                                        b.phone == phone) {
                                        if (phone != b.phone) b = b.copy(phone = phone, packages = emptySet(),
                                            continueAfterPhone = !phone, countPlayback = !phone)
                                    }
                                }
                            }
                            OutlinedTextField(b.name, { b = b.copy(name = it.take(36)) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                                label = { Text("Name (optional)") }, singleLine = true)
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                for (n in listOf(30,60,120,180)) {
                                    Option(if (n == 30) "30m" else "${n/60}h", null, minutes == n.toString()) { minutes = n.toString() }
                                }
                            }
                            OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(4) }, Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
                                label = { Text("Daily minutes") }, singleLine = true, isError = minutes.toIntOrNull() !in 1..1440,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
                        }
                    }
                    if (!b.phone) item { AllowanceCard {
                        if (!b.phone) {
                            SettingSwitch("Background playback", "Count audio and video with the screen off", b.countPlayback) {
                                b = b.copy(countPlayback = it)
                            }
                            if (b.countPlayback && !access) {
                                Text("Allow Playback access in Permissions.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        if (!b.phone) SettingSwitch("Continue after phone limit","Use this group’s remaining minutes", b.continueAfterPhone) {
                            b=b.copy(continueAfterPhone=it)
                        }
                    } }
                    item { AllowanceCard {
                        Text("Schedule", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedTextField(start, { start = it.take(5) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp), singleLine = true,
                                label = { Text("From") }, isError = from == null)
                            OutlinedTextField(end, { end = it.take(5) }, Modifier.weight(1f), shape = RoundedCornerShape(14.dp), singleLine = true,
                                label = { Text("Until") }, isError = until == null || from != null && from >= until)
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                            (1..7).forEach { d ->
                                Surface(onClick = { b = b.copy(days = if (d in b.days) b.days - d else b.days + d) },
                                    modifier = Modifier.weight(1f).semantics { selected = d in b.days }, shape = RoundedCornerShape(10.dp),
                                    color = if (d in b.days) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceVariant) {
                                    Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                                        Text(java.time.DayOfWeek.of(d).name.lowercase().take(2).replaceFirstChar { it.uppercase() }, style = MaterialTheme.typography.labelSmall)
                                    }
                                }
                            }
                        }
                        if (b.days.isEmpty()) Text("Choose at least one day.")
                        if (from == null || until == null || from >= until) Text("Use HH:mm with an end after the start.", color = MaterialTheme.colorScheme.error)
                    } }
                    item { AllowanceCard {
                        Text("Protection", style = MaterialTheme.typography.titleMedium)
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Strength.entries.forEach { level ->
                                val icon = when (level) {
                                    Strength.Normal -> Icons.Outlined.Spa
                                    Strength.Medium -> Icons.Outlined.Shield
                                    Strength.Strict -> Icons.Outlined.Lock
                                }
                                Option(level.name, icon, b.strength == level) { b = b.copy(strength = level) }
                            }
                        }
                        Text(when (b.strength) {
                            Strength.Normal -> "Five-minute breaks allowed."
                            Strength.Medium -> if (hasPin) "Each five-minute break requires your PIN."
                                else "Set a blocking PIN in Settings first."
                            Strength.Strict -> "No breaks until the next window."
                        }, style = MaterialTheme.typography.bodySmall)
                    } }
                    item {
                        val cap=minutes.toIntOrNull() ?: 0
                        if(cap>1) AllowanceCard {
                            Text("Time warnings", style=MaterialTheme.typography.titleMedium)
                            val options=(setOf(60,30,15,5)+b.alertMinutes).filter{it in 1 until cap}.sortedDescending()
                            options.chunked(4).forEach { row ->
                                Row(horizontalArrangement=Arrangement.spacedBy(6.dp)){
                                    row.forEach { v ->
                                        FilterChip(v in b.alertMinutes,{select(v)},{Text(if(v%60==0)"${v/60}h" else "${v}m")})
                                    }
                                }
                            }
                            if (!customAlert) TextButton({ customAlert = true }) { Text("+ Custom warning") }
                            else Row(verticalAlignment=Alignment.CenterVertically){
                                OutlinedTextField(extra,{extra=it.filter(Char::isDigit).take(4)},Modifier.weight(1f),singleLine=true,
                                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),label={Text("Custom minutes left")})
                                TextButton({select(extra.toInt());extra="";customAlert=false},enabled=extra.toIntOrNull() in 1 until cap && extra.toIntOrNull() !in b.alertMinutes){Text("Add")}
                            }
                            if(b.alertMinutes.any { it in 1 until cap }){
                                SettingSwitch("Vibrate","With each notification",b.vibrate){b=b.copy(vibrate=it)}
                                if(!permitted) Text("After saving, turn on notifications in Settings → Permissions.", style = MaterialTheme.typography.bodySmall)
                            }
                        }
                    }
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text((if (b.phone) "Always allowed" else "Share this allowance") + " · ${b.packages.size}",
                            style = MaterialTheme.typography.titleMedium)
                        Text(if (b.phone) "Exceptions and essential apps stay available."
                            else "Choose apps that share this limit.", style = MaterialTheme.typography.bodySmall)
                        OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search apps") }, shape = RoundedCornerShape(14.dp))
                        }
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
    if (deleting) LensDialog(DialogMark.Delete, { deleting = false }, title = { Text("Delete this limit?") },
        confirmButton = { TextButton({ save(null) }) { Text("Delete") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Cancel") } })
}

@Composable
private fun AllowanceCard(content: @Composable ColumnScope.() -> Unit) {
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
    }
}

@Composable
private fun RowScope.Option(label: String, image: ImageVector?, active: Boolean, click: () -> Unit) {
    Surface(onClick = click, modifier = Modifier.weight(1f).semantics { selected = active },
        shape = RoundedCornerShape(12.dp),
        color = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh) {
        Row(Modifier.heightIn(min = 44.dp).padding(horizontal = 2.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally)) {
            if (image != null) Icon(image, null, Modifier.size(16.dp))
            Text(label, style = MaterialTheme.typography.labelMedium)
        }
    }
}
