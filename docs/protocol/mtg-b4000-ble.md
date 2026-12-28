# How the MTG-B4000 talks over Bluetooth

What the messages of the watch mean, as far as this app needs them. All numbers are hexadecimal where they stand in `code`, and
low byte first where nothing else is said. What we have not seen on a real watch is marked **[not seen]**.

## 1. Connection

### 1.1 Finding the watch
It advertises as `CASIO MTG-B4000` with the service `26eb000d-b012-49a8-b1f8-394fb2032b0f`, and only when it wants a connection: after a press of
its button, four times a day to correct its time, or to ring the phone.

### 1.2 Who connects
The phone is the central, the watch the peripheral. A pending connection (`autoConnect`) picks the watch up when it advertises.

### 1.3 Characteristics and classes
All have the form `XXXXXXXX-b012-49a8-b1f8-394fb2032b0f`.

| Characteristic | Use |
|---|---|
| `26eb002c` | Requests to read, written without response |
| `26eb002d` | Writes with response; notifications with the answers and the watch's own events |
| `26eb0023` | Requests for long transfers |
| `26eb0024` | Data of long transfers |

The first byte of each message on `002c` and `002d` is its **class**:

| Class | What |
|---|---|
| `01` | Alert: `01 02` makes the watch beep |
| `09` | Current time (§3.6) |
| `10` | Features, with the reason of the connection (§2) |
| `11` | Connection settings (§6.3) |
| `13` | Basic settings (§7) |
| `15` | Alarm (§4) |
| `18` | Timer (§7) |
| `1A` | Hands (§8) |
| `1D` | Cities and summer time (§3.4) |
| `1E` | Rules of one city (§3.5) |
| `20` | Version |
| `21` | Begin and end of a change of cities (§5.2) |
| `22` | Which app the watch belongs to (§1.7) |
| `23` | Name of the watch |
| `24` | Position and radio station (§3.6b) |
| `26` | Module |
| `28` | Battery and temperature (§7) |
| `47` | The watch's services are ready |
| `49` | Is the phone still there? (§6.1) |
| `FF` | An error, followed by its code |

The names of cities (`1F`) and the second alarm message (`16`), which the GBX-100 has, are not used.

### 1.4 Bonding
Not needed. Everything below works without it.

### 1.6 Requests and answers
- Turn on notifications of `002d`. The default MTU of 23 is enough: no message is longer than 20 bytes with its class.
- **Read:** write the class, and an index if there is one, to `002c`; the answer comes on `002d` and starts with the same class.
- **Write:** write class and content to `002d`.
- One request at a time. A message of a class nobody asked for is an event of the watch.

### 1.7 What happens after connecting
1. Read `23`, the name, and `10`, the reason.
2. New watch: write `22`, ten random bytes that stand for this app, and `02`. Known watch: read `22` and compare. Another number means that the watch
   was paired with another phone or app since.
3. Unless the watch only wants the time: read `11`, change what is needed and write it back.
4. Cities and rules (§3.3), then the time (§3.6).

A pairing from the app, by the button of the watch:
```
-> 23            <- 23 "CASIO MTG-B4000" 00 00 00 00
-> 10            <- 10 <address, 6 bytes backwards> 7F 01 03 0F FF FF FF FF 18 00 00 00
-> 22 <10 bytes> 02
-> 11            <- 11 0F 0F 0F 06 00 50 00 04 00 01 00 00 1E 03
-> 15            <- 15 40 00 06 00
-> 1D            <- 1D 00 01 06 06 45 76 45 76 FF FF FF FF FF FF
-> 1E            <- 1E 00 45 76 20 04 00
-> 1E            <- 1E 01 45 76 20 04 00
-> 1D…, 1E 00…, 1E 01…, 24 00…, 24 01…, 09 EA 07 0A 1E 0F 2F 1C 05 45 01
-> 11 … byte 9 = 00 (the end)
```

## 2. Why the watch connects
Byte 7 after the class of `10`:

| Value | Reason | What to do |
|---|---|---|
| 0 | Pairing | Everything, then stay connected |
| 1 | Its button | Everything, then stay connected |
| 2 | Phone finder | Ring the phone, nothing else |
| 3 | Its own time correction | Cities and time, then end |
| 4 | Time correction asked for on the watch | The same |

Phone finder: any button of the watch stops the tone in its first 30 seconds.

## 3. Time

### 3.1 What the watch needs
The home city and one world city, each with offset, summer time and rule, and the local time of the home city with summer time in it, not UTC.

### 3.2 Cities and rules
- Home cities have numbers from 30000, one for each time zone: Kuala Lumpur is 30277 (`45 76`). World cities are 0 to 315: UTC is 0, London 160, Tokyo 281.
  A world city may also have a number of a home city, after a swap for example.
- `FFFF` is no city, `FFFD` one that is not in the list. For that one the offset still counts **[not seen]**.
- The watch has the rules for summer time itself; only their number is sent: 0 none, 1 North America, 2 Europe, 4 Australia.
- Radio stations: 1 North America, 2 Japan, 3 China, 4 Europe, 0 none.

### 3.3 Order
1. Read `1D`, write it with what is new.
2. Read `1E` twice: the first answer is the home city, the second the world city.
3. Write `1E` for 0 (home) and 1 (world).
4. Write `24` for 0 and 1.
5. Write `09`.

### 3.4 `1D`, cities and summer time (14 bytes)

| Byte | What |
|---|---|
| 0, 1 | `00`, `01` |
| 2, 3 | State of the home and of the world city |
| 4-5, 6-7 | Number of the home and of the world city |
| 8-13 | `FF` |

State: bit `01` summer time now, bits `02` and `04` automatic. So `06` is automatic, `07` automatic and summer time now, `01` on, `00` off.

