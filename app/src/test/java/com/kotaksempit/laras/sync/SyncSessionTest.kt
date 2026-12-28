package com.kotaksempit.laras.sync

import com.kotaksempit.laras.data.AlarmDto
import com.kotaksempit.laras.data.PendingEdits
import com.kotaksempit.laras.data.toDto
import com.kotaksempit.laras.hex
import com.kotaksempit.laras.protocol.Alarm
import com.kotaksempit.laras.protocol.Setting
import com.kotaksempit.laras.protocol.SummerTime
import com.kotaksempit.laras.protocol.WatchModel
import com.kotaksempit.laras.protocol.ZoneEdits
import com.kotaksempit.laras.protocol.Zones
import com.kotaksempit.laras.zone.testTables
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Clock
import java.time.Instant
import java.time.ZoneId

class SyncSessionTest {
    private val appId = ByteArray(10) { (it + 1).toByte() }
    private val appInfo = appId + byteArrayOf(2)
    private val clock = Clock.fixed(Instant.parse("2026-10-30T06:30:00Z"), ZoneId.of("Asia/Kuala_Lumpur"))
    private val sble = hex("01 02 03 04 0C 28 00 04 00 03 40 06 1E 05")

    private fun features(reason: Int) = hex("00 00 00 00 00 00 00").plus(reason.toByte())

    private fun watch(reason: Int, vararg overrides: Pair<Int, List<Any>>) = FakeWatchIo(
        mapOf(
            0x22 to listOf(appInfo),
            0x23 to listOf("CASIO MTG-B4000".toByteArray()),
            0x10 to listOf(features(reason)),
            0x11 to listOf(sble),
            0x15 to listOf(hex("40 00 07 00")),
            0x1D to listOf(hex("00 01 06 06 45 76 A0 00 FF FF FF FF FF FF")),
            0x1E to listOf(hex("00 45 76 20 04 00"), hex("01 A0 00 00 04 02")),
            0x28 to listOf(hex("12 1E 00 00 2C 01 00 00")),
        ) + overrides,
    )

    private fun session(io: WatchIo) = SyncSession(io, testTables, clock, appId)

    @Test fun autoAdjustReconnect() = runTest {
        val io = watch(3)
        val r = session(io).run(firstPairing = false, pending = PendingEdits())
        assertEquals(listOf("1D", "1E", "1E", "24", "24", "09"), io.writeClasses)
        assertEquals("1D 00 01 06 06 45 76 A0 00 FF FF FF FF FF FF", io.writes[0])
        assertEquals("09 EA 07 0A 1E 0E 1E 00 05 00 01", io.writes[5])
        assertEquals(listOf("22", "10", "15", "28", "1D", "1E", "1E"), io.reads)
        r as SessionResult.Synced
        assertEquals(3, r.reason)
        assertEquals(listOf(Alarm(true, false, 7, 0, snooze = false)), r.alarms)
        assertEquals(160, r.wtCity)
        assertEquals(null, r.autoAdjust)
        assertTrue(r.appliedPending)
    }

    @Test fun buttonConnectWritesSble() = runTest {
        val io = watch(1)
        val r = session(io).run(false, PendingEdits()) as SessionResult.Synced
        assertTrue(io.writes[0].startsWith("11 0A 0A 0A 06"))
        assertEquals(true, r.autoAdjust)
    }

    @Test fun firstPairingWritesAppInfo() = runTest {
        val io = watch(0)
        session(io).run(firstPairing = true, pending = PendingEdits())
        assertEquals("22 01 02 03 04 05 06 07 08 09 0A 02", io.writes[0])
        assertFalse(io.reads.contains("22"))
        assertEquals(listOf("23", "10"), io.reads.take(2))
    }

    @Test fun mismatchWritesNothing() = runTest {
        val io = watch(1, 0x22 to listOf(ByteArray(10) + byteArrayOf(2)))
        val r = session(io).run(false, PendingEdits(wtCity = 281))
        assertEquals(SessionResult.Mismatch, r)
        assertEquals(emptyList<String>(), io.writes)
    }

    @Test fun findPhoneStops() = runTest {
        val io = watch(2)
        assertEquals(SessionResult.FindPhone, session(io).run(false, PendingEdits()))
        assertEquals(emptyList<String>(), io.writes)
    }

