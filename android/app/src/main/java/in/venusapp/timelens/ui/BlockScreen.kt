package `in`.venusapp.timelens.ui

import androidx.core.content.edit

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.PlaylistAdd
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import `in`.venusapp.timelens.domain.BlockRule
import `in`.venusapp.timelens.domain.WebAddress
import `in`.venusapp.timelens.platform.AppBlockService
import `in`.venusapp.timelens.platform.AppSafety

@Composable
internal fun BlockScreen(permissions: () -> Unit, model: AppModel, modifier: Modifier = Modifier) {
    val state by model.state.collectAsStateWithLifecycle()
    val prefs = model.preferences
    val context = LocalContext.current
    var section by rememberSaveable { mutableIntStateOf(0) }
    var chooser by rememberSaveable { mutableStateOf(false) }
    var bulk by rememberSaveable { mutableStateOf(false) }
    var editor by remember { mutableStateOf<BlockRule?>(null) }
    var pending by remember { mutableStateOf<(() -> Unit)?>(null) }
    var disclosure by rememberSaveable { mutableStateOf(false) }
    var websites by rememberSaveable { mutableStateOf(false) }
    var banner by rememberSaveable { mutableStateOf(false) }
    val store = context.getSharedPreferences("timelens", 0)
    var extras by remember { mutableStateOf(store.getStringSet(AppSafety.PAYMENT_EXTRAS, emptySet()).orEmpty()) }
    var choosePayment by remember { mutableStateOf(false) }
    val safe = remember(context, extras) { AppSafety.protectedPackages(context) }
    fun guard(action: () -> Unit) {
        if (prefs.pinHash.isEmpty()) action() else pending = action
    }
    fun openAccess() {
        runCatching { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
    }
    if (choosePayment) {
        val defaults = `in`.venusapp.timelens.domain.PaymentApps.defaults
        var chosen by remember { mutableStateOf(extras) }
        var search by remember { mutableStateOf("") }
        val apps = remember(state.installed, search, extras) {
            state.installed.filter { it.app != context.packageName &&
                (it.label.contains(search, true) || it.app.contains(search, true)) }
                .sortedByDescending { it.app in defaults || it.app in extras }
        }
        AlertDialog(
            onDismissRequest = { choosePayment = false },
            title = { Text("Protected apps") },
            text = {
                Column {
                    OutlinedTextField(search, { search = it }, singleLine = true, label = { Text("Search apps") })
                    LazyColumn(Modifier.heightIn(max = 320.dp)) {
                        itemsIndexed(apps) { _, item ->
                            val builtIn = item.app in defaults
                            val checked = builtIn || item.app in chosen
                            Row(Modifier.fillMaxWidth().clickable(enabled = !builtIn) {
                                chosen = if (checked) chosen - item.app else chosen + item.app
                            }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(item.label)
                                    if (builtIn) Text("Automatic", style = MaterialTheme.typography.labelSmall)
                                }
                                Checkbox(checked, null, enabled = !builtIn)
                            }
                        }
                        if (apps.isEmpty()) item { Text("No matching apps") }
                    }
                }
            },
            dismissButton = { TextButton({ choosePayment = false }) { Text("Cancel") } },
            confirmButton = { Button({
                store.edit { putStringSet(AppSafety.PAYMENT_EXTRAS, chosen) }
                extras = chosen
                choosePayment = false
                AppBlockService.changed(context)
            }) { Text("Save") } },
        )
    }
    val allRules = remember(state.revision) { prefs.blockRules }
    LazyColumn(
        modifier,
        contentPadding = PaddingValues(if (LocalDisplay.current.compact) 14.dp else 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        item(key = "block-header") {
            BlockSectionSelector(section) { section = it }
        }
        if (section == 3) item(key = "settings") {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(20.dp)) {
                        SettingSwitch(
                            "Blocking",
                            if (AppBlockService.connected) "Accessibility service connected"
                            else "Enable the Android service to enforce rules",
                            prefs.blocksEnabled,
                        ) { value ->
                            guard {
                                if (value && !AppBlockService.connected) disclosure = true
                                else model.edit { it.preferences.blocksEnabled = value }
                            }
                        }
                        if (!AppBlockService.connected)
                            TextButton(onClick = { disclosure = true }) {
                                Icon(Icons.Outlined.VerifiedUser, null)
                                Spacer(Modifier.width(8.dp))
                                Text("Set up blocking")
                            }
                    }
                }
                SettingsGroup("Websites") {
                    SettingSwitch("Website tracking", "Save domains from visible browser address bars", prefs.websiteTracking) { enabled ->
                        if (enabled) websites = true
                        else guard { model.edit { it.preferences.websiteTracking = false } }
                    }
                    Text(`in`.venusapp.timelens.domain.BrowserCatalog.description,
                        style = MaterialTheme.typography.bodySmall)
                }
                SettingsGroup("Banking & payments") {
                    Text("Protected apps skip blocking, timer overlays and tap tracking. Phone time still counts.",
                        style = MaterialTheme.typography.bodySmall)
                    OutlinedButton({ guard { choosePayment = true } }, Modifier.fillMaxWidth()) {
                        Text("Manage protected apps")
                    }
                    Text("If your bank rejects accessibility, switch off TimeLens in Android. Blocking pauses until you turn it back on.",
                        style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = ::openAccess) { Text("Android accessibility settings") }
                }
                SettingsGroup("Display") {
                    var edge by remember { mutableStateOf(store.getBoolean("floatingTimer", false)) }
                    SettingSwitch("Floating timer", "Optional · Requires Accessibility. Use the Daily dashboard widget without it.", edge) { value ->
                        edge = value
                        store.edit { putBoolean("floatingTimer", value) }
                        AppBlockService.changed(context)
                    }
                    OutlinedButton({ banner = true }, Modifier.fillMaxWidth()) { Text("Customize blocking banner") }
                }
            }
        }
        if (section == 0) item(key = "shared-budgets") {
            BudgetPanel(model, state, safe, ::guard)
        }
        if (section == 0) item(key = "calls") { CallPanel(::guard, permissions) }
        if (section < 2) {
            if (section == 1 && !prefs.websiteTracking)
                item { TextButton({ section = 3 }) { Text("Turn on website tracking in Block settings") } }
            item(key = "rule-actions") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (section == 0) "App rules" else "Website rules",
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    IconButton(
                        onClick = {
                            guard {
                                if (section == 0) chooser = true
                                else editor = BlockRule("web:", "comfort")
                            }
                        }
                    ) {
                        Icon(
                            Icons.Outlined.Add,
                            if (section == 0) "Add app rule" else "Add website rule",
                        )
                    }
                    if (section == 0)
                        IconButton(onClick = { guard { bulk = true } }) {
                            Icon(Icons.AutoMirrored.Outlined.PlaylistAdd, "Create multiple app rules")
                        }
                }
            }
            val rules = allRules.filter { it.app.startsWith("web:") == (section == 1) }
            if (rules.isEmpty())
                item(key = "rules-empty") {
                    InfoCard(
                        "No rules yet",
                        if (section == 0) "Tap + to choose an app."
                        else "Tap + to add a domain, such as example.com.",
                    )
                }
            rules.forEach { rule ->
                item(key = "rule:" + rule.app, contentType = "rule") {
                    val web = rule.app.startsWith("web:")
                    val label =
                        if (web) rule.app.removePrefix("web:")
                        else state.installed.firstOrNull { it.app == rule.app }?.label ?: rule.app
                    OutlinedCard(
                        onClick = { guard { editor = rule } },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            Modifier.padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                if (web) Icon(Icons.Outlined.Language, null, Modifier.size(40.dp))
                                else AppIcon(rule.app, label)
                                Column(Modifier.weight(1f)) {
                                    Text(label, fontWeight = FontWeight.SemiBold)
                                    Text(
                                        when (rule.mode) {
                                            "comfort" -> "Comfort · ${rule.allowanceMinutes}m / 24h"
                                            "strict" -> "Strict · no access"
                                            else -> "Previous rule · tap to choose a mode"
                                        },
                                        style = MaterialTheme.typography.bodySmall,
                                    )
                                }
                                Switch(
                                    checked = rule.enabled,
                                    onCheckedChange = { enabled ->
                                        guard {
                                            model.edit {
                                                it.preferences.updateRule(
                                                    rule.copy(enabled = enabled)
                                                )
                                            }
                                        }
                                    },
                                    modifier =
                                        Modifier.semantics {
                                            contentDescription = "Rule for $label"
                                        },
                                )
                            }
                            if (rule.mode == "comfort") {
                                val used = state.allowances[rule.app]
                                val limit = rule.allowanceMinutes * 60_000L
                                Text(
                                    if (web && !prefs.websiteTracking) "Website tracking is off"
                                    else if (used == null)
                                        "Usage access is needed to measure this allowance"
                                    else
                                        "${duration(used)} used · ${duration((limit-used).coerceAtLeast(0))} remaining",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                if (used != null)
                                    LinearProgressIndicator(
                                        progress = { (used.toFloat() / limit).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                            }
                        }
                    }
                }
            }
        } else if (section == 2) {
            item(key = "block-counts") {
                Row(
                    Modifier.height(IntrinsicSize.Min),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Metric(
                        "Today",
                        state.blocksToday.toString(),
                        "Blocked openings",
                        Modifier.weight(1f),
                    )
                    Metric(
                        "7 days",
                        state.blocksWeek.toString(),
                        "Blocked openings",
                        Modifier.weight(1f),
                    )
                }
            }
            if (state.blocks.isEmpty())
                item(key = "blocks-empty") {
                    InfoCard(
                        "Nothing blocked yet",
                        "Attempts appear here when a rule covers an app or website.",
                    )
                }
            itemsIndexed(state.blocks, contentType = { _, _ -> "block-event" }) { _, event ->
                OutlinedCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (event.app.startsWith("web:")) Icon(Icons.Outlined.Language, null)
                        else AppIcon(event.app, event.app, Modifier.size(34.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                if (event.app.startsWith("web:")) event.app.removePrefix("web:")
                                else
                                    state.installed.firstOrNull { it.app == event.app }?.label
                                        ?: event.app,
                                fontWeight = FontWeight.Medium,
                            )
                            Text(event.reason, style = MaterialTheme.typography.bodySmall)
                            Text(
                                java.time.Instant.ofEpochMilli(event.at)
                                    .atZone(java.time.ZoneId.systemDefault())
                                    .toLocalDate()
                                    .toString() + " · " + timeLabel(event.at),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
    if (bulk)
        BulkRulesDialog(
            state,
            safe,
            prefs.favorites,
            onDismiss = { bulk = false },
            onSave = { rules ->
                model.edit { repo ->
                    val targets = rules.map { it.app }.toSet()
                    repo.preferences.blockRules =
                        repo.preferences.blockRules.filterNot { it.app in targets } + rules
                }
                bulk = false
            },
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
    if (disclosure)
        LensDialog(DialogMark.Shield,
            onDismissRequest = { disclosure = false },
            title = { Text("Enable app blocking?") },
            text = {
                Text(
                    "Accessibility detects app switches and covers blocked apps. Website, tap and keyboard tracking require separate consent."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        model.edit { it.preferences.blocksEnabled = true }
                        disclosure = false
                        openAccess()
                    }
                ) {
                    Text("Open Android settings")
                }
            },
            dismissButton = { TextButton(onClick = { disclosure = false }) { Text("Cancel") } },
        )
    if (websites)
        LensDialog(DialogMark.Web,
            onDismissRequest = { websites = false },
            title = { Text("Track website visits?") },
            text = {
                Text(
                    "Accessibility saves visible browser domains and visit times, including exposed private tabs. Hidden addresses can be missed. Website history is included in enabled backups."
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        model.edit { it.preferences.websiteTracking = true }
                        websites = false
                    }
                ) {
                    Text("Enable on this phone")
                }
            },
            dismissButton = { TextButton(onClick = { websites = false }) { Text("Cancel") } },
        )
    if (chooser) {
        var search by rememberSaveable { mutableStateOf("") }
        val apps =
            state.installed.filter {
                it.app !in safe &&
                    (it.label.contains(search, true) || it.app.contains(search, true))
            }
        LensDialog(DialogMark.Apps,
            onDismissRequest = { chooser = false },
            title = { Text("Choose an app") },
            text = {
                Column {
                    SearchInput(
                        search,
                        { search = it },
                        label = "Search apps",
                    )
                    Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                        apps.take(80).forEach { app ->
                            Row(
                                Modifier.fillMaxWidth()
                                    .clickable {
                                        editor =
                                            prefs.blockRules.firstOrNull { it.app == app.app }
                                                ?: BlockRule(app.app, "comfort")
                                        chooser = false
                                    }
                                    .heightIn(min = 48.dp)
                                    .padding(vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                AppIcon(app.app, app.label, Modifier.size(36.dp))
                                Text(app.label)
                            }
                        }
                        if (apps.size > 80)
                            Text(
                                "Search to narrow the list",
                                style = MaterialTheme.typography.bodySmall,
                            )
                    }
                }
            },
            confirmButton = { TextButton(onClick = { chooser = false }) { Text("Close") } },
        )
    }
    editor?.let { rule ->
        BlockRuleEditor(
            rule,
            state.installed.firstOrNull { it.app == rule.app }?.label ?: rule.app,
            onDismiss = { editor = null },
            onSave = { updated ->
                model.edit {
                    it.preferences.blockRules =
                        it.preferences.blockRules.filterNot { old ->
                            old.app == rule.app || old.app == updated.app
                        } + updated
                }
                editor = null
            },
            onDelete = {
                model.edit {
                    it.preferences.blockRules =
                        it.preferences.blockRules.filterNot { old -> old.app == rule.app }
                }
                editor = null
            },
        )
    }
    if (banner) {
        var title by rememberSaveable { mutableStateOf(prefs.blockTitle) }
        var message by rememberSaveable { mutableStateOf(prefs.blockMessage) }
        LensDialog(DialogMark.Shield,
            onDismissRequest = { banner = false },
            title = {},
            text = {
                Column(
                    Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(title.ifBlank { "Title" }, style = MaterialTheme.typography.titleMedium,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(message.replace("{app}", "Instagram"), style = MaterialTheme.typography.bodySmall,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    OutlinedTextField(
                        title,
                        { title = it.take(100) },
                        label = { Text("Title") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    )
                    OutlinedTextField(
                        message,
                        { message = it.take(500) },
                        label = { Text("Message · {app} for name") },
                        modifier = Modifier.fillMaxWidth(),
                        minLines = 2,
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        guard {
                            model.edit {
                                it.preferences.blockTitle = title
                                it.preferences.blockMessage = message
                            }
                            banner = false
                        }
                    }
                ) {
                    Text("Save")
                }
            },
            dismissButton = { TextButton(onClick = { banner = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun BlockRuleEditor(
    rule: BlockRule,
    label: String,
    onDismiss: () -> Unit,
    onSave: (BlockRule) -> Unit,
    onDelete: () -> Unit,
) {
    val web = rule.app.startsWith("web:")
    var domain by rememberSaveable(rule.app) { mutableStateOf(rule.app.removePrefix("web:")) }
    var mode by
        rememberSaveable(rule.app) {
            mutableStateOf(
                if (rule.mode == "strict" || rule.mode == "always") "strict" else "comfort"
            )
        }
    var minutes by rememberSaveable(rule.app) { mutableStateOf(rule.allowanceMinutes.toString()) }
    val host = WebAddress.host(domain)
    val focusManager = LocalFocusManager.current
    val valid =
        (!web || host != null) &&
            (mode == "strict" || minutes.toIntOrNull()?.let { it in 1..1440 } == true)
    LensDialog(DialogMark.Rules,
        onDismissRequest = onDismiss,
        title = { Text(if (web) "Website rule" else label) },
        text = {
            Column(
                Modifier.heightIn(max = 450.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (web)
                    OutlinedTextField(
                        domain,
                        { domain = it },
                        singleLine = true,
                        label = { Text("Domain · example.com") },
                        modifier = Modifier.fillMaxWidth(),
                        isError = domain.isNotEmpty() && host == null,
                        supportingText = {
                            if (domain.isNotEmpty() && host == null)
                                Text("Enter a valid domain, such as example.com")
                        },
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                autoCorrectEnabled = false,
                                imeAction =
                                    if (mode == "comfort") ImeAction.Next else ImeAction.Done,
                            ),
                        keyboardActions = dismissKeyboardActions(),
                    )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        mode == "comfort",
                        onClick = { mode = "comfort" },
                        label = { Text("Comfort") },
                        leadingIcon = { Icon(Icons.Outlined.Spa, null, Modifier.size(18.dp)) },
                    )
                    FilterChip(
                        mode == "strict",
                        onClick = {
                            focusManager.clearFocus()
                            mode = "strict"
                        },
                        label = { Text("Strict") },
                        leadingIcon = { Icon(Icons.Outlined.Lock, null, Modifier.size(18.dp)) },
                    )
                }
                Text(
                    if (mode == "strict")
                        "Always blocked · No pauses"
                    else
                        "Resets as usage ages past 24 hours.",
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (mode == "comfort")
                    OutlinedTextField(
                        minutes,
                        { minutes = it.filter(Char::isDigit).take(4) },
                        label = { Text("Allowed minutes · 1–1440") },
                        keyboardOptions =
                            KeyboardOptions(
                                keyboardType = KeyboardType.Number,
                                imeAction = ImeAction.Done,
                            ),
                        keyboardActions = dismissKeyboardActions(),
                        isError = minutes.toIntOrNull()?.let { it in 1..1440 } != true,
                        supportingText = {
                            if (minutes.toIntOrNull()?.let { it in 1..1440 } != true)
                                Text("Choose 1 to 1440 minutes")
                        },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                if (web)
                    Text(
                        "Includes subdomains while tracking is on.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                TextButton(onClick = onDelete) {
                    Icon(Icons.Outlined.DeleteOutline, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Remove rule")
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = valid,
                onClick = {
                    onSave(
                        rule.copy(
                            app = if (web) "web:$host" else rule.app,
                            mode = mode,
                            enabled = true,
                            allowanceMinutes = minutes.toIntOrNull()?.coerceIn(1, 1440) ?: 30,
                        )
                    )
                },
            ) {
                Text("Save rule")
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
