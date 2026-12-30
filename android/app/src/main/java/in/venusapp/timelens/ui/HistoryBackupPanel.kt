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
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.ui.platform.LocalContext
import `in`.venusapp.timelens.platform.BackgroundTasks
import kotlinx.coroutines.*

@Composable
internal fun HistoryBackupPanel(model: AppModel) {
    val context = LocalContext.current.applicationContext
    val backup = remember { HistoryBackup(context) }
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var pending by remember { mutableStateOf<android.net.Uri?>(null) }
    fun runTask(success: String, action: () -> Unit) {
        busy = true
        scope.launch {
            try {
                withContext(Dispatchers.IO) { action() }
                message = success
                model.refresh(force = true)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { message = "Couldn’t finish. Check the file, folder access and storage space." }
            finally { busy = false }
        }
    }
    val folder = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runTask("Backup saved") {
            backup.select(uri)
            BackgroundTasks.setup(context)
            backup.save(true)
        }
    }
    val file = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { pending = it }
    SettingsGroup("Reinstall backup") {
        Text("Two unencrypted copies · Updated about every 6 hours",
            style = MaterialTheme.typography.bodySmall)
        Text("Restore the latest file after reinstalling.",
            style = MaterialTheme.typography.bodySmall)
        if (backup.last > 0) Text("Last backup · " + java.text.DateFormat.getDateTimeInstance().format(java.util.Date(backup.last)))
        if (backup.failed) Text("Backup failed. Check folder access.", color = MaterialTheme.colorScheme.error)
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        else if (message.isNotEmpty()) Text(message)
        if (backup.enabled) {
            Button({ runTask("Backup saved") { backup.save(true) } }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Back up now") }
            TextButton({ runTask("Automatic backup stopped. Existing files remain.") {
                backup.select(null)
                BackgroundTasks.setup(context)
            } }, enabled = !busy) { Text("Stop automatic backups") }
        } else Button({ folder.launch(null) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Choose backup folder") }
        OutlinedButton({ file.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !busy) { Text("Restore history") }
    }
    pending?.let { uri ->
        LensDialog(DialogMark.Restore, { pending = null }, title = { Text("Restore saved history?") },
            text = { Text("Use a trusted TimeLens file. Imported visits replace overlapping app time. Only the last ${model.preferences.retention} days are kept. Rules and permissions stay unchanged.") },
            confirmButton = { TextButton({
                pending = null
                runTask("History restored") { backup.restore(uri) }
            }) { Text("Restore") } },
            dismissButton = { TextButton({ pending = null }) { Text("Cancel") } })
    }
}
