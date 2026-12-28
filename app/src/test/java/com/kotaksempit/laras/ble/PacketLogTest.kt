package com.kotaksempit.laras.ble

import com.kotaksempit.laras.hex
import org.junit.Assert.assertEquals
import org.junit.Test

class PacketLogTest {
    @Test fun profileIsHidden() {
        assertEquals("<- 45 (hidden)", packetText(false, hex("45 00 11 22")))
        assertEquals("-> 45 (hidden)", packetText(true, hex("45 00 11 22")))
    }

    @Test fun theRestIsShown() {
        assertEquals("-> 45", packetText(true, hex("45")))
        assertEquals("<- 13 45 00", packetText(false, hex("13 45 00")))
        assertEquals("<- FF 81 45", packetText(false, hex("FF 81 45")))
    }
}
