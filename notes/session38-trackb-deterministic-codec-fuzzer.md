# Session 38 — Track B step 2: deterministic replayable codec fuzzer

Goal: move from the shallow robustness probe (session37) to a structured, **replayable**
fuzzer of the native image decoders reachable from unsigned code.

## Method

`experiments/jvmprobe/CodecFuzz.java` (unsigned; built with `tools\jde71_full\rapc.exe`
+ JDK6; installed with `tools\jde71\JavaLoader.exe -u load`). Deterministic corpus:

- LCG PRNG, fixed `SEED=0x1337c0de`, `NCASES=1200`.
- Bases: the hard-coded 1×1 PNG (67 B) and GIF (35 B) from session37 (both byte-stable,
  so the corpus is reproducible outside the device).
- Three mutation modes per case: (0) random single-byte writes; (1) targeted header-field
  stomp at PNG/GIF struct offsets with "interesting" 1/2/4/8-byte values; (2) 1–6 random
  trailing bytes.
- Progress shown on-screen (`#<case> k= n= ok= v= ex=`); completion published as an
  uncaught `RESULT …` in the event log (unsigned output channel).

**Replay tool:** `recon/codec-fuzz/codecfuzz_replay.py` regenerates the exact bytes for any
case index from the same seed. It was validated **byte-exact against an independent Java
implementation over all 1200 cases**. This validation caught a real bug: in mode 0 the
Python `d[r.ri(len(d))] = r.ri(256)` evaluates the **RHS before the subscript**, whereas
Java evaluates the index first — desyncing the stream (visible from case 3, self-correcting
at the next non-mode-0 case). Fixed by splitting into `o = r.ri(len(d)); d[o] = r.ri(256)`.
Post-fix: **FULL MATCH across 1200 cases**. (Without this, a crash index in mode 0 would
have replayed to the wrong bytes — a silent triage failure.)

## Result (device, PIN 0x3321fc37, OS 7.1.0.1066)

`RESULT seed=1337c0de cases=1200 ok=474 valid=557 ex=726` (event log
`recon/device/eventlog11.txt`; screen `recon/device/screen6.png`).

- **No crash, no VM fault:** all 1200 cases completed; no `severity:0` VM fault / reset.
- 557 inputs accepted by `createEncodedImage`, 474 decoded fully, 726 rejected with
  `java.lang.IllegalArgumentException` (caught per-case).

## Interpretation

Across two sweeps (shallow truncation/mutation in session37; 1200 deterministic structured
mutations here) the native decoders **reject malformed input gracefully** — no memory bug
surfaced. This is consistent with validate-then-decode parsers, but is *not* evidence of
safety: the corpus only mutates container-level fields of a 1×1 image. A real bug hunt
needs **format-internal** construction — valid zlib/deflate streams with adversarial
Huffman/distance tables, GIF LZW code-size and palette-index edge cases, JPEG marker/EXIF
length chains, and multi-frame/animated paths — i.e. a format-aware generator, not byte
stomping.

## Status / options

- Track B is *enabled and instrumented* (unsigned codec reachability + replayable harness),
  but two sweeps found no crash. Deepening further is a per-format generator effort with
  uncertain payoff.
- The harness itself is a reusable, validated asset: any future crash on-device can be
  reduced to exact bytes offline via `codecfuzz_replay.py <idx> out.bin`.

## Artifacts

- `experiments/jvmprobe/CodecFuzz.java`, `CodecFuzz.rapc` (→ `build/CodecFuzz.cod`, 4292 B)
- `recon/codec-fuzz/codecfuzz_replay.py` (validated byte-exact vs Java, 1200 cases)
- `recon/device/eventlog11.txt`, `recon/device/screen6.bmp`, `screen6.png`
