# How the GBX-100 talks over Bluetooth

What is different from the [MTG-B4000](mtg-b4000-ble.md). The messages below include their class. The marks say how we know:
- **[H]** recorded from the owner's watch, or found by changing a setting on it
- **[T]** tried with our app on the owner's watch
- **[M]** Casio's manual for module 3482
- **[G]** Gadgetbridge, **[A]** GShockAPI on related watches, **[D]** casio-gshock-bt-proto, **[BT]** better-tides-casio-gshock
- **[I]** a guess

What has no mark was not confirmed on a watch.

## Reasons of a connection (`10`, byte 7)
The watch stays connected all day and has its own numbers:

| Value | Meaning |
|---|---|
| 9 | pairing [T] |
| 10 | reconnect [H] |
| 11 | find phone |
| 12 | get time |
| 13 | after sleep |
| 14 | after a lost connection [T] |

## Reconnect sequence [H]
```
-> 22   <- 22 <app id x10> 02
-> 10   <- 10 <mac x6> 7F 0A 03 0F FF FF FF FF 18 00 00 00
   23 "CASIO GBX-100" zero-padded to 19                       (write)
-> 11   <- 11 00 00 00 06 00 00 00 00 00 01 00 80 1E 00       (written back unchanged)
-> 3B   <- 3B 50 00 0A 40 01 05 05 40 06 0A 02 A0 00 05 40 01 05 1C 00   (written back unchanged)
-> 3A   <- 3A 00 34 01 40 01 04 00 DC 05                      (written back unchanged)
-> 26, 28, 20 (reads)
-> 1D   <- 1D 00 01 02 02 45 76 00 00 FF FF FF FF FF FF       (written back)
-> 1E   <- 1E 00 45 76 20 04 00
-> 1E   <- 1E 01 00 00 00 00 00                               (both written back)
   24 00 10 00...                                             (home: no position)
   24 01 01 <51.5 f64 BE> <0.0 f64 BE> 00                     (world = UTC)
-> 1F 00 <- 1F 00 "KUALA LUMPUR" zero-padded to 18
-> 1F 01 <- 1F 01 "(UTC)" zero-padded to 18                   (both written back)
-> 2F, 45, 2E 02 (read, written back)
   09 EA 07 0C 16 13 29 09 02 D4 01
<- 47 01
```
The connection then stays up. When idle, one plain GATT read every 60 s is enough [H].

## City state, `1D` [H]
This watch does not use the `04` auto bit. **`02` = automatic DST, `01` = DST on now.** Automatic and in DST is `03`. (The MTG uses `02|04`.) By hand it is `01` on and `00` off, for home and for the world city; the watch can set both itself (manual, module 3482). It is sent as a change of cities of kind `03` for home [T]: the watch goes an hour ahead and back by itself, without a new `09`. On a link that had a transaction, the watch refuses `1E` outside of one (`FF 81 1E`).

City names are sent in capitals. Outside Japan Tokyo as the home city is sent as `(TOKYO)`.

## Changes of cities [T]
Kinds: `01` world city, `02` swap, `03` home DST, `04` read only. To read them: `21 00 04`, read `1D`, `1E` x2, `1F 00`, `1F 01`, then `21 01 04`. A new world city is kind `01`.

## Alarms [H]
`15` = alarm 1 (4 bytes). `16` = alarms 2-5 (4 x 4 bytes). Layout as on the MTG: condition, unknown, hour, minute.
```
<- 15 50 00 05 1E
<- 16 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 00
   15 50 40 05 1E                                             (write)
   16 40 40 00 01 00 40 00 00 00 40 00 00 00 00 00 00         (write)
```
`40` is written in the unknown byte; it reads back as `00` (also seen on the MTG). Condition bit `10` = snooze: alarm 1 went from `50` to `40` when set from ON (SNZ) to ON on the watch (2026-12-23). The manual knows four alarms, each OFF, ON or ON (SNZ), and no one-time alarm; the fifth slot in `16` has no place on the watch.

## Bonding
The watch is bonded a few seconds after the first sync [T].

## Settings
Byte 0 is the class. Write back what was read with only the wanted bits changed.

