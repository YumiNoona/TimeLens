package `in`.venusapp.timelens.data

import android.content.ContextWrapper
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.*
import org.junit.Test

class AppLockRecoveryTest {
    @Test fun pinRequiredAndRecoverySingleUse() {
        val lock = AppLock(object: ContextWrapper(InstrumentationRegistry.getInstrumentation().targetContext) {
            override fun getSharedPreferences(name:String, mode:Int) =
                super.getSharedPreferences("test_recovery", mode)
        })
        val email = "test@example.com"
        val secret = "test only long phrase"
        lock.store.edit().clear().commit()
        try {
            lock.set("123456")
            assertFalse(lock.enroll("222222",email,secret))
            assertTrue(lock.enroll("123456",email,secret))
            assertFalse(lock.store.all.toString().contains(email))
            assertFalse(lock.store.all.toString().contains(secret))
            assertFalse(lock.recover(email,"wrong","456789"))
            assertTrue(lock.recover(email.uppercase(),secret,"456789"))
            assertFalse(lock.recover(email,secret,"111111"))
            assertFalse(lock.verify("123456"))
            assertTrue(lock.verify("456789"))
        } finally { lock.store.edit().clear().commit() }
    }
}
