package `in`.venusapp.timelens.data

import androidx.test.platform.app.InstrumentationRegistry
import family.*
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class TracksTest {
    @Test fun historyIsBoundedAndSeparateForEachChild(){
        val db=Tracks.get(InstrumentationRegistry.getInstrumentation().targetContext)
        val now=System.currentTimeMillis()
        val a=UUID.randomUUID().toString()
        val b=UUID.randomUUID().toString()
        try{
            assertEquals(500L*86400000,Tracks.KEEP)
            val today=java.time.LocalDate.now()
            val day=today.minusDays(500)
            val stats=org.json.JSONObject().put("day",day.toString()).put("apps",org.json.JSONArray()).put("total",12345)
            db.saveUsage(a,stats)
            assertEquals(12345,db.usage(a,day)?.getInt("total"))
            assertNull(db.usage(b,day))
            db.saveUsage(a,stats.put("day",day.minusDays(1).toString()))
            assertNull(db.usage(a,day.minusDays(1)))
            val past=now-Tracks.KEEP
            val points=List(220){Position(past+it*60000L,12.0,77.0,5)}
            db.save(a,points+points.first().copy(at=past-1),now)
            db.save(a,points,now)
            db.save(b,listOf(points.last()),now)
            assertEquals(points,db.read(a,0,now))
            assertEquals(points.take(96),db.read(a,past,now,96))
            assertEquals(points.drop(96).take(96),db.read(a,points[95].at+1,now,96))
            db.clear(a)
            assertTrue(db.read(a,0,now).isEmpty())
            assertEquals(listOf(points.last()),db.read(b,0,now))
            assertNotNull(db.usage(a,day))
        }finally{db.forget(a);db.forget(b)}
    }
}
