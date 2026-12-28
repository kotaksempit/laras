package com.kotaksempit.laras.protocol

import com.kotaksempit.laras.hex
import com.kotaksempit.laras.tide.Port
import com.kotaksempit.laras.tide.shippedPorts
import com.kotaksempit.laras.toHex
import com.kotaksempit.laras.zone.testTables
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.ZoneId

/** [name] is honolulu (as Casio's app sent it), kelang or sydney (shown right by the owner's watch on 2026-12-23). */
fun tideRecord(name: String): ByteArray =
    object {}.javaClass.getResource("/tides/$name.hex")!!.readText().trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray()

class TidesTest {
    private fun city(zone: String) = testTables.homeCityFor(ZoneId.of(zone))!!

    private fun shipped(name: String): ByteArray {
        val port = shippedPorts.all.first { it.name == name }
        return encodeTideRecord(port, city(port.zone))
    }

    private fun port(name: String = "X", z0: Double? = 100.0, height: Double = 50.0) =
        Port(10000, name, "", "", 1.0, 2.0, "Asia/Kuala_Lumpur", z0, "O1 $height 1.0;K1 $height 2.0;M2 $height 3.0;S2 $height 4.0")

    @Test fun sameAsCasiosApp() {
        val honolulu = Port(
            1974, "Honolulu", "", "", 21.31, -157.87, "Pacific/Honolulu", 25.1,
            "Sa 4.0 191.0;Mf 0.7 37.2;2Q1 0.2 76.0;Q1 1.4 74.3;rho1 0.3 76.2;O1 8.7 76.2;M1 0.5 95.3;P1 4.8 76.6;K1 15.8 76.5;" +
                "J1 1.0 83.6;OO1 0.6 91.4;2N2 0.4 118.6;mu2 0.5 89.1;N2 3.4 125.1;nu2 0.6 135.6;M2 17.8 129.6;lambda2 0.1 122.3;" +
                "L2 0.5 134.0;T2 0.3 114.3;S2 5.7 113.8;R2 0.0 113.1;K2 1.6 107.0",
        )
        assertArrayEquals(tideRecord("honolulu"), encodeTideRecord(honolulu, city("Pacific/Honolulu"), timeBase = 6, pattern = 135))
    }

    @Test fun sameAsTheOneTheWatchShowedRight() = assertArrayEquals(tideRecord("kelang"), shipped("Kelang"))
    @Test fun daylightSaving() = assertArrayEquals(tideRecord("sydney"), shipped("Sydney Fort Denison"))

    @Test fun everyPortHasARecord() {
        for (p in shippedPorts.all) {
            val r = encodeTideRecord(p, city(p.zone))
            assertEquals(p.name, 1009, r.size)
            assertEquals(p.name, 7, r[1008].toInt())
            assertEquals("${p.name} has no name", true, r[1].toInt() in 33..126)
        }
    }

    @Test fun names() {
        assertEquals("ALESUND", tideName("Ålesund"))
        assertEquals("BODO", tideName("Bodø"))
        assertEquals("SYDNEY FORT DENIS", tideName("Sydney Fort Denison"))
        assertEquals("PORT", tideName("新港"))
    }

    /** The four main tides add up to 200 cm. */
    @Test fun unknownMeanLevel() = assertArrayEquals(encodeTideRecord(port(z0 = 200.0), city("Asia/Kuala_Lumpur")), encodeTideRecord(port(z0 = null), city("Asia/Kuala_Lumpur")))

    @Test fun hugeTideKeepsThePatternInRange() {
        val r = encodeTideRecord(port(z0 = null, height = 400.0), city("Asia/Kuala_Lumpur"))
        assertEquals(25, r[46].toInt())
    }

    @Test fun setting() {
        assertEquals(TideSetting(4, 1974), decodeTideSetting(hex("02 04 B6 07 B6 07 00")))
        assertEquals(TideSetting(0, 0), decodeTideSetting(hex("02 00 B6 07 00 00 00")))
        assertNull(decodeTideSetting(hex("03 04 B6 07 B6 07 00")))
        assertNull(decodeTideSetting(hex("02 04 B6")))
    }

    @Test fun choosingAPortKeepsTheRest() =
        assertEquals("2E 02 04 B6 07 10 27 01", encodeTideSetting(hex("02 00 B6 07 00 00 01"), 10000).toHex())
}
