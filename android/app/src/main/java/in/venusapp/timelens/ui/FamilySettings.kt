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
    var resume by remember { mutableStateOf(false) }
    var background by remember {mutableStateOf(FamilyService.background(c))}
    val backgroundPermission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        background=it
    }
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        background=FamilyService.background(c)
        onPauseOrDispose {}
    }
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
        store.edit().remove("resume").remove("trail").commit()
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
            Text(when {
                !FamilyService.sharingLocation -> "Location off"
                store.getBoolean("resume",false) -> "Location on until stopped · Resumes after reboot"
                else -> "Location on until stopped · Restart manually after reboot"
            })
            if(FamilyService.sharingLocation)Text("Your parent can see recent locations and receive place alerts.")
            Button({stop(false)}, Modifier.fillMaxWidth()) { Text("Stop sharing") }
        } else {
            if(!paired) {
                Text("Enter the private pairing code from TimeJudge on the parent’s phone.")
                OutlinedTextField(code,{code=it.filterNot(Char::isWhitespace).take(24)},label={Text("Pairing code")},
                    visualTransformation=PasswordVisualTransformation(),singleLine=true,modifier=Modifier.fillMaxWidth())
            }
            SettingSwitch("Share live location", "Until stopped · Includes recent history and place alerts",locate){
                if(it && c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
                    permission.launch(arrayOf(Manifest.permission.ACCESS_COARSE_LOCATION,Manifest.permission.ACCESS_FINE_LOCATION))
                else locate=it
            }
            if (locate) {
                SettingSwitch("Resume after reboot","Restart after the first unlock",resume) { resume=it }
                if(resume && !background) {
                    Text("For automatic restart, open Permissions → Location and choose Allow all the time. You can leave restart off.")
                    OutlinedButton({
                        if(android.os.Build.VERSION.SDK_INT==29)backgroundPermission.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                        else c.startActivity(Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            android.net.Uri.parse("package:"+c.packageName)))
                    }) { Text("Allow background location") }
                }
            }
            Text("Use the ongoing notification to stop sharing at any time.")
            Button({
                if(!FamilyService.allowed(c))notice="Allow notifications first in Permissions."
                else confirm=true
            },enabled=(paired || code.length==24) && (!locate || !resume || background),modifier=Modifier.fillMaxWidth()){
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
            (if(locate)" and precise location until stopped. TimeJudge can save up to 24 hours of locations and send place alerts" else "") +
            (if(locate && resume)". Sharing resumes after reboot" else "") + ". Only pair with someone you trust. Stop from the sharing notification.")},
        confirmButton={ TextButton({
            confirm=false
            runCatching {
                if(!paired)Relay.begin(store,code)
                store.edit().putString("status","Connecting…").apply()
                c.startForegroundService(Intent(c,FamilyService::class.java).setAction("start").putExtra("location",locate).putExtra("resume",locate && resume))
                code=""
                notice=""
            }.onFailure { notice="Could not start sharing. Check the code and permissions." }
        }){Text("Start sharing")} },
        dismissButton={TextButton({confirm=false}){Text("Cancel")}})
}