| Setting | Where | Source |
|---|---|---|
| 24-hour time | `13` byte 1, bit `01` set | [G][A] |
| Button sound | `13` byte 1, bit `02` **clear** = on | [G][A] |
| Auto light (tilting by 40 degrees; the watch turns the setting off after about 6 hours [M]) | `13` byte 1, bit `04` **clear** = on | [H] |
| Light duration | `13` byte 2, bit `01` set = 3 s, clear = 1.5 s | [H] |
| Button vibration | `13` byte 10, 1 = on | [G] |
| Hour from which the screen may go off when not worn | `13` byte 11 (reads 2; 2:00 from the factory; back on when worn, at a button, or after 3 hours [M]) | [I] |
| Auto lap | `40` byte 1, bit `01` set = on | [H] |
| Auto pause | `40` byte 1, bit `02` set = on | [H] |
| Auto lap distance | `40` bytes 2-3, u16, 0.1 km (reads 1.0) | [I] |
| Lap screen, below the lap time | `40` byte 5: 0 = split time, 1 = distance | not tested |
| Calorie alert | `3F` byte 7: 0 = off, 2 = one of the two kinds of on | [H] |
| Workout alerts | `3F`: state and u16, four times: time 1 (60 min), time 2 (30 min), calories (100 kcal), a fourth (100) that the watch's menu does not show. State 0 = off, 2 = ON (REPEAT), so 1 = ON (1 TIME) | [H] calories, [I] times and 1 |
| Run face | `3E`: nine bytes, three screens of three items: 0 split time, 1 distance, 2 pace, 3 lap time, 4 lap distance, 5 lap pace, 6 average pace, 7 speed, 8 average speed, 9 calories, `12` time, `13` date (hex). Written `0B`, the watch stored `13` | [H] all twelve |
| Daily step goal | `43` bytes 1-3, little endian (reads 10,000) | [G][A] |
| Monthly running distance goal | `43` bytes 6-8, 0.1 km (reads 100 km) | [G][A] |
| Monthly activity time goal | `43` bytes 9-10, minutes (reads 600) | [G] |
| Monthly goal the watch shows | `43` byte 14: 0 = distance, 1 = time (2 = climb, on other models) | not tested |
| Height in feet and inches | `45` byte 1, bit `04` | [H] |
| Weight in pounds | `45` byte 1, bit `08` | [H] |
| Joules instead of calories | `45` byte 1, bit `10` | [H] |
| Distance in miles | `2F` byte 4, bit `02`; UNIT in the workout menu is the same setting | [H] |
| Tide in feet | `2E 02` byte 7, 1 = feet | [H] |

**Profile, `45`**, 10 bytes. Holds the wearer's data: never log it. Byte 1: `01` female, `02` right wrist [G], then the units above. Bytes 2-9 are inverted BCD, low pair first: height 2-3, weight 4-5, birth year 6-7, month 8, day 9 [G]. Height and weight are kept in the unit shown: centimetres or **whole inches in total**, kilograms or pounds. The watch converts them when its unit is changed [H]; whoever writes the bits must convert them too.

**Values in the unit shown.** The auto lap distance (0.1 km or 0.1 mile) and the calorie alert (kcal or kJ) are written in the watch's unit; run records are in km and kcal. Whether the watch converts the two when its unit is changed is not known.

**Tokyo.** Casio's manual: with Tokyo as the home city all five units are fixed to cm, kg, cal, km and cm, and cannot be changed. Not tested; a change would probably be reported as not kept.

**While the watch's own settings are open** it says `3D 11 …`, takes writes to these messages without an error and does not keep them; `3D 01 …` follows when they are closed [H, 2026-12-23]. The app keeps such a change and sends it again then.

**What the time screen shows** (chosen with A or D on the watch) is in none of `13 2F 3E 3F 40 41 43 45 46 5A 2E 02`: they stayed the same when it was changed [H]. Casio's manual only describes the buttons for it.

**Which run screen is showing** (A during a workout) is not in `3E 3F 40`: the same on two screens, and the watch sent nothing when A was pressed (2026-12-24) [H].

The watch answers `51`, `4A`, `4B`, `4E`-`50`, `52`-`59` and `5B` with an error. `1A`, `1C`, `29`, `2B`, `2D`, `36`, `38` and `3C` read all zeros.

