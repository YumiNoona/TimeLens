package family

import family.stagedEditor

import androidx.core.content.edit

import android.app.*
import android.content.*
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

internal const val ALERTS="family_arrivals"
internal const val MONITOR="family_monitor"
internal fun Context.pair(id:String)=getSharedPreferences("pair-$id",0)
internal fun Context.profiles()=getSharedPreferences("profiles",0)
internal fun Context.permitsAlerts():Boolean {
    val n=getSystemService(NotificationManager::class.java)
    return n.areNotificationsEnabled() && listOf(ALERTS,MONITOR).all { n.getNotificationChannel(it)?.importance!=NotificationManager.IMPORTANCE_NONE }
}
internal fun Context.monitor(enabled:Boolean) {
    val intent=Intent(this,PlaceService::class.java)
    profiles().edit(commit = true) {
        putBoolean("alerts",enabled)
        if(!enabled)remove("watchAll")
    }
    if(enabled)runCatching {startForegroundService(intent)}.onFailure { profiles().edit { putBoolean("alerts",false) } }
    else stopService(intent)
}

class PlaceBoot:BroadcastReceiver(){
    override fun onReceive(c:Context,i:Intent) {
        if(i.action !in setOf(Intent.ACTION_BOOT_COMPLETED,Intent.ACTION_MY_PACKAGE_REPLACED))return
        if(c.profiles().getBoolean("alerts",false) && c.permitsAlerts())c.monitor(true)
    }
}

internal object PlaceBook {
    fun stamp(at:Long):String=Instant.ofEpochMilli(at).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("EEE HH:mm"))
    fun all(pair:SharedPreferences)=JSONArray(pair.getString("places","[]")).let { a ->
        List(a.length()){a.getJSONObject(it)}
    }
    @Synchronized fun save(pair:SharedPreferences,place:JSONObject,remove:Boolean=false){
        val list=all(pair).filterNot { it.getString("name").equals(place.getString("name"),true) }.toMutableList()
        if(!remove)list.add(place)
        pair.edit { putString("places",JSONArray(list).toString()) }
    }
    fun message(s:SharedPreferences,at:Long,background:Boolean):JSONObject {
        val cmd=s.getString("pending",null)?.let(::JSONObject)
        return JSONObject().put("at",at).put("background",background)
            .put("usageDay",s.getString("usageDay",null)?.takeIf { at-s.getLong("requested",0) in 0..120000 })
            .put("through",s.getLong("through",0))
            .put("change",cmd?.takeIf { at-it.optLong("at") in -60000..300000 })
    }
    @Synchronized fun receive(c:Context,id:String,key:String,data:JSONObject,now:Long) {
        val s=c.pair(id)
        if(s.getString("secret",null)!=key || data.optLong("at") !in now-120000..now+90000 ||
            data.optLong("at")<=s.getLong("processed",0L))return
        val edit=s.stagedEditor().putLong("processed",data.getLong("at"))
        val cutoff=s.getLong("clearBefore",0L)
        val db=Tracks.get(c)
        db.migrate(id,s,now)
        data.optJSONObject("stats")?.let { db.saveUsage(id,it) }
        data.optJSONObject("past")?.let {
            db.saveUsage(id,it)
            if(it.optString("day")==s.getString("usageDay",null))edit.remove("usageDay")
        }
        val incoming=data.optJSONArray("trail")?.let {Trail.read(it,now)}.orEmpty().filter { it.at>cutoff }
        db.save(id,incoming,now)
        if(incoming.isNotEmpty())edit.putLong("through",maxOf(s.getLong("through",0),incoming.maxOf { it.at }))
        val point=data.optJSONObject("fix")?.let(Trail::point)
        val previous=s.getLong("fixTime",0)
        if(!data.optBoolean("location") || previous<now-Tracks.KEEP)
            edit.remove("lastFix").remove("fixTime")
        if(data.optBoolean("location") && point!=null && point.valid(now) &&
            point.at>cutoff && point.at>=previous)
            edit.putString("lastFix",data.getJSONObject("fix").toString()).putLong("fixTime",point.at)
        if(point==null || !data.optBoolean("history") || !point.valid(now) ||
            !c.profiles().getBoolean("alerts",false)) {
            edit.apply()
            return
        }
        val places=all(s)
        val events=JSONArray(s.getString("events","[]"))
        for(p in places){
            val before=Boundary(if(p.has("inside"))p.getBoolean("inside") else null,p.optLong("last"),p.optLong("candidate"))
            val after=before.observe(point,Trail.point(p),p.getInt("radius"),now)
            if(after==before)continue
            p.put("last",after.last).put("candidate",after.candidate).put("inside",after.inside)
            if(before.inside==null || after.inside==null || before.inside==after.inside)continue
            val name=p.getString("name")
            val event=if(after.inside)"Arrived at $name" else "Left $name"
            events.put(JSONObject().put("at",point.at).put("event",event))
            if(p.optBoolean(if(after.inside)"arrive" else "leave",true) && c.permitsAlerts()){
                val label=c.profiles().getString(id,"Child")
                val open=PendingIntent.getActivity(c,id.hashCode(),Intent(c,ParentActivity::class.java)
                    .putExtra("profile",id),PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
                val notification=Notification.Builder(c,ALERTS)
                    .setSmallIcon(family.parent.R.drawable.ic_launcher_monochrome)
                    .setContentTitle("$label · $event").setContentText(stamp(point.at))
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setContentIntent(open).setAutoCancel(true).build()
                c.getSystemService(NotificationManager::class.java).notify(id,("$event${point.at}").hashCode(),notification)
            }
        }
        while(events.length()>0 && events.getJSONObject(0).getLong("at")<now-Tracks.KEEP)events.remove(0)
        edit.putString("events",events.toString()).putString("places",JSONArray(places).toString()).apply()
    }
}

