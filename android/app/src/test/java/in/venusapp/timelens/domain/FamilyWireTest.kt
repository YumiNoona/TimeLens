package `in`.venusapp.timelens.domain

import family.Wire
import org.junit.Assert.*
import org.junit.Test

class FamilyWireTest {
    @Test fun independentPhonesAgreeAndExchangeReports() {
        val a=Wire.keys()
        val b=Wire.keys()
        val invite=Wire.invite()
        val parent=Wire.agree(invite,Wire.encode(a.private.encoded),Wire.encode(b.public.encoded))
        val child=Wire.agree(invite,Wire.encode(b.private.encoded),Wire.encode(a.public.encoded))
        assertEquals(parent,child)
        assertEquals(43,Wire.address(child).length)
        val packet=Wire.seal(parent,"parent","daily 120")
        assertEquals("daily 120",Wire.open(child,"parent",packet))
        assertEquals("☀",Wire.open(parent,"child",Wire.seal(child,"child","☀")))
        assertNotEquals(packet,Wire.seal(parent,"parent","daily 120"))
    }
    @Test fun rejectsOtherDevicesDirectionsAndCorruptReports(){
        val secret=Wire.invite()
        val message=Wire.seal(secret,"child","sample")
        assertTrue(runCatching{Wire.open(Wire.invite(),"child",message)}.isFailure)
        assertTrue(runCatching{Wire.open(secret,"parent",message)}.isFailure)
        assertTrue(runCatching{Wire.open(secret,"child",message.dropLast(3))}.isFailure)
    }
}
