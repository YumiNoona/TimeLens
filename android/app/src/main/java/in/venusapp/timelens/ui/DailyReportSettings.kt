package `in`.venusapp.timelens.ui

import android.content.ClipData
import android.content.Intent
import android.content.SharedPreferences
import android.provider.DocumentsContract
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import `in`.venusapp.timelens.data.DailyReports
import `in`.venusapp.timelens.data.ReportFormat
import kotlinx.coroutines.*

@Composable
internal fun DailyReportSettings(hasAccess: Boolean, onAccess: () -> Unit) {
    val context = LocalContext.current
    val reports = remember { DailyReports(context) }
    var revision by remember { mutableIntStateOf(0) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()
    DisposableEffect(reports) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        reports.store.registerOnSharedPreferenceChangeListener(listener)
        onDispose { reports.store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val folder = remember(revision) { reports.folder }
    val format = remember(revision) { reports.format }
    val enabled = remember(revision) { reports.enabled }
    val last = remember(revision) { reports.lastFile }
    val problem = remember(revision) { reports.error }
    val next = remember(revision) { reports.next }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            message = try {
                reports.selectFolder(uri)
                null
            } catch (_: Exception) {
                "Choose a folder that allows permanent read and write access."
            }
        }
    }

    SettingsGroup("Save a daily summary") {
        Text("One file per day with hourly activity, app visits, observed websites, blocks and completed focus sessions.",
            style = MaterialTheme.typography.bodyMedium)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ReportFormat.entries.forEach { option ->
                FilterChip(selected = format == option, enabled = !busy,
                    onClick = { reports.setFormat(option) },
                    label = { Text(option.name) },
                    leadingIcon = {
                        Icon(if (format == option) Icons.Outlined.Check else
                            if (option == ReportFormat.JSON) Icons.Outlined.Code else Icons.Outlined.Description, null)
                    }, modifier = Modifier.weight(1f).heightIn(min = 48.dp))
            }
        }
        Text(if (format == ReportFormat.HTML) "HTML opens in a browser with a chart and visit timelines."
            else "JSON includes exact timestamps and supports app activity restore.",
            style = MaterialTheme.typography.bodySmall)
        HorizontalDivider()
        if (folder != null) Text(DocumentsContract.getTreeDocumentId(folder).removePrefix("primary:"),
            style = MaterialTheme.typography.titleSmall)
        Text("Choose a private folder. Reports are readable outside TimeLens, even with app lock on. A cloud folder may sync them.",
            style = MaterialTheme.typography.bodySmall)
        Button(enabled = !busy, onClick = {
            runCatching { picker.launch(folder) }.onFailure { message = "Folder picker unavailable." }
        }, modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)) {
            Icon(Icons.Outlined.FolderOpen, null)
            Spacer(Modifier.width(10.dp))
            Text(if (folder == null) "Choose folder" else "Change folder")
        }
        message?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        if (folder != null) {
            SettingSwitch("Save automatically",
                if (enabled) "Next report covers $next. Android saves it after midnight when background work can run."
                else "Start with today’s activity. Missed days are saved when the phone can run the job.",
                enabled, reports::setEnabled)
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try { withContext(Dispatchers.IO) { reports.runDue(manual = true) } }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                Text(if (busy) "Saving…" else "Save yesterday’s report now")
            }
            problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            last?.let { Text("Last saved · $it", style = MaterialTheme.typography.bodyMedium) }
            if (reports.lastUri != null) OutlinedButton(enabled = !busy, onClick = {
                runCatching {
                    val uri = reports.lastUri!!
                    val mime = if (last?.endsWith(".json") == true) "application/json" else "text/html"
                    val share = Intent(Intent.ACTION_SEND).setType(mime)
                        .putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    share.clipData = ClipData.newRawUri("TimeLens report", uri)
                    context.startActivity(Intent.createChooser(share, "Share daily report"))
                }.onFailure { message = "Could not share the report. Save a new report and try again." }
            }, modifier = Modifier.fillMaxWidth()) { Text("Share last report") }
            TextButton(enabled = !busy, onClick = { reports.selectFolder(null) },
                modifier = Modifier.fillMaxWidth()) { Text("Disconnect folder") }
        }
    }
    SettingsGroup("What gets recorded") {
        if (!hasAccess) {
            Text("Usage access is off. App totals may be incomplete.")
            OutlinedButton(onClick = onAccess, modifier = Modifier.fillMaxWidth()) { Text("Enable usage access") }
        }
        Text("Reports use saved activity. Website visits require website tracking in Block → Web. Website time overlaps browser use and is shown separately.",
            style = MaterialTheme.typography.bodyMedium)
        Text("Disconnecting a folder stops automatic saves. Existing files stay in that folder.",
            style = MaterialTheme.typography.bodySmall)
    }
}
