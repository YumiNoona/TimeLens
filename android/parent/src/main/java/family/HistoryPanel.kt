package family

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import java.time.*
import java.time.format.DateTimeFormatter
import org.json.JSONArray

@Composable internal fun HistoryPanel(id:String,now:Long,close:()->Unit,clear:()->Unit,select:(Position)->Unit){
    val c=LocalContext.current
    val s=c.pair(id)
    val zone=ZoneId.systemDefault()
    fun date(at:Long)=Instant.ofEpochMilli(at).atZone(zone).toLocalDate()
    fun clock(at:Long)=Instant.ofEpochMilli(at).atZone(zone).format(DateTimeFormatter.ofPattern("HH:mm"))
    val today=date(now)
    val oldest=date(now-Tracks.KEEP)
    var day by remember {mutableStateOf(today)}
    val from=day.atStartOfDay(zone).toInstant().toEpochMilli()
    val end=day.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()
    val cursor=s.getLong("through",0)
    val rows by produceState<List<Position>?>(null,day,cursor,now/60000){
        value=withContext(Dispatchers.IO){
            synchronized(PlaceBook){
                val db=Tracks.get(c)
                db.migrate(id,s,now)
                db.save(id,emptyList(),now)
                db.read(id,maxOf(now-Tracks.KEEP,from-Journey.GAP),end+Journey.GAP)
            }
        }
    }
    val points=remember(rows,day){rows.orEmpty().filter {it.at in from until end}}
    val visits=remember(rows,day,s.getString("places","[]")){
        Journey.visits(rows.orEmpty(),PlaceBook.all(s).map {
            Landmark(it.getString("name"),Trail.point(it),it.getInt("radius"))
        },from,end)
    }
    val events=remember(day,s.getString("events","[]"),now/60000){
        val a=JSONArray(s.getString("events","[]"))
        List(a.length()){a.getJSONObject(it)}.filter {it.getLong("at") in maxOf(from,now-Tracks.KEEP) until end}
    }
    var samples by remember(day){mutableStateOf(false)}
    var alerts by remember(day){mutableStateOf(false)}
    Dialog(onDismissRequest=close,properties=DialogProperties(usePlatformDefaultWidth=false)){
        Surface(Modifier.fillMaxSize()){
            Column(Modifier.safeDrawingPadding().padding(horizontal=18.dp)){
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween,verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                    Text("Travel history",style=MaterialTheme.typography.headlineSmall)
                    TextButton(close){Text("Done")}
                }
                Text(c.profiles().getString(id,"").orEmpty()+"  ·  Last 500 days",style=MaterialTheme.typography.labelLarge)
                Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
                    TextButton({day=day.minusDays(1)},enabled=day>oldest){Text("‹ Prev")}
                    FilledTonalButton({
                        val picker=DatePickerDialog(c,{_,y,m,d->day=LocalDate.of(y,m+1,d)},day.year,day.monthValue-1,day.dayOfMonth)
                        picker.datePicker.minDate=oldest.atStartOfDay(zone).toInstant().toEpochMilli()
                        picker.datePicker.maxDate=now
                        picker.show()
                    },contentPadding=PaddingValues(10.dp)){Text(day.format(DateTimeFormatter.ofPattern("EEE, d MMM")))}
                    TextButton({day=day.plusDays(1)},enabled=day<today){Text("Next ›")}
                }
                key(day){
                    LazyColumn(verticalArrangement=Arrangement.spacedBy(12.dp),contentPadding=PaddingValues(vertical=12.dp)){
                        item{
                            if(rows==null)LinearProgressIndicator(Modifier.fillMaxWidth())
                            else if(points.isEmpty()) Text("No locations recorded for this date.")
                            else Column(verticalArrangement=Arrangement.spacedBy(8.dp)){
                                FamilyMap(listOf(Pin("End",points.last(),pinColors[0])),points)
                                Text("${clock(points.first().at)} – ${clock(points.last().at)}   ·   ${points.size} samples",style=MaterialTheme.typography.titleMedium)
                                Text("Orange start · Green end. Lines join samples. Gaps over 15 min are left open.",style=MaterialTheme.typography.bodySmall)
                                Text("Estimated stays",style=MaterialTheme.typography.titleLarge)
                                if(visits.isEmpty())Text("No confirmed stays.")
                            }
                        }
                        items(visits){v ->
                            OutlinedCard({select(v.point)},Modifier.fillMaxWidth()){
                                Row(Modifier.padding(15.dp),verticalAlignment=androidx.compose.ui.Alignment.CenterVertically){
                                    Column(Modifier.weight(1f)){
                                        Text(v.label,style=MaterialTheme.typography.titleMedium)
                                        Text("${clock(v.start)} – ${clock(v.end)}",style=MaterialTheme.typography.bodySmall)
                                    }
                                    val mins=(v.end-v.start)/60000
                                    Text(when {mins<1->"<1 min";mins<60->"$mins min";else->"${mins/60}h ${mins%60}m"},color=MaterialTheme.colorScheme.primary)
                                }
                            }
                        }
                        if(events.isNotEmpty())item{OutlinedButton({alerts=!alerts},Modifier.fillMaxWidth()){Text("Place alerts · ${events.size}")}}
                        if(alerts)items(events){Text(clock(it.getLong("at"))+"   "+it.getString("event"))}
                        if(points.isNotEmpty())item{OutlinedButton({samples=!samples},Modifier.fillMaxWidth()){Text(if(samples)"Hide samples" else "View individual locations")}}
                        if(samples)items(points){p ->
                            TextButton({select(p)},Modifier.fillMaxWidth()){
                                Text(clock(p.at)+"    %.5f, %.5f   ±%d m".format(java.util.Locale.US,p.lat,p.lon,p.accuracy))
                            }
                        }
                        item{TextButton(clear){Text("Clear all history",color=MaterialTheme.colorScheme.error)}}
                    }
                }
            }
        }
    }
}
