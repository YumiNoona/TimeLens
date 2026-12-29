package family

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

object Trail {
    const val DAY=86400000L
    fun point(fix: JSONObject) = Position(fix.getLong("at"),fix.getDouble("lat"),
        fix.getDouble("lon"),fix.getInt("accuracy"))
    fun encode(points:List<Position>)=JSONArray().apply {
        points.forEach { p -> put(JSONArray().put(p.at).put((p.lat*100000).roundToInt())
            .put((p.lon*100000).roundToInt()).put(p.accuracy)) }
    }
    fun read(rows: JSONArray, now:Long): List<Position> = List(rows.length()){ i ->
        val row=rows.getJSONArray(i)
        Position(row.getLong(0),row.getInt(1)/100000.0,row.getInt(2)/100000.0,row.getInt(3))
    }.filter { it.at in now-DAY..now+60000 }
    fun recent(store:SharedPreferences,now:Long):List<Position> =
        read(JSONArray(store.getString("trail","[]")),now)
    @Synchronized fun record(store:SharedPreferences,point:Position?,now:Long):JSONArray {
        val old=store.getString("trail","[]")
        val rows=read(JSONArray(old),now).toMutableList()
        if(point!=null && point.valid(now) && point.sampleAfter(rows.lastOrNull()))rows.add(point)
        val encoded=encode(rows.takeLast(144))
        if(encoded.toString()!=old)store.edit().putString("trail",encoded.toString()).apply()
        return encoded
    }
}
