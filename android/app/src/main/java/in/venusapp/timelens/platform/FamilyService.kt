package `in`.venusapp.timelens.platform

import family.stagedEditor

import androidx.core.content.edit

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.*
import android.os.*
import androidx.core.app.ServiceCompat
import family.Relay
import family.Trail
import java.time.LocalDate
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import `in`.venusapp.timelens.R
import `in`.venusapp.timelens.MainActivity
import `in`.venusapp.timelens.data.Preferences
import `in`.venusapp.timelens.data.UsageRepository

class FamilyService: Service(), LocationListener {
    @Volatile private var closed=false
    private val state by lazy { getSharedPreferences("family",0) }
    private val cloud by lazy {CloudFamily(applicationContext)}
    private val prefs by lazy { Preferences(this) }
    private val locations by lazy { getSystemService(LocationManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val session=java.util.UUID.randomUUID().toString()
    @Volatile private var fix:Location?=null
    @Volatile private var persistent=false
    private suspend fun currentPoint():Location? {
        if(!sharingLocation || !locations.isLocationEnabled)return null
        fun recent(p:Location?)=p!=null && p.accuracy<=200 &&
            SystemClock.elapsedRealtimeNanos()-p.elapsedRealtimeNanos in 0..90000000000L
        if(!recent(fix)){
            withContext(Dispatchers.Main){
                for(provider in listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER,"fused")){
                    if(!sharingLocation || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)break
                    runCatching {
                        if(locations.isProviderEnabled(provider))
                            locations.requestLocationUpdates(provider,5000L,0f,this@FamilyService)
                    }
                }
            }
            withTimeoutOrNull(10000){while(sharingLocation && !recent(fix))delay(400)}
        }
        return fix.takeIf { sharingLocation }
    }
    private var receivedThrough=0L
    private var stats = JSONObject()
    private var requestedDay:LocalDate?=null
    private var loaded=0L
    private var lastStatus=""

    companion object {
        const val CHANNEL="family_sharing"
        @Volatile var active=false
            private set
        @Volatile var sharingLocation=false
            private set
        fun background(c:Context) = c.checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION)==PackageManager.PERMISSION_GRANTED
        fun resume(c:Context) {
            val s=c.getSharedPreferences("family",0)
            if (!s.getBoolean("resume",false) || (!s.contains("secret") && !CloudFamily(c).connected) || !allowed(c) || !background(c)) return
            runCatching { c.startForegroundService(Intent(c,FamilyService::class.java).setAction("resume")) }
                .onFailure { s.edit { putString("status","Open Family to resume sharing") } }
        }
        fun allowed(c:Context):Boolean {
            val n=c.getSystemService(NotificationManager::class.java)
            return n.areNotificationsEnabled() && n.getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE
        }
    }
    override fun onBind(intent:Intent?) = null
    override fun onLocationChanged(location:Location) {
        if (sharingLocation && location.hasAccuracy() && location.elapsedRealtimeNanos >= (fix?.elapsedRealtimeNanos ?: 0L) &&
            (fix==null || location.accuracy <= (fix?.accuracy ?: Float.MAX_VALUE) ||
                location.elapsedRealtimeNanos-(fix?.elapsedRealtimeNanos ?: 0L)>20000000000L)) fix=location
    }
    // Required by LocationListener on Android 10.
    @Deprecated("Provider status callbacks are no longer delivered on Android 10 and later")
    override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?) {}
    override fun onProviderEnabled(provider:String) {}
    override fun onProviderDisabled(provider:String) { if(fix?.provider==provider)fix=null }

    private fun foreground() {
        val stop=PendingIntent.getService(this,90,Intent(this,FamilyService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(this,91,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val note=Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if(sharingLocation)"TimeLens · Sharing location and usage" else "TimeLens · Family sharing on")
            .setContentText(listOfNotNull(if(state.contains("secret"))"TimeJudge" else null,if(cloud.connected)"Telegram" else null).joinToString(" + ")).setOngoing(true).setContentIntent(open)
            .setDeleteIntent(stop).addAction(Notification.Action.Builder(null,"Stop sharing",stop).build()).build()
        val type=(if(Build.VERSION.SDK_INT>=34)ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) or
            (if(sharingLocation)ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        ServiceCompat.startForeground(this,8120,note,type)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action=="stop") {
            state.edit(commit = true) { remove("resume").remove("trail") }
            family.Tracks.get(this).clear("self")
            state.getString("secret",null)?.let { key ->
                CoroutineScope(Dispatchers.IO).launch { runCatching { Relay.exchange(key,false,null,true) } }
            }
        }
        val resume = intent == null || intent.action == "resume"
        val restart = resume && state.getBoolean("resume",false) && (state.contains("secret") || cloud.connected) && background(this)
        if((intent?.action!="start" && !restart) || !allowed(this) ||
            (!state.contains("secret") && !cloud.connected)) {
            stopSelf()
            return START_NOT_STICKY
        }
        val alreadyActive=active
        notifications.createNotificationChannel(NotificationChannel(CHANNEL,"Family sharing",NotificationManager.IMPORTANCE_LOW))
        sharingLocation=(restart || intent?.getBooleanExtra("location",false)==true) &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
        persistent=sharingLocation && background(this) && (restart || intent?.getBooleanExtra("resume",false)==true)
        try {
            foreground()
            if(sharingLocation && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED) {
                for(p in listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER,"fused")) {
                    if(p in locations.allProviders) runCatching {locations.requestLocationUpdates(p,10000L,0f,this)}
                }
            }
        } catch (_: RuntimeException) {
            state.edit { putString("status","Check notification and location permissions") }
            stopSelf()
            return START_NOT_STICKY
        }
        state.edit { putBoolean("resume",persistent) }
        if(alreadyActive)return if(persistent) START_STICKY else START_NOT_STICKY
        active=true
        scope.launch { cloud.listen { currentPoint() } }
        scope.launch {
            var failures=0
            while(isActive && active) {
                if(!allowed(this@FamilyService)) { state.edit { remove("resume") };stopSelf();break }
                if(sharingLocation && ((persistent && !background(this@FamilyService)) ||
                    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)){
                    withContext(Dispatchers.Main) {
                        state.edit { remove("resume").remove("trail") }
                        family.Tracks.get(this@FamilyService).clear("self")
                        sharingLocation=false
                        fix=null
                        locations.removeUpdates(this@FamilyService)
                        foreground()
                    }
                }
                try {
                    val key=state.getString("secret",null)
                    if(key==null){
                        if(!cloud.connected){stopSelf();break}
                        status("Telegram · "+cloud.store.getString("status","Connecting…"))
                        delay(2000)
                        continue
                    }
                    val wait=sync(key)
                    failures=0
                    delay(wait)
                }catch(e:CancellationException){throw e}
                catch(_:Exception) {
                    status("Offline or unable to sync · Retrying")
                    failures=minOf(3,failures+1)
                    delay(3000L shl failures)
                }
            }
        }
        return if(persistent) START_STICKY else START_NOT_STICKY
    }
    private fun status(message:String) {
        if(!closed && message!=lastStatus && active) {
            state.edit { putString("status",message) }
            lastStatus=message
        }
    }
    private fun sync(key:String):Long {
        val now=System.currentTimeMillis()
        val data=JSONObject().put("at",now).put("session",session).put("ack",state.getLong("last",0))
            .put("result",state.getString("result","")).put("blocking",prefs.blocksEnabled)
            .put("allowLock",state.getBoolean("allowLock",false))
            .put("familyLock",state.getLong("familyLock",0))
            .put("service",AppBlockService.connected).put("location",sharingLocation)
        val point=fix
        if(sharingLocation && point!=null) {
            val age=(SystemClock.elapsedRealtimeNanos()-point.elapsedRealtimeNanos)/1000000L
            if(age in 0..90000) data.put("fix",JSONObject().put("lat",point.latitude).put("lon",point.longitude)
                .put("accuracy",point.accuracy.toInt()).put("at",now-age))
        }
        if(sharingLocation) {
            val rows=family.Tracks.get(this).outgoing(state,data.optJSONObject("fix")?.let(Trail::point),now,receivedThrough)
            val last=rows.optJSONArray(rows.length()-1)?.optLong(0) ?: 0L
            if(last>receivedThrough)data.put("trail",rows)
            data.put("history",true)
        }
        UsageRepository(this,prefs).use { repo ->
            if(now-loaded !in 0..30000 || !repo.hasAccess()){
                stats=JSONObject()
                if(repo.hasAccess()){
                    val day=repo.load(LocalDate.now())
                    val rows=JSONArray()
                    day.apps.sortedByDescending { it.milliseconds }.take(12).forEach {
                        rows.put(JSONObject().put("name",it.label.take(38)).put("ms",it.milliseconds).put("visits",it.sessions))
                    }
                    stats.put("total",day.total).put("apps",rows).put("day",day.date.toString())
                }
                loaded=now
            }
            if(repo.hasAccess()) requestedDay?.let { date ->
                val report=repo.report(date,1)
                val apps=JSONArray()
                report.apps.take(12).forEach {
                    apps.put(JSONObject().put("name",it.label.take(38)).put("ms",it.milliseconds).put("visits",it.sessions))
                }
                data.put("past",JSONObject().put("total",report.total).put("day",date.toString()).put("apps",apps))
            }
            val budgets=prefs.effectiveBudgets.take(24)
            val original=prefs.budgets.associateBy { it.id }
            val usage=repo.budgetUsage(budgets,now)
            val rules=JSONArray()
            budgets.forEach { b ->
                rules.put(JSONObject().put("id",b.id).put("name",b.name.take(36)).put("phone",b.phone)
                    .put("limit",b.minutes).put("base",original[b.id]?.minutes).put("enabled",b.enabled)
                    .put("used",usage[b.id] ?: -1))
            }
            data.put("rules",rules).put("stats",stats)
        }
        if(closed || !active || state.getString("secret",null)!=key)return 30000
        // Keep limit control and the live fix available even for unusually long labels.
        data.optJSONArray("trail")?.let { rows ->
            while(rows.length()>0 && data.toString().toByteArray().size>17700)rows.remove(rows.length()-1)
        }
        if(data.toString().toByteArray().size>17700)data.remove("past")
        val peer=Relay.exchange(key,false,data)
        if(closed || !active || state.getString("secret",null)!=key)return 30000
        val seen=peer?.optLong("at") ?: 0L
        val watching=seen in now-45000..now+90000
        requestedDay=if(watching)runCatching { LocalDate.parse(peer?.optString("usageDay")) }.getOrNull()
            ?.takeIf { it in LocalDate.now().minusDays(prefs.retention-1L)..LocalDate.now() } else null
        receivedThrough=if(watching) peer?.optLong("through") ?: 0 else 0
        if(watching)state.edit { putLong("seen",now) }
        status(if(watching)"Connected to TimeJudge" else "Sharing on · Waiting for TimeJudge")
        val cmd=peer?.optJSONObject("change")
        if(cmd!=null && cmd.optString("session")==session && cmd.optLong("at")>state.getLong("last",0) && cmd.optLong("at") in now-300000..now+60000){
            applyChange(key,cmd)
            return 1000
        }
        return if(watching && peer?.optBoolean("background")!=true) 5000 else 20000
    }
    private fun applyChange(key:String,cmd:JSONObject) {
        synchronized(Relay) {
            if(closed || !active || state.getString("secret",null)!=key)return
            val rules=prefs.budgets
            val rule=rules.singleOrNull { it.id==cmd.optString("id") }
            val value=cmd.optInt("value",-99)
            val edit=state.stagedEditor()
            val today=LocalDate.now()
            val result=when {
                cmd.optString("mode")=="lock" && value==0 -> {
                    edit.remove("familyLock")
                    "Family break ended"
                }
                cmd.optString("mode")=="lock" && value in 1..120 -> {
                    if(!state.getBoolean("allowLock",false) || !prefs.blocksEnabled || !AppBlockService.connected)
                        "Enable family breaks, blocking and Accessibility first"
                    else {
                        edit.putLong("familyLock",System.currentTimeMillis()+value*60000L)
                        "Family break · $value min"
                    }
                }
                rule==null -> "Rule no longer exists"
                cmd.optString("mode")=="limit" && value in 1..1440 -> {
                    prefs.budgets=rules.map { if(it.id==rule.id)it.copy(minutes=value,breakUntil=0) else it }
                    edit.remove("$today/${rule.id}")
                    "${rule.name} · $value min daily"
                }
                cmd.optString("mode")=="bonus" && value in -1..240 -> {
                    state.all.keys.filter { "/" in it && !it.startsWith("$today/") }.forEach { edit.remove(it) }
                    edit.putInt("$today/${rule.id}",value)
                    if(value<0)"${rule.name} · Paused today" else "${rule.name} · $value bonus min today"
                }
                else -> "Invalid change"
            }
            check(edit.putLong("last",cmd.getLong("at")).putString("result",result).commit())
            AppBlockService.changed(this)
        }
    }
    override fun onDestroy() {
        state.edit { remove("familyLock") }
        AppBlockService.changed(this)
        closed=true
        active=false
        sharingLocation=false
        fix=null
        runCatching { locations.removeUpdates(this) }
        scope.cancel()
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }
}
