package `in`.venusapp.timelens.domain

import family.Boundary
import family.Position
import org.junit.Assert.*
import org.junit.Test

class PlacesTest {
    private val home=Position(1000000, 12.0, 77.0, 5)
    private val school=home.copy(lat=12.012)
    private fun Boundary.step(p:Position, offset:Long, center:Position=home)=
        observe(p.copy(at=home.at+offset),center,200,home.at+offset)
    @Test fun simultaneousArrivalAndDeparture(){
        var h=Boundary().step(home,0)
        var s=Boundary().step(home,0,school)
        assertEquals(true,h.inside)
        assertEquals(false,s.inside)
        h=h.step(school,10000)
        s=s.step(school,10000,school)
        assertEquals(true,h.inside)
        assertEquals(false,s.inside)
        assertEquals(false,h.step(school,20000).inside)
        assertEquals(true,s.step(school,20000,school).inside)
    }
    @Test fun driftAndReplaysDoNotNotify(){
        val inside=Boundary().step(home,0)
        val drift=inside.step(school,10000)
        assertEquals(drift,drift.step(school,10000))
        assertEquals(drift,drift.step(school,5000))
        assertEquals(true,drift.step(home,20000).inside)
        assertEquals(true,drift.step(school,13000).inside)
        assertEquals(true,drift.step(school,150000).inside)
        assertEquals(true,drift.step(home.copy(lat=12.0018),20000).inside)
        assertEquals(true,drift.step(school.copy(accuracy=170),20000).inside)
        assertEquals(drift,drift.observe(school,home,200,home.at+300000))
    }
    @Test fun historySamplesMovementAndStationaryPhones(){
        assertTrue(home.sampleAfter(null))
        assertFalse(school.copy(at=home.at+15000).sampleAfter(home))
        assertTrue(school.copy(at=home.at+30000).sampleAfter(home))
        assertFalse(home.copy(at=home.at+30000).sampleAfter(home))
        assertTrue(home.copy(at=home.at+600000).sampleAfter(home))
        assertFalse(home.copy(lat=91.0).valid(home.at))
    }
}
