package `in`.venusapp.timelens.ui

import android.content.SharedPreferences
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.google.android.gms.auth.api.identity.Identity
import `in`.venusapp.timelens.data.DriveSync
import kotlinx.coroutines.*

@Composable
internal fun DriveSettings(model: AppModel) {
    val context = LocalContext.current
    val drive = remember { DriveSync(context) }
    val client = remember { Identity.getAuthorizationClient(context) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var revision by remember { mutableIntStateOf(0) }
    var error by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var label by rememberSaveable { mutableStateOf(drive.deviceName) }
    val valid = DriveSync.validName(label)
    DisposableEffect(drive) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        drive.state.registerOnSharedPreferenceChangeListener(listener)
        onDispose { drive.state.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    fun work(action: () -> Unit) {
        busy = true
        error = ""
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                model.refresh(force = true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Couldn’t finish. Check the account, connection and available space." }
            finally { busy = false }
        }
    }
    fun connect(token: String?) {
        if (token == null) {
            busy = false
            error = "Google Drive permission was not granted."
        } else work {
            drive.connect(token, label.trim())
            if (!drive.pendingRestore) drive.runDue(true)
        }
    }
    val consent = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        connect(runCatching { client.getAuthorizationResultFromIntent(it.data).accessToken }.getOrNull())
    }
    val connected = remember(revision) { drive.enabled }
    val restoreFirst = remember(revision) { drive.pendingRestore }
    val last = remember(revision) { drive.last }
    val report = remember(revision) { drive.state.getString("report",null) }
    val warning = remember(revision) { drive.state.getString("error",null) }
    SettingsGroup("Google Drive") {
        if (connected) {
            Text(drive.folderName ?: "The next sync will create this device’s folder.", style = MaterialTheme.typography.bodyMedium)
        }
        OutlinedTextField(
            value = label, onValueChange = { label = it.take(48) },
            label = { Text("Device name") }, singleLine = true,
            enabled = !busy, isError = !valid, modifier = Modifier.fillMaxWidth(),
            supportingText = if (valid) null else ({ Text("Enter a name without slashes.") })
        )
        if (connected && label.trim() != drive.deviceName) {
            OutlinedButton({ work { drive.rename(label.trim()) } }, enabled = valid && !busy) { Text("Rename this folder") }
        }
        LaunchedEffect(connected, drive.folderName) {
            if (connected) label = drive.deviceName
        }
        Text("Backup every ~6 hours · Daily Excel report",
            style = MaterialTheme.typography.bodySmall)
        Text("Drive files contain readable activity history.",
            style = MaterialTheme.typography.bodySmall)
        if (connected) {
            Text(drive.state.getString("name", "Connected").orEmpty())
            if (last > 0) Text("Last backup · " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(last)))
            if (report != null) Text("Last workbook · $report")
            if (restoreFirst) Text("Found a backup for this device. Restore it to resume automatic uploads.", color = MaterialTheme.colorScheme.primary)
            if (!restoreFirst) Button({ work { drive.runDue(true) } }, Modifier.fillMaxWidth(), enabled = !busy) {
                Text("Sync now")
            }
            OutlinedButton({ confirm = true }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Restore from Drive") }
            TextButton({ work { drive.disconnect() } }, enabled = !busy) { Text("Disconnect and keep files") }
        }
        if (!connected || warning != null || error.isNotEmpty()) Button({
            busy = true
            error = ""
            client.authorize(drive.request).addOnSuccessListener { result ->
                val pending = result.pendingIntent
                if (pending != null) consent.launch(IntentSenderRequest.Builder(pending).build())
                else connect(result.accessToken)
            }.addOnFailureListener {
                busy = false
                error = "Google authorization failed. Check Play services and the Android OAuth registration for this build."
            }
        }, Modifier.fillMaxWidth(), enabled = !busy && valid) { Text(if (connected) "Reconnect Google Drive" else "Connect Google Drive") }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        if (error.isNotEmpty() || warning != null)
            Text(error.ifEmpty { warning.orEmpty() }, color = MaterialTheme.colorScheme.error)
    }
    if (confirm) LensDialog(DialogMark.Restore, { confirm = false }, title = { Text("Restore and resume sync?") },
        text = { Text("Restore replaces overlapping visits and resumes sync.") },
        confirmButton = { TextButton({ confirm = false; work { drive.restore() } }) { Text("Restore") } },
        dismissButton = { TextButton({ confirm = false }) { Text("Cancel") } })
}
