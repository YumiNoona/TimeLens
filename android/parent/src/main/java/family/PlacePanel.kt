package family

import androidx.core.content.edit
import `in`.venusapp.timelens.ui.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*

import android.Manifest
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import org.json.JSONObject
import org.json.JSONArray

@Composable internal fun PlacePanel(id:String,report:JSONObject?,now:Long){
    val c=LocalContext.current
    val s=c.pair(id)
    var expanded by remember {mutableStateOf(false)}
    var history by remember {mutableStateOf(false)}
    var save by remember {mutableStateOf<Position?>(null)}
    var selected by remember {mutableStateOf<Position?>(null)}
    var clear by remember {mutableStateOf(false)}
    var error by remember {mutableStateOf("")}
    val current=report?.optJSONObject("fix")?.let(Trail::point)?.takeIf { it.valid(now) }
    val enabled=c.profiles().getBoolean("alerts",false)
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){
        if(it){c.monitor(true);error=""}else error="Allow TimeJudge notifications in Android settings."
    }
    fun start(){
        when {
            c.permitsAlerts() -> {c.monitor(true);error=""}
            Build.VERSION.SDK_INT>=33 -> permission.launch(Manifest.permission.POST_NOTIFICATIONS)
            else -> error="Allow TimeJudge notifications in Android settings."
        }
    }
    val places=PlaceBook.all(s)
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        OutlinedButton({expanded=!expanded},Modifier.weight(1f)){Text("Places (${places.size})")}
        OutlinedButton({history=true},Modifier.weight(1f)){Text("Trips & stays")}
    }
    if(expanded){
        OutlinedCard(Modifier.fillMaxWidth()){
            Column(Modifier.padding(14.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Place alerts",style=MaterialTheme.typography.titleMedium)
                Text("Save the phone’s current position or choose a point from History.",style=MaterialTheme.typography.bodySmall)
                Button({save=current},enabled=current!=null && current.accuracy<=100,modifier=Modifier.fillMaxWidth()){Text("Save current location")}
                if(current!=null && current.accuracy>100) Text("Wait for a more precise fix.")
                for(place in places){
                    HorizontalDivider()
                    val name=place.getString("name")
                    Text("$name  ·  ${place.getInt("radius")} m",style=MaterialTheme.typography.titleMedium)
                    Text(listOfNotNull(if(place.optBoolean("arrive"))"Arrival" else null,
                        if(place.optBoolean("leave"))"Departure" else null).joinToString(" + "))
                    TextButton({PlaceBook.save(s,place,true)}){Text("Remove $name")}
                }
                if(places.isNotEmpty() || enabled){
                    val active=enabled && c.permitsAlerts() && PlaceService.running
                    Text(if(active)"Alerts on for all profiles" else "Alerts off",style=MaterialTheme.typography.labelLarge)
                    FilledTonalButton({if(active)c.monitor(false) else start()}){
                        Text(if(active)"Stop background updates" else "Enable place alerts")
                    }
                }
                if(error.isNotEmpty()){
                    Text(error)
                    TextButton({c.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                        .putExtra(Settings.EXTRA_APP_PACKAGE,c.packageName))}){Text("Notification settings")}
                }
            }
        }
    }
    if(history)HistoryPanel(id,now,{history=false},{clear=true},{selected=it})
    if(clear)LensDialog(DialogMark.Delete,onDismissRequest={clear=false},title={Text("Clear this profile’s history?")},
        text={Text("Saved places stay. Earlier samples will be ignored on this parent phone.")},
        confirmButton={TextButton({
            synchronized(PlaceBook){Tracks.get(c).clear(id);s.edit { remove("trail").remove("events").remove("lastFix").remove("fixTime").putLong("clearBefore",now).putLong("through",now) }}
            clear=false;history=false
        }){Text("Clear")}},dismissButton={TextButton({clear=false}){Text("Cancel")}})
    selected?.let { p ->
        LensDialog(DialogMark.Place,onDismissRequest={selected=null},title={Text(PlaceBook.stamp(p.at))},
            text={
                Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(8.dp)){
                    Text("%.5f, %.5f · ±%d m".format(java.util.Locale.US,p.lat,p.lon,p.accuracy))
                    LocationMap(p.lat,p.lon)
                }
            },confirmButton={TextButton({selected=null;history=false;save=p},enabled=p.accuracy<=100){Text("Save place")}},
            dismissButton={TextButton({selected=null}){Text("Back")}})
    }
    save?.let { p ->
        var name by remember {mutableStateOf("Home")}
        var radius by remember {mutableIntStateOf(200)}
        var arrive by remember {mutableStateOf(true)}
        var leave by remember {mutableStateOf(true)}
        val exists=places.any { it.getString("name").equals(name.trim(),true) }
        LensDialog(DialogMark.Place,onDismissRequest={save=null},title={Text("Save place")},text={
            Column(Modifier.fillMaxWidth(),verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("%.5f, %.5f · ±%d m".format(java.util.Locale.US,p.lat,p.lon,p.accuracy))
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                    listOf("Home","School").forEach { n -> FilterChip(name==n,{name=n},{Text(n)},leadingIcon={ Icon(if(n=="Home") Icons.Outlined.Home else Icons.Outlined.School,null,Modifier.size(17.dp)) }) }
                }
                OutlinedTextField(name,{name=it.take(28)},singleLine=true,label={Text("Place name")})
                Text("Radius · $radius m")
                Slider(radius.toFloat(),{radius=(it/50).toInt()*50},valueRange=100f..500f,steps=7)
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Text("Arrival",Modifier.weight(1f));Switch(arrive,{arrive=it})
                }
                Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Text("Departure",Modifier.weight(1f));Switch(leave,{leave=it})
                }
                Text("Background alerts start after the first position.",style=MaterialTheme.typography.bodySmall)
                if(exists)Text("This replaces the saved ${name.trim()} location.")
            }
        },confirmButton={TextButton({
            val place=JSONObject().put("name",name.trim()).put("radius",radius).put("lat",p.lat)
                .put("lon",p.lon).put("at",p.at).put("accuracy",p.accuracy).put("arrive",arrive).put("leave",leave)
            current?.let {
                val initial=Boundary().observe(it,p,radius,now)
                place.put("inside",initial.inside).put("last",initial.last)
            }
            PlaceBook.save(s,place)
            save=null
            expanded=true
            start()
        },enabled=name.isNotBlank() && (arrive || leave) && radius>=p.accuracy*2){Text("Save and enable")}},
            dismissButton={TextButton({save=null}){Text("Cancel")}})
    }
}
