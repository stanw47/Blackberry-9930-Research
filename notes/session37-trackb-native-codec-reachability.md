# Session 37 — Track B step 1: unsigned access to the native image codecs

Goal (Track B): find a memory-corruption bug in the platform's native image decoders
that an **unsigned** module can reach, for native code execution in a RIM-signed
process — i.e. break the signing wall without forging keys.

This session answers the gating question: *can an unsigned module actually drive the
native codecs with attacker-chosen bytes?* **Yes.**

## Method

`experiments/jvmprobe/CodecProbe.java` (unsigned, built with `tools\jde71_full\rapc.exe`,
JDK6, installed over `tools\jde71\JavaLoader.exe -u load`). It references only
`secureIndex==255` classes, so it links and runs (see session31/33/34/35 model):

- `EncodedImage.createEncodedImage(byte[],int,int)` — **native**; sniffs the container
  (`getImageType`) and populates the codec-specific structs.
- `EncodedImage.getBitmap()` / `getImageType()` / `getWidth()`/`getHeight()` — **native**
  pixel decode (fastjpeg / libpng / GIF-LZW / TIFF per session19/20).
- `PNGEncodedImage.encode(Bitmap)` / `JPEGEncodedImage.encode(Bitmap,int)` — used to
  generate *valid* reference buffers at runtime (`getData()`), then mutate them.

Phases run in a worker thread with a live on-screen counter (`#case ... ok= v= ex=`),
so a native crash freezes the last case label; if the whole sweep survives, an uncaught
`RuntimeException("RESULT ...")` carries the summary into the device event log (the only
output channel an unsigned module has — `EventLogger` is a silent no-op).

- A  valid PNG (hard-coded 67 B) / GIF (35 B) / JPEG (runtime encode) → decode
- B  PNG truncation sweep (len = 1..N)
- C  GIF truncation sweep
- D  PNG single-byte mutation over the first 40 bytes (xor 0x80)
- E  PNG IHDR dimension bombs (0, 0x7fffffff, 0xffff, 0x10000, mixed)

## Result (device, PIN 0x3321fc37, OS 7.1.0.1066)

Uncaught message (session36 channel), event log `recon/device/eventlog10.txt`:

```
RESULT cases=152 ok=15 valid=28 ex=137 ::
  A.png  ok t=2 1x1 | A.gif ok t=1 1x1 | A.png.enc=ok n=69 | A.png.rt ok t=2 1x1
  A.jpg.enc=ok n=942 | A.jpg ok t=3 1x1 | PNG-trunc@1 EX java.lang.IllegalArgumentException ...
```

- **Reachability proven:** an unsigned module decoded PNG (type 2), GIF (type 1) and JPEG
  (type 3) to real 1x1 `Bitmap`s, and round-tripped a runtime-encoded PNG. The sniff +
  decode natives all execute for an unsigned module.
- **No crash / no VM fault:** the sweep completed all 152 cases; the event log shows no
  `severity:0` VM fault, no `VerifyError`, no reset — only ordinary `VBW:` system lines.
  Screen `recon/device/screen5.png` shows `##### DONE cases=152 ok=15 valid=28 ex=137`.
- **Graceful failure:** 137 malformed inputs (truncations, byte flips, dimension bombs)
  were rejected with `java.lang.IllegalArgumentException` (caught per-case). 28 inputs
  were accepted by `createEncodedImage` and 15 decoded fully — single-byte mutations in
  non-critical regions (CRC/IEND/trailer) still decode, as expected.

## Interpretation

The gating enabler for Track B is confirmed: the native decoders are a real,
attacker-controlled parser surface reachable from unsigned code. On this shallow corpus
the decoders are *robust* (validate-then-decode, no memory bug). That is the expected
outcome for truncation + top-bit flips; a genuine bug hunt needs deep, structure-aware
mutation (PNG zlib/Huffman, GIF LZW code sizes + palette overrun, JPEG marker/EXIF
lengths, TIFF IFD counts), not length truncation.

## Next (Track B step 2)

A structure-aware fuzzer with **deterministic, replayable** inputs:
- LCG-seeded corpus generator emitting near-valid images with targeted field mutations;
  the on-screen case number + fixed seed lets the exact crashing input be reconstructed
  offline (no network telemetry needed).
- Batched runs (a few thousand cases) with periodic screenshots; a freeze is diagnosed by
  replaying the PRNG sequence in Python to recover the bytes at the frozen index.
- Prioritise GIF (LZW code-size / palette overrun) and JPEG (marker/EXIF length) where
  historical BBOS-era decoder bugs are most likely.

## Artifacts

- `experiments/jvmprobe/CodecProbe.java`, `CodecProbe.rapc` (build → `build/CodecProbe.cod`, 5408 B)
- `recon/device/eventlog10.txt` (run log incl. the `RESULT` line)
- `recon/device/screen5.bmp`, `screen5.png` (DONE screen)
- Device inventories: `CodecProbe 1.0.0 5408` present alongside `JvmProbe`..`JvmProbe6`.
