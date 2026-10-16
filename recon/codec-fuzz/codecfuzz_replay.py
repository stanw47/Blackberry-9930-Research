#!/usr/bin/env python3
"""Offline replay of experiments/jvmprobe/CodecFuzz.java.

The fuzzer is deterministic: SEED + the LCG/mutation algorithm here reproduce the
exact bytes for any case index. When the on-device run hard-crashes (screen freezes
at "#<idx>", no RESULT in the event log), run:

    py -3.11 codecfuzz_replay.py <idx> crash_<idx>.bin

to recover the input that crashed the native decoder.
"""
import argparse

M = 0xFFFFFFFF
SEED = 0x1337C0DE

PNG_1x1 = bytes([
    0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    0x00, 0x00, 0x00, 0x01, 0x00, 0x00, 0x00, 0x01,
    0x08, 0x06, 0x00, 0x00, 0x00, 0x1F, 0x15, 0xC4, 0x89,
    0x00, 0x00, 0x00, 0x0A, 0x49, 0x44, 0x41, 0x54,
    0x78, 0x9C, 0x63, 0x00, 0x01, 0x00, 0x00, 0x05, 0x00, 0x01,
    0x0D, 0x0A, 0x2D, 0xB4,
    0x00, 0x00, 0x00, 0x00, 0x49, 0x45, 0x4E, 0x44, 0xAE, 0x42, 0x60, 0x82,
])
GIF_1x1 = bytes([
    0x47, 0x49, 0x46, 0x38, 0x39, 0x61, 0x01, 0x00, 0x01, 0x00,
    0x80, 0x00, 0x00, 0x00, 0x00, 0x00, 0xFF, 0xFF, 0xFF,
    0x2C, 0x00, 0x00, 0x00, 0x00, 0x01, 0x00, 0x01, 0x00, 0x00,
    0x02, 0x02, 0x44, 0x01, 0x00, 0x3B,
])
PNG_OFF = [16, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 33, 34, 35, 36, 41, 42]
GIF_OFF = [6, 7, 8, 9, 10, 11, 12, 24, 25, 26, 27, 28, 29, 30, 31]
INTV = [0x00, 0x01, 0x02, 0x7F, 0x80, 0xFF, 0x7FFF, 0xFFFF, 0x8000, 0x0100]


class LCG:
    def __init__(self, seed):
        self.s = seed & M

    def rnd(self):
        self.s = (self.s * 1103515245 + 12345) & M
        return self.s

    def ri(self, n):
        v = self.rnd()
        if v >= 0x80000000:
            v -= 0x100000000
        if v < 0:
            v = -v
        return v % n


def build(r, kind, off):
    d = bytearray(PNG_1x1 if kind == 0 else GIF_1x1)
    mode = r.ri(3)
    if mode == 0:
        for _ in range(1 + r.ri(8)):
            # NOTE: evaluate the index BEFORE the value, matching Java's
            # `d[ri(len)] = ri(256)` (Python would otherwise eval the RHS first).
            o = r.ri(len(d))
            d[o] = r.ri(256)
    elif mode == 1:
        for _ in range(1 + r.ri(3)):
            o = off[r.ri(len(off))]
            w = 1 << r.ri(3)
            val = INTV[r.ri(len(INTV))]
            for j in range(w):
                if o + j < len(d):
                    d[o + j] = (val >> (8 * (w - 1 - j))) & 0xFF
    else:
        for _ in range(1 + r.ri(6)):
            d.append(r.ri(256))
    return bytes(d)


def gen_case(target):
    r = LCG(SEED)
    data = b""
    for i in range(target + 1):
        kind = r.ri(2)
        off = PNG_OFF if kind == 0 else GIF_OFF
        data = build(r, kind, off)
    return data


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("index", type=int)
    ap.add_argument("out", nargs="?", default=None)
    a = ap.parse_args()
    data = gen_case(a.index)
    if a.out:
        with open(a.out, "wb") as f:
            f.write(data)
        print(f"case {a.index}: {len(data)} bytes -> {a.out}")
    else:
        print(f"case {a.index}: {len(data)} bytes")
        print(data.hex())


if __name__ == "__main__":
    main()
