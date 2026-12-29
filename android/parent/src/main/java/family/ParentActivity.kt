package family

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
import kotlinx.coroutines.*
import org.json.*
import java.util.UUID

private fun time(ms:Long):String {
    val m=ms/60000
    return if(m<60)"$m min" else "${m/60}h ${m%60}m"
}
private fun age(ms:Long):String = when {
    ms < -60000 -> "Check device clocks"
    ms<1000 -> "Just now"
    ms<60000 -> "${ms/1000}s ago"
    ms<3600000 -> "${ms/60000} min ago"
    else -> "Offline"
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
                if(store.contains(id))store.edit().putString("report$id",it).apply()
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
        window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        setContent {
            MaterialTheme(colorScheme=lightColorScheme(primary=Color(0xff125548),
                surface=Color(0xfff7faf7),background=Color(0xfff7faf7),
                primaryContainer=Color(0xffc5f1de),onPrimaryContainer=Color(0xff082f27))) {
                Surface(Modifier.fillMaxSize()) {
                    if(unlocked) Home() else Column(Modifier.safeDrawingPadding().padding(28.dp),
                        verticalArrangement=Arrangement.spacedBy(18.dp,androidx.compose.ui.Alignment.CenterVertically)){
                        Text("TimeJudge",style=MaterialTheme.typography.displaySmall)
                        Text("Use your phone’s screen lock to view family activity and manage limits.")
                        Button({
                            val prompt=getSystemService(KeyguardManager::class.java)
                                .createConfirmDeviceCredentialIntent("TimeJudge","Unlock family controls")
                            if(prompt!=null)authenticate.launch(prompt)
                            else startActivity(Intent(android.provider.Settings.ACTION_SECURITY_SETTINGS))
                        },Modifier.fillMaxWidth()){Text("Unlock with screen lock")}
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
                        val key=pair.getString("secret",null)
                        val at=System.currentTimeMillis()
                        if(key==null){
                            if(pair.getLong("until",0)>at) withContext(Dispatchers.IO){Relay.pair(pair,true)}
                        }else{
                            val cmd=pending[id]
                            if(cmd!=null && at-cmd.getLong("at")>300000) {
                                pending.remove(id)
                                pair.edit().remove("pending").apply()
                                errors[id]="Change expired without confirmation. Check the limit before retrying."
                            }
                            val message=PlaceBook.message(pair,at,false)
                            val data=withContext(Dispatchers.IO){Relay.exchange(key,true,message)}
                            if(data!=null && data.optLong("at") in at-120000..at+90000 &&
                                data.optLong("at") >= (reports[id]?.optLong("at") ?: 0)){
                                PlaceBook.receive(this@ParentActivity,id,key,data,System.currentTimeMillis())
                                reports[id]=data
                                if(cmd!=null && (data.optLong("ack")>=cmd.getLong("at") ||
                                    data.optString("session")!=cmd.optString("session"))){
                                    if(data.optLong("ack")<cmd.getLong("at"))
                                        errors[id]="Sharing restarted. Review the current limit and try again."
                                    pending.remove(id)
                                    pair.edit().remove("pending").apply()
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
        Column(Modifier.safeDrawingPadding().imePadding().verticalScroll(rememberScrollState()).padding(18.dp),
            verticalArrangement=Arrangement.spacedBy(14.dp)){
            Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                Text("TimeJudge",style=MaterialTheme.typography.headlineLarge)
                TextButton({add=true}){Text("+ Add child")}
            }
            if(profiles.isEmpty()){
                Text("Family overview",style=MaterialTheme.typography.headlineSmall)
                Text("Add one profile per child. Use the pairing code in TimeLens → Settings → Family on their phone.")
            }
            profiles.chunked(2).forEach { row ->
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    row.forEach {id ->
                        val report=reports[id]
                        val total=report?.optJSONObject("stats")?.optLong("total",-1) ?: -1
                        val bg=if(selected==id)MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant
                        Card({selected=id},Modifier.weight(1f),colors=CardDefaults.cardColors(containerColor=bg)){
                            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(5.dp)){
                                Text(store.getString(id,"").orEmpty(),style=MaterialTheme.typography.titleMedium,maxLines=1)
                                Text(if(total<0)"—" else time(total),style=MaterialTheme.typography.headlineSmall)
                                Text(if(report==null)"Waiting for device" else age(now-report.optLong("at")),style=MaterialTheme.typography.labelMedium)
                            }
                        }
                    }
                }
            }
            selected?.let { id -> key(id) {
                val pair=device(id)
                val report=reports[id]
                val paired=pair.contains("secret")
                var deleting by remember {mutableStateOf(false)}
                if(paired) PlacePanel(id,report,now)
                if(!paired){
                    Text("Pair this phone",style=MaterialTheme.typography.titleLarge)
                    if(pair.getLong("until",0)>now) {
                        Text("On the child’s phone open TimeLens → Settings → Family. Enter this private code, choose sharing options and tap Pair. Stay here until connected.")
                        Text(pair.getString("invite","").orEmpty().chunked(6).joinToString("  "),
                            style=MaterialTheme.typography.titleMedium.copy(fontFamily=androidx.compose.ui.text.font.FontFamily.Monospace))
                        Text("Expires in ${(pair.getLong("until",0)-now)/1000}s · Keep private")
                    }else Button({ Relay.begin(pair,Wire.invite()) }){ Text("Create pairing code") }
                }else if(report==null) Text("Paired · Waiting for TimeLens to start sharing")
                else {
                    if(pending.containsKey(id)) Text("Pending · Keep TimeJudge open until confirmed")
                    else if(report.optString("result").isNotBlank())Text("Last change · "+report.optString("result"))
                    Dashboard(report,now,pending.containsKey(id)){cmd ->
                        pair.edit().putString("pending",cmd.toString()).apply()
                        errors.remove(id)
                        pending[id]=cmd
                    }
                }
                errors[id]?.let {Text(it,color=MaterialTheme.colorScheme.error)}
                var expand by remember {mutableStateOf(false)}
                TextButton({expand=!expand}){ Text(if(expand)"Hide saved reports" else "Drive and saved reports") }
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
                        val uri=Uri.parse(link)
                        if(uri.scheme=="https" && uri.host=="drive.google.com" && uri.path.orEmpty().contains("/folders/")){
                            store.edit().putString("link$id",link).apply()
                            runCatching {startActivity(Intent(Intent.ACTION_VIEW,uri))}.onFailure { errors[id]="Unable to open Drive" }
                        }else errors[id]="Use a Google Drive folder link"
                    }){Text("Save and open folder")}
                }
                TextButton({deleting=true}){Text("Remove profile")}
                if(deleting)AlertDialog(onDismissRequest={deleting=false},title={Text("Remove this device?")},
                    text={Text("Also stop sharing in TimeLens on the child’s phone. Applied daily limits stay in place.")},
                    confirmButton={TextButton({
                        val secret=pair.getString("secret",null)
                        synchronized(PlaceBook){ synchronized(Relay){pair.edit().clear().commit()} }
                        if(secret!=null)scope.launch(Dispatchers.IO){runCatching {Relay.exchange(secret,true,null,true)}}
                        store.edit().remove(id).remove("report$id").remove("link$id")
                            .putStringSet("children",profiles.toSet()-id).apply()
                        profiles=ids()
                        if(profiles.isEmpty())monitor(false)
                        selected=profiles.firstOrNull()
                        reports.remove(id)
                        pending.remove(id)
                    }){Text("Remove")}},dismissButton={TextButton({deleting=false}){Text("Cancel")}})
            }}
        }
        if(add)AlertDialog(onDismissRequest={add=false},title={Text("New child profile")},
            text={OutlinedTextField(label,{label=it.take(24)},label={Text("Nickname")},singleLine=true)},
            confirmButton={TextButton({
                val id=UUID.randomUUID().toString()
                Relay.begin(device(id),Wire.invite())
                store.edit().putString(id,label.trim()).putStringSet("children",profiles.toSet()+id).apply()
                selected=id
                profiles=ids()
                label=""
                add=false
            },enabled=label.isNotBlank() && profiles.none {store.getString(it,"").equals(label.trim(),true)}){Text("Add")}},
            dismissButton={TextButton({add=false}){Text("Cancel")}})
    }

    @Composable private fun Dashboard(report:JSONObject, now:Long, waiting:Boolean, send:(JSONObject)->Unit){
        val fresh=now-report.optLong("at") in -60000L..60000L
        var editing by remember {mutableStateOf<JSONObject?>(null)}
        if(!fresh)Text("Stale data · Check the connection and sharing notification.",color=MaterialTheme.colorScheme.error)
        val point=report.optJSONObject("fix")
        Text("Location",style=MaterialTheme.typography.titleLarge)
        if(!report.optBoolean("location"))Text("Location sharing is off on this phone.")
        else if(!fresh || point==null || now-point.optLong("at") !in -60000..90000L)Text("Waiting for a fresh location…")
        else {
            val lat=point.getDouble("lat")
            val lon=point.getDouble("lon")
            Text("±${point.optInt("accuracy")} m  ·  ${age(now-point.optLong("at"))}")
            Text("%.5f, %.5f".format(java.util.Locale.US,lat,lon))
            LocationMap(lat,lon)
        }
        HorizontalDivider()
        Text("Time limits",style=MaterialTheme.typography.titleLarge)
        if(!report.optBoolean("blocking") || !report.optBoolean("service"))Text("Enable blocking and Accessibility in TimeLens.",color=MaterialTheme.colorScheme.error)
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
                    if(used>=0)LinearProgressIndicator(progress={ (used/(cap*60000f)).coerceIn(0f,1f) },modifier=Modifier.fillMaxWidth())
                }
            }
        }
        val stats=report.getJSONObject("stats")
        Text("App usage  ·  "+stats.optString("day","Today"),style=MaterialTheme.typography.titleLarge)
        if(!stats.has("apps"))Text("Usage access is off.")
        stats.optJSONArray("apps")?.rows()?.forEach { row ->
            Row(Modifier.fillMaxWidth()){
                Text(row.optString("name"),Modifier.weight(1f),maxLines=1)
                Text("${row.optInt("visits")} visits  ·  ${time(row.getLong("ms"))}")
            }
        }
        editing?.let { b ->
            var minutes by remember {mutableStateOf(b.getInt("base").toString())}
            fun change(mode:String,value:Int) {
                if(!fresh || waiting)return
                send(JSONObject().put("session",report.getString("session")).put("id",b.getString("id")).put("mode",mode).put("value",value).put("at",System.currentTimeMillis()))
                editing=null
            }
            AlertDialog(onDismissRequest={editing=null},title={Text(b.getString("name"))},text={
                Column(Modifier.verticalScroll(rememberScrollState()),verticalArrangement=Arrangement.spacedBy(10.dp)){
                    OutlinedTextField(minutes,{minutes=it.filter(Char::isDigit).take(4)},label={Text("Daily limit in minutes")},
                        keyboardOptions=KeyboardOptions(keyboardType=KeyboardType.Number),singleLine=true)
                    Text("Saving the daily limit clears today’s bonus.")
                    HorizontalDivider()
                    Text("Set today’s bonus")
                    Row(horizontalArrangement=Arrangement.spacedBy(4.dp)){
                        listOf(15,30,60).forEach { n -> OutlinedButton({change("bonus",n)},enabled=fresh,
                            contentPadding=PaddingValues(10.dp)){Text("+$n min")} }
                    }
                    TextButton({change("bonus",-1)},enabled=fresh){Text("Pause this limit until midnight")}
                    TextButton({change("bonus",0)},enabled=fresh){Text("Restore regular schedule")}
                }
            },confirmButton={TextButton({change("limit",minutes.toInt())},enabled=fresh && minutes.toIntOrNull() in 1..1440){Text("Save daily limit")}},
                dismissButton={TextButton({editing=null}){Text("Cancel")}})
        }
    }
}
