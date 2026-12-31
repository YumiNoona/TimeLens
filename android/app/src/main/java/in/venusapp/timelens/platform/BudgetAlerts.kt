package `in`.venusapp.timelens.platform

import androidx.core.content.edit

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import java.time.ZonedDateTime
import `in`.venusapp.timelens.data.Preferences
import `in`.venusapp.timelens.data.UsageRepository

internal object BudgetAlerts {
    private val previous = mutableMapOf<String,Long>()

    @Synchronized fun check(context:Context,prefs:Preferences, includeExpiry:Boolean = false):Long {
        val now=ZonedDateTime.now()
        val rules=prefs.effectiveBudgets.filter { (includeExpiry || it.alertMinutes.isNotEmpty()) && it.window(now)!=null }
        if(rules.isEmpty()){previous.clear();return 10000L}
        val keys = rules.associateWith { "${it.id}/${it.window(now)!!.first}/${it.minutes}" }
        previous.keys.retainAll(keys.values.toSet())
        val times=UsageRepository(context,prefs).use { it.budgetUsage(rules,now.toInstant().toEpochMilli()) }
        val state=context.getSharedPreferences("allowance_alerts",0)
        var next=10000L
        for(rule in rules){
            val spent=times[rule.id] ?: continue
            val left=rule.minutes*60000L-spent
            val start=rule.window(now)!!.first
            val key=keys.getValue(rule)
            val last=previous.put(key,left) ?: left+10000L
            val threshold=if (includeExpiry && left <= 0) 0 else rule.nextAlert(last,left)
            if(threshold!=null && context.getSystemService(NotificationManager::class.java).areNotificationsEnabled() && state.getLong("${rule.id}/$threshold",0)!=start){
                val manager=context.getSystemService(NotificationManager::class.java)
                val id=if(rule.vibrate)"budget_vibration" else "budget_quiet"
                val channel=NotificationChannel(id,if(rule.vibrate)"Time limits with vibration" else "Quiet time limits",
                    NotificationManager.IMPORTANCE_DEFAULT).apply {
                    setSound(null,null)
                    enableVibration(rule.vibrate)
                    if(rule.vibrate)vibrationPattern=longArrayOf(0,200,120,250)
                }
                manager.createNotificationChannel(channel)
                val label=if(threshold%60==0)"${threshold/60} h" else "$threshold min"
                BackgroundTasks.notify(context,if (threshold == 0) "Time limit reached" else "$label left",rule.name.ifBlank { if(rule.phone)"Phone" else "App group" },
                    key.hashCode(),id)
                state.edit { putLong("${rule.id}/$threshold",start) }
            }
            if (includeExpiry && left > 0) next = minOf(next, left.coerceAtLeast(300))
            for(t in rule.alertMinutes){
                val delta=left-t*60000L
                if(delta>0)next=minOf(next,delta.coerceAtLeast(300))
            }
        }
        return next
    }
}