    @Test fun pendingWtWrappedInTransaction() = runTest {
        val io = watch(3)
        val r = session(io).run(false, PendingEdits(wtCity = 281)) as SessionResult.Synced
        assertEquals(listOf("21", "1D", "1E", "1E", "24", "24", "21", "09"), io.writeClasses)
        // Captured from Casio's app (2026-10-30): begin `21 00 01`, end `21 01 01` for a world-city change.
        assertEquals("21 00 01", io.writes[0])
        assertEquals("21 01 01", io.writes[6])
        assertEquals("1E 01 19 01 24 04 00", io.writes[3])
        assertEquals(281, r.wtCity)
        assertTrue(r.appliedPending)
    }

    @Test fun pendingAlarmsWritten() = runTest {
        val io = watch(3).also { it.stores += 0x15 }
        val r = session(io).run(false, PendingEdits(alarms = listOf(AlarmDto(true, false, 6, 15)))) as SessionResult.Synced
        assertTrue(io.writes.contains("15 40 00 06 0F"))
        assertEquals(listOf(Alarm(true, false, 6, 15, snooze = false)), r.alarms)
        assertTrue(r.appliedPending)
    }

    @Test fun pendingAutoAdjustOff() = runTest {
        val io = watch(1)
        val r = session(io).run(false, PendingEdits(autoAdjust = false)) as SessionResult.Synced
        val sbleWrite = hex(io.writes[0])
        assertEquals(0x11.toByte(), sbleWrite[0])
        assertEquals(0x86.toByte(), sbleWrite[1 + 11])
        assertEquals(false, r.autoAdjust)
        assertTrue(r.appliedPending)
    }

    @Test fun pendingAutoAdjustWaitsForButtonConnect() = runTest {
        val io = watch(3)
        val r = session(io).run(false, PendingEdits(autoAdjust = false)) as SessionResult.Synced
        assertFalse(io.writeClasses.contains("11"))
        assertFalse(r.appliedPending)
    }

    @Test fun errorMidSessionKeepsPending() = runTest {
        val io = watch(3, 0x1D to listOf(WatchError(3)))
        val r = session(io).run(false, PendingEdits(wtCity = 281))
        r as SessionResult.Failed
        assertEquals("dst", r.step)
        assertTrue(r.cause is WatchError)
        assertFalse(io.writeClasses.contains("09"))
    }

    @Test fun shortFeaturesFails() = runTest {
        val io = watch(3, 0x10 to listOf(ByteArray(2)))
        assertEquals("handshake", (session(io).run(false, PendingEdits()) as SessionResult.Failed).step)
    }

    @Test fun liveEdits() = runTest {
        val io = watch(1, 0x15 to listOf(hex("40 00 07 00"), hex("00 00 08 00")))
        val s = session(io)
        assertEquals(null, s.applyAlarms(listOf(Alarm(false, false, 8, 0))))
        assertEquals("15 00 00 08 00", io.writes.last())
        assertEquals(null, s.applyAutoAdjust(false))
        assertEquals(0x86.toByte(), hex(io.writes.last())[12])
        assertEquals(null, s.terminate())
        assertEquals(0.toByte(), hex(io.writes.last())[10])
        io.writes.clear()
        assertEquals(null, s.applyWtCity(281))
        assertEquals(listOf("21", "1D", "1E", "1E", "24", "24", "21"), io.writeClasses)
        assertEquals("21 00 01", io.writes.first())
        assertEquals("21 01 01", io.writes.last())
    }

    @Test fun cancelledEditStillClosesTransaction() = runTest {
        // Seen on hardware: leaving the city picker cancelled the edit right after `21 00 01`.
        val fake = watch(1)
        val slow = object : WatchIo by fake {
            override suspend fun write(value: ByteArray) { fake.write(value); delay(100) }
        }
        val job = launch { session(slow).applyWtCity(281) }
        delay(50)
        job.cancel()
        advanceUntilIdle()
        assertEquals(listOf("21", "1D", "1E", "1E", "24", "24", "21"), fake.writeClasses)
        assertEquals("21 01 01", fake.writes.last())
    }

    @Test fun syncTimeWritesOnlyTime() = runTest {
        // Seen on hardware: mid-session the watch ignores `21 00 00`; zones are
        // written on every connection anyway, so "sync now" only re-sends the time.
        val io = watch(1)
        assertEquals(null, session(io).syncTime())
        assertEquals(listOf("09"), io.writeClasses)
        assertEquals(emptyList<String>(), io.reads)
    }

