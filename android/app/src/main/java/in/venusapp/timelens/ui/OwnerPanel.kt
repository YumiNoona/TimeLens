package `in`.venusapp.timelens.ui

import android.content.*
import android.os.SystemClock
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import `in`.venusapp.timelens.data.Preferences
import `in`.venusapp.timelens.platform.*
import kotlinx.coroutines.*

private enum class OwnerStep { Idle, SetupPin, Ready, ConfirmRemoval, RemovePin }

@Composable
internal fun OwnerPanel(prefs: Preferences, status: RemovalStatus, refresh: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var step by remember(status.deviceOwner) { mutableStateOf(OwnerStep.Idle) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val pin = prefs.pinHash
    val owner = status.deviceOwner
    val profile = status.managed && !owner
    LifecycleEventEffect(Lifecycle.Event.ON_PAUSE) { step = OwnerStep.Idle }
    SettingsGroup("Device Owner") {
        Text(when {
            owner -> "TimeLens manages this device"
            profile -> "A work profile cannot manage the whole phone."
            else -> "Optional setup with a PC. Android can refuse enrollment on a phone already in use."
        }, style = MaterialTheme.typography.bodyMedium)
        if (!profile) {
            if (pin.isEmpty()) Text("Set a blocking PIN above first.")
            if (owner) Text("Removing ownership keeps TimeLens installed. Re-enrollment may require a reset.",
                style = MaterialTheme.typography.bodySmall)
            if (step != OwnerStep.Ready) OutlinedButton({
                message = ""
                step = if (owner) OwnerStep.ConfirmRemoval else OwnerStep.SetupPin
            }, Modifier.fillMaxWidth(), enabled = !busy && pin.isNotEmpty()) {
                Text(if (busy) "Checking policies…" else if (owner) "Remove Device Owner" else "Set up with a PC")
            }
        }
        if (step == OwnerStep.Ready && pin.isNotEmpty() && !owner) {
            val deadline = remember { SystemClock.elapsedRealtime() + 180000L }
            var left by remember { mutableIntStateOf(180) }
            LaunchedEffect(deadline) {
                while (left > 0) {
                    delay(500)
                    left = ((deadline - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0).toInt()
                }
                step = OwnerStep.Idle
            }
            // This temporary receiver only acknowledges a local shell request. Android
            // controls enrollment. The PIN and its hash never leave the phone.
            DisposableEffect(pin, deadline) {
                val receiver = object : BroadcastReceiver() {
                    override fun onReceive(c: Context, intent: Intent) {
                        if (isOrderedBroadcast && step == OwnerStep.Ready && SystemClock.elapsedRealtime() < deadline &&
                            prefs.pinHash == pin && !ManagedApps.available(c)) {
                            resultData = "TIMELENS_APPROVED"
                            step = OwnerStep.Idle
                            message = "Check the PC result, then refresh status."
                        }
                    }
                }
                ContextCompat.registerReceiver(context, receiver, IntentFilter(context.packageName + ".OWNER_CHECK"),
                    android.Manifest.permission.DUMP, null, ContextCompat.RECEIVER_EXPORTED)
                onDispose { context.unregisterReceiver(receiver) }
            }
            Text("Ready for ${left}s", style = MaterialTheme.typography.titleMedium)
            Text("Use a trusted PC with USB debugging authorized. Run TimeLens-Owner.ps1 with -Enroll and keep this page open.")
            Text("Only use a backed-up test device without accounts or other users. Never remove accounts to pass setup. Android may require a reset to undo management.",
                style = MaterialTheme.typography.bodySmall)
            TextButton({ step = OwnerStep.Idle }) { Text("Cancel setup") }
        }
        if (message.isNotEmpty()) Text(message)
        TextButton({ refresh() }, enabled = !busy) { Text("Refresh owner status") }
    }
    if (step == OwnerStep.ConfirmRemoval) LensDialog(DialogMark.Shield,
        onDismissRequest = { step = OwnerStep.Idle },
        title = { Text("Remove device management?") },
        text = { Text("TimeLens will release its suspended apps and restrictions, then ask Android to remove ownership. No wipe is requested. Android may leave some policies behind. Back up first.") },
        confirmButton = { TextButton({ step = OwnerStep.RemovePin }) { Text("Continue to PIN") } },
        dismissButton = { TextButton({ step = OwnerStep.Idle }) { Text("Cancel") } })
    if ((step == OwnerStep.SetupPin || step == OwnerStep.RemovePin) && pin.isNotEmpty()) {
        val removing = step == OwnerStep.RemovePin
        PinChallenge(prefs, onVerified = {
            if (prefs.pinHash != pin || pin.isEmpty()) step = OwnerStep.Idle
            else if (!removing) step = OwnerStep.Ready
            else {
                step = OwnerStep.Idle
                busy = true
                scope.launch {
                    val success = withContext(Dispatchers.IO) {
                        runCatching { RemovalProtection(context.applicationContext).leaveDeviceOwner() }.isSuccess
                    }
                    busy = false
                    message = if (success) "Device Owner removed. TimeLens is still installed."
                        else "Removal incomplete. Review managed apps and device policies, then retry."
                    refresh()
                }
            }
        }, onDismiss = { step = OwnerStep.Idle },
            titleText = if (removing) "Remove Device Owner" else "Authorize PC setup",
            messageText = if (removing) "Enter your blocking PIN to remove ownership now."
                else "Enter your blocking PIN to allow one PC setup check for three minutes.")
    }
}
