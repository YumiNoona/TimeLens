package `in`.venusapp.timelens.domain

import family.Approval
import java.security.KeyPairGenerator
import org.junit.Assert.*
import org.junit.Test

class FamilyApprovalTest {
    private val generator = KeyPairGenerator.getInstance("EC").apply { initialize(256) }
    private val pair = generator.generateKeyPair()
    private val code = Approval.pairing(pair.public)
    private val now = 100000000L
    private val bonus = Approval.Bonus(now, "Piano & music", 30)
    private val text = Approval.issue(pair.private, bonus)

    @Test fun grantsBindMinutesTargetAndChild() {
        assertEquals(bonus, Approval.verify(code, text, now, 0))
        val other = Approval.pairing(generator.generateKeyPair().public)
        assertTrue(runCatching { Approval.verify(other, text, now, 0) }.isFailure)
        assertTrue(runCatching { Approval.verify(code, text.replace(".30.", ".60."), now, 0) }.isFailure)
        val pause = bonus.copy(minutes = -1)
        assertEquals(pause, Approval.verify(code, Approval.issue(pair.private, pause), now, 0))
        val clear = Approval.Bonus(now + 100, "", 0)
        assertEquals(clear, Approval.verify(code, Approval.issue(pair.private, clear), now+100, now))
    }

    @Test fun rejectReplaysAndExpiredOrMalformedMessages() {
        assertTrue(runCatching { Approval.verify(code, text, now, now) }.isFailure)
        assertTrue(runCatching { Approval.verify(code, text, now + 1800001, 0) }.isFailure)
        assertTrue(runCatching { Approval.verify(code, text, now - 60001, 0) }.isFailure)
        assertTrue(runCatching { Approval.verify(code, "bad", now, 0) }.isFailure)
    }
}
