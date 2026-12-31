package `in`.venusapp.timelens.platform

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.view.*
import android.widget.*
import java.time.ZonedDateTime
import kotlinx.coroutines.*
import `in`.venusapp.timelens.data.*
import `in`.venusapp.timelens.domain.*

internal data class Allowance(val rule: SharedBudget, val spent: Long?, val left: Long?, val paused: Boolean, val activeApp:String?)
internal fun Allowance.counting() = (left ?: 0)>0 && activeApp?.let(rule::includes)==true

internal fun phoneAllowance(c: Context, showGroup: Boolean = false, dashboard: Boolean = false): Allowance? {
    val p = Preferences(c)
    if (!dashboard && !p.blocksEnabled) return null
    val now = ZonedDateTime.now()
    val ms = now.toInstant().toEpochMilli()
    val active = p.effectiveBudgets.filter { it.window(now) != null }
    val rules = active.filter { it.phone }
    if (rules.isEmpty()) return null
    var app:String?=null
    val values = UsageRepository(c,p).use { it.budgetUsage(if (showGroup) active else rules, ms){pkg->app=pkg} }
    if(!c.getSystemService(android.os.PowerManager::class.java).isInteractive ||
        c.getSystemService(android.app.KeyguardManager::class.java).isKeyguardLocked)app=null
    else if (app == null) app = ""
    fun allowance(b: SharedBudget): Allowance {
        val used = values[b.id]
        val left = if (p.reached(b,b.window(now)!!.first,used)) 0L
            else used?.let { (b.minutes*60000L-it).coerceAtLeast(0) }
        return Allowance(b,used,left,b.strength != Strength.Strict && b.breakUntil > ms,app)
    }
    val order = compareBy<Allowance> { it.paused }.thenBy { it.left ?: Long.MAX_VALUE }
    val phone = rules.map(::allowance).minWithOrNull(order) ?: return null
    val current = app ?: return phone
    if (!showGroup || phone.paused || phone.left != 0L || !phone.rule.includes(current)) return phone
    val groups = active.filter { !it.phone && it.includes(current) }.map(::allowance)
    if (groups.none { it.rule.continueAfterPhone && (it.left ?: 0) > 0 }) return phone
    return groups.minWithOrNull(order) ?: phone
}

internal fun clockTime(ms: Long): String {
    val s = (ms.coerceAtLeast(0)+999)/1000
    return "%d:%02d:%02d".format(s/3600,s/60%60,s%60)
}