    @Test fun bareDstSettingRejectedFallsBackToUnits() = runTest {
        // Seen on hardware: after the connect sequence, a bare `1E` read returns `FF 81 1E`.
        val io = FakeWatchIo(
            mapOf(
                0x1D to listOf(hex("00 01 06 06 45 76 A0 00 FF FF FF FF FF FF")),
                0x1E to listOf(WatchError(0x81)),
            ),
            withArgs = mapOf(
                "1E 00" to listOf(hex("00 45 76 20 04 00")),
                "1E 01" to listOf(hex("01 A0 00 00 04 02")),
            ),
        )
        assertEquals(null, session(io).applyWtCity(160))
        assertEquals(listOf("1D", "1E", "1E 00", "1E 01"), io.reads)
        assertEquals("1E 01 A0 00 00 04 02", io.writes[3])
    }

    @Test fun alarmEditIsReadBackAndVerified() = runTest {
        val io = watch(1, 0x15 to listOf(hex("40 00 06 00"), hex("40 00 07 00")))
        assertEquals(null, session(io).applyAlarms(listOf(Alarm(true, false, 7, 0))))
        assertEquals(listOf("15", "15"), io.reads)
    }

    @Test fun alarmReadBackMismatchFails() = runTest {
        val io = watch(1, 0x15 to listOf(hex("40 00 06 00"), hex("40 00 06 00")))
        assertEquals("alarm", session(io).applyAlarms(listOf(Alarm(true, false, 7, 0)))?.step)
    }

    @Test fun liveEditFailureIsReported() = runTest {
        val io = watch(1, 0x15 to listOf(WatchTimeout()))
        assertEquals("alarm", session(io).applyAlarms(listOf(Alarm(true, false, 8, 0)))?.step)
    }

    // Two dials and the battery of the MTG-B4000: payloads from the recording of 2026-12-25. Zurich is the world city.

    private val rest = " FF".repeat(6)
    private val normal = "00 01 06 06 45 76 35 01$rest"
    private val swapped = "00 01 06 06 35 01 45 76$rest"
    private val known = Zones(home = 30277, world = 309)

    private fun dials(reason: Int, held: String = normal) = watch(reason, 0x1D to listOf(hex(held))).also { it.stores += 0x1D }

    private suspend fun synced(io: FakeWatchIo, before: Zones? = known, pending: PendingEdits = PendingEdits()): Pair<SyncSession, SessionResult.Synced> {
        val s = session(io)
        return s to (s.run(false, pending, before) as SessionResult.Synced)
    }

    @Test fun batteryIsRead() = runTest { assertEquals(18, synced(dials(3)).second.battery) }

    @Test fun batteryThatCannotBeReadDoesNotMatter() = runTest {
        listOf<Any>(WatchError(0x81), WatchTimeout(), hex("06 1E"), hex("")).forEach { answer ->
            val r = synced(watch(3, 0x28 to listOf(answer))).second
            assertEquals(null, r.battery)
        }
    }

    @Test fun gbxIsNotAskedForItsBattery() = runTest {
        val io = gbx(10)
        val r = gbxSession(io).run(false, PendingEdits()) as SessionResult.Synced
        assertFalse("28" in io.reads)
        assertEquals(null, r.battery)
        assertEquals(Zones(home = 30277, world = 0), r.zones)
    }

    /** `02` is automatic on this watch. The clock says 14:30. */
    @Test fun gbxSummerTimeByHand() = runTest {
        val io = gbx(10).also { it.stores += 0x1D }
        val s = gbxSession(io)
        s.run(false, PendingEdits())
        suspend fun sent(e: ZoneEdits): List<String> {
            io.writes.clear()
            assertEquals(null, s.applyZones(e))
            return listOf(io.writes.first(), io.writes[1].take(17), io.writes.last())
        }
        assertEquals(listOf("21 00 03", "1D 00 01 01 02 45", "21 01 03"), sent(ZoneEdits(homeSummer = SummerTime.On)))
        s.syncTime()
        assertTrue(io.writes.last().startsWith("09 EA 07 0A 1E 0F 1E"))
        assertEquals(listOf("21 00 01", "1D 00 01 01 00 45", "21 01 01"), sent(ZoneEdits(worldSummer = SummerTime.Off)))
        assertEquals(listOf("21 00 03", "1D 00 01 02 00 45", "21 01 03"), sent(ZoneEdits(homeSummer = SummerTime.Auto)))
        s.syncTime()
        assertTrue(io.writes.last().startsWith("09 EA 07 0A 1E 0E 1E"))
    }

