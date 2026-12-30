package family
import androidx.compose.animation.core.*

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
import family.parent.R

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
                Text("Unlock TimeJudge to open a shortcut.")
                listOf(
                    Triple("Family map",R.layout.map_widget,MapWidget::class.java),
                    Triple("Usage",R.layout.activity_widget,ActivityWidget::class.java)
                ).forEach { (name,layout,type) ->
                    Row(verticalAlignment=androidx.compose.ui.Alignment.CenterVertically) {
                    Text(name,Modifier.weight(1f),style=MaterialTheme.typography.titleMedium)
                    OutlinedButton({
                        fallback=!runCatching {manager.isRequestPinAppWidgetSupported &&
                            manager.requestPinAppWidget(ComponentName(context,type),null,null)}.getOrDefault(false)
                    }){Text("+ Add")}
                    }
                    val reveal=remember { Animatable(0f) }
                    LaunchedEffect(layout) { reveal.animateTo(1f,tween(400)) }
                    AndroidView(factory={ LayoutInflater.from(it).inflate(layout,null,false) },
                        modifier=Modifier.fillMaxWidth().height(94.dp),update={ view ->
                            view.alpha=reveal.value
                            view.translationY=(1f-reveal.value)*18f
                        })
                }
                if(fallback)Text("Press and hold an empty area of your home screen, then choose Widgets → TimeJudge.")
            }
        }
    }
}