## Phone finder [H]
PHONE FINDER > EXECUTE while connected: the watch sends `0A 02` on `002d` (2026-12-23). When not connected it connects with reason 11. `0A 00` followed 29.6 s later: the end of its search screen (a pulsing G-SHOCK logo). A button on the watch sends the same `0A 00` at once (seen after 14 s and after 1 s, 2026-12-23).

## Seen, not decoded
`13` byte 1 bits `20`/`40` have changed once, `41`, `46`, `5A` (a log flag).

## Steps, category `11` [H][G]

Transfer: enable notifications on `26eb0023` (requests) and `26eb0024` (data), then
```
-> 0023  00 11 00 00 00                 start
<- 0023  00 11 <length u16> 00 00 00
<- 0024  <record, every byte inverted>
-> 0023  04 11 00 00 00                 end
```
Record after inverting, little-endian:

| Offset | Meaning |
|---|---|
| 0-1 | length of what follows |
| 2-6 | year - 2000, month, day, hour, minute, in **UTC** [H] |
| 7-10 | steps so far today; `FFFFFFFE` = none |
| 11-12 | calories today; `FFFE` = none |
| 13-16 | from the wearer's profile; not needed, do not log |
| 17 | `00` or `01`; [G] reads history only when `00` |
| 18+ | blocks: type (`04` steps, `05` calories), length u16, then u16 per hour, newest first, starting with the hour before the record's; `FFFE` = none |

Confirmed with our app on the owner's watch, 2026-12-23:
- The day's total matched the watch's display on every comparison. When 10:00 was complete, the hours added up to the total exactly.
- After abort (`03 11`) the next read sends the same history again, plus any hour completed since.
- After end (`04 11`) the history is not sent again: the next read was 18 bytes, with the day's total and no blocks. Store the data before sending end.
- The hours sent go back to about the last end, including hours with no steps: 12 hours (72 bytes), then 13 (76 bytes) after another hour.
- 76 bytes arrived in one notification.

Still open:
- Whether the day's total starts again at the home city's midnight.
- Whether hours completed after an end all arrive in later reads.
- How many hours the watch keeps, and whether a long history arrives in several notifications.

## Workouts
The watch has a run timer only, started and saved by hand on the watch; distance comes from its motion sensor. It keeps up to 100 logs [M].

**Live messages, `48`** [D][A]
| From watch | Meaning | | From phone | Meaning |
|---|---|---|---|---|
| `48 00` | start | | `48 03` | location ready |
| `48 01` | stop | | `48 04` | no location |
| `48 06` | resume | | `48 05` | metres since the last message |
| `48 07` | pause | | | |

Phone messages are `48 cmd 00 C8 00 14 0A <metres u16> 34 01 40 01 01 00 DC 05`. The `05` value is a distance; [D] describes it as seconds.
Setting `40`: flags bit 0 auto lap, 1 auto pause, 2 alerts, 3 use the phone's location; then lap distance u16 in 0.1 km [A]. The owner's watch reads `40 0D 0A 00 F7 00` [H]: if the bits are the same, auto lap 1.0 km and phone location on.

**Stored logs** [T]
- Session: `00 1C`, then on `0024`: `00`, `04`, `06` exchanges; reads; close with `04 1C` (done) or `03 1C` (abort). The watch took 9 s to answer `00 1C` in [H].
- Reads: `00 <category> <address u32> <length u32>`, length 0x100 or 0x1000. **Always send all 10 bytes**, see the 47-minute workout below.
- `1D` list, address 0x46A000, 256 bytes: used slots from byte 0, collected slots from byte 138, 100 bits each, bit **clear** = yes.
- `1E` header, address 0x46A100 + slot x 256, 256 bytes: log size @132, lap size @140, start @149 (UTC, 7 bytes), first log block @163, first lap block @167. Byte 0 bit 1 clear = has GPS data.
- `1F` log and `20` lap blocks of 4096 bytes: used size @1, next block address @6 (`FFFFFFFF` = last), data from 16.
- On `0024` the first byte is a type (`05` = data) and is not inverted; the rest is. (Steps invert every byte.)
- A log is marked collected by a separate message, `07 <more? 0:1> <13 bytes of collected slots>`, sent after storing it. Reading alone should not mark it.

