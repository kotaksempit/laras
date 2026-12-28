#!/usr/bin/env python3
"""Invented data for Laras Dev on an emulator: two paired watches and a month of runs.

Writes out/datastore/*.preferences_pb and out/runs/<start>.json. The owner lives near Kuala Lumpur: the emulator is set to
Asia/Kuala_Lumpur, Sun 27 Dec 2026, and every time here is local to it.
"""
import json
import math
import pathlib
import datetime as dt

OUT = pathlib.Path(__file__).resolve().parent / "out"
(OUT / "datastore").mkdir(parents=True, exist_ok=True)
(OUT / "runs").mkdir(parents=True, exist_ok=True)

UTC = dt.timezone.utc
OFFSET_S = 8 * 3600
HERE = dt.timezone(dt.timedelta(seconds=OFFSET_S))  # Asia/Kuala_Lumpur


def ms(*a):
    return int(dt.datetime(*a, tzinfo=HERE).timestamp() * 1000)


# --- Preferences DataStore (protobuf) ---------------------------------------------------------------------------------
def varint(n):
    out = bytearray()
    while True:
        b = n & 0x7F
        n >>= 7
        out.append(b | (0x80 if n else 0))
        if not n:
            return bytes(out)


def field(no, wire, payload):
    return varint(no << 3 | wire) + payload


def lenf(no, data):
    return field(no, 2, varint(len(data)) + data)


class Long(int):
    """Stored as a 64-bit number."""


def value(v):
    if isinstance(v, Long):
        return field(4, 0, varint(v))
    if isinstance(v, bool):
        return field(1, 0, varint(1 if v else 0))
    if isinstance(v, int):
        return field(3, 0, varint(v))
    return lenf(5, v.encode())


def prefs(entries):
    return b"".join(lenf(1, lenf(1, k.encode()) + lenf(2, value(v))) for k, v in entries.items())


gbx = {
    "lastSyncEpochMs": ms(2026, 12, 27, 3, 17), "lastResult": "synced",
    "alarms": [{"enabled": True, "oneTime": False, "hour": 6, "minute": 30, "snooze": True}] +
              [{"enabled": False, "oneTime": False, "hour": 7, "minute": 0, "snooze": False}] * 3,
    "alarmsAtMs": ms(2026, 12, 27, 3, 17),
    "wtCity": 281,  # Tokyo
    "autoAdjust": True,
    "tide": {"source": 4, "sentPort": 10000},  # Kelang: Pelabuhan Klang, Selangor
    "settings": {"MONTH_DISTANCE": 1200, "MONTH_SHOWN": 0, "STEP_GOAL": 10000, "HOUR_24": 1},
}
mtg = {
    "lastSyncEpochMs": ms(2026, 12, 27, 3, 2), "lastResult": "synced",
    "alarms": [{"enabled": True, "oneTime": False, "hour": 6, "minute": 30}],
    "alarmsAtMs": ms(2026, 12, 27, 3, 2),
    "wtCity": 180,  # Mecca
    "autoAdjust": True,
    "zones": {"home": 30277, "world": 180},  # Kuala Lumpur, Mecca
    "battery": 20,
    "settings": {},
}
watch = {  # the addresses are invented
    "welcomed": True,
    "selected": "GBX_100",
    "settings": json.dumps({"MONTH_DISTANCE": 1200, "MONTH_SHOWN": 0, "STEP_GOAL": 10000, "HOUR_24": 1}),
    "GBX_100.device": "D4:00:00:00:10:01", "GBX_100.address": "D4:00:00:00:10:01", "GBX_100.order": 1,
    "GBX_100.name": "GBX-100", "GBX_100.snapshot": json.dumps(gbx),
    "MTG_B4000.device": "D4:00:00:00:40:02", "MTG_B4000.address": "D4:00:00:00:40:02", "MTG_B4000.order": 2,
    "MTG_B4000.name": "MTG-B4000", "MTG_B4000.snapshot": json.dumps(mtg),
}
(OUT / "datastore" / "watch.preferences_pb").write_bytes(prefs(watch))


