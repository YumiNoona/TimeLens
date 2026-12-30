package family

import android.app.DatePickerDialog
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.*
import org.json.JSONObject
import java.time.*

@Composable internal fun UsageDates(id:String,report:JSONObject?,now:Long){
    val c=LocalContext.current
    val today=LocalDate.now()
    val first=today.minusDays(500)
    var selected by remember(id,today){mutableStateOf(today)}
    val day=selected
    val live=report?.optJSONObject("stats")?.takeIf {it.optString("day")==day.toString()}
    val cached by produceState<JSONObject?>(null,id,day,report?.optLong("at")){
        value=withContext(Dispatchers.IO){ Tracks.get(c).usage(id,day) }
    }
    val stats=live ?: cached?.takeIf { it.optString("day")==day.toString() }
    fun show(date:LocalDate){
        selected=date
        c.pair(id).edit().putString("usageDay",date.toString()).putLong("requested",now).apply()
    }
    Row(Modifier.fillMaxWidth(),horizontalArrangement=Arrangement.SpaceBetween){
        TextButton({show(day.minusDays(1))},enabled=day>first){Text("‹ Prev")}
        FilledTonalButton({
            val picker=DatePickerDialog(c,{_,y,m,d->show(LocalDate.of(y,m+1,d))},day.year,day.monthValue-1,day.dayOfMonth)
            picker.datePicker.minDate=first.atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
            picker.datePicker.maxDate=now
            picker.show()
        }){Text(day.toString())}
        TextButton({show(day.plusDays(1))},enabled=day<today){Text("Next ›")}
    }
    when{
        stats==null -> Text("No saved summary. Keep both phones connected to fetch this date.")
        !stats.has("apps")->Text("Usage access is off.")
        else -> {
            val minutes=stats.optLong("total")/60000
            SummaryBanner(if(day==today)"Today" else day.toString(),"${minutes/60}h ${minutes%60}m",if(live==null || now-(report?.optLong("at") ?:0)>60000)"Saved summary · May be incomplete" else "Latest phone report")
            val apps=stats.getJSONArray("apps")
            var visits by remember {mutableStateOf(false)}
            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                FilterChip(!visits,{visits=false},{Text("Time by app")})
                FilterChip(visits,{visits=true},{Text("Visits")})
            }
            val metric=if(visits)"visits" else "ms"
            val rows=List(apps.length()){apps.getJSONObject(it)}.sortedByDescending {it.optLong(metric)}
            val total=if(visits)rows.sumOf {it.optLong(metric)} else stats.optLong("total")
            if(rows.isEmpty())Text("No apps reported for this day.")
            else if(visits)Text("Share of visits among reported apps",color=Muted)
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                rows.forEachIndexed { i,row ->
                    val fraction by androidx.compose.animation.core.animateFloatAsState(
                        (row.optLong(metric).toFloat()/total.coerceAtLeast(1)).coerceIn(0f,1f),label="Share")
                    Surface(shape=MaterialTheme.shapes.large,color=Panel){
                        Column(Modifier.fillMaxWidth().padding(18.dp),verticalArrangement=Arrangement.spacedBy(10.dp)){
                            Row(horizontalArrangement=Arrangement.spacedBy(8.dp)){
                                Text(row.optString("name"),Modifier.weight(1f),maxLines=2,
                                    overflow=androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                                Text(if(visits)row.optInt("visits").toString()+" visits" else time(row.optLong("ms")),color=Mint)
                            }
                            LinearProgressIndicator(progress={fraction},modifier=Modifier.fillMaxWidth().height(8.dp),
                                color=listOf(Ink,androidx.compose.ui.graphics.Color(0xffffbc9f),androidx.compose.ui.graphics.Color(0xffa6e5cd))[i%3])
                        }
                    }
                }
            }
        }
    }
    TextButton({show(day)}){Text("Refresh from phone")}
}