**Read from the owner's watch, 2026-12-23** (one short run)
- `48 00` arrived at the start and `48 01` when the run was ended, with the app in the background. About 10 s later came `28 06 21 00 00 BA 01 01 00`. **This is the watch's condition, not "run saved"**: byte 1 battery level, byte 2 temperature in C. What the level means is not known: ours has always sent 6 so far. Byte 7 was 0 in [H], before there was a log, and 1 with one or two logs, so it seems to say that there are any.
- The whole exchange above works, in about 26 s including pauses; a 4096-byte block takes 1.3 s. Every checksum was good: CRC-16/KERMIT over the inverted bytes, after each 256 bytes for `1D`/`1E` and each 512 for `1F`/`20`.
- Block reads end with `07`, answered with `07`; then `04 <category>` closes the chain. The session was closed with `03 1C` and no `07` status message, so the run should still count as not collected.
- Header, two bytes later than in [D]: start @149 and end @156 (7 bytes BCD: year, century, month, day, hour, minute, second; UTC, pauses included), distance @171 (float, km), duration @175 (hour, minute, second), pace @178 (minute, second), both **not** BCD, calories @180 (u16), cadence @184.
- `1F` samples: 7 bytes every 2 s: hour (presumably; always 0 so far), minute, second since the start (not BCD, pauses included), pace minute, pace second, cadence, ?. Pace is `00 00` when unknown. A pause shows as a gap in the times: 26 s instead of 2 s for a pause of about 20 s.
- `20` lap: 19 bytes: distance @1 (float), duration @8 (hour, minute, second), pace @11, calories @13, cadence @17. Bytes 5-7 look like a time a little longer than start to end; meaning unknown.
- Run 1, `48 00` not answered: cadence but no distance, pace or calories. Run 2, answered `48 04`: the watch measured by itself, 0.1086 km, 3:00, 27'37", 4 kcal, 84 spm, all as on its display.
- Since 2026-12-23 the app answers `48 00` and `48 06` with `48 04`.
- After `48 04` the watch sent no pause, resume or stop, only a `28` once the run was saved.
- Both runs were still listed as not collected after being read and closed with `03 1C`.

**A 47-minute workout, 2026-12-23** (15:02:48 to about 15:49, `48 04` answered, link lost 15:41:23 to 15:43:31)
- After reconnecting the watch sent `48 00` again for the same workout, right after `47 01`.
- No `48 01` and no `28` came at its end, with the link up. So the end is not always announced.
- Asked for the list 6 minutes after the end, it answered busy; 10 minutes later it did not.
- Its log took several blocks. Our requests lacked the 10th byte. The watch echoes 10: for the first block the missing one was `00`, for the second `EC`, so it took the length for 0xEC001000 and sent without end, past the log into empty memory. During that it ignored everything on `0024`; `03 1F` stopped it.

**Asked during a workout, 2026-12-23** (a short one, begun 17:32:03 while the link was down)
- `48 00` came right after connecting, at 17:32:33.
- Asked for the list at 17:33:07, while recording: busy (`00 01 04`). The workout went on counting, as the owner saw.
- Again no `48 01` and no `28` at its end. Asked at 17:34:27, soon after the end, the watch gave its list, with the workout in it.
- So a list handed out means that nothing is being recorded; busy means "recording, or not yet". The app asks every 3 minutes during a run the watch measures. It is also busy while a workout is paused, see below.

**Auto pause, 2026-12-24** (125 s of walking within 26 minutes; `record path` on)
- The watch measured for itself at the end. No pause was marked in the phone's recording, so `48 07` did not come, although the log has five stretches with gaps of 24 to 1248 s. The first minute was a pause too: the log begins at 66 s.
- Busy (`00 01 04`) each time it was asked for its list, every 3 minutes, also during the long pause. So busy means "a workout is open", paused or not.
- Duration, distance and calories leave the pauses out; start and end include them.
- `48 01` came at the end, although the watch measured for itself, and `28` 10 s later. The run was read within a minute.
- The log's stretches add up to the duration within 3 s in all five workouts so far. The app uses them to leave out what the phone measured during pauses.