### 3.5 `1E`, rules of one city (6 bytes)

| Byte | What |
|---|---|
| 0 | 0 home, 1 world |
| 1-2 | City |
| 3 | Offset from UTC in quarter hours, signed |
| 4 | What summer time adds, in quarter hours |
| 5 | Rule |

Kuala Lumpur at home: `1E 00 45 76 20 04 00`. London: `1E 01 A0 00 00 04 02`.

### 3.6b `24`, position and radio station (19 bytes)

| Byte | What |
|---|---|
| 0 | 0 home, 1 world |
| 1 | `01` with a position, `10` or `00` without |
| 2-9, 10-17 | Latitude and longitude, 64-bit floating point, **high byte first** |
| 18 | Radio station |

The app sends no position for the home city: `24 00 10 00 …`.

### 3.6 `09`, the time (10 bytes)

| Byte | What |
|---|---|
| 0-1 | Year |
| 2-6 | Month, day, hour, minute, second |
| 7 | Day of the week, Monday is 1 |
| 8 | 1/256 of a second |
| 9 | `01` |

30 October 2026, 14:30:00.5: `09 EA 07 0A 1E 0E 1E 00 05 80 01`.

### 3.8 The end
Write `11` with byte 9 = `00`; the watch then ends the connection. After its own time correction it does so by itself.

## 4. Alarm, `15` (4 bytes)

| Byte | What |
|---|---|
| 0 | `40` on. Keep the other bits |
| 1 | Written as `40`, read as `00` |
| 2, 3 | Hour, minute |

There is one alarm. 7:05, on: `15 40 40 07 05`.

## 5. Changes of cities

### 5.2 While connected
A change is done between `21 00 kk` and `21 01 kk`, where `kk` is its kind: `01` world city, `02` swap, `03` summer time at home.
In between: read `1D`, write `1D`, read `1E` twice, write `1E 00`, `1E 01`, `24 00` and `24 01`. No `09` follows: the watch moves its hands by itself.

- **World city**, here Tokyo: `1D 00 01 06 06 45 76 19 01 FF …`, `1E 01 19 01 24 04 00`, `24 01 01 <latitude> <longitude> 02`.
- **Summer time:** state byte 2 in `1D` for home, byte 3 for the world city.
- **Swap:** cities, states and the units of `1E` and `24` change places. Each city keeps its number.

The owner can swap on the watch too (hold A for 3 seconds). After a swap by the app the watch does not correct its time by itself for 24 hours, says the manual.

## 6. Keeping the connection

### 6.1 Events
- `49 00`: answer with `49 01`.
- `47 02`: answer with `00 01` **[not seen]**.

### 6.3 `11`, connection settings (14 bytes)
Read it, change only what is meant, write it back.

| Byte | What |
|---|---|
| 0-2 | `0A`, or `0F` with some phones. Keep `0F` |
| 3 | `06` |
| 4 | Leave the bits `04` and `08` off |
| 5-6, 7-8 | Interval of the connection in 1.25 ms, and its latency |
| 9 | `00` ends the connection |
| 11 | Hour of the first time correction of the day; bit `80` turns them off |
| 12 | Its minute, `1E` from the factory. The others follow every 6 hours |
| 13 | Minutes until an unused connection ends: 3, 5 or 10 |

Reading `11` now and then keeps the connection open.

## 7. Settings, battery and log

- **Timer**, `18` (13 bytes): hours, minutes, seconds, then zeros. 1:12 is `01 0C 00`, and **24 hours is `00 00 00`**.
- **Basic settings**, `13`: bit `02` of byte 0 turns the button sound **off**. Byte 1 is the light: `03` for 1.5 s, `06` for 3 s.
- **Battery**, `28`: byte 0 is the level: 20 five bars, 19 four, 18 three, 17 two, less is one. 16 and what is not within 12 to 20 says nothing. Byte 1 is the temperature in °C.
- **Log of light and temperature**, 414 bytes: turn on notifications of `0024`, write `00 05 9E 01 00` to `0023`, take the data (two parts), write `04 05 9E 01 00`,
  turn notifications off. `03 05 9E 01 00` breaks it off.
  **The watch empties the log at the `04`**, so store it before. Newest first, without dates; empty places are `FF` and `7F`.
  - 0-335: 24 times 14 bytes for two hours each, counted in UTC: number k is `floor(now / 2 h) - k`. Byte 5 battery, 6 temperature, 7 light, 10 radio signals received (bits 0-1),
    11 and 12 the second and minute hand (low half: how far off; in byte 11 `10` wrong direction, `20` gears), 13 how often the light (low half) and a sound (high half) were used.
  - From 356, 374 and 392: battery, temperature and light for each of the last 18 times 8 hours, in UTC.
  - Light: 0-9 as it is, 10-19 is 10 to 100, 20-28 is 200 to 1000. Any other value than 0, radio signals and hands that are off: **[not seen]**.

## 8. Hands, `1A`
Length `4n`, then n times a byte with the motor (high half) and a command (low half), and a number of 24 bits.

| Command | What |
|---|---|
| `6` | Begin |
| `8` | Move the hand to a place. The watch answers `1A 04 00 00 00 00` once it is there |
| `9` | That is its place from now on. No answer |
| `B` | Search for its place. The answer comes after 10 to 51 seconds, `0C` for found |
| `4` | Leave the hand |
| `7` | End |

- To put a hand right by d steps: `8` with the right place + d, wait for the answer, then `9` with the right place.
- A step takes 0.3 s, the whole dial 4 s, the date 9 s for a day ahead and 25 s for a day back.
- A hand that was moved and left stays off by that much.
- If the connection is lost meanwhile, the watch puts its hands back by itself. `04` without `06` before it is then refused with error 130.
