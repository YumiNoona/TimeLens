package `in`.venusapp.timelens.ui

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.view.LayoutInflater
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
                Text("Previews use sample data.")
                listOf(
                    Triple("Screen time",R.layout.tl_usage,UsageTile::class.java),
                    Triple("Time left",R.layout.tl_balance,BalanceTile::class.java),
                    Triple("Take a break",R.layout.tl_break,BreakTile::class.java),
                    Triple("Daily quote",R.layout.tl_quote,QuoteTile::class.java)
                ).forEach { (name,layout,type) ->
                    AndroidView(factory={ LayoutInflater.from(it).inflate(layout,null,false) },
                        modifier=Modifier.fillMaxWidth().height(154.dp))
                    OutlinedButton({
                        fallback=!runCatching {manager.isRequestPinAppWidgetSupported &&
                            manager.requestPinAppWidget(ComponentName(context,type),null,null)}.getOrDefault(false)
                    }){Text("Add "+name.lowercase())}
                }
                if(fallback)Text("Press and hold an empty area of your home screen, then choose Widgets → TimeLens.")
            }
        }
    }
}
