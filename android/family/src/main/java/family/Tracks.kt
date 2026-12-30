package family

import android.content.Context
import android.content.SharedPreferences
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import org.json.JSONArray

/** Each app owns its own private database. Acknowledged batches allow offline catch-up. */
class Tracks private constructor(c:Context): SQLiteOpenHelper(c,"routes.db",null,2) {
    companion object {
        const val KEEP=500*Trail.DAY
        @Volatile private var instance:Tracks?=null
        fun get(c:Context)=instance ?: synchronized(this){
            instance ?: Tracks(c.applicationContext).also { instance=it }
        }
    }
    override fun onCreate(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE route(profile TEXT,at INTEGER,lat REAL,lon REAL,accuracy INTEGER,PRIMARY KEY(profile,at))")
        createUsage(db)
    }
    private fun createUsage(db:SQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS daily(profile TEXT,day TEXT,data TEXT,PRIMARY KEY(profile,day))")
    }
    override fun onUpgrade(db:SQLiteDatabase,old:Int,new:Int)=createUsage(db)
    fun saveUsage(id:String,stats:org.json.JSONObject) {
        val day=runCatching { java.time.LocalDate.parse(stats.optString("day")) }.getOrNull() ?:return
        val today=java.time.LocalDate.now()
        if(day !in today.minusDays(500)..today.plusDays(1) || !stats.has("apps"))return
        writableDatabase.execSQL("INSERT OR REPLACE INTO daily VALUES(?,?,?)",arrayOf(id,day.toString(),stats.toString()))
    }
    fun usage(id:String,day:java.time.LocalDate):org.json.JSONObject? {
        if(day<java.time.LocalDate.now().minusDays(500))return null
        return readableDatabase.rawQuery("SELECT data FROM daily WHERE profile=? AND day=?",arrayOf(id,day.toString())).use {
            if(it.moveToFirst())org.json.JSONObject(it.getString(0)) else null
        }
    }
    fun forget(id:String){
        clear(id)
        writableDatabase.delete("daily","profile=?",arrayOf(id))
    }
    @Synchronized fun clear(id:String) {
        writableDatabase.delete("route","profile=?",arrayOf(id))
    }
    private var pruned=0L
    @Synchronized fun save(id:String,points:List<Position>,now:Long){
        val db=writableDatabase
        if(now-pruned>=3600000){
            db.delete("route","at<?",arrayOf((now-KEEP).toString()))
            db.delete("daily","day<?",arrayOf(java.time.LocalDate.now().minusDays(500).toString()))
            pruned=now
        }
        if(points.isEmpty())return
        db.beginTransaction()
        try{
            for(p in points)if(p.at in now-KEEP..now+60000)
                db.execSQL("INSERT OR IGNORE INTO route VALUES(?,?,?,?,?)",arrayOf<Any>(id,p.at,p.lat,p.lon,p.accuracy))
            db.setTransactionSuccessful()
        }finally{db.endTransaction()}
    }
    fun migrate(id:String,s:SharedPreferences,now:Long){
        s.getString("trail",null)?.let {
            save(id,Trail.read(JSONArray(it),now),now)
            s.edit().remove("trail").apply()
        }
    }
    fun read(id:String,from:Long,end:Long,limit:Int=4000,reverse:Boolean=false):List<Position> {
        val order=if(reverse)"DESC" else "ASC"
        return readableDatabase.rawQuery("SELECT at,lat,lon,accuracy FROM route WHERE profile=? AND at>=? AND at<? ORDER BY at $order LIMIT $limit",
            arrayOf(id,from.toString(),end.toString())).use { c ->
            buildList { while(c.moveToNext())add(Position(c.getLong(0),c.getDouble(1),c.getDouble(2),c.getInt(3))) }
        }
    }
    @Synchronized fun outgoing(s:SharedPreferences,point:Position?,now:Long,through:Long):JSONArray {
        migrate("self",s,now)
        val last=read("self",now-KEEP,now+60001,1,true).firstOrNull()
        val next=point?.takeIf { it.valid(now) && it.sampleAfter(last) }
        save("self",listOfNotNull(next),now)
        return Trail.encode(read("self",maxOf(now-KEEP,through+1),now+60001,96))
    }
}
