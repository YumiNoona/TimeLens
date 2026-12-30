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
                    Recovery(lock,false)
                }
            }
        }
    }
}

@Composable private fun Recovery(lock:AppLock,enroll:Boolean){
    var show by remember {mutableStateOf(false)}
    var note by remember {mutableStateOf("")}
    TextButton({show=true}){
        Text(if(!enroll)"Forgot PIN?" else if(lock.hasRecovery)"Change recovery details" else "Set up PIN recovery")
    }
    if(note.isNotEmpty())Text(note)
    if(!show)return
    var email by remember {mutableStateOf("")}
    var pass by remember {mutableStateOf("")}
    var pin by remember {mutableStateOf("")}
    var again by remember {mutableStateOf("")}
    var busy by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    val scope=rememberCoroutineScope()
    val available=enroll || lock.hasRecovery
    AlertDialog(onDismissRequest={if(!busy)show=false},properties=DialogProperties(securePolicy=SecureFlagPolicy.SecureOn),
        title={Text(if(enroll)"Set recovery details" else "Reset app PIN")},
        text={Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            if(!available)Text("Recovery was not set up on this phone. Your existing PIN is required.")
            else {
                Text(if(enroll)"Use a unique passphrase of 12+ characters. Saved only on this device. Never use your email account password."
                    else "Use the recovery details saved on this phone. After resetting, set up recovery again.")
                OutlinedTextField(email,{email=it.take(254)},singleLine=true,label={Text("Recovery email")})
                OutlinedTextField(pass,{pass=it.take(128)},singleLine=true,label={Text("Recovery passphrase")},visualTransformation=PasswordVisualTransformation())
                OutlinedTextField(pin,{pin=it.filter(Char::isDigit).take(12)},singleLine=true,label={Text(if(enroll)"Current PIN" else "New PIN")},visualTransformation=PasswordVisualTransformation())
                OutlinedTextField(again,{again=it.take(128)},singleLine=true,label={Text(if(enroll)"Confirm passphrase" else "Confirm PIN")},visualTransformation=PasswordVisualTransformation())
                if(error.isNotBlank())Text(error,color=MaterialTheme.colorScheme.error)
            }
        }},dismissButton={TextButton({show=false},enabled=!busy){Text("Close")}},
        confirmButton={if(available)TextButton({
            busy=true
            scope.launch {
                val ok=withContext(Dispatchers.IO){runCatching {
                    if(enroll)lock.enroll(pin,email,pass) else lock.recover(email,pass,pin)
                }.getOrDefault(false)}
                busy=false
                if(ok){note=if(enroll)"Recovery saved" else "Enter your new PIN";show=false}
                else error=if(lock.retryAt>System.currentTimeMillis())"Try again in one minute." else "Check your details."
            }
        },enabled=!busy && pass.length>=12 && email.contains('@') && pin.matches(Regex("[0-9]{4,12}")) && again==(if(enroll)pass else pin)){
            Text(if(enroll)"Save" else "Reset PIN")
        }})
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
        Button(onClick = { action = if (enabled) PinAction.Change else PinAction.Set },
            modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)) {
            Icon(Icons.Outlined.Lock, null)
            Spacer(Modifier.width(10.dp))
            Text(if (enabled) "Change app PIN" else "Set app PIN")
        }
        if (enabled) OutlinedButton(onClick = { action = PinAction.Remove },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) { Text("Turn off app lock") }
    }
    if(enabled)Recovery(lock,true)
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
    val context = LocalContext.current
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
                        withContext(Dispatchers.IO) { lock.set(if (creating) next else null); `in`.venusapp.timelens.platform.LensTile.refresh(context) }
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
        Text("4–12 digits · Set up recovery after unlocking.",
            style = MaterialTheme.typography.bodyMedium)
        Text("Separate from your blocking PIN. Exports stay readable.", style = MaterialTheme.typography.bodySmall)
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
