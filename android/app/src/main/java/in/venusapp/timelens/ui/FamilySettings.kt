package `in`.venusapp.timelens.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import family.Relay
import kotlinx.coroutines.*
import `in`.venusapp.timelens.platform.AppBlockService
import `in`.venusapp.timelens.platform.FamilyService

@Composable
internal fun FamilySettings(model:AppModel, open:(SettingsPage)->Unit) {
    val c=LocalContext.current
    val store=remember { c.getSharedPreferences("family",0) }
    var paired by remember { mutableStateOf(store.contains("secret")) }
    var active by remember { mutableStateOf(FamilyService.active) }
    var locate by remember { mutableStateOf(false) }
    var code by remember { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    val scope=rememberCoroutineScope()
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        locate=it[Manifest.permission.ACCESS_FINE_LOCATION]==true
        if(!locate)notice="Choose Precise in Android location permissions to share location."
    }
    LaunchedEffect(Unit) {
        while(true){
            active=FamilyService.active
            paired=store.contains("secret")
            result=store.getString("result","").orEmpty()
            status=store.getString("status","").orEmpty()
            delay(1000)
        }
    }
    fun stop(unpair:Boolean) {
        val secret=store.getString("secret",null)
        c.stopService(Intent(c,FamilyService::class.java))
        locate=false
        if(unpair) {
            synchronized(Relay){store.edit().clear().commit()}
            AppBlockService.changed(c)
            model.refresh(force=true)
            notice="Disconnected. Daily limits already applied stay on this phone."
        }
        if(secret!=null)scope.launch(Dispatchers.IO) {
            runCatching { Relay.exchange(secret,false,null,clear=true) }
        }
    }
    SettingsGroup("TimeJudge") {
        Text(when {active -> status.ifBlank { "Connecting…" }; paired -> "Paired · Sharing off";else -> "Not paired"})
        Text("A paired parent sees today’s app totals, top apps, visits and limits. They can adjust existing allowances directly.")
        if(active) {
            Text(if(FamilyService.sharingLocation)"Location is shared for up to 8 hours." else "Location off")
            Button({stop(false)}, Modifier.fillMaxWidth()) { Text("Stop sharing") }
        } else {
            if(!paired) {
                Text("Enter the private pairing code from TimeJudge on the parent’s phone.")
                OutlinedTextField(code,{code=it.filterNot(Char::isWhitespace).take(24)},label={Text("Pairing code")},
                    visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
            }
            SettingSwitch("Share live location", "Optional · Up to 8 hours per session",locate){
                if(it && c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
                    permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION))
                else locate=it
            }
            Text("Sharing shows an ongoing notification. Stop there at any time. Restart sharing here after a reboot.")
            Button({
                if(!FamilyService.allowed(c))notice="Allow notifications first in Permissions."
                else confirm=true
            },enabled=paired || code.length==24,modifier=Modifier.fillMaxWidth()){
                Text(if(paired)"Start sharing" else "Pair and start sharing")
            }
        }
        if(result.isNotEmpty()) Text("Last change · $result")
        if(notice.isNotEmpty()) Text(notice)
        if(paired) TextButton({stop(true)}) { Text("Unpair TimeJudge") }
        TextButton({open(SettingsPage.Access)}) { Text("Permissions") }
    }
    if(confirm) AlertDialog(onDismissRequest={confirm=false},title={Text("Share with TimeJudge?")},
        text={Text("The paired parent can change your time limits and see your usage" +
            (if(locate)" and precise location" else "") + ". Only pair with someone you trust. Stop from the sharing notification.")},
        confirmButton={ TextButton({
            confirm=false
            runCatching {
                if(!paired)Relay.begin(store,code)
                store.edit().putString("status","Connecting…").apply()
                c.startForegroundService(Intent(c,FamilyService::class.java).setAction("start").putExtra("location",locate))
                code=""
                notice=""
            }.onFailure { notice="Could not start sharing. Check the code and permissions." }
        }){Text("Start sharing")} },
        dismissButton={TextButton({confirm=false}){Text("Cancel")}})
}
