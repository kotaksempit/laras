package com.kotaksempit.laras.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import org.w3c.dom.Node
import java.time.Instant
import java.util.Locale
import javax.xml.parsers.DocumentBuilderFactory

private const val START = 1_797_999_672L // 2026-12-23T04:21:12Z

class TcxTest {
    private val samples = listOf(2, 4, 6, 30, 32).map { Sample(it, null, 90 + it) }
    private val run = Run(
        start = START, end = START + 40, durationS = 16, km = 0.1, paceS = 160, kcal = 4, cadence = 84,
        samples = samples, laps = listOf(Lap(0.1, 16, 160, 4, 84)),
    )
    private val path = Path(
        START,
        listOf(listOf(point(START + 1, 0.0), point(START + 5, 20.0)), listOf(point(START + 30, 50.0), point(START + 34, 70.0))),
    )

    private fun parse(s: String): Element = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }
        .newDocumentBuilder().parse(s.byteInputStream()).documentElement

    private fun Element.all(name: String) = getElementsByTagNameNS("*", name).let { n -> (0 until n.length).map { n.item(it) as Element } }
    private fun Element.text(name: String) = all(name).first().textContent
    private fun Element.children() = (0 until childNodes.length).map { childNodes.item(it) }.filter { it.nodeType == Node.ELEMENT_NODE }.map { it.localName }

    @Test fun activity() {
        val x = parse(tcx(run, path))
        assertEquals("http://www.garmin.com/xmlschemas/TrainingCenterDatabase/v2", x.namespaceURI)
        assertEquals("Other", x.all("Activity").single().getAttribute("Sport")) // the format has no walking
        assertEquals("Running", parse(tcx(run.copy(walk = false), path)).all("Activity").single().getAttribute("Sport"))
        assertEquals("2026-12-23T04:21:12Z", x.text("Id"))
    }

    @Test fun lapInTheFormatsOrder() {
        val lap = parse(tcx(run, path)).all("Lap").single()
        assertEquals("2026-12-23T04:21:12Z", lap.getAttribute("StartTime"))
        assertEquals(
            listOf("TotalTimeSeconds", "DistanceMeters", "Calories", "Intensity", "Cadence", "TriggerMethod", "Track", "Track"),
            lap.children(),
        )
        assertEquals("16.0", lap.text("TotalTimeSeconds"))
        assertEquals("100.0", lap.text("DistanceMeters"))
        assertEquals("4", lap.text("Calories"))
        assertEquals("42", lap.text("Cadence")) // one foot
    }

    @Test fun pausesSplitTheTrack() {
        val tracks = parse(tcx(run, path)).all("Track")
        assertEquals(listOf(2, 2), tracks.map { it.all("Trackpoint").size })
    }

    @Test fun pointsCarryPositionDistanceAndCadence() {
        val points = parse(tcx(run, path)).all("Trackpoint")
        assertTrue(points.all { it.children() == listOf("Time", "Position", "DistanceMeters", "Cadence") })
        assertEquals("2026-12-23T04:21:13Z", points[0].text("Time"))
        assertEquals("0.0000000", points[0].text("LongitudeDegrees"))
        // The gap of the pause does not count, and the end fits the distance shown.
        assertEquals(listOf(0.0, 50.0, 50.0, 100.0), points.map { it.text("DistanceMeters").toDouble() })
        assertEquals("46", points[0].text("Cadence")) // the nearest line of the log
    }

    @Test fun withoutPathThereAreNoPositions() {
        val x = parse(tcx(run, null))
        assertTrue(x.all("Position").isEmpty())
        assertEquals(listOf(3, 2), x.all("Track").map { it.all("Trackpoint").size }) // from the log, split at the pause
        val metres = x.all("Trackpoint").map { it.text("DistanceMeters").toDouble() }
        assertEquals(metres.sorted(), metres)
        assertEquals(100.0, metres.last(), 0.001)
    }

    @Test fun runWithoutAnything() {
        val x = parse(tcx(Run(START, START + 60, 60), null))
        assertEquals("0.0", x.text("DistanceMeters"))
        assertEquals("0", x.text("Calories"))
        assertEquals(listOf("TotalTimeSeconds", "DistanceMeters", "Calories", "Intensity", "TriggerMethod"), x.all("Lap").single().children())
    }

    @Test fun altitudeIsKept() {
        val high = Path(START, listOf(listOf(point(START + 1, 0.0).copy(alt = 41.26))))
        val p = parse(tcx(run, high)).all("Trackpoint").single()
        assertEquals(listOf("Time", "Position", "AltitudeMeters", "DistanceMeters", "Cadence"), p.children())
        assertEquals("41.3", p.text("AltitudeMeters"))
    }

    @Test fun cadenceFitsTheFormat() {
        val x = parse(tcx(run.copy(cadence = 999, samples = listOf(Sample(2, null, 999))), null))
        assertFalse(x.all("Cadence").any { it.textContent.toInt() > 254 })
    }

    @Test fun numbersDoNotDependOnTheLanguage() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals("100.0", parse(tcx(run, path)).text("DistanceMeters"))
        } finally {
            Locale.setDefault(before)
        }
    }

    @Test fun fileName() = assertEquals("run-2026-12-23-1221.tcx", tcxName(run, java.time.ZoneId.of("Asia/Kuala_Lumpur")))

    @Test fun startIsTheOneWeMean() = assertEquals(Instant.parse("2026-12-23T04:21:12Z").epochSecond, START)
}
