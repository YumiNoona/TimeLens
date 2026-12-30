package family

import android.app.PendingIntent
import android.appwidget.*
import android.content.*
import android.widget.RemoteViews
import family.parent.R

class MapWidget: ShortcutWidget(0,R.layout.map_widget)
class ActivityWidget: ShortcutWidget(2,R.layout.activity_widget)
abstract class ShortcutWidget(private val section:Int,private val layout:Int):AppWidgetProvider(){
    override fun onUpdate(context:Context,manager:AppWidgetManager,ids:IntArray){
        val intent=Intent(context,ParentActivity::class.java).putExtra("section",section)
        val launch=PendingIntent.getActivity(context,section,intent,PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val views=RemoteViews(context.packageName,layout)
        views.setOnClickPendingIntent(R.id.shortcut,launch)
        manager.updateAppWidget(ids,views)
    }
}
