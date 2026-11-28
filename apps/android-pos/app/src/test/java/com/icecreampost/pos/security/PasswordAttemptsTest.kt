package com.icecreampost.pos.security

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PasswordAttemptsTest {
    @Test
    fun `fifth failure starts a full cooldown and further attempts leave its deadline intact`() {
        val first = PasswordAttempts().afterRejection(1_000)
        assertEquals("Check the stall code, employee ID, and password. 4 attempts left on this POS.", first.rejectionMessage(1_000))
        val four = first.afterRejection(1_100).afterRejection(1_200).afterRejection(1_300)
        assertEquals("Check the stall code, employee ID, and password. 1 attempt left on this POS.", four.rejectionMessage(1_300))
        assertNull(four.cooldownMessage(1_300))

        val blocked = four.afterRejection(1_899)
        assertEquals("0 attempts left on this POS. Try again in 15 minutes.", blocked.rejectionMessage(1_899))
        assertEquals(blocked, blocked.afterRejection(2_000))
        assertEquals("0 attempts left on this POS. Try again in 1 minute.", blocked.cooldownMessage(2_798))
        assertNull(blocked.cooldownMessage(2_799))
        assertEquals(1, blocked.afterRejection(2_799).count)
    }

    @Test
    fun `activation of password feedback preserves an existing offline attempt window`() {
        val previous = Json.decodeFromString<PasswordAttempts>("""{"count":3,"until":1900}""")
        assertEquals(4, previous.afterRejection(1_899).count)
        assertEquals(1, previous.afterRejection(1_900).count)
    }
}
