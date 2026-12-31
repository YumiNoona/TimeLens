@file:Suppress("DEPRECATION")
package `in`.venusapp.timelens.platform

import androidx.core.net.toUri

import android.app.*
import android.content.Intent
import android.graphics.Color
import android.os.SystemClock
import android.telecom.*
import android.telephony.TelephonyManager
import `in`.venusapp.timelens.R
import `in`.venusapp.timelens.data.CallSettings
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

internal object PhoneSession {
    var service:CallService?=null
    val revision=MutableStateFlow(0L)
    fun refresh(){revision.value++}
}

class CallService:InCallService(){
    private val scope=CoroutineScope(SupervisorJob()+Dispatchers.Main.immediate)
    private val cfg by lazy { CallSettings(this) }
    private val tracked=linkedMapOf<Call,Call.Callback>()
    private var last=0L
    private var counting=false
    private val timerLock by lazy {
        getSystemService(android.os.PowerManager::class.java).newWakeLock(
            android.os.PowerManager.PARTIAL_WAKE_LOCK, "TimeLens:ConnectedCall"
        ).apply { setReferenceCounted(false) }
    }
    private var lockUntil = 0L
    private fun keepTimerAlive() {
        val now = SystemClock.elapsedRealtime()
        if (counting && now >= lockUntil) {
            timerLock.acquire(30000L)
            lockUntil = now + 15000L
        } else if (!counting && timerLock.isHeld) {
            timerLock.release()
            lockUntil = 0
        }
    }
    private var phoneSpent=false
    private var checking:Job?=null
    private val manager get()=getSystemService(NotificationManager::class.java)
    private val notificationId=80465
    private fun charge(){
        val now=SystemClock.elapsedRealtime()
        if(counting && last>0)cfg.add(now-last)
        last=now
    }
    private fun exempt(call:Call):Boolean {
        val d=call.details
        if(d.hasProperty(Call.Details.PROPERTY_NETWORK_IDENTIFIED_EMERGENCY_CALL) ||
            d.hasProperty(Call.Details.PROPERTY_EMERGENCY_CALLBACK_MODE) ||
            d.hasProperty(Call.Details.PROPERTY_SELF_MANAGED) ||
            d.hasProperty(Call.Details.PROPERTY_IS_EXTERNAL_CALL) ||
            d.hasProperty(Call.Details.PROPERTY_CONFERENCE) || call.parent!=null)return true
        val handle=d.handle ?: return d.callDirection!=Call.Details.DIRECTION_INCOMING
        if(handle.scheme!="tel")return true
        val raw=handle.schemeSpecificPart.orEmpty()
        if(raw.isBlank())return true
        return runCatching { getSystemService(TelephonyManager::class.java).isEmergencyNumber(raw) }.getOrDefault(true)
    }
    private fun checkCalls(){
        charge()
        val policy=cfg.policy
        val used=cfg.used()
        counting=false
        if(!cfg.enabled) { keepTimerAlive(); return }
        for(call in tracked.keys.toList()){
            if(exempt(call))continue
            val n=cfg.normalize(call.details.handle?.schemeSpecificPart.orEmpty())
            if(n in policy.exceptions)continue
            val state=call.state
            if(state==Call.STATE_ACTIVE)counting=true
            if(policy.deny(n,used,phoneSpent,false)){
                when(state){
                    Call.STATE_RINGING -> call.reject(false,null)
                    Call.STATE_DIALING,Call.STATE_ACTIVE,Call.STATE_HOLDING -> call.disconnect()
                    else -> Unit
                }
            }
        }
        keepTimerAlive()
    }
    private fun update(){
        checkCalls()
        PhoneSession.refresh()
        if(tracked.isEmpty()){manager.cancel(notificationId);return}
        val ringing=tracked.keys.any { it.state==Call.STATE_RINGING }
        val channel=if(ringing)"incoming_calls" else "active_calls"
        manager.createNotificationChannel(NotificationChannel(channel,if(ringing)"Incoming calls" else "Active calls",
            if(ringing)NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_LOW).apply {
                setSound(null,null)
            })
        val open=PendingIntent.getActivity(this,73,Intent(this,PhoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),PendingIntent.FLAG_IMMUTABLE)
        val builder=Notification.Builder(this,channel).setSmallIcon(R.drawable.ic_notification)
            .setCategory(Notification.CATEGORY_CALL).setOngoing(true).setVisibility(Notification.VISIBILITY_PRIVATE)
            .setContentTitle(if(ringing)"Incoming call" else "Call in progress").setContentText("Tap for call controls")
            .setContentIntent(open).setColor(Color.rgb(22,104,83))
        if(ringing)builder.setFullScreenIntent(open,true)
        if(android.os.Build.VERSION.SDK_INT>=31) {
            fun action(label:String)=PendingIntent.getBroadcast(this,0,Intent(this,CallButton::class.java)
                .setAction(label).setData("timelens:${tracked.keys.first().hashCode()}".toUri()),PendingIntent.FLAG_IMMUTABLE)
            val person=Person.Builder().setName(if(ringing)"Incoming call" else "Phone call").setImportant(true).build()
            builder.setStyle(if(ringing) Notification.CallStyle.forIncomingCall(person,action("decline"),action("answer"))
                else Notification.CallStyle.forOngoingCall(person,action("end")))
        }
        runCatching{manager.notify(notificationId,builder.build())}
    }
    override fun onCallAdded(call:Call){
        super.onCallAdded(call)
        PhoneSession.service=this
        val listener=object:Call.Callback(){
            override fun onStateChanged(c:Call,state:Int){
                update()
                if(state==Call.STATE_ACTIVE)onBringToForeground(false)
            }
            override fun onDetailsChanged(c:Call,details:Call.Details){update()}
        }
        tracked[call]=listener
        call.registerCallback(listener)
        update()
        if(call.details.callDirection==Call.Details.DIRECTION_OUTGOING || !manager.areNotificationsEnabled())
            runCatching{startActivity(Intent(this,PhoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))}
        if(checking?.isActive!=true)checking=scope.launch {
            var next=0L
            while(isActive && tracked.isNotEmpty()){
                if(SystemClock.elapsedRealtime()>=next){
                    phoneSpent=cfg.enabled && cfg.policy.followPhone && withContext(Dispatchers.IO){
                        runCatching{phoneAllowance(applicationContext)?.let { !it.paused && it.left==0L }==true}.getOrDefault(false)
                    }
                    next=SystemClock.elapsedRealtime()+5000
                }
                checkCalls();PhoneSession.refresh();delay(1000)
            }
        }
    }
    override fun onCallRemoved(call:Call){
        tracked.remove(call)?.let(call::unregisterCallback)
        super.onCallRemoved(call)
        if(tracked.isEmpty()){checking?.cancel();phoneSpent=false;PhoneSession.service=null}
        update()
    }
    override fun onBringToForeground(showDialpad:Boolean) {
        startActivity(Intent(this,PhoneActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }
    override fun onDestroy(){
        charge()
        counting=false
        keepTimerAlive()
        scope.cancel()
        tracked.forEach { (c,cb)->c.unregisterCallback(cb) }
        manager.cancel(notificationId)
        if(PhoneSession.service===this)PhoneSession.service=null
        PhoneSession.refresh()
        super.onDestroy()
    }
}

class CallButton:android.content.BroadcastReceiver(){
    override fun onReceive(c:android.content.Context,i:Intent){
        val calls=PhoneSession.service?.calls ?: return
        if(calls.firstOrNull()?.hashCode()?.toString()!=i.data?.schemeSpecificPart)return
        when(i.action){
            "answer"->calls.firstOrNull {it.state==Call.STATE_RINGING}?.answer(VideoProfile.STATE_AUDIO_ONLY)
            "decline"->calls.firstOrNull {it.state==Call.STATE_RINGING}?.reject(false,null)
            "end"->calls.firstOrNull {it.state==Call.STATE_ACTIVE || it.state==Call.STATE_DIALING}?.disconnect()
        }
    }
}
