package `in`.venusapp.timelens.domain
import org.junit.Assert.*
import org.junit.Test

class CallPolicyTest {
    private val mom="+919876543210"
    private val policy=CallPolicy(60,setOf(mom))
    @Test fun boundaries(){
        assertFalse(policy.deny("45678",3599999,false,false))
        assertTrue(policy.deny("45678",3600000,false,false))
        assertTrue(policy.deny(null,0,true,false))
        assertFalse(policy.copy(followPhone=false).deny(null,0,true,false))
    }
    @Test fun exactNumberOnly(){
        assertFalse(policy.deny(mom,7200000,true,false))
        assertTrue(policy.deny("+449876543210",7200000,true,false))
        assertTrue(policy.deny("+919876543211",7200000,true,false))
        assertTrue(policy.deny(null,7200000,true,false))
    }
    @Test fun postDialDigitsDoNotChangeTheCalledNumber() {
        assertEquals(mom, networkNumber("+91 (98765) 43210,1234"))
        assertTrue(policy.deny(networkNumber("+91.98765.43211;99"), 3600000, false, false))
        assertNull(networkNumber("*123#"))
        assertNull(networkNumber("112"))
    }
    @Test fun alwaysAllowEmergency(){
        assertFalse(policy.deny("112",7200000,true,true))
        assertFalse(policy.deny(null,7200000,true,true))
    }
}
