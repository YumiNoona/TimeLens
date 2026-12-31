package `in`.venusapp.timelens.ui

import androidx.core.content.edit

import android.app.role.RoleManager
import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import `in`.venusapp.timelens.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.semantics.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.window.Dialog
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import `in`.venusapp.timelens.data.CallSettings
import `in`.venusapp.timelens.domain.CallPolicy
import `in`.venusapp.timelens.platform.PhoneActivity
import `in`.venusapp.timelens.platform.clockTime
import kotlinx.coroutines.delay

@Composable internal fun CallPanel(guard:(()->Unit)->Unit, permissions:()->Unit){
    val c=LocalContext.current
    val cfg=remember { CallSettings(c) }
    val role=c.getSystemService(RoleManager::class.java)
    if(!role.isRoleAvailable(RoleManager.ROLE_DIALER) && !role.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING) && !role.isRoleAvailable(RoleManager.ROLE_CALL_REDIRECTION))return
    var enabled by remember { mutableStateOf(cfg.enabled) }
    var editing by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(role.isRoleHeld(RoleManager.ROLE_DIALER)) }
    var used by remember { mutableLongStateOf(0L) }
    var ready by remember { mutableStateOf(false) }
    var dialer by remember { mutableStateOf("Current Phone app") }
    var incoming by remember { mutableStateOf(false) }
    var outgoing by remember { mutableStateOf(false) }
    var contacts by remember { mutableStateOf(false) }
    LaunchedEffect(enabled,editing){
        while(true){
            held=role.isRoleHeld(RoleManager.ROLE_DIALER)
            val pkg=c.getSystemService(android.telecom.TelecomManager::class.java).defaultDialerPackage
            dialer=runCatching { c.packageManager.getApplicationLabel(c.packageManager.getApplicationInfo(pkg ?: "",0)).toString() }
                .getOrDefault("Current Phone app")
            incoming=role.isRoleHeld(RoleManager.ROLE_CALL_SCREENING)
            outgoing=role.isRoleHeld(RoleManager.ROLE_CALL_REDIRECTION)
            contacts=c.checkSelfPermission(Manifest.permission.READ_CONTACTS)==PackageManager.PERMISSION_GRANTED
            if(held){used=cfg.used();ready=true}
            else if(enabled){
                val history=withContext(Dispatchers.IO){c.callHistory(LocalDate.now())}
                used=history.counted*1000
                ready=history.available
            }
            delay(if(held)1500 else 4000)
        }
    }
    OutlinedCard(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainerHigh) {
                    Icon(Icons.Outlined.Call, null, Modifier.padding(10.dp).size(22.dp))
                }
                Column(Modifier.weight(1f)) {
                    Text("Call limit", style = MaterialTheme.typography.titleMedium)
                    Text(if (enabled) "${cfg.policy.minutes} min per day" else "Incoming and outgoing calls",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Text(if (!enabled) "Off" else if (!held && (!ready || !incoming || !outgoing)) "Setup" else "On",
                    style = MaterialTheme.typography.labelLarge)
            }
            if (enabled && ready) {
                Text(clockTime((cfg.policy.minutes * 60000L - used).coerceAtLeast(0L)) + " left",
                    style = MaterialTheme.typography.headlineSmall)
                LinearProgressIndicator(progress = { (used / (cfg.policy.minutes * 60000f)).coerceIn(0f,1f) },
                    modifier = Modifier.fillMaxWidth())
            }
            if (enabled && !held) {
                fun status(id: String, granted: Boolean) = when {
                    !role.isRoleAvailable(id) -> "Unavailable"
                    !granted -> "Off"
                    !ready -> "No call log"
                    else -> "On"
                }
                Text("$dialer · New calls only", style = MaterialTheme.typography.bodySmall)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Incoming · " + status(RoleManager.ROLE_CALL_SCREENING,incoming), style = MaterialTheme.typography.labelMedium)
                    Text("Outgoing · " + status(RoleManager.ROLE_CALL_REDIRECTION,outgoing), style = MaterialTheme.typography.labelMedium)
                }
                if (!ready || (incoming && !contacts)) Text(
                    if (!ready) "Allow call log access to count minutes." else "Allow contacts to filter saved numbers.",
                    style = MaterialTheme.typography.bodySmall)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ guard { editing = true } }, Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) {
                    Text(if (enabled) "Edit limit" else "Set limit")
                }
                OutlinedButton(permissions, Modifier.weight(1f), contentPadding = PaddingValues(8.dp)) { Text("Permissions") }
            }
            if (held) TextButton({ c.startActivity(Intent(c,PhoneActivity::class.java)) }) { Text("Dial pad") }
        }
    }
    if(!editing)return
    var on by remember {mutableStateOf(true)}
    var minutes by remember {mutableStateOf(cfg.policy.minutes.toString())}
    var follow by remember {mutableStateOf(cfg.policy.followPhone)}
    var numbers by remember {mutableStateOf(cfg.policy.exceptions)}
    var raw by remember {mutableStateOf("")}
    val normalized=cfg.normalize(raw)
    val valid = minutes.toIntOrNull() in 1..1440 && (raw.isBlank() || normalized != null)
    Dialog(onDismissRequest = { editing = false }) {
        Surface(shape = RoundedCornerShape(26.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
            Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Daily call limit", Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
                    Switch(on, { on = it }, modifier = Modifier.semantics { contentDescription = "Limit calls" })
                }
                if (on) Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("Connected minutes per day", style = MaterialTheme.typography.labelLarge)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        listOf(30,60,90,120).forEach { amount ->
                            Surface(onClick = { minutes = amount.toString() }, modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(12.dp),
                                color = if (minutes == amount.toString()) MaterialTheme.colorScheme.primary
                                    else MaterialTheme.colorScheme.surfaceContainerHighest) {
                                Box(Modifier.height(44.dp), contentAlignment = Alignment.Center) {
                                    Text(amount.toString(), style = MaterialTheme.typography.labelLarge)
                                }
                            }
                        }
                    }
                    OutlinedTextField(minutes, { minutes = it.filter(Char::isDigit).take(4) },
                        Modifier.fillMaxWidth(), shape = RoundedCornerShape(15.dp), singleLine = true,
                        suffix = { Text("min") }, label = { Text("Minutes per day") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        isError = minutes.toIntOrNull() !in 1..1440)
                    SettingSwitch("Link phone limit", "Also restrict calls when phone time runs out", follow) { follow = it }
                    HorizontalDivider()
                    Text("Always allowed", style = MaterialTheme.typography.titleSmall)
                    numbers.sorted().forEach { number ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(number, Modifier.weight(1f))
                            IconButton({ numbers = numbers - number }) { Icon(Icons.Outlined.Close, "Remove $number") }
                        }
                    }
                    OutlinedTextField(raw, { raw = it.take(28) }, Modifier.fillMaxWidth(),
                        label = { Text("Phone number") }, placeholder = { Text("+91 …") },
                        singleLine = true, shape = RoundedCornerShape(15.dp),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Phone),
                        isError = raw.isNotBlank() && normalized == null,
                        trailingIcon = {
                            IconButton({ normalized?.let { numbers = numbers + it; raw = "" } }, enabled = normalized != null) {
                                Icon(Icons.Outlined.Add, "Add number")
                            }
                        })
                    Text(if (held) "Emergency calls stay available." else
                        "Your dialer keeps active calls connected. Limits apply to new calls. Emergency calls stay available.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text("Daily call limits will be off. Your saved numbers stay on this phone.")
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedButton({ editing = false }, Modifier.weight(1f)) { Text("Cancel") }
                    Button({
                        if (on) cfg.save(true, CallPolicy(minutes.toInt(), normalized?.let { numbers + it } ?: numbers, follow))
                        else cfg.save(false, cfg.policy)
                        enabled = on
                        editing = false
                    }, Modifier.weight(1f), enabled = !on || valid) { Text("Save") }
                }
            }
        }
    }
}

@Composable internal fun CallReportSettings(permissions:()->Unit){
    val c=LocalContext.current
    val cfg=remember {CallSettings(c)}
    var reports by remember {mutableStateOf(cfg.store.getBoolean("reports",false))}
    var granted by remember {mutableStateOf(c.canReadCalls())}
    fun save(value:Boolean){
        reports=value
        cfg.store.edit { putBoolean("reports",value) }
    }
    SettingsGroup("Call analytics"){
        SettingSwitch("Include calls","Time, result, seconds and last four digits",reports){value->
            if(!value)save(false) else if(c.canReadCalls()){granted=true;save(true)}
            else permissions()
        }
        Text("Included in local and connected cloud reports.",style=MaterialTheme.typography.bodySmall)
        if(!granted)Text("Requires Android call log access.",style=MaterialTheme.typography.bodySmall)
    }
}