internal class PhoneEdge(private val service: AppBlockService, private val scope: CoroutineScope) {
    private val wm = service.getSystemService(WindowManager::class.java)
    private fun dp(n:Int)=(service.resources.displayMetrics.density*n).toInt()
    private var view: View?=null
    fun ownsWindow(id: Int) = view?.let {
        it.isAttachedToWindow && it.createAccessibilityNodeInfo().windowId == id
    } == true
    private var balance:Job?=null
    fun changed(){
        balance?.cancel()
        balance=scope.launch {
            delay(180)
            while (isActive) {
                val left = withContext(Dispatchers.IO) {
                    runCatching { LensTile.refresh(service.applicationContext, true) }
                        .onFailure { android.util.Log.w("TimeLensBalance", "Widget refresh failed", it) }
                        .getOrNull()
                } ?: break
                if (left > 10500L) break
                delay(left.coerceAtLeast(100L))
            }
        }
    }
    private var refresh: Job?=null
    private var ticking: Job?=null
    private val mint=Color.rgb(150,237,201)
    private fun panel(color:Int)=GradientDrawable().apply {
        setColor(color)
        cornerRadii=floatArrayOf(20f,20f,0f,0f,0f,0f,20f,20f).map { dp(it.toInt()).toFloat() }.toFloatArray()
    }
    private var paymentVisible = true
    fun setPaymentVisible(visible: Boolean) {
        if (paymentVisible == visible) return
        paymentVisible = visible
        if (visible) dismiss() else start()
    }
    fun start() {
        stop()
        refresh=scope.launch {
            while(isActive) {
                val prefs=Preferences(service)
                val visible=!paymentVisible && service.interactive() && prefs.blocksEnabled &&
                    service.getSharedPreferences("timelens",0).getBoolean("floatingTimer",false) &&
                    prefs.effectiveBudgets.any { it.phone && it.window(ZonedDateTime.now())!=null }
                if(!visible) dismiss() else if(view==null) show(false)
                changed()
                val next=if(service.interactive() && prefs.blocksEnabled) withContext(Dispatchers.IO) {
                    runCatching { BudgetAlerts.check(service.applicationContext,prefs) }.getOrDefault(10000L)
                } else 60000L
                delay(next)
            }
        }
    }
    fun stop(){balance?.cancel();refresh?.cancel();dismiss()}
    private fun dismiss(){
        ticking?.cancel()
        view?.let { runCatching { wm.removeView(it) } }
        view=null
    }
    private fun show(expand:Boolean) {
        dismiss()
        if(paymentVisible || !service.interactive()) return
        val box=object : LinearLayout(service) {
            override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                if (expand && event.action == MotionEvent.ACTION_OUTSIDE) post { if (view === this) show(false) }
                return super.dispatchTouchEvent(event)
            }
        }.apply {
            orientation=LinearLayout.VERTICAL
            gravity=Gravity.CENTER
            background=panel(Color.rgb(23,32,45))
            contentDescription=if(expand) "Close phone time" else "Phone time remaining"
            setOnClickListener { show(!expand) }
        }
        fun line(value:String,size:Float,ink:Int)=TextView(service).apply {
            text=value;textSize=size;setTextColor(ink);gravity=Gravity.CENTER
            box.addView(this)
        }
        if(!expand) {
            line("‹",21f,mint)
        } else {
            box.setPadding(dp(18),dp(16),dp(18),dp(16))
            val title=line("PHONE TIME",12f,mint)
            val time=line("…",32f,Color.WHITE)
            time.typeface=android.graphics.Typeface.DEFAULT_BOLD
            val track=ProgressBar(service,null,android.R.attr.progressBarStyleHorizontal).apply {
                max=1000;progressTintList=android.content.res.ColorStateList.valueOf(mint)
                box.addView(this,dp(182),dp(18))
            }
            val detail=line("",13f,Color.WHITE)
            val note=line("",12f,mint)
            ticking=scope.launch {
                while(isActive) {
                    val a=withContext(Dispatchers.IO){runCatching{phoneAllowance(service, showGroup = true)}.getOrNull()}
                    if(a==null){show(false);return@launch}
                    a.activeApp?.let(service::verifyDrawerApp)
                    title.text=when {
                        a.left==0L -> "LIMIT REACHED"
                        !a.rule.phone -> "GROUP TIME LEFT"
                        else -> "PHONE TIME LEFT"
                    }
                    time.text=a.left?.let(::clockTime) ?: "—"
                    track.progress=((a.spent ?: 0)*1000/(a.rule.minutes*60000L)).toInt().coerceAtMost(1000)
                    detail.text=if(a.spent==null) "Usage access needed" else "${a.spent/60000} of ${a.rule.minutes} min used"
                    note.text=when {
                        !a.rule.phone -> a.rule.name.take(28)
                        a.activeApp in a.rule.packages -> "Allowed app · No time used"
                        a.rule.end==1440 -> "Resets at midnight"
                        else -> "Ends at %02d:%02d".format(a.rule.end/60,a.rule.end%60)
                    }
                    delay(1000 - System.currentTimeMillis()%1000)
                }
            }
        }
        val params=WindowManager.LayoutParams(if(expand)dp(228) else dp(23),if(expand)-2 else dp(58),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or
                WindowManager.LayoutParams.FLAG_WATCH_OUTSIDE_TOUCH,PixelFormat.TRANSLUCENT).apply {
            gravity=Gravity.END or Gravity.CENTER_VERTICAL;y=-dp(96)
        }
        runCatching { wm.addView(box,params);view=box }.onFailure { dismiss() }
    }
}
