#!/usr/bin/env python3
"""Makes the app's list of tide ports from the Open Waters (Slackwater) tide database.

    python3 -I tools/tides/build.py neaps-20260924.tcdb app/src/main/assets/tides/ports.txt

Get the .tcdb from https://github.com/openwatersio/slackwater-database/releases (schemas/database.fbs describes it).
A port keeps its number when the list is made again, as the number is how the app knows what a watch holds. numbers.txt
beside this file has every number ever given, also of ports that a release leaves out: they may be back in a later one.
"""
import collections
import pathlib
import struct
import sys

# The 60 the watch knows, in its order.
WATCH = ("Sa Ssa Mm MSf Mf 2Q1 sigma1 Q1 rho1 O1 MP1 M1 chi1 pi1 P1 S1 K1 psi1 phi1 theta1 J1 SO1 OO1 OQ2 MNS2 2N2 mu2 "
         "N2 nu2 OP2 M2 MKS2 lambda2 L2 T2 S2 R2 K2 MSN2 KJ2 2SM2 MO3 M3 SO3 MK3 SK3 MN4 M4 SN4 MS4 MK4 S4 SK4 2MN6 M6 "
         "MSN6 2MS6 2MK6 2SM6 MSK6").split()
BY_LOWER = {n.lower(): n for n in WATCH}
ALIASES = {"sgm": "sigma1", "rho": "rho1", "lam2": "lambda2", "m(ks)2": "MKS2", "no1": "M1"}
FIRST_NUMBER = 10000
NUMBERS = pathlib.Path(__file__).with_name("numbers.txt")


class Database:
    """As much of FlatBuffers as this file needs."""

    def __init__(self, path):
        with open(path, "rb") as f:
            self.b = f.read()
        if self.b[4:8] != b"TCDB":
            sys.exit("not a tide database")
        root = self.u32(0)
        self.version = self.text(root, 0)
        self.stations = self.tables(root, 1)
        self.constituents = [self.string(o) for o in self.tables(root, 2)]
        self.datums = [self.string(o) for o in self.tables(root, 3)]

    def u16(self, o):
        return struct.unpack_from("<H", self.b, o)[0]

    def u32(self, o):
        return struct.unpack_from("<I", self.b, o)[0]

    def field(self, table, i):
        v = table - struct.unpack_from("<i", self.b, table)[0]
        o = self.u16(v + 4 + 2 * i) if 4 + 2 * i < self.u16(v) else 0
        return table + o if o else None

    def ref(self, table, i):
        o = self.field(table, i)
        return o + self.u32(o) if o else None

    def string(self, o):
        return self.b[o + 4:o + 4 + self.u32(o)].decode()

    def text(self, table, i):
        o = self.ref(table, i)
        return self.string(o) if o else ""

    def number(self, table, i, fmt):
        o = self.field(table, i)
        return struct.unpack_from("<" + fmt, self.b, o)[0] if o else 0

    def tables(self, table, i):
        o = self.ref(table, i)
        return [o + 4 + 4 * k + self.u32(o + 4 + 4 * k) for k in range(self.u32(o))] if o else []

    def structs(self, table, i, names, floats):
        o = self.ref(table, i)
        size = 4 + 4 * floats
        rows = [o + 4 + size * k for k in range(self.u32(o))] if o else []
        return {names[self.u16(r)]: struct.unpack_from("<%df" % floats, self.b, r + 4) for r in rows}


def canonical(name):
    return ALIASES.get(name.lower()) or BY_LOWER.get(name.lower())


def main(source, target):
    db = Database(source)
    numbers = {ident: int(no) for no, ident in (line.split("\t") for line in NUMBERS.read_text("utf-8").splitlines())}
    following = max(numbers.values(), default=FIRST_NUMBER - 1) + 1
    left_out = collections.Counter()
    ports = []
    for s in sorted(db.stations, key=lambda s: db.text(s, 0)):
        licence = db.ref(s, 22)
        own_tide = db.number(s, 2, "B") == 0 and db.number(s, 3, "B") == 0
        free = licence is not None and db.number(licence, 3, "B") == 1
        if not (own_tide and free and db.number(s, 11, "B") == 1):
            continue
        tides = {}
        for name, (metres, phase) in db.structs(s, 13, db.constituents, 2).items():
            known = canonical(name)
            if known is None:
                left_out[name] += 1
            elif name.lower() != "no1" or "M1" not in tides:  # M1 itself is better, whichever comes first
                tides[known] = (round(100 * metres, 1), round(phase % 360, 1) % 360)
        tides = {n: t for n, t in tides.items() if t[0] > 0}
        if any(n not in tides for n in ("M2", "S2", "K1", "O1")):
            continue
        datums = {n: v[0] for n, v in db.structs(s, 14, db.datums, 1).items()}
        chart = db.text(s, 16)
        z0 = round(100 * (datums["MSL"] - datums[chart]), 1) if chart in datums and "MSL" in datums else 0
        ident, name, region, place = (db.text(s, i) for i in (0, 1, 7, 25))
        if ident not in numbers:
            numbers[ident] = following
            following += 1
        where = ", ".join(p for p in dict.fromkeys((place, region)) if p and p != name)
        constants = ";".join("%s %.1f %.1f" % (n, *tides[n]) for n in WATCH if n in tides)
        ports.append((numbers[ident], ident, name, where, db.text(s, 8), "%.4f" % db.number(s, 4, "d"),
                      "%.4f" % db.number(s, 5, "d"), db.text(s, 6), "%.1f" % z0 if z0 > 0 else "", constants))
    if following > 0x10000:
        sys.exit("out of numbers")
    with open(target, "w", encoding="utf-8") as f:
        for p in sorted(ports):
            f.write("\t".join(" ".join(str(c).split()) for c in p) + "\n")
    NUMBERS.write_text("".join("%d\t%s\n" % (no, ident) for ident, no in sorted(numbers.items(), key=lambda n: n[1])), "utf-8")
    print("version %s: %d ports" % (db.version, len(ports)))
    print("unknown to the watch:", ", ".join("%s %d" % c for c in left_out.most_common()))


if __name__ == "__main__":
    if len(sys.argv) != 3:
        sys.exit(__doc__)
    main(*sys.argv[1:])
