package `in`.venusapp.timelens.domain

import family.*
import org.junit.Assert.*
import org.junit.Test

class JourneyTest {
    private fun fix(min:Int,lon:Double=77.0)=Position(min*60000L,12.0,lon,6)
    private val school=Landmark("School",fix(0),200)
    @Test fun staysAreSplitAtGapsAndClippedToDay(){
        val rows=listOf(fix(-5),fix(5),fix(30),fix(40),fix(45,77.03),fix(51,77.03))
        val result=Journey.visits(rows,listOf(school),0,50*60000)
        assertEquals(listOf("School","School","Unlabelled stop"),result.map {it.label})
        assertEquals(listOf(5L,10L,5L),result.map {(it.end-it.start)/60000})
    }
    @Test fun noInventedTimeFromSingleOrUnreliableFix(){
        assertTrue(Journey.visits(listOf(fix(0),fix(6).copy(accuracy=150)),listOf(school),0,999999).isEmpty())
        assertTrue(Journey.visits(listOf(fix(0),fix(4)),emptyList(),0,999999).isEmpty())
    }
    @Test fun bothPointsFitAcrossDateLine(){
        val points=listOf(fix(0,179.98),fix(1,-179.98))
        val frame=Frame.fit(points)
        assertTrue(frame.zoom>=10)
        for(p in points) assertTrue(kotlin.math.abs(Frame.near(Frame.x(p),frame.x)-frame.x)*(1 shl frame.zoom)<.5)
    }
    @Test fun pairingIsShortLivedAndAlphanumeric(){
        repeat(100){
            val code=Wire.shortCode()
            assertEquals(5,code.length)
            assertTrue(code.any(Char::isLetter) && code.any(Char::isDigit))
            assertEquals(6,Wire.matchNumber(Wire.rendezvous(code)).length)
        }
        assertEquals(180000L,Wire.lifetime)
    }
}
