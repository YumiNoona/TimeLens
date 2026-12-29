package `in`.venusapp.timelens.platform

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.widget.RemoteViews
import android.view.View
import `in`.venusapp.timelens.MainActivity
import `in`.venusapp.timelens.R
import `in`.venusapp.timelens.data.*
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.*

class UsageTile: LensTile()
class BalanceTile: LensTile()
class BreakTile: LensTile()
class QuoteTile: LensTile()
open class LensTile: AppWidgetProvider() {
    override fun onUpdate(context:Context, manager:AppWidgetManager,ids:IntArray) {
        val pending=goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { refresh(context) } finally { pending.finish() }
        }
    }
    companion object {
        private val layouts = mapOf(UsageTile::class.java to R.layout.tl_usage, BalanceTile::class.java to R.layout.tl_balance,
            BreakTile::class.java to R.layout.tl_break,QuoteTile::class.java to R.layout.tl_quote)
        private val thoughts=listOf("Attention is a choice.","Make space for quiet.","Do one thing slowly.","Leave room for wonder.","Be here for this moment.","Let the next tap wait.","Small pauses add up.")
        private val breaks=listOf("Look away" to "Focus on a distant object for 20 seconds.","Stretch" to "Relax your jaw and roll your shoulders.","Reset" to "Stand up and take a short walk.","Breathe" to "Take five slow, easy breaths.")
        private fun minutes(ms:Long):String {
            val m=ms/60000
            return if(m>=60) "${m/60}h ${m%60}m" else "$m min"
        }
        @Synchronized fun refresh(c:Context, balanceOnly:Boolean=false): Long? {
            var remaining: Long? = null
            val manager=AppWidgetManager.getInstance(c)
            val today=LocalDate.now()
            val prefs=Preferences(c)
            for((type,layout) in layouts) {
                if(balanceOnly && type!=BalanceTile::class.java)continue
                val ids=manager.getAppWidgetIds(ComponentName(c,type))
                if(ids.isEmpty())continue
                val remote=RemoteViews(c.packageName,layout)
                var countdown:Long?=null
                val info=runCatching { when {
                    layout==R.layout.tl_quote -> thoughts[today.toEpochDay().mod(thoughts.size)] to today.dayOfWeek.name.lowercase().replaceFirstChar { it.uppercase() }
                    layout==R.layout.tl_break -> breaks[LocalTime.now().hour%breaks.size]
                    AppLock(c).enabled -> "Locked" to "Open TimeLens"
                    layout==R.layout.tl_usage -> UsageRepository(c,prefs).use {
                        val day=it.load(today)
                        if(!day.hasAccess) "Usage access" to "Open TimeLens to allow"
                        else minutes(day.total) to "${day.sessions.size} visits  ·  ${day.apps.size} apps"
                    }
                    else -> {
                        val a=phoneAllowance(c)
                        when {
                            a==null -> "No active limit" to "Set a phone limit in Block"
                            a.left==null -> "Usage access" to "Open TimeLens to allow"
                            else -> {
                                val running=AppBlockService.connected && a.counting()
                                if(running) { countdown=a.left; remaining=a.left }
                                val status=when {
                                    a.left==0L -> "LIMIT REACHED"
                                    running -> "PHONE TIME LEFT"
                                    !AppBlockService.connected -> "ACCESSIBILITY OFF"
                                    a.activeApp in a.rule.packages -> "ALLOWED APP"
                                    else -> "PHONE TIME LEFT"
                                }
                                remote.setTextViewText(R.id.kicker,status)
                                clockTime(a.left) to "${(a.spent ?: 0)/60000} of ${a.rule.minutes} min used"
                            }
                        }
                    }
                }}.getOrDefault("Unavailable" to "Open TimeLens")
                if(type==BalanceTile::class.java){
                    if(countdown==null && (AppLock(c).enabled || info.first.firstOrNull()?.isDigit()!=true))remote.setTextViewText(R.id.kicker,"PHONE LIMIT")
                    remote.setViewVisibility(R.id.amount,if(countdown==null) View.VISIBLE else View.GONE)
                    remote.setViewVisibility(R.id.countdown,if(countdown==null) View.GONE else View.VISIBLE)
                    remote.setChronometerCountDown(R.id.countdown,true)
                    remote.setChronometer(R.id.countdown,android.os.SystemClock.elapsedRealtime()+(countdown ?: 0L),null,countdown!=null)
                }
                remote.setTextViewText(R.id.amount,info.first)
                remote.setTextViewText(R.id.summary,info.second)
                remote.setOnClickPendingIntent(R.id.tile,PendingIntent.getActivity(c,0,Intent(c,MainActivity::class.java),PendingIntent.FLAG_IMMUTABLE))
                manager.updateAppWidget(ids,remote)
            }
            return remaining
        }
    }
}
