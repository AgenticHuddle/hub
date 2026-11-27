package dev.agentichuddle.hub

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class HopLedgerTest {

    @Test
    fun `the ledger forgets the oldest entries beyond its capacity`() {
        val ledger = HopLedger(capacity = 2)

        ledger.record("a", 0)
        ledger.record("b", 1)
        ledger.record("c", 2)

        assertNull(ledger.hopsOf("a"))
        assertEquals(1, ledger.hopsOf("b"))
        assertEquals(2, ledger.hopsOf("c"))
    }
}
