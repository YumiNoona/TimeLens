package `in`.venusapp.timelens.ui

import androidx.core.content.edit
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.LayoutInflater
import android.view.View
import android.widget.Chronometer
import android.widget.ImageView
import android.os.SystemClock
import androidx.compose.ui.Alignment
import androidx.compose.animation.core.*
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import `in`.venusapp.timelens.R
import `in`.venusapp.timelens.platform.*

@Composable internal fun WidgetShelf(){
    val context=LocalContext.current
    val manager=AppWidgetManager.getInstance(context)
    var open by remember {mutableStateOf(false)}
    var fallback by remember {mutableStateOf(false)}
    Column {
        FilledTonalButton({open=!open},Modifier.fillMaxWidth()){
            Text(if(open)"Hide widgets" else "Preview home screen widgets")
        }
        AnimatedVisibility(open) {
            Column(verticalArrangement=Arrangement.spacedBy(10.dp)){
                Text("Live previews · Sample data", style = MaterialTheme.typography.labelMedium)
                val lock = remember { `in`.venusapp.timelens.data.AppLock(context) }
                if (lock.enabled) {
                    var allowed by remember { mutableStateOf(lock.store.getBoolean("dashboardVisible", false)) }
                    SettingSwitch("Dashboard with App Lock", "Show remaining time and app names on the home screen", allowed) {
                        allowed = it
                        lock.store.edit { putBoolean("dashboardVisible", allowed) }
                        context.sendBroadcast(android.content.Intent(context, DashboardTile::class.java)
                            .setAction(DashboardTile.REFRESH))
                    }
                }
                listOf(
                    Triple("Daily dashboard",R.layout.tl_dashboard,DashboardTile::class.java),
                    Triple("Screen time",R.layout.tl_usage,UsageTile::class.java),
                    Triple("Time left",R.layout.tl_balance,BalanceTile::class.java),
                    Triple("Take a break",R.layout.tl_break,BreakTile::class.java),
                    Triple("Daily quote",R.layout.tl_quote,QuoteTile::class.java)
                ).forEach { (name,layout,type) ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                        FilledTonalButton({
                            fallback=!runCatching { manager.isRequestPinAppWidgetSupported &&
                                manager.requestPinAppWidget(ComponentName(context,type),null,null) }.getOrDefault(false)
                        }) { Text("+ Add") }
                    }
                    TilePreview(layout)
                    if (layout == R.layout.tl_dashboard) Text("Tap Start live on the widget. Usage access is enough. Tap the clock to refresh.", style = MaterialTheme.typography.bodySmall)
                }
                if(fallback)Text("Press and hold an empty area of your home screen, then choose Widgets → TimeLens.")
            }
        }
    }
}

@Composable
private fun TilePreview(layout: Int) {
    val breathing = layout == R.layout.tl_break
    val motion = rememberInfiniteTransition(label = "Widget preview")
    val phase by motion.animateFloat(0f, 1f,
        infiniteRepeatable(tween(if (breathing) 3700 else 2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "Illustration")
    val end = remember { SystemClock.elapsedRealtime() + 58 * 60000L }
    AndroidView(
        factory = { context ->
            val root = LayoutInflater.from(context).inflate(layout, null, false)
            if (layout == R.layout.tl_balance || layout == R.layout.tl_dashboard) {
                root.findViewById<View>(R.id.amount).visibility = View.GONE
                root.findViewById<Chronometer>(R.id.countdown).apply {
                    visibility = View.VISIBLE
                    isCountDown = true
                    base = end
                    setOnChronometerTickListener {
                        val left = (end - SystemClock.elapsedRealtime()).coerceAtLeast(0L)
                        root.findViewById<android.widget.ProgressBar>(R.id.tile_progress).progress = (left / 72000L).toInt()
                        root.findViewById<android.widget.TextView>(R.id.summary).text = root.context.getString(R.string.minutes_used, 120 - (left + 59999) / 60000)
                        if (left == 0L) it.stop()
                    }
                    start()
                }
            }
            root
        },
        modifier = Modifier.fillMaxWidth().height(if (layout == R.layout.tl_dashboard) 254.dp else 138.dp),
        update = { root ->
            val art = root.findViewById<ImageView>(R.id.tile_art) ?: return@AndroidView
            val scale = if (breathing) 0.72f + phase * 0.28f else 0.94f + phase * 0.06f
            art.scaleX = scale
            art.scaleY = scale
            art.rotation = when (layout) {
                R.layout.tl_break -> phase * 45f
                R.layout.tl_balance -> phase * 12f
                else -> 0f
            }
            art.alpha = 0.8f + phase * 0.2f
        }
    )
}
