package `in`.venusapp.timelens.platform

import android.Manifest
import android.app.*
import android.content.*
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.*
import android.os.*
import androidx.core.app.ServiceCompat
import family.Relay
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
    private val prefs by lazy { Preferences(this) }
    private val locations by lazy { getSystemService(LocationManager::class.java) }
    private val notifications by lazy { getSystemService(NotificationManager::class.java) }
    private val scope = CoroutineScope(SupervisorJob()+Dispatchers.IO)
    private val session=java.util.UUID.randomUUID().toString()
    @Volatile private var fix:Location?=null
    @Volatile private var deadline=0L
    private var stats = JSONObject()
    private var loaded=0L
    private var lastStatus=""

    companion object {
        const val CHANNEL="family_sharing"
        @Volatile var active=false
            private set
        @Volatile var sharingLocation=false
            private set
        fun allowed(c:Context):Boolean {
            val n=c.getSystemService(NotificationManager::class.java)
            return n.areNotificationsEnabled() && n.getNotificationChannel(CHANNEL)?.importance!=NotificationManager.IMPORTANCE_NONE
        }
    }
    override fun onBind(intent:Intent?) = null
    override fun onLocationChanged(location:Location) {
        if (sharingLocation && location.hasAccuracy() &&
            (fix==null || location.accuracy <= (fix?.accuracy ?: Float.MAX_VALUE) ||
                location.elapsedRealtimeNanos-(fix?.elapsedRealtimeNanos ?: 0L)>20000000000L)) fix=location
    }
    override fun onStatusChanged(provider:String?,status:Int,extras:Bundle?) {}
    override fun onProviderEnabled(provider:String) {}
    override fun onProviderDisabled(provider:String) { if(fix?.provider==provider)fix=null }

    private fun foreground() {
        val stop=PendingIntent.getService(this,90,Intent(this,FamilyService::class.java).setAction("stop"),PendingIntent.FLAG_IMMUTABLE)
        val open=PendingIntent.getActivity(this,91,Intent(this,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE)
        val note=Notification.Builder(this,CHANNEL).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(if(sharingLocation)"TimeJudge · Sharing location and usage" else "TimeJudge · Sharing usage and limits")
            .setContentText("Paired parent can change time limits").setOngoing(true).setContentIntent(open)
            .setDeleteIntent(stop).addAction(Notification.Action.Builder(null,"Stop sharing",stop).build()).build()
        val type=(if(Build.VERSION.SDK_INT>=34)ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0) or
            (if(sharingLocation)ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION else 0)
        ServiceCompat.startForeground(this,8120,note,type)
    }
    override fun onStartCommand(intent:Intent?,flags:Int,startId:Int):Int {
        if(intent?.action=="stop") {
            state.getString("secret",null)?.let { key ->
                CoroutineScope(Dispatchers.IO).launch { runCatching { Relay.exchange(key,false,null,true) } }
            }
        }
        if(intent?.action!="start" || !allowed(this) ||
            !(state.contains("secret") || state.contains("invite"))) {
            stopSelf()
            return START_NOT_STICKY
        }
        if(active)return START_NOT_STICKY
        notifications.createNotificationChannel(NotificationChannel(CHANNEL,"Family sharing",NotificationManager.IMPORTANCE_LOW))
        sharingLocation=intent.getBooleanExtra("location",false) &&
            checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED
        deadline=SystemClock.elapsedRealtime()+8*3600000L
        try {
            foreground()
            if(sharingLocation && checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)==PackageManager.PERMISSION_GRANTED) {
                for(p in listOf(LocationManager.GPS_PROVIDER,LocationManager.NETWORK_PROVIDER)) {
                    if(p in locations.allProviders) locations.requestLocationUpdates(p,10000L,0f,this)
                }
            }
        } catch (_: RuntimeException) {
            state.edit().putString("status","Check notification and location permissions").apply()
            stopSelf()
            return START_NOT_STICKY
        }
        active=true
        scope.launch {
            var failures=0
            while(isActive && active) {
                if(!allowed(this@FamilyService)) { stopSelf();break }
                if(sharingLocation && (SystemClock.elapsedRealtime()>=deadline ||
                    checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION)!=PackageManager.PERMISSION_GRANTED)){
                    withContext(Dispatchers.Main) {
                        sharingLocation=false
                        fix=null
                        locations.removeUpdates(this@FamilyService)
                        foreground()
                    }
                }
                try {
                    val key=state.getString("secret",null)
                    val wait=if(key==null){
                        if(state.getLong("until",0)<System.currentTimeMillis()){
                            status("Pairing expired. Use a new code.")
                            stopSelf()
                            break
                        }
                        status("Waiting for TimeJudge")
                        Relay.pair(state,false)
                        3000L
                    }else sync(key)
                    failures=0
                    delay(wait)
                }catch(e:CancellationException){throw e}
                catch(_:Exception) {
                    status("Offline or unable to sync · Retrying")
                    failures=minOf(5,failures+1)
                    delay(3000L shl failures)
                }
            }
        }
        return START_NOT_STICKY
    }
    private fun status(message:String) {
        if(!closed && message!=lastStatus && active) {
            state.edit().putString("status",message).apply()
            lastStatus=message
        }
    }
    private fun sync(key:String):Long {
        val now=System.currentTimeMillis()
        val data=JSONObject().put("at",now).put("session",session).put("ack",state.getLong("last",0))
            .put("result",state.getString("result","")).put("blocking",prefs.blocksEnabled)
            .put("service",AppBlockService.connected).put("location",sharingLocation)
        val point=fix
        if(sharingLocation && point!=null) {
            val age=(SystemClock.elapsedRealtimeNanos()-point.elapsedRealtimeNanos)/1000000L
            if(age in 0..90000) data.put("fix",JSONObject().put("lat",point.latitude).put("lon",point.longitude)
                .put("accuracy",point.accuracy.toInt()).put("at",now-age))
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
        val peer=Relay.exchange(key,false,data)
        if(closed || !active || state.getString("secret",null)!=key)return 30000
        val seen=peer?.optLong("at") ?: 0L
        val watching=seen in now-45000..now+90000
        if(watching)state.edit().putLong("seen",now).apply()
        status(if(watching)"Connected to TimeJudge" else "Sharing on · Waiting for TimeJudge")
        val cmd=peer?.optJSONObject("change")
        if(cmd!=null && cmd.optString("session")==session && cmd.optLong("at")>state.getLong("last",0) && cmd.optLong("at") in now-300000..now+60000){
            applyChange(key,cmd)
            return 1000
        }
        return if(watching) 5000 else 20000
    }
    private fun applyChange(key:String,cmd:JSONObject) {
        synchronized(Relay) {
            if(closed || !active || state.getString("secret",null)!=key)return
            val rules=prefs.budgets
            val rule=rules.singleOrNull { it.id==cmd.optString("id") }
            val value=cmd.optInt("value",-99)
            val edit=state.edit()
            val today=LocalDate.now()
            val result=when {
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