    @Test fun swapIsOneTransactionWithoutTheTime() = runTest {
        val io = dials(1)
        val (s) = synced(io)
        io.writes.clear()
        assertEquals(null, s.applyZones(ZoneEdits(worldOnMain = true)))
        assertEquals(listOf("21", "1D", "1E", "1E", "24", "24", "21"), io.writeClasses)
        assertEquals(listOf("21 00 02", "1D $swapped", "1E 00 35 01 04 04 02", "1E 01 45 76 20 04 00"), io.writes.take(4))
        assertEquals("21 01 02", io.writes.last())
        assertEquals(known.copy(worldOnMain = true), s.zones)
        io.writes.clear()
        assertEquals(null, s.applyZones(ZoneEdits(worldOnMain = false)))
        assertEquals("1D $normal", io.writes[1])
    }

    @Test fun summerTimeSaysWhichDialItIsFor() = runTest {
        val io = dials(1)
        val (s) = synced(io)
        suspend fun sent(e: ZoneEdits): List<String> {
            io.writes.clear()
            assertEquals(null, s.applyZones(e))
            return listOf(io.writes.first(), io.writes[1].take(17), io.writes.last())
        }
        assertEquals(listOf("21 00 03", "1D 00 01 01 06 45", "21 01 03"), sent(ZoneEdits(homeSummer = SummerTime.On)))
        assertEquals(listOf("21 00 01", "1D 00 01 01 00 45", "21 01 01"), sent(ZoneEdits(worldSummer = SummerTime.Off)))
        sent(ZoneEdits(worldOnMain = true))
        assertEquals(listOf("21 00 01", "1D 00 01 00 06 35", "21 01 01"), sent(ZoneEdits(homeSummer = SummerTime.Auto)))
        assertEquals(listOf("21 00 03", "1D 00 01 01 06 35", "21 01 03"), sent(ZoneEdits(worldSummer = SummerTime.On)))
    }

    @Test fun refusedZonesStillCloseTheTransaction() = runTest {
        val io = dials(1)
        val (s) = synced(io)
        io.failOnce("1D $swapped")
        assertEquals("dst", s.applyZones(ZoneEdits(worldOnMain = true))?.step)
        assertEquals("21 01 02", io.writes.last())
        assertEquals("not as asked, but as it was", known, s.zones)
    }

    /** The time is that of the main dial. The clock says 14:30 in Kuala Lumpur, 7:30 in Zurich. */
    @Test fun aSwappedWatchGetsTheTimeOfTheWorldCity() = runTest {
        val io = dials(3, swapped)
        val (s, r) = synced(io, known.copy(worldOnMain = true))
        assertEquals("1D $swapped", io.writes[0])
        assertEquals("09 EA 07 0A 1E 07 1E 00 05 00 01", io.writes.last())
        assertEquals(309, r.wtCity)
        s.syncTime()
        assertEquals("09 EA 07 0A 1E 07 1E 00 05 00 01", io.writes.last())
    }

    @Test fun aSwapMadeOnTheWatchIsTakenOver() = runTest {
        val io = dials(3, swapped)
        val r = synced(io).second
        assertEquals("1D $swapped", io.writes[0])
        assertEquals(known.copy(worldOnMain = true), r.zones)
    }

    @Test fun summerTimeByHandIsInTheTime() = runTest {
        val io = dials(3, "00 01 01 06 45 76 35 01$rest")
        val r = synced(io).second
        assertEquals("09 EA 07 0A 1E 0F 1E 00 05 00 01", io.writes.last())
        assertEquals(SummerTime.On, r.zones!!.homeSummer)
    }

    /** That would take three changes in a row. */
    @Test fun aNewCityWaitsWhileTheWorldIsOnTheMainDial() = runTest {
        val io = dials(1, swapped)
        val (s, r) = synced(io, known.copy(worldOnMain = true), PendingEdits(wtCity = 281))
        assertEquals(309, r.wtCity)
        assertFalse("21" in io.writeClasses)
        assertEquals("dst", s.applyWtCity(281)?.step)
        assertFalse("21" in io.writeClasses)
    }

    /** The two share messages with the settings of the GBX-100, of which nothing is asked here. */
    @Test fun settingsOfTheMtgOnly() = runTest {
        val io = watch(1, 0x13 to listOf(hex("00 06"))).also { it.stores += 0x13 }
        assertEquals(mapOf(Setting.BUTTON_SOUND to 1, Setting.LIGHT_TIME to 6), session(io).readSettings(listOf(0x13)))
        assertEquals(mapOf(Setting.LINK_MINUTES to 5), session(io).readSettings(listOf(0x11)))
        assertEquals(3, session(io).changeSettings(listOf(0x13), mapOf(Setting.LIGHT_TIME to 3))[Setting.LIGHT_TIME])
        assertEquals("13 00 03", io.writes.last())
    }

