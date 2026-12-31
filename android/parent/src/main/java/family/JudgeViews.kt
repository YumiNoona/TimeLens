package family

import androidx.core.net.toUri

import androidx.core.content.edit
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.outlined.*
import `in`.venusapp.timelens.ui.*

import android.Manifest
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import org.json.JSONObject

internal val Ink=Color(0xffb6ccff)
internal val Paper=Color(0xff101114)
internal val Panel=Color(0xff1b1d23)
internal val Mint=Color(0xffd2dcff)
internal val Muted=Color(0xffbfc1cf)
internal val judgeScheme=darkColorScheme(primary=Ink,onPrimary=Color(0xff102252),
    surface=Paper,background=Paper,surfaceContainer=Panel,surfaceContainerLow=Panel,surfaceContainerHigh=Color(0xff262832),
    surfaceContainerHighest=Color(0xff282b34),onSurface=Color(0xfff1f1fa),onSurfaceVariant=Muted,
    secondaryContainer=Color(0xff303b56),onSecondaryContainer=Mint,
    primaryContainer=Color(0xff303854),onPrimaryContainer=Mint,outlineVariant=Color(0xff444654))

@Composable internal fun BrandMark(dp:Int){
    Image(androidx.compose.ui.res.painterResource(family.parent.R.drawable.ic_launcher_foreground),null,Modifier.size(dp.dp))
}

@Composable private fun TabIcon(i:Int,selected:Int) {
    val active = i == selected
    val image = when (i) {
        0 -> if (active) Icons.Filled.Map else Icons.Outlined.Map
        1 -> if (active) Icons.Filled.Timer else Icons.Outlined.Timer
        2 -> if (active) Icons.Filled.InsertChart else Icons.Outlined.InsertChart
        else -> if (active) Icons.Filled.Settings else Icons.Outlined.Settings
    }
    Icon(image, null, tint = if (active) Ink else Muted)
}

