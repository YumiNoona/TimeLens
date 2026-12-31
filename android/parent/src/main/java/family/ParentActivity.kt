package family

import androidx.core.net.toUri

import androidx.core.content.edit
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import `in`.venusapp.timelens.ui.*
import androidx.compose.foundation.shape.RoundedCornerShape

import android.app.KeyguardManager
import androidx.lifecycle.lifecycleScope
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import kotlinx.coroutines.*
import org.json.*
import java.util.UUID

internal fun time(ms:Long):String {
    val m=ms/60000
    return if(m<60)"$m min" else "${m/60}h ${m%60}m"
}
internal fun age(ms:Long):String = when {
    ms < -60000 -> "Check device clocks"
    ms<1000 -> "Just now"
    ms<60000 -> "${ms/1000}s ago"
    ms<3600000 -> "${ms/60000} min ago"
    ms<86400000 -> "${ms/3600000} hr ago"
    else -> "${ms/86400000} days ago"
}
private fun JSONArray.rows()=List(length()){getJSONObject(it)}

class ParentActivity:ComponentActivity(){
    private val store by lazy {getSharedPreferences("profiles",0)}
    private fun device(id:String)=getSharedPreferences("pair-$id",0)
    private var unlocked by mutableStateOf(false)
    private fun readSummary(uri: Uri): String {
        val data = requireNotNull(contentResolver.openInputStream(uri)).use {
            val buffer = ByteArray(8192)
            val output = java.io.ByteArrayOutputStream()
            while (true) {
                val count = it.read(buffer)
                if (count < 0) break
                require(output.size() + count <= 8_000_000)
                output.write(buffer, 0, count)
            }
            JSONObject(output.toString("UTF-8"))
        }
        val date = java.time.LocalDate.parse(data.getString("date"))
        val minutes = data.getLong("appMilliseconds") / 60000
        val apps = data.getJSONArray("apps")
        val top = List(apps.length()) { apps.getJSONObject(it) }
            .sortedByDescending { it.getLong("durationMilliseconds") }.take(5)
        return buildString {
            append("$date  ·  ${minutes / 60}h ${minutes % 60}m\n")
            append("${data.getInt("appSwitches")} switches  ·  ${data.getInt("blocks")} blocks")
            top.forEach { append("\n${it.getString("label").take(42)}  ·  ${it.getLong("durationMilliseconds") / 60000} min") }
        }
    }
    private var importId:String?=null
    private var summaryRevision by mutableIntStateOf(0)
    private val picker=registerForActivityResult(ActivityResultContracts.OpenDocument()){uri ->
        val id=importId
        importId=null
        if(id!=null && uri!=null) lifecycleScope.launch {
            runCatching { withContext(Dispatchers.IO){readSummary(uri)} }.onSuccess {
                if(store.contains(id))store.edit { putString("report$id",it) }
                summaryRevision++
            }.onFailure { android.widget.Toast.makeText(this@ParentActivity,"Choose a TimeLens daily JSON report under 8 MB",android.widget.Toast.LENGTH_LONG).show() }
        }
    }
    private val authenticate=registerForActivityResult(ActivityResultContracts.StartActivityForResult()){
        unlocked=it.resultCode==RESULT_OK
    }
    override fun onStop() {
        PlaceService.foreground=false
        unlocked=false
        super.onStop()
    }
    @Suppress("DEPRECATION")
    override fun onCreate(savedInstanceState:Bundle?) {
        super.onCreate(savedInstanceState)
        getSharedPreferences("private_bot",0).edit { clear() }
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        androidx.core.view.WindowCompat.getInsetsController(window,window.decorView).isAppearanceLightStatusBars=false
        setContent {
            MaterialTheme(shapes=Shapes(medium=androidx.compose.foundation.shape.RoundedCornerShape(20.dp),large=androidx.compose.foundation.shape.RoundedCornerShape(26.dp)),colorScheme=judgeScheme) {
                Surface(Modifier.fillMaxSize()) {
                    if(unlocked) Home() else Column(Modifier.safeDrawingPadding().verticalScroll(rememberScrollState()).widthIn(max=520.dp).padding(28.dp),
                        verticalArrangement=Arrangement.spacedBy(18.dp,androidx.compose.ui.Alignment.CenterVertically)){
                        IntroDial()
                        Text("TimeJudge",modifier=Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally),style=MaterialTheme.typography.displaySmall,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                        Text("Map, limits and activity",modifier=Modifier.align(androidx.compose.ui.Alignment.CenterHorizontally),color=Muted)
                        Button({
                            val prompt=getSystemService(KeyguardManager::class.java)
                                .createConfirmDeviceCredentialIntent("TimeJudge","Unlock family controls")
                            if(prompt!=null)authenticate.launch(prompt)
                            else startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))
                        },Modifier.fillMaxWidth()){Icon(Icons.Outlined.Lock,null,Modifier.size(18.dp));Spacer(Modifier.width(8.dp));Text("Unlock TimeJudge")}
                    }
                }
            }
        }
    }

    @Composable private fun Home(){
        val scope=rememberCoroutineScope()
        fun ids()=store.getStringSet("children",emptySet()).orEmpty().sortedBy {store.getString(it,"")}
        var profiles by remember {mutableStateOf(ids())}
        var selected by remember {mutableStateOf(intent.getStringExtra("profile")?.takeIf { it in profiles } ?: profiles.firstOrNull())}
        DisposableEffect(Unit) {
            PlaceService.foreground=true
            if(store.getBoolean("alerts",false) && permitsAlerts() && !PlaceService.running) monitor(true)
            onDispose { PlaceService.foreground=false }
        }
        var section by remember {mutableIntStateOf(if(profiles.isNotEmpty() && intent.getIntExtra("section",0)==2)2 else 0)}
        var add by remember {mutableStateOf(false)}
        var label by remember {mutableStateOf("")}
        var now by remember {mutableLongStateOf(System.currentTimeMillis())}
        val reports=remember {mutableStateMapOf<String,JSONObject>()}
        val errors=remember {mutableStateMapOf<String,String>()}
        val pending=remember {mutableStateMapOf<String,JSONObject>()}
        LaunchedEffect(Unit){while(isActive){now=System.currentTimeMillis();delay(1000)}}
        profiles.forEach { id ->
            LaunchedEffect(id){
                val pair=device(id)
                pair.getString("pending",null)?.let { pending[id]=JSONObject(it) }
                while(isActive) {
                    try {
                        val pendingPair=!pair.contains("secret")
                        val key=pair.getString("secret",null) ?: pair.getString("candidate",null)?.takeIf { pair.getLong("until",0)>System.currentTimeMillis() }
                        val at=System.currentTimeMillis()
                        if(key==null){
                            if(pair.getLong("until",0)>at && pair.getString("invite","")?.length==5) withContext(Dispatchers.IO){Relay.poll(pair)}
                        }else{
                            pair.getString("pending",null)?.let {pending[id]=JSONObject(it)}
                            val cmd=pending[id]
                            if(cmd!=null && at-cmd.getLong("at")>300000) {
                                pending.remove(id)
                                pair.edit { remove("pending") }
                                errors[id]="Change expired without confirmation. Check the limit before retrying."
                            }
                            val message=if(pendingPair)JSONObject().put("ready",pair.getLong("until",0)) else PlaceBook.message(pair,at,false)
                            val data=withContext(Dispatchers.IO){Relay.exchange(key,true,message)}
                            if(data!=null && data.optLong("at") in at-120000..at+90000 &&
                                data.optLong("at") >= (reports[id]?.optLong("at") ?: 0)){
                                if(pendingPair && (!data.has("stats") || !data.has("rules") || !Relay.accept(pair,key))){delay(500);continue}
                                withContext(Dispatchers.IO){PlaceBook.receive(this@ParentActivity,id,key,data,System.currentTimeMillis())}
                                reports[id]=data
                                if(cmd!=null && (data.optLong("ack")>=cmd.getLong("at") ||
                                    data.optString("session")!=cmd.optString("session"))){
                                    if(data.optLong("ack")<cmd.getLong("at"))
                                        errors[id]="Sharing restarted. Review the current limit and try again."
                                    pending.remove(id)
                                    pair.edit { remove("pending") }
                                }
                                if(errors[id]=="Connection interrupted")errors.remove(id)
                            }
                        }
                    } catch(e:CancellationException){ throw e }
                    catch(_:Exception){ errors[id]="Connection interrupted" }
                    delay(if(pending.containsKey(id))2000L else if(pair.contains("secret"))5000L else 2500L)
                }
            }
        }
        val scroll=rememberScrollState()
        LaunchedEffect(section,selected){ scroll.scrollTo(0) }
        val connected=selected?.let { reports.containsKey(it) || device(it).contains("secret") }==true
        val rail=androidx.compose.ui.platform.LocalWindowInfo.current.containerSize.width >= with(androidx.compose.ui.platform.LocalDensity.current) { 720.dp.roundToPx() } && connected
        Row(Modifier.safeDrawingPadding().imePadding()){
        if(rail) JudgeTabs(section,true){section=it}
        Scaffold(Modifier.weight(1f),containerColor=Paper,
            contentWindowInsets=WindowInsets(0,0,0,0),bottomBar={
                if(connected && !rail)
                    JudgeTabs(section){section=it}
            }){ padding ->
        Column(Modifier.padding(padding).fillMaxSize().wrapContentWidth().widthIn(max=760.dp).fillMaxWidth().verticalScroll(scroll).padding(20.dp).sectionEntrance(section,selected),
            verticalArrangement=Arrangement.spacedBy(14.dp)){
            Row(Modifier.fillMaxWidth(),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement=Arrangement.spacedBy(10.dp)){
                BrandMark(38)
                Text("TimeJudge",Modifier.weight(1f),style=MaterialTheme.typography.titleLarge,fontWeight=androidx.compose.ui.text.font.FontWeight.Bold)
                if(profiles.isNotEmpty())FilledTonalButton({add=true}){Icon(Icons.Outlined.PersonAdd,null,Modifier.size(18.dp));Spacer(Modifier.width(6.dp));Text("Add child")}
            }
            if(profiles.isEmpty()){
                Welcome {add=true}
                WidgetShelf()
                TelegramButton()
            }else ProfileStrip(profiles,selected,reports,now,{store.getString(it,"").orEmpty()}){selected=it}
            selected?.let { id -> key(id) {
                val pair=device(id)
                val report=reports[id]
                val paired=pair.contains("secret")
                var deleting by remember {mutableStateOf(false)}
                if(paired && section==0){
                    FamilyOverview(profiles,id,reports,now,{store.getString(it,"").orEmpty()},{selected=it})
                    PlacePanel(id,report,now)
                }
                if(paired && section==3){
                    WidgetShelf()
                    Text("Connections",style=MaterialTheme.typography.headlineSmall)
                    TelegramButton()
                    BackgroundUpdates()
                    MapPermission()
                }
                if(!paired){
                    val seconds=((pair.getLong("until",0)-now+999)/1000).coerceIn(0,180)
                    val candidate=pair.getString("candidate",null)
                    LaunchedEffect(seconds==0L){
                        if(seconds==0L && pair.getLong("until",0)<=System.currentTimeMillis() && !pair.contains("secret"))
                            pair.edit { remove("private").remove("public").remove("candidate").remove("invite") }
                    }
                    PairingPanel(store.getString(id,"").orEmpty(),
                        candidate?.let(Wire::matchNumber) ?: pair.getString("invite","").orEmpty(),
                        seconds,candidate!=null){Relay.begin(pair);errors.remove(id)}
                }else if(section==2) UsageDates(id,report,now)
                else if(section==1 && report==null) Text("Waiting for TimeLens. Controls will appear when the phone connects.")
                else if(section==1 && report!=null){
                    if(pending.containsKey(id)) Text("Sending… Keep TimeJudge open.")
                    else if(report.optString("result").isNotBlank())Text("Last change · "+report.optString("result"))
                    Dashboard(report,now,pending.containsKey(id)){cmd ->
                        pair.edit { putString("pending",cmd.toString()) }
                        errors.remove(id)
                        pending[id]=cmd
                    }
                }
                errors[id]?.let {Text(it,color=MaterialTheme.colorScheme.error)}
                if((section==3 && paired) || !paired){
                if(paired){
                var expand by remember {mutableStateOf(false)}
                Surface(onClick={expand=!expand},shape=RoundedCornerShape(18.dp),color=Panel) {
                    Row(Modifier.fillMaxWidth().padding(16.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically,
                        horizontalArrangement=Arrangement.spacedBy(12.dp)) {
                        Icon(Icons.Outlined.CloudDownload,null,tint=Ink)
                        Text("Drive and saved reports",Modifier.weight(1f))
                        Icon(if(expand) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,null)
                    }
                }
                if(expand) {
                    var link by remember {mutableStateOf(store.getString("link$id","").orEmpty())}
                    val summary=remember(summaryRevision){store.getString("report$id","").orEmpty()}
                    if(summary.isNotEmpty())Text(summary)
                    OutlinedButton({importId=id;picker.launch(arrayOf("application/json","text/plain","application/octet-stream"))}){
                        Text("Import daily JSON summary")
                    }
                    Text("Use a folder privately shared with your account. Keep full backups private.")
                    OutlinedTextField(link,{link=it.trim().take(512)},label={Text("Google Drive folder")},maxLines=2)
                    TextButton({
                        val uri=link.toUri()
                        if(uri.scheme=="https" && uri.host=="drive.google.com" && uri.path.orEmpty().contains("/folders/")){
                            store.edit { putString("link$id",link) }
                            runCatching {startActivity(Intent(Intent.ACTION_VIEW,uri))}.onFailure { errors[id]="Unable to open Drive" }
                        }else errors[id]="Use a Google Drive folder link"
                    }){Text("Save and open folder")}
                }
                }
                TextButton({deleting=true}){Text("Remove profile",color=MaterialTheme.colorScheme.error)}
                if(deleting)LensDialog(DialogMark.Delete,onDismissRequest={deleting=false},title={Text("Remove this device?")},
                    text={Text("Stop sharing in TimeLens too. Existing limits stay in place.")},
                    confirmButton={TextButton({
                        val secret=pair.getString("secret",null)
                        synchronized(PlaceBook){ Tracks.get(this@ParentActivity).forget(id); synchronized(Relay){pair.edit(commit = true) { clear() }} }
                        if(secret!=null)scope.launch(Dispatchers.IO){runCatching {Relay.exchange(secret,true,null,true)}}
                        store.edit { remove(id).remove("report$id").remove("link$id")
                            .putStringSet("children",profiles.toSet()-id) }
                        profiles=ids()
                        if(profiles.isEmpty())monitor(false)
                        selected=profiles.firstOrNull()
                        reports.remove(id)
                        pending.remove(id)
                    }){Text("Remove")}},dismissButton={TextButton({deleting=false}){Text("Cancel")}})
                }
            }}
        }
        }
        }
        if(add)LensDialog(DialogMark.AddPerson,onDismissRequest={add=false},title={Text("Add a child")},
            text={OutlinedTextField(label,{label=it.take(24)},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),label={Text("Nickname")},singleLine=true)},
            confirmButton={TextButton({
                val id=UUID.randomUUID().toString()
                Relay.begin(device(id))
                store.edit { putString(id,label.trim()).putStringSet("children",profiles.toSet()+id) }
                selected=id
                section=0
                profiles=ids()
                label=""
                add=false
            },enabled=label.isNotBlank() && profiles.none {store.getString(it,"").equals(label.trim(),true)}){Text("Create code")}},
            dismissButton={TextButton({add=false}){Text("Cancel")}})
    }

    @Composable private fun Dashboard(report:JSONObject, now:Long, waiting:Boolean, send:(JSONObject)->Unit){
        val fresh=now-report.optLong("at") in -60000L..60000L
        var editing by remember {mutableStateOf<JSONObject?>(null)}
        if(!fresh)Text("Stale data · Check the connection and sharing notification.",color=MaterialTheme.colorScheme.error)
        Text("Time limits",style=MaterialTheme.typography.headlineSmall)
        report.optJSONObject("stats")?.let { SummaryBanner("Phone use today",time(it.optLong("total")),if(fresh)"Connected" else "Last report") }
        if(!report.optBoolean("blocking") || !report.optBoolean("service"))Text("Enable blocking and Accessibility in TimeLens.",color=MaterialTheme.colorScheme.error)
        if(report.optBoolean("allowLock")){
            val locked=report.optLong("familyLock")>now
            FilledTonalButton({
                send(JSONObject().put("session",report.getString("session")).put("id","familyLock")
                    .put("mode","lock").put("value",if(locked)0 else 30).put("at",System.currentTimeMillis()))
            },enabled=fresh && !waiting && (locked || report.optBoolean("blocking") && report.optBoolean("service"))){
                Text(if(locked)"End family break" else "Pause apps for 30 min")
            }
        }
        val rules=report.getJSONArray("rules").rows()
        if(rules.isEmpty())Text("Add a phone or app group limit in TimeLens → Block.")
        rules.forEach { b ->
            val used=b.getLong("used")
            val cap=b.getInt("limit")
            OutlinedCard(Modifier.fillMaxWidth()){
                Column(Modifier.padding(15.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                        Text(b.getString("name"),Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                        TextButton({editing=b},enabled=fresh && !waiting){Text("Change")}
                    }
                    Text(when {
                        !b.getBoolean("enabled") -> "Paused or disabled"
                        used<0 -> "Outside schedule or usage unavailable"
                        else -> "${time(used)} used · $cap min allowed"
                    })
                    if(used>=0 && cap>0){
                        val fraction by androidx.compose.animation.core.animateFloatAsState(
                            (used/(cap*60000f)).coerceIn(0f,1f),label="Time used")
                        LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth().height(9.dp),
                            color=if(fraction>=.9f)Color(0xffffb999) else Ink)
                        Text(time((cap*60000L-used).coerceAtLeast(0))+" left",color=Mint)
                    }
                }
            }
        }
        editing?.let { b ->
            var minutes by remember {mutableStateOf(b.getInt("base").toString())}
            fun change(mode:String,value:Int) {
                if(!fresh || waiting)return
                send(JSONObject().put("session",report.getString("session")).put("id",b.getString("id")).put("mode",mode).put("value",value).put("at",System.currentTimeMillis()))
                editing=null
            }
            LensDialog(DialogMark.Timer,onDismissRequest={editing=null},title={Text(b.getString("name"))},text={
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(12.dp)){
                    Row(horizontalArrangement=Arrangement.spacedBy(6.dp)) {
                        for (n in listOf(30,60,120,180)) {
                            Surface(onClick={minutes=n.toString()},modifier=Modifier.weight(1f),
                                shape=RoundedCornerShape(12.dp),
                                color=if(minutes==n.toString()) Ink else MaterialTheme.colorScheme.surfaceContainerHighest,
                                contentColor=if(minutes==n.toString()) Paper else Mint) {
                                Box(Modifier.height(44.dp),contentAlignment=androidx.compose.ui.Alignment.Center) {
                                    Text(if(n==30)"30m" else "${n/60}h")
                                }
                            }
                        }
                    }
                    OutlinedTextField(minutes,{minutes=it.filter(Char::isDigit).take(4)},modifier=Modifier.fillMaxWidth(),shape=RoundedCornerShape(14.dp),label={Text("Daily minutes")},
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true)
                    Text("Saving resets today’s bonus.",style=MaterialTheme.typography.bodySmall)
                    HorizontalDivider()
                    Text("Apply a bonus now",style=MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        listOf(15,30,60).forEach { n -> OutlinedButton({change("bonus",n)},enabled=fresh,
                            modifier=Modifier.weight(1f),contentPadding=PaddingValues(6.dp)){Text("+$n min")} }
                    }
                    TextButton({change("bonus",-1)},enabled=fresh){Text("Pause until midnight")}
                    TextButton({change("bonus",0)},enabled=fresh){Text("Restore regular schedule")}
                }
            },confirmButton={TextButton({change("limit",minutes.toInt())},enabled=fresh && minutes.toIntOrNull() in 1..1440){Text("Save limit")}},
                dismissButton={TextButton({editing=null}){Text("Cancel")}})
        }
    }
}
