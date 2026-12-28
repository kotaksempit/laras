package com.kotaksempit.laras.tide

import com.kotaksempit.laras.zone.testTables
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.ZoneId

/** The list the app ships. */
val shippedPorts: Ports by lazy { Ports.parse(File("src/main/assets/tides/ports.txt").readText()) }

class PortsTest {
    private val text = """
        10000	a/kelang	Kelang	Selangor	Malaysia	3.0500	101.3580	Asia/Kuala_Lumpur	299.1	M2 137.5 284.1;S2 69.0 325.2
        10001	a/keling	Keling	Melaka	Malaysia	2.2150	102.1530	Asia/Kuala_Lumpur		M2 61.0 356.0
        10002	a/maloy	Måløy	Vestland	Norway	61.9338	5.1133	Europe/Oslo	118.6	M2 70.0 300.0
        10003	a/west	Westpoint	Kelp Bay	Fiji	-17.0000	179.9000	Pacific/Fiji	90.0	M2 50.0 180.0
        broken line
        x	a/bad	Bad	Bad	Bad	1	1	Etc/UTC		M2 1 1
    """.trimIndent()
    private val ports = Ports.parse(text)

    private fun names(q: String) = ports.search(q).map { it.name }

    @Test fun damagedLinesAreLeftOut() = assertEquals(listOf(10000, 10001, 10002, 10003), ports.all.map { it.no })

    @Test fun tides() {
        val p = ports.find(10000)!!
        assertEquals(299.1, p.z0Cm!!, 0.0)
        assertEquals(setOf("M2", "S2"), p.tides().keys)
        assertEquals(137.5, p.tides().getValue("M2").heightCm, 0.0)
        assertEquals(284.1, p.tides().getValue("M2").phase, 0.0)
        assertNull(ports.find(10001)!!.z0Cm)
        assertNull(ports.find(1974))
    }

    @Test fun searchByName() = assertEquals(listOf("Kelang", "Keling", "Westpoint"), names(" KEL")) // by place last
    @Test fun searchByCountry() = assertEquals(listOf("Kelang", "Keling"), names("malaysia"))
    @Test fun searchWithoutAccents() = assertEquals(listOf("Måløy"), names("maloy"))
    @Test fun searchWithAccents() = assertEquals(listOf("Måløy"), names("målø"))
    @Test fun nothingTypedIsAll() = assertEquals(4, names("").size)

    @Test fun nearest() {
        val near = ports.nearest(3.139, 101.687, 2)
        assertEquals(listOf("Kelang", "Keling"), near.map { it.first.name })
        assertEquals(38.0, near[0].second, 1.0)
    }

    @Test fun nearestAcrossTheDateLine() {
        val (port, km) = ports.nearest(-17.0, -179.9).first()
        assertEquals("Westpoint", port.name)
        assertEquals(21.3, km, 0.5)
    }

    @Test fun shippedList() {
        val all = shippedPorts.all
        assertTrue(all.size >= 3500)
        assertEquals(all.size, all.map { it.no }.toSet().size)
        assertTrue(all.all { it.no in 10000..0xFFFF })
        assertTrue(all.count { it.country == "Malaysia" } >= 17)
        assertEquals("Kelang", shippedPorts.nearest(3.139, 101.687).first().first.name)
        for (p in all) {
            assertNotNull("${p.name} ${p.zone}", testTables.homeCityFor(ZoneId.of(p.zone)))
            assertTrue(p.name, p.tides().keys.containsAll(listOf("M2", "S2", "K1", "O1")))
            assertTrue(p.name, p.lat in -90.0..90.0 && p.lon in -180.0..180.0)
        }
    }

    /** The owner's watch got these two by hand on 2026-12-23, before there was a list. */
    @Test fun numbersAlreadyOnAWatch() {
        assertEquals("Kelang", shippedPorts.find(10000)!!.name)
        assertEquals("Sydney Fort Denison", shippedPorts.find(10001)!!.name)
    }
}