class PlaceService:Service() {
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private var loop: Job?=null
    override fun onBind(intent:Intent?):IBinder?=null
    companion object {
        @Volatile private var started=false
        var running:Boolean
            get()=started
            set(value){started=value;uiRunning.value=value}
        val uiRunning=androidx.compose.runtime.mutableStateOf(false)
        @Volatile var foreground=false
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action=="stop" || !permitsAlerts() || !profiles().getBoolean("alerts",false)){
            profiles().edit { putBoolean("alerts",false) }
            stopSelf()
            return START_NOT_STICKY
        }
        val manager=getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(ALERTS,"Arrivals and departures",NotificationManager.IMPORTANCE_HIGH))
        manager.createNotificationChannel(NotificationChannel(MONITOR,"Place monitoring",NotificationManager.IMPORTANCE_LOW))
        val stop=PendingIntent.getService(this,40,Intent(this,PlaceService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(this,41,Intent(this,ParentActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val notice=Notification.Builder(this,MONITOR).setSmallIcon(family.parent.R.drawable.ic_launcher_monochrome)
            .setContentTitle("TimeJudge · Family updates").setContentText("Checking shared locations")
            .setContentIntent(open).setOngoing(true).addAction(Notification.Action.Builder(null,"Stop updates",stop).build()).build()
        startForeground(8130,notice,if(Build.VERSION.SDK_INT>=34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0)
        running=true
        if(loop?.isActive!=true)loop=scope.launch {
            while(isActive){
                if(!permitsAlerts() || !profiles().getBoolean("alerts",false)){ stopSelf();break }
                if(!foreground)supervisorScope {
                    for(id in profiles().getStringSet("children",emptySet()).orEmpty()){
                        val s=pair(id)
                        val key=s.getString("secret",null) ?: continue
                        if(!profiles().getBoolean("watchAll",false) && s.getString("places","[]")=="[]")continue
                        launch {
                            try {
                                val data=Relay.exchange(key,true,PlaceBook.message(s,System.currentTimeMillis(),true))
                                if(data!=null && isActive)PlaceBook.receive(this@PlaceService,id,key,data,System.currentTimeMillis())
                            }catch(e:CancellationException){throw e}
                            catch(_:Exception){ /* Next poll retries when a phone is offline. */ }
                        }
                    }
                }
                delay(15000)
            }
        }
        return START_STICKY
    }
    override fun onDestroy() {
        running=false
        scope.cancel()
        super.onDestroy()
    }
}
