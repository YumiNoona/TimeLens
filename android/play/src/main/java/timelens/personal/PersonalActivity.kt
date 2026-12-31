package timelens.personal

import android.app.AppOpsManager
import android.app.usage.UsageEvents.Event
import android.app.usage.UsageStatsManager
import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.*
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.*

class PersonalActivity:ComponentActivity(){
    private var allowed by mutableStateOf(false)
    private var revision by mutableIntStateOf(0)

    override fun onResume(){
        super.onResume()
        allowed=getSystemService(AppOpsManager::class.java).checkOpNoThrow(
            AppOpsManager.OPSTR_GET_USAGE_STATS,applicationInfo.uid,packageName)==AppOpsManager.MODE_ALLOWED
        revision++
    }

    private fun read(day:LocalDate):List<Pair<String,Long>>{
        val zone=ZoneId.systemDefault()
        val start=day.atStartOfDay(zone).toInstant().toEpochMilli()
        val end=minOf(System.currentTimeMillis(),day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli())
        val events=getSystemService(UsageStatsManager::class.java).queryEvents(start-86400000,end)
            ?: return emptyList()
        val totals=mutableMapOf<String,Long>()
        val event=Event()
        var app:String?=null
        var since=start
        fun finish(t:Long){
            app?.let { if(t>since) totals[it]=(totals[it]?:0L)+t-since }
            app=null
        }
        while(events.hasNextEvent()){
            events.getNextEvent(event)
            when(event.eventType){
                Event.ACTIVITY_RESUMED->{finish(event.timeStamp);app=event.packageName;since=maxOf(start,event.timeStamp)}
                Event.ACTIVITY_PAUSED,Event.ACTIVITY_STOPPED->if(event.packageName==app)finish(event.timeStamp)
                Event.SCREEN_NON_INTERACTIVE,Event.KEYGUARD_SHOWN,Event.DEVICE_SHUTDOWN,Event.DEVICE_STARTUP->finish(event.timeStamp)
            }
        }
        finish(end)
        return totals.map { (pkg,ms)->
            runCatching { packageManager.getApplicationLabel(packageManager.getApplicationInfo(pkg,0)).toString() }.getOrDefault(pkg) to ms
        }.sortedByDescending {it.second}
    }

    private fun duration(ms:Long)=if(ms in 1..59999)"<1 min" else "%dh %02dm".format(ms/3600000,ms/60000%60)

    override fun onCreate(savedInstanceState: Bundle?){
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme=darkColorScheme(primary=Color(0xffb7c7ff),surface=Color(0xff191a21))){
                Surface(Modifier.fillMaxSize()){
                    var offset by rememberSaveable {mutableIntStateOf(0)}
                    val day=LocalDate.now().minusDays(offset.toLong())
                    var entries by remember(day,allowed,revision){mutableStateOf<List<Pair<String,Long>>?>(null)}
                    LaunchedEffect(day,allowed,revision){
                        if(allowed) entries=withContext(Dispatchers.IO){runCatching {read(day)}.getOrDefault(emptyList())}
                    }
                    val rows=entries.orEmpty()
                    val total=rows.sumOf {it.second}
                    LazyColumn(Modifier.safeDrawingPadding().wrapContentWidth().widthIn(max=640.dp).fillMaxWidth(),
                        contentPadding=PaddingValues(24.dp),verticalArrangement=Arrangement.spacedBy(18.dp)){
                        item {
                            Row(verticalAlignment=Alignment.CenterVertically){
                                Image(painterResource(R.drawable.ic_launcher_foreground),null,Modifier.size(54.dp))
                                Text("TimeLens Personal",style=MaterialTheme.typography.titleLarge)
                            }
                        }
                        if(allowed){
                            item {
                                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=Alignment.CenterVertically){
                                    TextButton({offset++},enabled=offset<6){Text("Earlier")}
                                    Text(if(offset==0)"Today" else day.toString())
                                    TextButton({offset--},enabled=offset>0){Text("Later")}
                                }
                                Text(if(entries==null)"Reading…" else duration(total),style=MaterialTheme.typography.displayMedium)
                                Text("Estimated foreground time")
                                TextButton({revision++}){Text("Refresh")}
                                if(entries!=null && rows.isEmpty()) Text("No events available. Android keeps only a few days of activity.")
                            }
                            items(rows){ (name,ms)->
                                Column(verticalArrangement=Arrangement.spacedBy(6.dp)){
                                    Row {Text(name,Modifier.weight(1f));Text(duration(ms))}
                                    LinearProgressIndicator(progress={ms.toFloat()/total},modifier=Modifier.fillMaxWidth())
                                }
                            }
                        }else item { Text("See where your day goes",style=MaterialTheme.typography.headlineLarge) }
                        item {
                            Text("Usage access lets TimeLens read app names and activity times to estimate daily totals. Reports stay in memory on this device. No information is sent or shared. Revoke access in Android Settings at any time.")
                            Spacer(Modifier.height(12.dp))
                            Button({ runCatching {startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS))}.onFailure {startActivity(Intent(Settings.ACTION_SETTINGS))} }){
                                Text(if(allowed)"Manage usage access" else "Choose usage access")
                            }
                        }
                    }
                }
            }
        }
    }
}
