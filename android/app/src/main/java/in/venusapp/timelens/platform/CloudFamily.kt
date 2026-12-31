package `in`.venusapp.timelens.platform

import family.stagedEditor

import androidx.core.content.edit
import family.commitChecked

import android.content.Context
import android.os.SystemClock
import android.location.Location
import android.location.LocationManager
import `in`.venusapp.timelens.domain.SharedBudget
import `in`.venusapp.timelens.domain.Strength
import `in`.venusapp.timelens.data.Preferences
import `in`.venusapp.timelens.data.UsageRepository
import family.Relay
import java.net.URL
import java.security.SecureRandom
import java.time.LocalDate
import javax.net.ssl.HttpsURLConnection
import org.json.JSONObject
import kotlinx.coroutines.*

internal class CloudFamily(private val context:Context) {
    val store=context.getSharedPreferences("telegram_pair",0)
    val connected get()=store.contains("token")
    private val family=context.getSharedPreferences("family",0)
    private val prefs=Preferences(context)
    private fun request(token:String,path:String,data:JSONObject=JSONObject()):JSONObject {
        val connection=URL("https://timelens-family.yetbuilt.workers.dev/$path").openConnection() as HttpsURLConnection
        try{
            connection.instanceFollowRedirects=false
            connection.connectTimeout=6500
            connection.readTimeout=9500
            connection.requestMethod="POST"
            connection.doOutput=true
            connection.useCaches=false
            connection.setRequestProperty("Authorization","Bearer $token")
            connection.setRequestProperty("Content-Type","application/json")
            connection.outputStream.use { it.write(data.toString().toByteArray()) }
            check(connection.responseCode==200)
            return JSONObject(connection.inputStream.bufferedReader().use {it.readText()})
        }finally{connection.disconnect()}
    }
    fun invite(label:String):JSONObject {
        check(!connected)
        val token=ByteArray(32).also(SecureRandom()::nextBytes).joinToString(""){"%02x".format(it.toInt() and 255)}
        val started=System.currentTimeMillis()
        val reply=request(token,"invite",JSONObject().put("label",label))
        if(reply.has("code"))store.edit(commit = true) { clear().putString("draft",token).putString("label",label)
            .putString("code",reply.getString("code")).putLong("expires",started+180000L) }
        return reply
    }
    fun confirm(proof:String,rights:Set<String>):JSONObject {
        val token=requireNotNull(store.getString("draft",null))
        val reply=request(token,"confirm",JSONObject().put("proof",proof))
        if(reply.optBoolean("connected") && store.getString("draft",null)==token)
            check(store.commitChecked { putString("token",token).putStringSet("rights",rights.toSet())
                .remove("draft").remove("code").remove("expires") })
        return reply
    }
    fun disconnect(){
        val token=store.getString("token",null) ?: store.getString("draft",null)
        synchronized(Relay){store.edit(commit = true) { clear() }}
        if(token!=null)CoroutineScope(Dispatchers.IO).launch{runCatching{request(token,"unlink")}}
    }
    suspend fun listen(location:suspend ()->Location?){
        while(currentCoroutineContext().isActive){
            val token=store.getString("token",null)
            var wait=if(token==null)3000L else 18000L
            if(token!=null)try{
                val packet=request(token,"poll")
                currentCoroutineContext().ensureActive()
                if(token!=store.getString("token",null))continue
                if(packet.optBoolean("removed")){
                    store.edit(commit = true) { clear() }
                    return
                }
                check(packet.optBoolean("connected"))
                store.edit { putString("status","Listening") }
                packet.optJSONObject("command")?.let { cmd->
                    val id=cmd.getString("id")
                    val verb=cmd.getString("verb")
                    if(cmd.getLong("until")<=System.currentTimeMillis())return@let
                    val point=if(verb in setOf("map","where") && "location" in store.getStringSet("rights",emptySet()).orEmpty() &&
                        FamilyService.sharingLocation && cmd.getLong("until")-System.currentTimeMillis()>15000)location() else null
                    currentCoroutineContext().ensureActive()
                    if(cmd.getLong("until")<=System.currentTimeMillis())return@let
                    val result=synchronized(Relay){
                        if(store.getString("token",null)!=token || !FamilyService.active)return@let
                        if(store.getString("last",null)==id)store.getString("result","").orEmpty()
                        else {
                            val text=answer(cmd,verb,point)
                            // Retain a receipt for retries, never persist a location response.
                            if(verb in changes)check(store.commitChecked { putString("last",id).putString("result",text) })
                            text
                        }
                    }
                    currentCoroutineContext().ensureActive()
                    if(store.getString("token",null)==token && FamilyService.active)
                        request(token,"answer",JSONObject().put("id",id).put("text",result)
                            .put("listed",verb=="limits" && result.startsWith("Rules")))
                    wait=3000
                }
            }catch(e:CancellationException){throw e}
            catch(_:Exception){store.edit { putString("status","Offline · Retrying") }}
            delay(wait)
        }
    }
    private val changes=setOf("lock","unlock","phone","limit","bonus","pause","resume")
    private fun answer(cmd:JSONObject,verb:String,point:Location?):String {
        val now=System.currentTimeMillis()
        val today=LocalDate.now()
        val required=when(verb){
            "today","apps","history" -> "usage"
            "where","map" -> "location"
            "status","limits" -> "limits"
            "lock","unlock" -> "lock"
            "phone","limit","bonus","pause","resume" -> "control"
            else -> return "Unknown request"
        }
        if(required !in store.getStringSet("rights",emptySet()).orEmpty())return "Disabled in TimeLens → Family → Telegram."
        if(required=="location"){
            if(!FamilyService.sharingLocation)return "Live location is off. In TimeLens → Settings → Family, choose Enable live location and confirm sharing."
            if(context.checkSelfPermission(android.Manifest.permission.ACCESS_FINE_LOCATION)!=android.content.pm.PackageManager.PERMISSION_GRANTED)
                return "Allow precise location for TimeLens in Android Settings."
            if(!context.getSystemService(LocationManager::class.java).isLocationEnabled)return "Android Location is off. Turn it on and try again."
            if(point==null || !point.hasAccuracy())return "Waiting for the first location. Check GPS reception and try Map again."
            val age=(SystemClock.elapsedRealtimeNanos()-point.elapsedRealtimeNanos)/1000000000L
            if(age !in 0..86400)return "No location from the past day. Check GPS reception and try again."
            val label=when {
                age>90 -> "Last known · "+(age/60)+" min ago"
                point.accuracy>200 -> "Approximate · "+age+" sec ago"
                else -> "Recent · "+age+" sec ago"
            }
            val coord="${point.latitude},${point.longitude}"
            return "$label · ±${point.accuracy.toInt()} m · "+(if(verb=="map")"https://maps.google.com/?q=$coord" else coord)
        }
        if(required=="usage"){
            val day=if(verb=="history")LocalDate.parse(cmd.getString("day")) else today
            if(day !in today.minusDays(prefs.retention-1L)..today)return "Date outside saved history."
            UsageRepository(context,prefs).use { repo->
                if(!repo.hasAccess())return "Usage access unavailable."
                if(day==today)repo.archive()
                val report=repo.report(day,1)
                if(report.apps.isEmpty())return "No activity recorded for $day."
                val summary="$day · ${report.total/60000} min · ${report.apps.sumOf { it.sessions }} visits"
                return if(verb=="today")summary else summary+"\n"+report.apps.take(24).joinToString("\n"){
                    "${it.label.take(48)} · ${it.milliseconds/60000} min · ${it.sessions} visits"
                }
            }
        }
        if(verb=="status")return "Online · Blocking ${if(prefs.blocksEnabled && AppBlockService.connected)"on" else "off"} · Break ${if(family.getLong("familyLock",0)>now)"active" else "off"}\n"+family.getString("result","")
        if(verb=="limits"){
            val rules=prefs.effectiveBudgets.take(24)
            if(rules.isEmpty())return if("control" in store.getStringSet("rights",emptySet()).orEmpty())"No rules saved." else "No limits yet. Change time limits is off in Telegram access."
            val used=UsageRepository(context,prefs).use { it.budgetUsage(rules,now) }
            store.edit(commit = true) { putString("list",org.json.JSONArray(rules.map {it.id}).toString()).putLong("seen",now) }
            return "Rules\n"+rules.mapIndexed{i,b->
                val status=when{
                    !b.enabled->"paused"
                    b.id !in used->"outside schedule or unavailable"
                    else->"${used.getValue(b.id)/60000} min used"
                }
                "${i+1} · ${b.name} · $status / ${b.minutes} min"
            }.joinToString("\n")
        }
        if(verb !in changes || System.currentTimeMillis()>=cmd.getLong("until"))return "Request expired."
        val edit=family.stagedEditor()
        val value=cmd.optInt("value",0)
        val result=when(verb){
            "phone"->{
                if(value !in 1..1440)return "Choose 1 to 1440 minutes."
                val rules=prefs.budgets
                if(rules.any { it.phone })return "A phone rule already exists. Open Time limits and choose Adjust to change it."
                if(rules.size>=24)return "Remove an unused rule in TimeLens first."
                prefs.budgets=rules+SharedBudget(name="Whole phone",minutes=value,strength=Strength.Normal)
                val missing=buildList {
                    if(!prefs.blocksEnabled)add("blocking")
                    if(!AppBlockService.connected)add("Accessibility")
                    if(!UsageRepository(context,prefs).use { it.hasAccess() })add("Usage access")
                }
                "Whole phone · $value min daily · Normal"+if(missing.isEmpty())" · Active" else
                    "\nSaved. Enable "+missing.joinToString()+" in TimeLens before enforcement."
            }
            "lock"->{
                if(!family.getBoolean("allowLock",false) || !prefs.blocksEnabled || !AppBlockService.connected || value !in 1..120)
                    return "Enable family breaks, blocking and Accessibility first."
                edit.putLong("familyLock",now+value*60000L)
                "Family break · $value min"
            }
            "unlock"->{edit.remove("familyLock");"Family break ended"}
            else->{
                val rules=prefs.budgets
                val index=cmd.getInt("rule")-1
                val rule=rules.getOrNull(index) ?:return "Refresh /limits first."
                if(now-store.getLong("seen",0) !in 0..300000 || org.json.JSONArray(store.getString("list","[]")).optString(index)!=rule.id)
                    return "Rules changed. Refresh /limits first."
                val key="$today/${rule.id}"
                when(verb){
                    "limit"->{
                        if(value !in 1..1440)return "Invalid allowance."
                        prefs.budgets=rules.map { if(it.id==rule.id)it.copy(minutes=value,breakUntil=0) else it }
                        edit.remove(key)
                        "${rule.name} · $value min daily"
                    }
                    "pause"->{edit.putInt(key,-1);"${rule.name} · paused today"}
                    "resume"->{edit.remove(key);"${rule.name} · regular schedule restored"}
                    else->{
                        if(value !in 1..240)return "Invalid allowance."
                        edit.putInt(key,value)
                        "${rule.name} · $value extra min today"
                    }
                }
            }
        }
        check(edit.putString("telegramRevision",cmd.getString("id")).putString("result",result).commit())
        AppBlockService.changed(context)
        return result
    }
}
