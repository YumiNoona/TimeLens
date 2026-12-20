package `in`.venusapp.timelens.ui

import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import `in`.venusapp.timelens.data.OnlineBackup
import kotlinx.coroutines.*

@Composable
internal fun OnlineBackupSettings() {
    val context = LocalContext.current
    val backup = remember { OnlineBackup(context) }
    var revision by remember { mutableIntStateOf(0) }
    var setup by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    DisposableEffect(backup) {
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> revision++ }
        backup.store.registerOnSharedPreferenceChangeListener(listener)
        onDispose { backup.store.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    val enabled = remember(revision) { backup.enabled }
    SettingsGroup("Online usage backup") {
        Text(if (enabled) "On · ${backup.repository}" else "Off · Your data stays on this phone until you connect.")
        Text("Save daily JSON reports to your private GitHub repository. Reports include recorded app and website visits. Anyone with repository access can read them.",
            style = MaterialTheme.typography.bodyMedium)
        Text("This backs up usage reports. PINs, blocking rules and preferences are excluded. JSON restore currently imports app activity only.",
            style = MaterialTheme.typography.bodySmall)
        if (!enabled) Button(onClick = { setup = true }, modifier = Modifier.fillMaxWidth()) {
            Text("Set up online backup")
        } else {
            val last = remember(revision) { backup.last }
            val error = remember(revision) { backup.error }
            Text(last?.let { "Last backed up · $it" } ?: "Ready to back up today after midnight")
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(enabled = !busy, onClick = {
                busy = true
                scope.launch {
                    try { withContext(Dispatchers.IO) { backup.runDue(manual = true) } }
                    finally { busy = false }
                }
            }, modifier = Modifier.fillMaxWidth()) {
                Text(if (busy) "Backing up…" else "Back up yesterday now")
            }
            OutlinedButton(enabled = !busy, onClick = {
                busy = true
                scope.launch { try { withContext(Dispatchers.IO) { backup.disconnect() } } finally { busy = false } }
            }, modifier = Modifier.fillMaxWidth()) { Text("Turn off & disconnect") }
            Text("Disconnecting removes the saved token from this phone. Existing files and Git history stay on GitHub.",
                style = MaterialTheme.typography.bodySmall)
        }
    }
    if (setup) {
        var repo by remember { mutableStateOf("") }
        var token by remember { mutableStateOf("") }
        var error by remember { mutableStateOf<String?>(null) }
        AlertDialog(
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            onDismissRequest = { if (!busy) setup = false },
            title = { Text("Connect private GitHub storage") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Create a private repository and a fine-grained token scoped to that repository with Contents read and write. GitHub stores the reports online.")
                    OutlinedTextField(repo, { repo = it.trim() }, label = { Text("owner/repository") },
                        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(token, { token = it.trim() }, label = { Text("GitHub token") },
                        enabled = !busy, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password))
                    error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    TextButton(onClick = { runCatching { context.startActivity(Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://github.com/settings/personal-access-tokens/new"))) } }) { Text("Create GitHub token") }
                }
            },
            confirmButton = {
                TextButton(enabled = !busy && repo.isNotBlank() && token.isNotBlank(), onClick = {
                    busy = true
                    scope.launch {
                        try {
                            withContext(Dispatchers.IO) { backup.connect(repo, token) }
                            token = ""
                            setup = false
                        } catch (e: CancellationException) { throw e }
                        catch (e: Exception) { error = e.message ?: "Could not connect." }
                        finally { busy = false }
                    }
                }) { Text(if (busy) "Connecting…" else "Agree & enable backup") }
            },
            dismissButton = { TextButton(enabled = !busy, onClick = { setup = false }) { Text("Cancel") } },
        )
    }
}