# --- Steps: every hour of the last three weeks, for the GBX-100 ---------------------------------------------------------
import random
random.seed(7)
DAY_SHAPE = {7: 1500, 8: 700, 9: 250, 10: 180, 11: 300, 12: 900, 13: 650, 14: 200, 15: 260, 16: 380, 17: 1100, 18: 1400, 19: 500, 20: 260, 21: 120}
hours, totals = {}, {}
for day in range(6, 28):
    much = random.uniform(0.75, 1.3)
    total = 0
    for hour, n in DAY_SHAPE.items():
        if day == 27 and hour > 19:
            continue
        count = int(n * much * random.uniform(0.6, 1.4) / 10) * 10
        hours[str(int(dt.datetime(2026, 12, day, hour, tzinfo=HERE).timestamp()) // 3600)] = count
        total += count
    totals[f"2026-12-{day:02d}"] = total
(OUT / "datastore" / "steps.preferences_pb").write_bytes(prefs({
    "m.2026-12": json.dumps({"steps": hours}),
    "totals": json.dumps({"steps": totals}),
    "read_at": Long(ms(2026, 12, 27, 19, 18)),
}))

# --- Light the MTG-B4000 got: three windows of eight hours a day -------------------------------------------------------
LIGHT = [2, 1, 9, 5, 0, 8, 0, 0, 0, 0, 1, 9, 0, 4]  # the day's sum, 14 Dec to 27 Dec
windows = {}
for i, light in enumerate(LIGHT):
    for part in range(3):
        # The watch counts its windows in UTC: the one from 00:00 is 08:00 to 16:00 here, the day's light.
        at = int(dt.datetime(2026, 12, 14 + i, part * 8, tzinfo=UTC).timestamp()) // (8 * 3600)
        windows[str(at)] = {"b": 20, "t": 22, "p": light * 3 if part == 0 else 0}
(OUT / "datastore" / "status.preferences_pb").write_bytes(prefs({
    "m.2026-12": json.dumps({"slots": {}, "windows": windows}),
    "read_at": Long(ms(2026, 12, 27, 3, 2)),
}))


# --- Runs -------------------------------------------------------------------------------------------------------------
def run(day, km, pace, hour=7, minute=10, seed=0):
    """A run on [day] of December 2026 of [km] at about [pace] seconds a km."""
    start = int(dt.datetime(2026, 12, day, hour, minute, tzinfo=HERE).timestamp())

    def pace_at(x):  # x from 0 to 1 through the run
        warm = 28 * math.exp(-x * 9)                      # slower while warming up
        hill = 22 * math.exp(-((x - 0.55 - 0.1 * math.sin(seed)) ** 2) / 0.006)  # a climb past half way
        kick = -26 * max(0.0, x - 0.86) / 0.14            # faster at the end
        wave = 7 * math.sin(x * 21 + seed) + 4 * math.sin(x * 47 + seed * 2.3)
        return pace + warm + hill + kick + wave

    laps, at, done = [], 0.0, 0.0
    while done < km - 1e-9:
        part = min(1.0, km - done)
        p = sum(pace_at((done + part * (i + 0.5) / 20) / km) for i in range(20)) / 20
        secs = round(p * part)
        laps.append({"km": round(part, 2), "durationS": secs, "paceS": round(p), "kcal": round(63 * part),
                     "cadence": 170 + round(3 * math.sin(done + seed))})
        at += secs
        done += part
    duration = int(at)

    samples, t, dist = [], 0, 0.0
    while t <= duration:
        p = pace_at(min(1.0, dist / km))
        samples.append({"at": t, "paceS": round(p), "cadence": 170 + round(4 * math.sin(t / 200 + seed))})
        dist += 20 / p
        t += 20

    r = {
        "start": start, "end": start + duration, "durationS": duration, "km": km, "paceS": round(duration / km),
        "kcal": round(63 * km), "cadence": 171, "samples": samples, "laps": laps, "complete": True, "walk": False,
        "version": 1, "sentVersion": 0, "offsetS": OFFSET_S,
    }
    (OUT / "runs" / f"{start}.json").write_text(json.dumps(r))
    return r


plan = [  # day of December, km, pace in seconds a km
    (1, 5.0, 352), (3, 6.4, 358), (5, 10.0, 362), (6, 3.0, 340), (8, 5.2, 349), (10, 8.1, 365), (12, 12.0, 368),
    (13, 4.0, 344), (15, 6.0, 351), (17, 6.4, 358), (19, 14.0, 371), (20, 3.0, 340),
    (21, 6.2, 350), (22, 4.0, 346), (23, 8.1, 362), (25, 5.2, 345), (26, 12.4, 366), (27, 6.0, 348),
]
total = 0
for i, (day, km, pace) in enumerate(plan):
    r = run(day, km, pace, seed=i * 1.7)
    total += km
print(len(plan), "runs,", round(total, 1), "km")
