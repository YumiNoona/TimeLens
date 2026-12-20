package `in`.venusapp.timelens.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.*
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import `in`.venusapp.timelens.data.AppLock
import `in`.venusapp.timelens.data.Preferences
import `in`.venusapp.timelens.domain.ThemeMode
import kotlinx.coroutines.*

@Composable
internal fun UnlockScreen(lock: AppLock, onUnlock: () -> Unit) {
    val context = LocalContext.current
    val mode = remember { Preferences(context).theme }
    MaterialTheme(colorScheme = monoScheme(ThemeMode.isDark(mode, isSystemInDarkTheme())),
        typography = TimeLensTypography) {
        Surface(Modifier.fillMaxSize()) {
            Box(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()),
                contentAlignment = Alignment.Center) {
                Column(Modifier.widthIn(max = 420.dp).padding(28.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Surface(shape = MaterialTheme.shapes.extraLarge, color = MaterialTheme.colorScheme.primary) {
                        Icon(Icons.Outlined.Lock, null, Modifier.padding(18.dp).size(32.dp))
                    }
                    Text("Unlock TimeLens", style = MaterialTheme.typography.headlineMedium)
                    Text("Enter your app PIN to view your activity.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    AppPinForm(lock, PinAction.Unlock, onUnlock)
                }
            }
        }
    }
}

private enum class PinAction(val title: String, val button: String) {
    Unlock("Unlock TimeLens", "Unlock"),
    Set("Set app PIN", "Save & lock"),
    Change("Change app PIN", "Save & lock"),
    Remove("Turn off app lock?", "Turn off app lock")
}

@Composable
internal fun AppLockSettings() {
    val context = LocalContext.current
    val lock = remember { AppLock(context) }
    var action by remember { mutableStateOf<PinAction?>(null) }
    var enabled by remember { mutableStateOf(lock.enabled) }
    SettingsGroup(if (enabled) "App lock is on" else "App lock is off") {
        Text("Require a PIN every time you open or return to TimeLens. App lock also hides your screen in Recents and prevents screenshots.")
        Button(onClick = { action = if (enabled) PinAction.Change else PinAction.Set },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Icon(Icons.Outlined.Lock, null)
            Spacer(Modifier.width(10.dp))
            Text(if (enabled) "Change app PIN" else "Set app PIN")
        }
        if (enabled) OutlinedButton(onClick = { action = PinAction.Remove },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Turn off app lock") }
        Text("This PIN is separate from the blocking PIN. It protects TimeLens on this phone. Files saved outside the app stay readable.",
            style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    action?.let { edit ->
        AlertDialog(
            properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn),
            onDismissRequest = { action = null },
            title = { Text(edit.title) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    AppPinForm(lock, edit) {
                        enabled = lock.enabled
                        action = null
                    }
                }
            },
            confirmButton = { TextButton(onClick = { action = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun AppPinForm(lock: AppLock, action: PinAction, done: () -> Unit) {
    var current by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var repeat by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    var wait by remember { mutableLongStateOf(0) }
    val scope = rememberCoroutineScope()
    val creating = action == PinAction.Set || action == PinAction.Change
    val verify = action != PinAction.Set
    val valid = (!verify || current.length >= 4) && (!creating || (pin.length >= 4 && pin == repeat))
    LaunchedEffect(busy) {
        do {
            wait = ((lock.retryAt - System.currentTimeMillis() + 999) / 1000).coerceAtLeast(0)
            if (wait > 0) delay(1000)
        } while (wait > 0)
    }
    fun submit() {
        if (busy || wait > 0 || !valid) return
        busy = true
        val attempt = current
        val next = pin
        scope.launch {
            try {
                if (verify && !withContext(Dispatchers.IO) { lock.verify(attempt) }) {
                    current = ""
                    error = "Incorrect app PIN. Try again."
                } else {
                    if (action != PinAction.Unlock)
                        withContext(Dispatchers.IO) { lock.set(if (creating) next else null) }
                    done()
                }
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { error = "Could not check or save your PIN. Try again." }
            finally { busy = false }
        }
    }
    @Composable
    fun Field(label: String, value: String, last: Boolean, update: (String) -> Unit) {
        OutlinedTextField(value, { update(it.filter { c -> c in '0'..'9' }.take(12)); error = "" },
            label = { Text(label) }, singleLine = true, enabled = !busy,
            modifier = Modifier.fillMaxWidth(), visualTransformation = PasswordVisualTransformation(),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword,
                imeAction = if (last) ImeAction.Done else ImeAction.Next),
            keyboardActions = KeyboardActions(onDone = { submit() }))
    }
    if (verify) Field(if (creating) "Current app PIN" else "App PIN", current, !creating) { current = it }
    if (creating) {
        Text("Choose 4–12 digits you can remember. There is no PIN recovery. Clearing app data erases your local history.",
            style = MaterialTheme.typography.bodyMedium)
        Field("New app PIN", pin, false) { pin = it }
        Field("Confirm app PIN", repeat, true) { repeat = it }
    }
    val message = when {
        wait > 0 -> "Too many attempts. Try again in ${wait}s."
        repeat.isNotEmpty() && pin != repeat -> "The new PINs don’t match."
        else -> error
    }
    if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
    Button(onClick = ::submit, enabled = valid && !busy && wait == 0L,
        modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
        Text(if (busy) "Please wait…" else action.button)
    }
}