@Composable internal fun JudgeDate(day: java.time.LocalDate, first:java.time.LocalDate,
    today:java.time.LocalDate, change:(java.time.LocalDate)->Unit) {
    var open by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement=Arrangement.SpaceBetween,
        verticalAlignment=Alignment.CenterVertically) {
        IconButton({ change(day.minusDays(1)) }, enabled = day > first) {
            Icon(Icons.Outlined.ChevronLeft, "Previous day")
        }
        TextButton({open=true}) {
            Icon(Icons.Outlined.CalendarMonth,null,Modifier.size(19.dp))
            Spacer(Modifier.width(8.dp))
            Text(if(day==today) "Today" else day.format(java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy")))
        }
        IconButton({change(day.plusDays(1))}, enabled=day<today) {
            Icon(Icons.Outlined.ChevronRight,"Next day")
        }
    }
    if (open) CompactCalendar(day,null,{open=false}) { _, date ->
        open=false
        change(date.coerceIn(first,today))
    }
}

@Composable internal fun JudgeTabs(selected:Int,rail:Boolean=false,choose:(Int)->Unit){
    val labels=listOf("Map","Limits","Usage","Manage")
    if(rail) NavigationRail(containerColor=Panel,windowInsets=WindowInsets(0,0,0,0)){
        Spacer(Modifier.height(24.dp))
        labels.forEachIndexed { i,label ->
            NavigationRailItem(selected==i,{choose(i)},colors=NavigationRailItemDefaults.colors(indicatorColor=Color.Transparent),label={Text(label)},icon={TabIcon(i,selected)})
        }
    } else NavigationBar(containerColor=Panel,windowInsets=WindowInsets(0,0,0,0)){
        labels.forEachIndexed { i,label ->
            NavigationBarItem(selected==i,{choose(i)},colors=NavigationBarItemDefaults.colors(indicatorColor=Color.Transparent),label={Text(label)},icon={TabIcon(i,selected)})
        }
    }
}

@Composable internal fun Welcome(add:()->Unit){
    IntroDial()
    Surface(shape=RoundedCornerShape(28.dp),color=Panel,contentColor=Color.White){
        Column(Modifier.fillMaxWidth().padding(24.dp),verticalArrangement=Arrangement.spacedBy(16.dp)){
            Text("YOUR FAMILY",color=Ink,letterSpacing=2.sp,style=MaterialTheme.typography.labelMedium)
            Text("Connect a phone",fontSize=30.sp,lineHeight=36.sp,fontWeight=FontWeight.Bold)
            listOf("Give the phone a nickname","In TimeLens, open Family → Connect TimeJudge","Match the numbers on both phones").forEachIndexed { i,t ->
                Row(verticalAlignment=Alignment.CenterVertically){
                    Box(Modifier.size(28.dp).background(Mint,CircleShape),contentAlignment=Alignment.Center){Text((i+1).toString(),color=Panel)}
                    Text(t,Modifier.padding(start=12.dp),style=MaterialTheme.typography.bodyMedium)
                }
            }
            FilledTonalButton(add,Modifier.fillMaxWidth()){Text("Pair a phone")}
        }
    }
}

@Composable internal fun TelegramButton(){
    val c=LocalContext.current
    TextButton({runCatching { c.startActivity(Intent(Intent.ACTION_VIEW,"https://t.me/TimeLensFamilyBot".toUri())) }},
        Modifier.fillMaxWidth()){Text("Open Telegram bot")}
}

@Composable internal fun ProfileStrip(ids:List<String>,selected:String?,reports:Map<String,JSONObject>,now:Long,name:(String)->String,choose:(String)->Unit){
    Row(Modifier.horizontalScroll(rememberScrollState()),horizontalArrangement=Arrangement.spacedBy(8.dp)){
        for((i,id) in ids.withIndex()){
            val active=selected==id
            val data=reports[id]
            val total=data?.optJSONObject("stats")?.optLong("total",-1) ?: -1
            Surface({choose(id)},shape=RoundedCornerShape(18.dp),color=androidx.compose.animation.animateColorAsState(if(active)Color(0xff343e60) else Panel,label="Phone selection").value,
                contentColor=if(active)Color.White else Ink){
                Row(Modifier.padding(12.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    Avatar(name(id),pinColors[i%pinColors.size])
                    Column(Modifier.widthIn(min=82.dp,max=150.dp)){
                        Text(name(id),fontWeight=FontWeight.SemiBold,maxLines=1,overflow=TextOverflow.Ellipsis)
                        Text(when{
                            data==null -> "Waiting for phone"
                            now-data.optLong("at")>60000 -> "Last seen "+age(now-data.optLong("at"))
                            total<0 -> "Connected"
                            else -> time(total)+" today"
                        },style=MaterialTheme.typography.labelSmall,color=if(active)Mint else Muted)
                    }
                }
            }
        }
    }
}

@Composable private fun Avatar(name:String,color:Color){
    Box(Modifier.size(34.dp).background(color,CircleShape).border(1.dp,Color.White,CircleShape),contentAlignment=Alignment.Center){
        Text(name.take(1).uppercase(),color=Color.White,fontWeight=FontWeight.Bold)
    }
}

@Composable internal fun FamilyOverview(ids:List<String>,selected:String,reports:Map<String,JSONObject>,now:Long,name:(String)->String,choose:(String)->Unit){
    val c=LocalContext.current
    val pins=ids.mapIndexedNotNull { index,id ->
        val pair=c.pair(id)
        val current=reports[id]
        val cutoff=pair.getLong("clearBefore",0)
        val saved=pair.getString("lastFix",null)
        val cached=remember(id,saved){saved?.let {runCatching{Trail.point(JSONObject(it))}.getOrNull()}}
        val point=current?.optJSONObject("fix")?.let(Trail::point)
        val fresh=current?.optBoolean("location")==true && point!=null && point.valid(now) && now-current.optLong("at") in -60000L..60000L
        val p=(if(fresh) point else cached) ?:return@mapIndexedNotNull null
        if(current?.optBoolean("location")==false || p.at<=cutoff || p.at !in now-Tracks.KEEP..now+60000)return@mapIndexedNotNull null
        Pin(name(id),p,pinColors[index%pinColors.size],fresh,id)
    }
    Row(verticalAlignment=Alignment.CenterVertically){
        Text("Family map",Modifier.weight(1f),style=MaterialTheme.typography.headlineSmall,fontWeight=FontWeight.SemiBold)
        Text("${pins.count {it.live}} live",color=Ink,style=MaterialTheme.typography.labelLarge)
    }
    if(pins.isNotEmpty())FamilyMap(pins)
    else SummaryBanner("Location","No shared points","Enable location in TimeLens → Family")
    Surface(color=Panel,shape=RoundedCornerShape(20.dp)){
        Column{
            ids.forEachIndexed { i,id ->
                val pin=pins.find { it.id==id }
                val report=reports[id]
                if(i>0)HorizontalDivider(Modifier.padding(horizontal=16.dp))
                Row(Modifier.fillMaxWidth().clickable{choose(id)}.padding(14.dp),verticalAlignment=Alignment.CenterVertically,horizontalArrangement=Arrangement.spacedBy(10.dp)){
                    Avatar(name(id),pinColors[i%pinColors.size])
                    Column(Modifier.weight(1f)){
                        Text(name(id),maxLines=1,overflow=TextOverflow.Ellipsis,fontWeight=FontWeight.SemiBold)
                        Text(when{
                            pin!=null -> age(now-pin.position.at)+" · ±${pin.position.accuracy} m"
                            report?.optBoolean("location")==false -> "Location sharing off"
                            else -> "Waiting for location"
                        },style=MaterialTheme.typography.bodySmall,color=Muted)
                    }
                    if(pin!=null)Text(if(pin.live)"● Live" else "○ Last known",color=if(pin.live)Ink else Color(0xffffbf81),style=MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
    pins.find { it.id==selected }?.let { pin ->
        val p=pin.position
        TextButton({runCatching{c.startActivity(Intent(Intent.ACTION_VIEW,"https://maps.google.com/?q=${p.lat},${p.lon}".toUri()))}}){
            Text(PlaceBook.stamp(p.at)+" · Open in Google Maps ↗")
        }
    }
    Text(name(selected)+" · Places and trips",style=MaterialTheme.typography.titleMedium)
}

@Composable internal fun SummaryBanner(label:String,value:String,detail:String){
    Surface(color=Panel,contentColor=Color.White,shape=RoundedCornerShape(22.dp)){
        Column(Modifier.fillMaxWidth().padding(20.dp),verticalArrangement=Arrangement.spacedBy(6.dp)){
            Text(label.uppercase(),letterSpacing=1.5.sp,style=MaterialTheme.typography.labelSmall,color=Mint)
            Text(value,fontSize=30.sp,lineHeight=36.sp,fontWeight=FontWeight.SemiBold)
            Text(detail,style=MaterialTheme.typography.bodySmall,color=Mint)
        }
    }
}

@Composable internal fun BackgroundUpdates(){
    val c=LocalContext.current
    val settings=c.profiles()
    var error by remember {mutableStateOf(false)}
    fun start(){settings.edit { putBoolean("watchAll",true) };c.monitor(true)}
    val permission=rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()){if(it)start() else error=true}
    val enabled=PlaceService.uiRunning.value && settings.getBoolean("watchAll",false)
    OutlinedCard {
        Column(Modifier.padding(16.dp),verticalArrangement=Arrangement.spacedBy(8.dp)){
            Text("Background updates",style=MaterialTheme.typography.titleMedium)
            Text("Check all sharing phones with a visible notification. Android or network interruptions can delay updates.",style=MaterialTheme.typography.bodySmall)
            FilledTonalButton({
                when{
                    enabled -> c.monitor(false)
                    c.permitsAlerts()->start()
                    Build.VERSION.SDK_INT>=33 -> permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                    else->error=true
                }
            }){Text(if(enabled)"Stop updates and alerts" else "Enable for all devices")}
            if(error)Text("Allow TimeJudge notifications in Android settings.")
        }
    }
}

@Composable internal fun MapPermission(){
    val s=LocalContext.current.profiles()
    var show by remember {mutableStateOf(s.getBoolean("mapTiles",false))}
    Row(verticalAlignment=Alignment.CenterVertically){
        Text("Load OpenStreetMap tiles automatically",Modifier.weight(1f))
        Switch(show,{show=it;s.edit { putBoolean("mapTiles",it) }})
    }
}