    // GBX-100: payloads from the 2026-12-22 capture.

    private val gbxSble = hex("00 00 00 06 00 00 00 00 00 01 00 80 1E 00")
    private val zoneChain = listOf("1D", "1E", "1E", "24", "24", "1F", "1F")

    private fun gbx(reason: Int, vararg overrides: Pair<Int, List<Any>>) = FakeWatchIo(
        mapOf(
            0x22 to listOf(appInfo),
            0x23 to listOf("CASIO GBX-100".toByteArray()),
            0x10 to listOf(features(reason)),
            0x11 to listOf(gbxSble),
            0x15 to listOf(hex("50 00 05 1E")),
            0x16 to listOf(ByteArray(16)),
            0x1D to listOf(hex("00 01 02 02 45 76 00 00 FF FF FF FF FF FF")),
            0x1E to listOf(hex("00 45 76 20 04 00"), hex("01 00 00 00 00 00")),
        ) + overrides,
    )

    private fun gbxSession(io: WatchIo) = SyncSession(io, testTables, clock, appId, WatchModel.GBX_100)

    @Test fun gbxReconnect() = runTest {
        val io = gbx(10)
        val r = gbxSession(io).run(false, PendingEdits()) as SessionResult.Synced
        assertEquals(listOf("11") + zoneChain + "09", io.writeClasses)
        assertEquals("11 00 00 00 06 00 00 00 00 00 01 00 80 1E 00", io.writes[0])
        assertEquals(5, r.alarms.size)
        assertEquals(Alarm(true, false, 5, 30, snooze = true), r.alarms[0])
        assertEquals(null, r.autoAdjust)
        assertTrue(r.appliedPending)
    }

    @Test fun gbxFirstPairingWritesAppInfo() = runTest {
        val io = gbx(9)
        gbxSession(io).run(true, PendingEdits()) as SessionResult.Synced
        assertEquals(listOf("22", "11") + zoneChain + "09", io.writeClasses)
    }

    @Test fun gbxAutoReconnectSkipsSettings() = runTest {
        val io = gbx(14)
        gbxSession(io).run(false, PendingEdits()) as SessionResult.Synced
        assertEquals(zoneChain + "09", io.writeClasses)
        assertFalse(io.reads.contains("11"))
    }

    @Test fun gbxIgnoresPendingAutoAdjust() = runTest {
        val io = gbx(10)
        val r = gbxSession(io).run(false, PendingEdits(autoAdjust = true)) as SessionResult.Synced
        assertEquals("11 00 00 00 06 00 00 00 00 00 01 00 80 1E 00", io.writes[0])
        assertTrue(r.appliedPending)
    }

    @Test fun gbxFindPhoneWritesNothing() = runTest {
        val io = gbx(11)
        assertEquals(SessionResult.FindPhone, gbxSession(io).run(false, PendingEdits()))
        assertEquals(emptyList<String>(), io.writes)
    }

    private val fiveAlarms = listOf(Alarm(true, false, 5, 30, snooze = true)) + List(4) { Alarm(false, false, 0, 0, snooze = false) }
    private val alarm3At7 = fiveAlarms.toMutableList().also { it[2] = Alarm(true, false, 7, 0) }

    @Test fun gbxAlarmEditWritesBothClasses() = runTest {
        val stored = ByteArray(16).also { it[4] = 0x40; it[6] = 7 }
        val io = gbx(10, 0x16 to listOf(ByteArray(16), stored))
        assertEquals(null, gbxSession(io).applyAlarms(alarm3At7))
        assertEquals("15 50 00 05 1E", io.writes[0])
        assertEquals("16 00 00 00 00 40 00 07 00 00 00 00 00 00 00 00 00", io.writes[1])
        assertEquals(2, io.writes.size)
    }

    @Test fun gbxPartialAlarmWriteFails() = runTest {
        val io = gbx(10, 0x16 to listOf(ByteArray(16), ByteArray(16)))
        assertEquals("alarm", gbxSession(io).applyAlarms(alarm3At7)?.step)
    }

