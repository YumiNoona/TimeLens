package `in`.venusapp.timelens.ui

import android.app.role.RoleManager
import android.Manifest
import android.content.pm.PackageManager
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import `in`.venusapp.timelens.data.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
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

@Composable internal fun CallPanel(guard:(()->Unit)->Unit){
    val c=LocalContext.current
    val cfg=remember { CallSettings(c) }
    val role=c.getSystemService(RoleManager::class.java)
    if(!role.isRoleAvailable(RoleManager.ROLE_DIALER) && !role.isRoleAvailable(RoleManager.ROLE_CALL_SCREENING))return
    var enabled by remember { mutableStateOf(cfg.enabled) }
    var editing by remember { mutableStateOf(false) }
    var held by remember { mutableStateOf(role.isRoleHeld(RoleManager.ROLE_DIALER)) }
    var used by remember { mutableLongStateOf(0L) }
    var ready by remember { mutableStateOf(false) }
    var dialer by remember { mutableStateOf("Current Phone app") }
    var incoming by remember { mutableStateOf(false) }
    var outgoing by remember { mutableStateOf(false) }
    var contacts by remember { mutableStateOf(false) }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){}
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
    OutlinedCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Call limit",style=MaterialTheme.typography.titleMedium)
            if(enabled && ready){
                Text(clockTime(cfg.policy.minutes*60000L-used)+" left · ${cfg.policy.minutes} min daily")
                LinearProgressIndicator(progress={ (used/(cfg.policy.minutes*60000f)).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth())
            }else Text(if(enabled)"Call log needed for daily minutes" else "Off · Incoming and outgoing calls",style=MaterialTheme.typography.bodySmall)
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilledTonalButton({guard {editing=true}}){Text(if(enabled)"Edit limit" else "Set call limit")}
                if(held)TextButton({c.startActivity(Intent(c,PhoneActivity::class.java))}){Text("Dial pad")}
            }
            if(enabled && !held){
                Text("$dialer · New calls only",style=MaterialTheme.typography.bodySmall)
                if (role.isRoleAvailable(RoleManager.ROLE_DIALER)) {
                    Text("To end calls at the limit, make TimeLens your default Phone app.", style=MaterialTheme.typography.bodySmall)
                    OutlinedButton({ c.startActivity(role.createRequestRoleIntent(RoleManager.ROLE_DIALER)) }) {
                        Text("Choose default Phone app")
                    }
                }
                if(!ready)TextButton({permission.launch(Manifest.permission.READ_CALL_LOG)}){Text("Allow call log")}
                for((id,label,active) in listOf(Triple(RoleManager.ROLE_CALL_SCREENING,"Incoming",incoming),
                    Triple(RoleManager.ROLE_CALL_REDIRECTION,"Outgoing",outgoing))){
                    when {
                        active -> Text("$label · On",style=MaterialTheme.typography.labelLarge)
                        role.isRoleAvailable(id) -> OutlinedButton({c.startActivity(role.createRequestRoleIntent(id))},
                            Modifier.fillMaxWidth()){Text("Enable "+label.lowercase()+" limits")}
                        else -> Text("$label · Unavailable on this device")
                    }
                }
                if(incoming && !contacts) TextButton({permission.launch(Manifest.permission.READ_CONTACTS)}){
                    Text("Include incoming calls from contacts")
                }
                if(!ready)Text("If Android denies call history, only the linked phone limit applies.",style=MaterialTheme.typography.bodySmall)
            }
            if(held)TextButton({c.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))}){Text("Change default Phone app")}
        }
    }
    if(!editing)return
    var on by remember {mutableStateOf(true)}
    var minutes by remember {mutableStateOf(cfg.policy.minutes.toString())}
    var follow by remember {mutableStateOf(cfg.policy.followPhone)}
    var numbers by remember {mutableStateOf(cfg.policy.exceptions)}
    var raw by remember {mutableStateOf("")}
    val normalized=cfg.normalize(raw)
    AlertDialog(onDismissRequest={editing=false},title={Text("Daily call limit")},text={
        Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
            SettingSwitch("Limit calls","Connected time only",on){on=it}
            if(on){
                OutlinedTextField(minutes,{minutes=it.filter(Char::isDigit).take(4)},label={Text("Minutes per day")},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),isError=minutes.toIntOrNull() !in 1..1440)
                SettingSwitch("Use phone limit too","Apply the phone allowance to calls",follow){follow=it}
                Text("Always allowed",style=MaterialTheme.typography.titleSmall)
                numbers.sorted().forEach { n ->
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        Text(n,Modifier.weight(1f));TextButton({numbers=numbers-n}){Text("Remove")}
                    }
                }
                OutlinedTextField(raw,{raw=it.take(28)},label={Text("Number with country code")},singleLine=true,
                    keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Phone),isError=raw.isNotBlank() && normalized==null)
                TextButton({normalized?.let { numbers=numbers+it;raw="" }},enabled=normalized!=null){Text("Add number")}
                Text(if(held)"Other calls end at the limit. Emergency calls stay available." else "After the limit, only allowed numbers and emergency calls pass supported filters.",style=MaterialTheme.typography.bodySmall)
                if(!held)Text("Uses completed calls from your call log. Active calls continue.",style=MaterialTheme.typography.bodySmall)
            }else if(held)TextButton({c.startActivity(Intent(android.provider.Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS))}){Text("Change default Phone app")}
        }
    },confirmButton={TextButton({
        if(on)cfg.save(true,CallPolicy(minutes.toInt(),if(normalized!=null)numbers+normalized else numbers,follow))
        else cfg.save(false,cfg.policy)
        enabled=on
        editing=false

    },enabled=!on || (minutes.toIntOrNull() in 1..1440 && (raw.isBlank() || normalized!=null))){Text("Save")}},
    dismissButton={TextButton({editing=false}){Text("Cancel")}})
}

@Composable internal fun CallReportSettings(){
    val c=LocalContext.current
    val cfg=remember {CallSettings(c)}
    var reports by remember {mutableStateOf(cfg.store.getBoolean("reports",false))}
    var granted by remember {mutableStateOf(c.canReadCalls())}
    fun save(value:Boolean){
        reports=value
        cfg.store.edit().putBoolean("reports",value).apply()
    }
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){
        granted=it
        if(it)save(true)
    }
    SettingsGroup("Call analytics"){
        SettingSwitch("Include calls","Time, result, seconds and last four digits",reports){value->
            if(!value)save(false) else if(c.canReadCalls()){granted=true;save(true)}
            else permission.launch(Manifest.permission.READ_CALL_LOG)
        }
        Text("Included in local and connected cloud reports.",style=MaterialTheme.typography.bodySmall)
        if(!granted)Text("Requires Android call log access.",style=MaterialTheme.typography.bodySmall)
    }
}