**When a session can be opened:** the watch answers `00 01 04` (busy) while it shows its connection screen, which it may do after a dropped connection. It announces this in `3D`, byte 1: `01` = ready, `11` = its settings are open. Two sessions opened with `01` as the last message; none did after `11`. Retrying on the same connection works once `01` arrives. Steps are not affected.

**Health apps:** Samsung Health 7.1.4 may read exercise and distance from Health Connect but requests no route permission. Strava's help page says it sends activities to Health Connect and reads only weight.

## Timer

Tried on the owner's watch on 2026-12-23 [T].
- `2A`: repeat (plain number, `14` = 20), then 5 timers of 3 bytes: seconds BCD, minutes BCD, one unknown byte (always 0 so far). 60:00 is `00 60 00`. A timer of 0:00 is not used.
- `44 01` to `44 05`: names, 18 bytes, ASCII, filled with zeros. 14 characters with `/+-_?&` are shown in full.
- The watch runs the timers in order, skips unused ones, alerts at each change, then repeats the whole list.
- Written while a countdown runs: the watch stops it and shows the first new timer. Both messages can be written and read back over the normal connection at any time.
- On the slow connection a message takes about 0.8 s: reading everything 5 s, writing and reading back 11 s.
- Example: `2A 02 15 00 00 10 00 00 00 00 00 00 00 00 00 00 00` = 0:15, 0:10, twice.

## Tides

From a recording of HONOLULU being put on the owner's watch [H], GShockAPI [A] and better-tides-casio-gshock [BT]. Tried on the owner's watch on 2026-12-23 [T]: Kelang and Sydney from open data, numbers 10000 and 10001, time base 7. High and low water on the watch were within 2 minutes and 2 cm of our own calculation with all constants; Sydney showed summer time (rule 4).
- `2E 02`: source (0 = a port of the watch, 4 = the one sent; 1-3 = own points [A]), the watch's port (u16), the sent port's id (u16), then a byte whose bit 0 is feet [A]. Written as `2E 02 04 B6 07 B6 07 00` after the transfer (1974 = HONOLULU); before it was `00 B6 07 00 00 00`.
- `2E 03` to `2E 05`: three own points; all zeros on this watch.
- Transfer: notifications on; `0023` -> `00 23 F1 03 00` (length 1009); `0024` <- `00 00 00`, then `02 BA 01` (442, so pieces of 438); `0024` -> `05` + piece, as is, no checksum, not inverted; `0023` <- `04 23 00 00 00 00 00`; `0023` -> `04 23 00 00 00`; write `2E 02`; notifications off. About 7 s in all.
- Record, 1009 bytes, little endian: 0 list (2) | 1 name, 18 bytes ASCII, zero-filled | 19 latitude, f64 | 27 longitude, f64, **west positive** | 35 time zone in quarter hours, i8 | 36 `04`, 37 `00` (daylight saving rule; none here) | 38 mean level in cm, f64 | 46 graph pattern, u16 (`13E` = 135) | 48 60 amplitudes in cm, f64 | 528 60 phases in degrees, f64 | 1008 time base.
- The last byte is 7 when phases refer to Greenwich; Saint-Malo sent that way matched its official table on the watch [BT]. The daylight saving rule is the one of the world cities: 1 North America, 2 Europe [BT].
- Instead of `00 00 00` the watch may refuse with `00 01` and a reason: 1 battery, 2 cold, 3 memory, 4 busy, 7 preparing. Then `03 00` goes to `0024`. It is busy while its tide screen is showing [BT]; ours took a port then, and showed it [T], so this does not always happen.
- Pieces go out about 0.4 s apart [H, BT]. New data is only loaded if the port's number changes; 9999 and 9998 work [BT].

## Tested with our app, 2026-12-22 (Galaxy Fold, quiet mode)