    @Test fun gbxPendingAlarmsWrittenOnConnect() = runTest {
        val io = gbx(10).also { it.stores += listOf(0x15, 0x16) }
        val pending = PendingEdits(alarms = alarm3At7.map { it.toDto() })
        val r = gbxSession(io).run(false, pending) as SessionResult.Synced
        assertTrue(io.writes.contains("16 00 00 00 00 40 00 07 00 00 00 00 00 00 00 00 00"))
        assertEquals(alarm3At7.map { it.copy(snooze = it.snooze == true) }, r.alarms)
    }

    @Test fun pendingAlarmsTheWatchDoesNotKeepAreReported() = runTest {
        val io = gbx(10).also { it.stores += 0x15 } // `16` is never kept
        val pending = PendingEdits(alarms = alarm3At7.map { it.toDto() })
        val r = gbxSession(io).run(false, pending) as SessionResult.Synced
        assertFalse(r.alarmsApplied)
        assertEquals(fiveAlarms, r.alarms)
        assertEquals("09", io.writeClasses.last())
    }

    @Test fun refusedPendingAlarmDoesNotBlockSync() = runTest {
        val io = gbx(10).also { it.failOnce("16 00 00 00 00 40 00 07 00 00 00 00 00 00 00 00 00") }
        val pending = PendingEdits(alarms = alarm3At7.map { it.toDto() })
        val r = gbxSession(io).run(false, pending) as SessionResult.Synced
        assertFalse(r.alarmsApplied)
        assertEquals("09", io.writeClasses.last())
    }

    @Test fun refusedPendingCityDoesNotBlockSync() = runTest {
        val io = gbx(10).also { it.failOnce("1E 01 19 01 24 04 00") }
        val r = gbxSession(io).run(false, PendingEdits(wtCity = 281)) as SessionResult.Synced
        assertEquals(0, r.wtCity)
        assertTrue(io.writes.contains("21 01 01"))
        assertEquals("09", io.writeClasses.last())
    }

    /** Seen on the owner's watch: the app started anew while the link was still up, after changes on that link. */
    @Test fun syncOnALinkThatHadChangesBefore() = runTest {
        val io = gbx(10)
        listOf("1E", "1E 00").forEach { io.failingReads[it] = WatchError(0x81) }
        val r = gbxSession(io).run(false, PendingEdits())
        assertTrue("$r", r is SessionResult.Synced)
        assertEquals(listOf("21 00 01", "21 01 01"), io.writes.filter { it.startsWith("21") })
        assertEquals("09", io.writeClasses.last())
    }

    @Test fun gbxCityChange() = runTest {
        val io = gbx(10)
        assertEquals(null, gbxSession(io).applyWtCity(281))
        assertEquals(listOf("21") + zoneChain + "21", io.writeClasses)
        assertEquals("1F 01 54 4F 4B 59 4F 00 00 00 00 00 00 00 00 00 00 00 00 00", io.writes[7])
    }

    /** The same bytes Casio's app sends for UTC. */
    @Test fun gbxCityBackToUtc() = runTest {
        val io = gbx(10, 0x1D to listOf(hex("00 01 02 02 45 76 19 01 FF FF FF FF FF FF")))
        assertEquals(null, gbxSession(io).applyWtCity(0))
        assertTrue(io.writes.contains("1D 00 01 02 02 45 76 00 00 FF FF FF FF FF FF"))
        assertTrue(io.writes.contains("1E 01 00 00 00 00 00"))
        assertTrue(io.writes.contains("24 01 01 40 49 C0 00 00 00 00 00 00 00 00 00 00 00 00 00 00"))
        assertTrue(io.writes.contains("1F 01 28 55 54 43 29 00 00 00 00 00 00 00 00 00 00 00 00 00"))
    }

    @Test fun syncZonesThenTime() = runTest {
        val io = gbx(10)
        assertEquals(null, gbxSession(io).syncZones())
        assertEquals(listOf("21") + zoneChain + "21" + "09", io.writeClasses)
        assertEquals("21 00 01", io.writes.first())
        assertEquals("21 01 01", io.writes[8])
    }

    @Test fun gbxTerminateWritesNothing() = runTest {
        val io = gbx(10)
        assertEquals(null, gbxSession(io).terminate())
        assertEquals(emptyList<String>(), io.writes)
    }

    @Test fun alarmUnknownByteIgnoredInReadBack() = runTest {
        val io = watch(1, 0x15 to listOf(hex("40 40 06 00"), hex("40 00 07 00")))
        assertEquals(null, session(io).applyAlarms(listOf(Alarm(true, false, 7, 0))))
    }
}
