package `in`.venusapp.timelens.ui

import androidx.core.content.edit
import family.commitChecked

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import family.Relay
import family.Wire
import kotlinx.coroutines.*
import `in`.venusapp.timelens.platform.AppBlockService
import `in`.venusapp.timelens.platform.FamilyService

@Composable
internal fun FamilySettings(model:AppModel, page:SettingsPage, open:(SettingsPage)->Unit) {
    val c=LocalContext.current
    val store=remember { c.getSharedPreferences("family",0) }
    val cloud=remember { `in`.venusapp.timelens.platform.CloudFamily(c.applicationContext) }
    var telegram by remember {mutableStateOf(cloud.connected)}
    var paired by remember { mutableStateOf(store.contains("secret")) }
    var active by remember { mutableStateOf(FamilyService.active) }
    var allowLock by remember {mutableStateOf(store.getBoolean("allowLock",false))}
    var locate by remember { mutableStateOf(FamilyService.sharingLocation) }
    var resume by remember { mutableStateOf(store.getBoolean("resume",false)) }
    var enableLocation by remember {mutableStateOf(false)}
    var background by remember {mutableStateOf(FamilyService.background(c))}
    androidx.lifecycle.compose.LifecycleResumeEffect(Unit) {
        background=FamilyService.background(c)
        onPauseOrDispose {}
    }
    var code by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf("") }
    var notice by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("") }
    var result by remember { mutableStateOf("") }
    var confirm by remember { mutableStateOf(false) }
    var proposal by remember { mutableStateOf<Relay.Proposal?>(null) }
    var checking by remember { mutableStateOf(false) }
    var now by remember {mutableLongStateOf(System.currentTimeMillis())}
    val scope=rememberCoroutineScope()
    LaunchedEffect(Unit) {
        while(true){
            now=System.currentTimeMillis()
            active=FamilyService.active
            paired=store.contains("secret")
            telegram=cloud.connected
            result=store.getString("result","").orEmpty()
            status=store.getString("status","").orEmpty()
            delay(1000)
        }
    }
    fun stop(unpair:Boolean) {
        val secret=store.getString("secret",null)
        store.edit(commit = true) { remove("resume").remove("trail") }
        family.Tracks.get(c).clear("self")
        c.stopService(Intent(c,FamilyService::class.java))
        locate=false
        if(unpair) {
            synchronized(Relay){store.edit(commit = true) { clear() }}
            AppBlockService.changed(c)
            model.refresh(force=true)
            notice="Disconnected. Daily limits already applied stay on this phone."
        }
        if(secret!=null)scope.launch(Dispatchers.IO) {
            runCatching { Relay.exchange(secret,false,null,clear=true) }
        }
    }
    val addJudge = page == SettingsPage.Judge && !paired
    val ready = paired || (telegram && !addJudge)
    if (active || notice.isNotEmpty()) SettingsGroup("Sharing status") {
        if(active) {
            Text(status.ifBlank { "Connecting…" })
            Button({ stop(false); enableLocation=false }, Modifier.fillMaxWidth(),enabled=!checking) { Text("Stop sharing") }
        }
        if (notice.isNotEmpty()) Text(notice)
    }
    if(page == SettingsPage.Telegram) TelegramLink(cloud,now,active){
        if(active)stop(false)
        telegram=cloud.connected
        if (telegram) open(SettingsPage.Family)
    }
    if(page == SettingsPage.Judge && paired) SettingsGroup("TimeJudge") {
        Text("Connected. Use Sharing controls to manage location and pauses.")
        TextButton({stop(true);paired=false}) { Text("Unpair TimeJudge and stop sharing") }
    }
    if(page == SettingsPage.Family || addJudge) SettingsGroup(if(addJudge)"Pair TimeJudge" else "Sharing controls") {
        if(!addJudge) {
            SettingSwitch("Let a parent pause apps","Up to 2 hours. Calls and safety apps stay available.",allowLock) {
                allowLock=it
                store.edit {
                    putBoolean("allowLock",it)
                    if(!it) remove("familyLock")
                }
                AppBlockService.changed(c)
            }
        }
        if(!ready && !addJudge) {
            Text("Connect Telegram or TimeJudge first.")
        } else {
            Text("A connected parent can see up to 500 days of usage, top apps and visits and adjust limits. Telegram uses the access you select.", style=MaterialTheme.typography.bodySmall)
            if(!FamilyService.allowed(c))Text("Enable notifications in Permissions before sharing.")
            if(active && !addJudge && !enableLocation) {
                Text(when {
                    !FamilyService.sharingLocation -> "Location off"
                    store.getBoolean("resume",false) -> "Location on until stopped · Resumes after reboot"
                    else -> "Location on until stopped · Restart manually after reboot"
                })
                if(FamilyService.sharingLocation)Text("Your parent can see 500 days of locations and receive place alerts.")
                if(!FamilyService.sharingLocation)OutlinedButton({
                    if(c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED) {
                        locate=true
                        enableLocation=true
                    } else open(SettingsPage.Access)
                },Modifier.fillMaxWidth()){Text("Enable live location")}

            } else {
                if(enableLocation)TextButton({enableLocation=false;locate=false}){Text("Cancel")}
                if(!ready) {
                    Text("Enter the 5-character code from TimeJudge.")
                    OutlinedTextField(code,{code=it.uppercase().filter { ch -> ch in Wire.alphabet }.take(5)},label={Text("Pairing code")},
                        enabled=!checking,singleLine=true,modifier=Modifier.fillMaxWidth())
                }
                if(!active || enableLocation)SettingSwitch("Share live location", "Until stopped · 500-day history and place alerts",locate){
                    if(it && c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)
                        open(SettingsPage.Access)
                    else locate=it
                }
                if (locate && (!active || enableLocation)) {
                    SettingSwitch("Resume after reboot","Restart after the first unlock",resume) { resume=it }
                    if(resume && !background) {
                        Text("For automatic restart, open Permissions → Location and choose Allow all the time. You can leave restart off.")
                        OutlinedButton({open(SettingsPage.Access)}) { Text("Open permissions") }
                    }
                }
                Text("Use the ongoing notification to stop sharing at any time.")
                Button({
                    if(!FamilyService.allowed(c))open(SettingsPage.Access)
                    else if(ready)confirm=true else scope.launch {
                        checking=true
                        notice=""
                        try {
                            proposal=withContext(Dispatchers.IO){ Relay.propose(code) }
                            confirm=true
                        } catch(e:CancellationException){throw e}
                        catch(_:Exception){notice="Code unavailable. Keep TimeJudge open and try a fresh code."}
                        finally {checking=false}
                    }
                },enabled=!checking && (!enableLocation || locate) && (ready || code.length==5) && (!locate || !resume || background),modifier=Modifier.fillMaxWidth()){
                    Text(if(!FamilyService.allowed(c))"Open permissions" else if(enableLocation)"Enable live location" else if(ready)"Start sharing" else if(checking)"Connecting…" else "Check code")
                }
            }

            if(result.isNotEmpty()) {
                Text("Last change · $result")
            }
        }
        TextButton({open(SettingsPage.Access)}) { Text("Permissions") }
    }
    if(confirm) LensDialog(DialogMark.People, onDismissRequest={confirm=false;proposal=null},title={Text(if(telegram && (paired || addJudge))"Share with both?" else if(telegram)"Share with Telegram?" else "Share with TimeJudge?")},
        text={Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
            proposal?.let {
                Text(Wire.matchNumber(it.secret),style=MaterialTheme.typography.headlineLarge)
                Text(if(now>=it.until)"Expired. Get a new code." else "Continue only if TimeJudge shows the same number.")
            }
            Text("The paired parent can change your time limits and see your usage" +
            (if(locate)" and precise location until stopped" else "") +
            (if(locate && (paired || addJudge || !telegram))". TimeJudge can save up to 500 days of locations and send place alerts" else "") +
            (if(locate && resume)". Sharing resumes after reboot" else "") + ". Only pair with someone you trust. Stop from the sharing notification.")}},
        confirmButton={ TextButton({
            confirm=false
            runCatching {
                if(!ready){
                    val verified=requireNotNull(proposal)
                    check(System.currentTimeMillis()<verified.until)
                    check(store.commitChecked { putString("secret",verified.secret).remove("invite").remove("private").remove("public") })
                    proposal=null
                }
                store.edit { putString("status","Connecting…") }
                c.startForegroundService(Intent(c,FamilyService::class.java).setAction("start").putExtra("location",locate).putExtra("resume",locate && resume))
                code=""
                if (addJudge) open(SettingsPage.Family)
                enableLocation=false
                notice=""
            }.onFailure { notice="Could not start sharing. Check the code and permissions." }
        },enabled=ready || (proposal?.until ?: 0)>now){Text(if(enableLocation)"Enable live location" else if(ready)"Start sharing" else "Numbers match · Share")} },
        dismissButton={TextButton({confirm=false;proposal=null}){Text("Cancel")}})
}
