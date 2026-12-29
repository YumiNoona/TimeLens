package `in`.venusapp.timelens.ui

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import family.Approval
import java.time.LocalDate
import `in`.venusapp.timelens.platform.AppBlockService

@Composable
internal fun FamilySettings(model: AppModel, guard: (() -> Unit) -> Unit, open: (SettingsPage) -> Unit) {
    val c = LocalContext.current
    val prefs = remember { c.getSharedPreferences("family", 0) }
    var key by remember { mutableStateOf(prefs.getString("key", "").orEmpty()) }
    var text by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var preview by remember { mutableStateOf<Approval.Bonus?>(null) }
    fun verify() = Approval.verify(key, text.trim(), System.currentTimeMillis(), prefs.getLong("last", 0))
    fun match(b: Approval.Bonus) = model.preferences.budgets.singleOrNull {
        it.enabled && (if (b.group.isBlank()) it.phone else !it.phone && it.name.equals(b.group, true))
    }
    SettingsGroup("TimeLens Parent") {
        Text(if (key.isEmpty()) "Pair once with a parent’s public code." else "Paired · Only time adjustments are accepted.")
        OutlinedTextField(text, { text = it.take(512); notice = "" },
            label = { Text(if (key.isEmpty()) "Pairing code" else "Time approval") },
            modifier = Modifier.fillMaxWidth(), maxLines = 3)
        if (key.isEmpty()) {
            Button(enabled = text.isNotBlank(), onClick = {
                if (model.preferences.pinHash.isEmpty()) notice = "Set a blocking PIN first."
                else guard {
                    val input = text.trim()
                    runCatching { Approval.parse(input) }.onSuccess {
                        prefs.edit().putString("key", input).putLong("last", System.currentTimeMillis()).apply()
                        key = input
                        text = ""
                        notice = "Paired. The parent can now send time approvals."
                    }.onFailure { notice = "Invalid pairing code." }
                }
            }) { Text("Pair with PIN") }
            TextButton({ open(SettingsPage.Protection) }) { Text("Blocking PIN settings") }
        } else {
            Button(enabled = text.isNotBlank(), onClick = {
                runCatching { verify() }.onSuccess {
                    if (match(it) == null) notice = "Use one active phone rule or one group with a matching name."
                    else preview = it
                }.onFailure { notice = "Invalid, expired or already used. Ask for a new approval." }
            }) { Text("Review approval") }
            TextButton({ guard {
                prefs.edit().clear().apply()
                text = ""
                key = ""
                notice = "Unpaired. Bonus time removed."
                AppBlockService.changed(c)
                model.refresh(force = true)
            } }) { Text("Unpair and clear bonus time") }
        }
        if (notice.isNotEmpty()) Text(notice)
    }
    preview?.let { b ->
        AlertDialog(onDismissRequest = { preview = null },
            title = { Text(b.group.ifBlank { "Whole phone" }) },
            text = { Text(if (b.minutes == -1) "Pause this limit until midnight? Other limits still apply." else "Set today’s total bonus to ${b.minutes} minutes? This replaces the previous bonus and resets at midnight.") },
            confirmButton = { TextButton({
                preview = null
                runCatching {
                    require(verify() == b)
                    val rule = requireNotNull(match(b))
                    val today = LocalDate.now().toString()
                    val edit = prefs.edit()
                    prefs.all.keys.filter { "/" in it && !it.startsWith("$today/") }.forEach { edit.remove(it) }
                    check(edit.putLong("last", b.time).putInt("$today/${rule.id}", b.minutes).commit())
                    AppBlockService.changed(c)
                    model.refresh(force = true)
                    text = ""
                    notice = if (b.minutes == -1) "${rule.name} · Paused until midnight" else "${rule.name} · ${minOf(1440, rule.minutes + b.minutes)} min today"
                }.onFailure { notice = "Could not apply. Check the rule and request a fresh approval." }
            }) { Text("Apply") } },
            dismissButton = { TextButton({ preview = null }) { Text("Cancel") } })
    }
    SettingsGroup("Location and reports") {
        Text("In Google Maps, tap your profile → Location sharing. Choose the parent’s account. TimeLens does not collect GPS coordinates.")
        fun browse(url: String) {
            runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
                .onFailure { notice = "Open the Google support page in a browser." }
        }
        OutlinedButton({ browse("https://www.google.com/maps") }) { Text("Open Google Maps") }
        OutlinedButton({ browse("https://support.google.com/families/answer/7103413") }) { Text("Set up family location") }
        OutlinedButton({ browse("https://support.google.com/maps/answer/7326816") }) { Text("Google Maps sharing") }
        Text("Share only the reports you choose with a parent’s Google account. Keep backups private.")
        TextButton({ open(SettingsPage.Online) }) { Text("Drive settings") }
    }
}