- Pairing (reason 9), bonding, and reconnecting (reason 10 after an app restart, 14 after link loss) all sync without errors. None of the connect steps we skip turned out to be needed.
- Alarm writes to `15` and `16` are kept, and `16` can be changed on its own.
- World city changes work mid-session inside `21 00 01` ... `21 01 01`, to Tokyo and back to UTC (city 0, name `(UTC)`).
- About a second after a sync the watch asks for a slow link (390 ms interval), so each later request takes about 0.8 s and a city change about 10 s.
- The link held for 15 minutes with the screen off and the app closed, in the same process, not frozen.
- Out of range: reconnected and synced 8 s after the drop. A second drop took about 4 minutes, including Bluetooth being switched off and on; it is not known when the watch was back in range.
- The MTG synced in the background while the GBX-100 stayed connected.
- Bluetooth off for 9 s, watch near the phone (2026-12-23, 20:37): the watch was heard for 14 s after the drop, then not at all for 4 minutes, though the phone kept scanning. Then it was heard again and connected at once. So a phone that misses the first seconds has to wait. It is not known whether a button on the watch ends the pause.
- Bluetooth off for 16 s (20:52): the app tried again 0.1 s after it was back, but the watch was only heard 104 s later, and then connected at once.
- With the watch near the phone, reconnecting after an app update took 2 minutes; a 10 s direct attempt soon after the drop found nothing.
- 2026-12-23, app cleared from recents: Android closed the app at 08:15 once the watch was out of range, started it again at 08:20 when the watch returned, and it synced 4 s later. A drop of about 2 minutes at 10:18 also recovered by itself.
- Not tested yet: several hours apart in quiet mode, a phone time-zone change, daylight saving for the world city.

## Notifications
Sending and deleting work from our app [T].

**`3D`, state and settings.** Read with `3D 30`; also sent unasked. After the class:

| byte | meaning |
|---|---|
| 0 | what this is. From the watch: `00` started by the owner, `01` after waking up, `02` after a pause; `10` paused by a transfer, `11` by its settings, `12` by a workout, `20` turned off; `30` answer to a read. Written: `31` letters changed, `32` on/off changed [H] |
| 1 | bits 0-1, Arabic: 0 none, 1 from the right, 2 from the left |
| 2-5 | order of CJK shapes: 0 simplified, 1 traditional, 2 Japanese, 3 Korean |
| 6 | bit 0 off, else bit 1 not during a workout. Written: `07` off, `00` on, `02` not during a workout |
| 7 | which texts it takes |
| 8-15 | most bytes for app, title, subtitle and text, 2 each: 40, 40, 40, 250 [H] |

Messages may be sent after `00`-`02`, not after `10`-`12` or `20`.

**`42`, sound and vibration** [H]. Byte 0: bits 0-1 sound, bits 2-3 vibration (0 off, 1 as chosen, 2 on). Bytes 1-2 sound, 3-4 vibration
for each kind: bit 0 call, 1 other messages, 2 calories, 3 time 1, 4 time 2, 5 altitude, 6 auto lap, 7 auto pause, 8 heart rate, 9 alarm,
10 timer, 11 pressure, 12 GPS.

**Messages** go to characteristic `26eb0030`, without an answer, every byte inverted, in pieces of the connection's MTU less 4 (in `28`, bytes 4-5)
with half a second between them:

| bytes | meaning |
|---|---|
| 4 | number, low byte first |
| 1 | 0 new, 1 changed, 2 delete |
| 1 | bit 0: pop up |
| 1 | kind: 0 other, 1 call, 2 missed call, 3 voicemail, 4 social, 5 schedule, 6 mail, 7 news, 8 health, 9 business, 10 location, 11 entertainment, 12 condition, 13 advertisement |
| 15 | `yyyyMMddTHHmmss`, or zeros |
| 4 × (2 + n) | app, title, subtitle, text: length, then UTF-8 |

The watch keeps the last 10 (manual).

**One that pops up stays on the screen for about 30 seconds** (Casio's guide; 33 s seen on the owner's watch). Deleting it meanwhile takes it off the
list at once, but does not close the screen. Tried on the owner's watch, with no effect on the open screen: "changed" before the delete, a delete with the message's kind, date and texts, and a
delete with the pop up bit.

**Nothing comes back about a message.** With the owner opening one on the watch and deleting another, all the watch sent was `3D 11` and, seven seconds
later, `3D 01`: the same as when its settings are open, without saying which message it was about. `26eb0030` can only be written. So what is
read or deleted on the watch cannot be cleared on the phone.
