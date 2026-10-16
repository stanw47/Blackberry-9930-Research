# Session 35 — COD class-def format RE + controlled-access map

Goal (user-requested, from session34): dig into the COD class/routine/field records to
find the **per-member** secure flags — i.e. extend `coddec --secure` beyond the
class-level `secureIndex` to enumerate exactly which methods/fields are protected and by
which signer.

Result: **there is no per-member security field in the COD format.** Access control is
per-**class** via `secureIndex` (a `u16` at class-def `+0x0E`), plus module-level signer
requirements. This corrects the session34 hypothesis that the runtime gate is
member-level. Method below, then a full class-def layout, then a corrected model.

## Method

1. Read the RIM compiler sources that coddec ships (decompiled) under
   `tools/coddec/src/net/rim/tools/compiler/codfile/*` and `.../types/*` — these are the
   actual rapc serialisers/deserialisers.
2. Hex-diff the raw class-def records of a **secure** class vs a **non-secure** class in
   `net_rim_cldc.cod` (each module of the multi-module COD is a separate JAR entry
   `net_rim_cldc-N.cod`; per-entry `dataSegmentOffset = 44 + codeSize`).
3. Re-ran `coddec --secure` with per-class data-section offsets added.

## COD file (single-module entry) header

```
+0x00 i32 flashId            = 0xFFFFC0DE  (bytes DE C0 FF FF)
+0x04 i32 section_number     = 0
+0x08 i32 vtable_pointer     = 0
+0x0C i32 timeStamp
+0x10 i32 userVersion
+0x14 i32 fieldref_pointer
+0x18 i16 maxTypeListSize
+0x1A i16 reserved           = -1
+0x1C i32 data_section       = -1
+0x20 i32 module_info        = -1
+0x24 u16 version            (>=74)
+0x26 u16 codeSize
+0x28 u16 dataSize
+0x2A u16 flags              (IsLibrary 1, IsMidlet 2, IsParseable 4, IsBrittle 0x10, IsPlatform 0x20)
+0x2C ...  code section (codeSize bytes)
          data section (dataSize bytes) at 0x2C + codeSize
```
The 12-byte prologue `DE C0 FF FF 00 00 00 00 00 00 00 00` is `flashId + section + vtable`.

## Class-def record (data section, little-endian, `off` = data-section-relative)

Confirmed by `ClassDefLocal.readClass()` (authoritative) and by byte-diff:

```
off     size  field                    notes
+0x00   u16   packageName id           identifier (obfuscated string) offset
+0x02   u16   className id
+0x04   u8    superClass byte0         findClassDef(b0,b1)
+0x05   u8    superClass byte1
+0x06   u16   staticStart
+0x08   u16   <clinit> routine off     (0 = none)
+0x0A   u16   <init>  routine off       (0 = none)
+0x0C   u16   createSize
+0x0E   u16   secureIndex   <-- THE security field (0..255; 255 = unrestricted)
+0x10   u16   index
+0x12   u16   codestart
+0x14   u16   codeend
+0x16   u16   attributes
+0x18   u16   offsetVirtualRoutines        (relative to class-def offset)
+0x1A   u16   offsetNonVirtualRoutines
+0x1C   u16   offsetStaticRoutines
+0x1E   u16   offsetFieldsDefinitions
+0x20   u16   offsetStaticFieldsDefinitions
+0x22   u16   offsetInterfaces
+0x24   u16   offsetFieldDefinitionAttributes
+0x26   u16   offsetStaticFieldDefAttributes
```
`ClassDefLocal.read()` skips exactly `+0x04..+0x0D` (10 bytes: super, staticStart,
clinit, init, createSize) and then reads `secureIndex` — consistent with the layout above.

**Attributes word** (`classattributes.java`) carries only visibility/inner/persistence
bits — **no security bit**:
`0x200` IsInner, `0x100` IsUnGroupable, `0x80` IsPersistable, `0x40` HasVerifyError,
`0x20` IsInterface, `0x10` IsAbstract, `1` IsPublic, `2` IsPrivate, `4` IsProtected,
`8` IsFinal.

### Byte-diff evidence (net_rim_cldc)

```
CodeModuleManager  (+0x0E) = 04 00   secureIndex = 4      attrs=0x0209 (Inner|Final|Public)
EventLogger        (+0x0E) = ff 00   secureIndex = 255    attrs=0x0209
ApplicationManager (+0x0E) = 04 00   secureIndex = 4      attrs=0x0209
ControlledAccess   (+0x0E) = ff 00   secureIndex = 255    attrs=0x0089 (Persistable|Final|Public)
CodeSigningKey     (+0x0E) = ff 00   secureIndex = 255    attrs=0x0089
```
Only `secureIndex` differs in a security-relevant way; the attributes words carry no
security meaning.

## Routine record (`RoutineLocal.read()`)

Fields: `name id`, `protoTypeList`, `typeList`, bytecode size, `attributes`, maxStack /
maxLocals / numStack, code bytes, and (only if `attributes & 0x40`) exception handlers.
The `attributes` word is `u8` in the short form or `u16` in the long form and carries
only: `0x10` static, `0x20` abstract, `0x40` IsExceptional, `0x80` IsInit, `0x100`
IsClinit, `1/2/4/8` public/private/protected/final. **No secure/controlled bit.** Field
records are likewise plain (name/proto/offset + Java modifiers). ⇒ **no per-member secure
storage exists.**

## How the signer requirement is actually built (compiler RE)

- Each class with `secureIndex != 255` is reported to its module:
  `ClassType._aCompilervV()` → `Module._aCompilerV(compiler, class, secureIndex)`
  (`types/TypeModule.java:163`), which does
  `s = z_spVector.elementAt(secureIndex)` then warns
  `"Reference to class: X requires signing with key: <name>"`.
- `z_spVector` (index → `"hexkeyid=keyname"`) is loaded **from the API library's `.csl`
  file** (`Compiler._ifStringIV`, order of lines = the index). `z_stVector` accumulates
  the set of required keys.
- `Compiler._ifvV()` then writes two host-side text lists:
  - `<codename>.csl` = required signature keys,
  - `<codename>.cso` = key list, **always** appending
    `52525400=RIM Runtime API` and `52424200=RIM Blackberry Apps API`, and
    `33000000=RIMAPPSA2` if any native methods are invoked.
  `SignatureTool` consumes these and appends the signature trailers to the COD.
- `_forIZ()` compares against the `warnkey` compiler property (just controls a warning).
- `FileHelper.ext_csl = ".csl"`, `ext_cso = ".cso"`.

### Embedded key-list blob found in signed app CODs

Not present in `net_rim_cldc.cod` (the API library) but present verbatim in several app
CODs (e.g. `net_rim_bb_appworld_lib.cod` @ `0xbd247`):
```
33000000=RIMAPPSA2\r\n
52435200=RIM Crypto API - RIM\r\n
52525400=RIM Runtime API\r\n
52424200=RIM Blackberry Apps API\r\n
```
i.e. key ids (ASCII-LE): `RIMAPPSA2 0x33000000`, `RCR 0x52435200`, `RRT 0x52525400`,
`RBB 0x52424200`. The `.csl`/`.cso` text files are not shipped with the JDE, so the exact
canonical `secureIndex`→key order cannot be read directly; the legend below is inferred
from class categories.

## secureIndex distribution (net_rim_cldc, 14,586 entries)

```
index   0: 2947   base public APIs (location, math, lcdui, …)      -> RIM Runtime API (RRT)
index   1:   17   HomeScreen, SMS, SpellCheckEngine, KeyHandlerRegistry -> BlackBerry Apps API (RBB)
index   2:   21   crypto kernel/natives, RIMSignature, FIPS self-test  -> RIM Crypto API (RCR)
index   3:   44   digests/HMAC/tokens, user-authenticator, SocketConnectionEnhanced -> RCR
index   4:  100   File I/O, Bluetooth, GPS, PersistentStore, notifications, sync,
                  ApplicationManager/CodeModuleManager, EventInjector  -> device/system key
index 255:  705   unrestricted (no signer)
```
**Which indices are exported.** Cross-referencing the public `net_rim_api.jar` against the
map: index 0 and index 2 are **internal-only** (0 of 2947 / 0 of 21 classes are in the
public jar) — third-party apps cannot reference them. The public API exports only
indices **255** (unrestricted), **1**, **3**, **4**.
`EventLogger`, `Arrays`, `Fixed32`, `StringUtilities` = 255;
`ControlledAccess`/`CodeSigningKey` = 255.

**Key ids** (ASCII-LE, recovered from rapc output + embedded COD blobs):
`52525400`=RIM Runtime API (RRT), `52424200`=RIM Blackberry Apps API (RBB),
`52435200`=RIM Crypto API - RIM (RCR), `52434900`=RIM Crypto API - Internal (RCI),
`33000000`=RIMAPPSA2.

**`.csl`/`.cso` (rapc output, found in `experiments/jvmprobe/build/`):**
- `.cso` is a **constant template** emitted for every module:
  `33000000=RIMAPPSA2 / 52424200=RIM Blackberry Apps API / 52434900=RIM Crypto API - Internal / 52435200=RIM Crypto API - RIM`.
- `.csl` is the per-module **required-signature set**. `JvmProbe.csl` (the module that
  referenced `CodeModuleManager`, index 4) = `52525400=RIM Runtime API`; `JvmProbe2.csl`
  (only 255-classes) is absent. ⇒ referencing a secureIndex class pulls its key into
  `.csl`; **index 4 requires RRT**. (RRT is *not* in the `.cso` template — it is
  requirement-driven.)

## Corrected model of the wall (replaces session34 §"member-level")

1. **Module signature (CMM)** — RIM `0x33`, RRT `0x545252`, RBB `0x424252`, RCR/RCI …,
   checked when a module is added/linked; unsigned ⇒ `CMM: <id> no sig from 0x…`.
   This fires for **every** unsigned module including all-255 probes (JvmProbe2/3/4),
   i.e. it is a module-trust/autostart gate, **not** an index-derived check.
2. **Class-level API access control (link-time, MODULE-WIDE/EAGER)** — if *any* class in
   the module references a class with `secureIndex != 255`, the link fails:
   `module <id> cannot reference <class>` → `Module '<X>' attempts to access a secure API.`
   → `Linker error: 'VerifyError' for <X>`. The reference does **not** have to be in the
   entry class or ever execute (proved by JvmProbe4 below). This is the only *encoding*
   of controlled access in the COD.
3. **Run-time secure-method gate — hardcoded in the VM, NOT in the COD, and *narrow*.**
   A 255-only module links and runs, and **most** 255-class APIs actually work. The only
   hard denial found is a single method, `CodeSigningKey.get`. Proved by JvmProbe5 +
   JvmProbe6 (per-method isolation; results read from the uncaught-exception message):
   - `System.currentTimeMillis()` (native) → **OK**
   - `Integer.toHexString()` → **OK**
   - `EventLogger.register(...)` → **returns `true`**, and the app **really registers**
     (`getRegisteredAppName(GUID)` = `jvmprobe6`). `EventLogger` is **not** gated.
   - `ControlledAccess.verifySignatures(true, RRT)` → **returns `false`** (no exception):
     i.e. it is a *query* an unsigned module may call; it just reports "not signed".
   - **`CodeSigningKey.get(RRT, 0)` → `IllegalArgumentException` ("No detail message"),
     NOT catchable.** ← the one runtime wall.
   So the COD has no per-member field AND the VM policy is method-keyed: the byte at
   class-def `+0x0E` gates whole *classes* (link time), while an in-VM hardcode denies
   the key-disclosure method `CodeSigningKey.get` at run time. Everything else on an
   already-loadable class is callable.

## Device-run results (live 9930, Wed Sep 30 2026; eventlog6/7)

Loaded with `JavaLoader -u load` (reports "Done" even on failure):

- **JvmProbe v1** (entry class references `CodeModuleManager`, index 4):
  `CMM: add` → `no sig from 0x33` → `VM:LINK` → `no sig from 0x545252` →
  `module <id> cannot reference net.rim.device.api.system.CodeModuleManager` →
  `Module 'JvmProbe' attempts to access a secure API.` →
  `Linker error: 'VerifyError' for JvmProbe`.
- **JvmProbe4** (entry class clean; the index-4 ref lives only in helper `SecureTouch`,
  reached solely from a menu item that is never invoked): **identical** outcome —
  `VM:LINK JvmProbe4` → `no sig from 0x545252` →
  `Module 'JvmProbe4' attempts to access a secure API.` →
  `Linker error: 'VerifyError' for JvmProbe4`. ⇒ the check is **module-wide and eager**
  (not lazy per class, not member-level). `build/JvmProbe4.csl = 52525400=RIM Runtime API`
  ⇒ index 4 ⇒ RRT.
- **JvmProbe2** (all 255 classes) links clean — logs only `CMM … no sig from 0x424252`
  (RBB, module-trust) with **no** `VerifyError`/`attempts to access`.
- **JvmProbe3** (all 255 classes: `EventLogger`, `CodeSigningKey`, `ControlledAccess`) —
  links clean (no `VerifyError`), then **launches** and dies ~4 s in (after the S1/S2
  `Thread.sleep`s) with an uncaught:
  ```
  IllegalArgumentException  /  No detail message
    JvmProbe3.steps        0x211
    JvmProbe3$1.run        0x3DB
    net_rim_cldc-2 Thread.run 0xA9AD
  ```
  The fault is **not caught by the per-step `try/catch(Throwable)`** inside `steps()` and
  propagates all the way to `Thread.run` → the app is torn down (screen returns to Home).
  New signer tag observed: `0x414252` (`no sig from 0x414252` on JvmProbe3 add).

⇒ There is **no per-member secure flag**; the only COD encoding is class `secureIndex`.
The two-observable model is: (A) class-index reference ⇒ **eager link VerifyError**;
(B) specific secure-API invocation from an unsigned module ⇒ **uncatchable runtime IAE**.

### Why "catch(Throwable)" did not catch it

JvmProbe5 moved each call into its own **named method** (`n1..n6`) with the
`try/catch(Throwable)` in the caller `steps()`. The unaught-exception log then reads:

```
IllegalArgumentException / No detail message
  JvmProbe5.n5          0x14D
  JvmProbe5.steps       0x30A     <- the try/catch owner
  JvmProbe5$1.run       0x4A1
  net_rim_cldc-2 Thread.run 0xA9AD
```

So `n5` = `CodeSigningKey.get(...)` is a **real stack frame** (not inlined), and the
exception still passed **through** the `steps` frame that owns the handler without being
caught. A normal in-range Java throw would have been caught; this is a VM-level denial
that unwinds past Java exception tables. (Loading all 255 classes also produced no
`VerifyError`, so it is not the link-time path.)

## Artifacts

- `recon/device/cldc_secure.txt` — 14,586 lines `module|class|secure=N|off=hex`
  (now with data-section-relative class-def offsets).
- `recon/device/cldc_secure_summary.txt` — distribution + full class lists for every
  non-bulk index (1/2/3/4).
- `tools/coddec/.../coddec.java` — `dumpSecure()` now also emits `off=`.

## Native-method gate (new finding)

The COD data section has a dedicated **native routine table**
(`DataSection._nativeRoutines`, `"native routine table"`: a list of `u16` routine
offsets, read at `DataSection.java:745-762`). The compiler warns
`"Invocation of native methods requires signing with key: RIMAPPSA2"`
(`Compiler.java:2569`) and adds `33000000=RIMAPPSA2` to the module's key lists.
This is a **separate gate** from the class `secureIndex`:

- **Link-time, class-level**: any reference to a class with `secureIndex != 255`
  (`VerifyError`; JvmProbe → `CodeModuleManager`).
- **Run-time, secure-method** *(corrected by JvmProbe5 — it is NOT "all natives")*:
  a few specific methods of otherwise-255 classes are denied at call time, uncatchably
  (`CodeSigningKey.get`). Ordinary natives (`System.currentTimeMillis`) work fine, and
  `EventLogger` does not fault but silently no-ops. So the gated set is a **method-level
  hardcoded VM policy**, not "native ⇒ denied". Every module (even an empty probe) still
  gets `RIMAPPSA2` in its `.cso`, but that only matters for the class-level/module gate.

## JvmProbe3 (built)

`experiments/jvmprobe/JvmProbe3.java` (+ `.rapc`) — references **only** 255-classes so
the module links, then runs step-by-step from a worker thread and renders each outcome
**on screen** (read back with `JavaLoader -u screenshot`), since `EventLogger` is
unavailable to unsigned code. Steps: S1 pure Java, S2 `Integer.toHexString`, S3
`EventLogger.register` (return value), S4 `EventLogger.logEvent`, S5
`CodeSigningKey.get`, S6 `ControlledAccess.verifySignatures`. Each is wrapped in
`try/catch(Throwable)` and reports the exception class+message; the ">> Sn" line is
written *before* the call so a hard fault still shows how far it got.

Built clean: `experiments/jvmprobe/build/JvmProbe3.cod` (3588 B), no `.csl`, same
`.cso` as JvmProbe2. Install/launch:
`tools\jde71\JavaLoader.exe -u load experiments\jvmprobe\build\JvmProbe3.cod`
then launch from the UI and `tools\jde71\JavaLoader.exe -u screenshot screen.bmp`.

## JvmProbe4 (built)

`experiments/jvmprobe/JvmProbe4.java` + `SecureTouch.java` (+ `.rapc`) — isolates the
**link-time class-level** failure. The entry class contains **no** secureIndex!=255
reference; the only one lives in separate helper `SecureTouch` (calls `CodeModuleManager`,
index 4) and is reached solely from a "Touch secure class" menu item.

- module loads/renders ⇒ verification is **lazy** (per class, on first use).
- module fails to load ⇒ verification is **eager** (whole module at add time).
Either way the outcome is on screen. Built clean:
`experiments/jvmprobe/build/JvmProbe4.cod` (2700 B).
`build/JvmProbe4.csl` = `52525400=RIM Runtime API` — **reproducibly confirms
index 4 ⇒ RRT** (referencing `CodeModuleManager` pulls RRT into the module's `.csl`).

## JvmProbe5 (built + RUN — per-method isolation of the run-time gate)

`experiments/jvmprobe/JvmProbe5.java` (+ `.rapc`) — all 255 classes. Each risky call is a
**separate named method** (`n1` `System.currentTimeMillis` native baseline, `n2`
`Integer.toHexString`, `n3` `EventLogger.register`, `n4` `EventLogger.logEvent`, `n5`
`CodeSigningKey.get`, `n6` `ControlledAccess.verifySignatures`); the `try/catch(Throwable)`
stays in the caller `steps()`. Built clean: `build/JvmProbe5.cod` (3952 B), no `.csl`.

**Result (eventlog8, launch 16:22:07, fault 16:22:13):** `VM:LINK JvmProbe5` +
`no sig from 0x545252` (RRT), **no `VerifyError`** ⇒ links. Then it runs and dies in
**`n5` = `CodeSigningKey.get`** (uncatchable IAE, see stack above). Therefore `n1`–`n4`
executed without faulting: a native (`currentTimeMillis`) works, and `EventLogger`
does not fault. `n6` (`ControlledAccess`) was never reached in this run (see JvmProbe6).

## JvmProbe6 (built + RUN — closes the map)

`experiments/jvmprobe/JvmProbe6.java` (+ `.rapc`) — safe steps first, risky last; the
accumulated result string is published by **deliberately throwing an uncaught
`RuntimeException("RESULT " + …)`** (an unsigned module's only reliable read-back
channel). Built clean `build/JvmProbe6.cod` (3588 B).

**Result (eventlog9; launch 16:38:54, dump 16:38:59):**
```
RuntimeException: RESULT m1 EventLogger.register => reg=true
                  | m2 getRegistered* => rname=jvmprobe6,rvt=0
                  | m3 ControlledAccess.verifySignatures => caRRT=false |
```
⇒ `EventLogger.register` returns **true** and registration is real; `ControlledAccess`
is callable and simply reports `false`; the app reached the dump, so neither is gated.
Combined with JvmProbe5: **`CodeSigningKey.get` is the sole method-level runtime denial
observed.**

## Next

- **Track A tie-in:** the "which methods are gated" decision is **in the VM/native**
  (no COD byte encodes it). Locate the gate in the SFI VM image — the same code that
  emits `module %d cannot reference %s` (`0x401a1e5c`) and the secure-policy-bit writer
  (`0x40193070` + `0x4731xxxx` globals) — and find which native method-entry paths call it.
- Rebuild recipe that works (PowerShell, JDK6):
  `$env:JAVA_HOME="$PWD\tools\zulu6\zulu6.22.0.3-jdk6.0.119-win_x64"; $env:Path="$JAVA_HOME\bin;$Path";`
  `tools\jde71_full\rapc.exe -cr -codename="$PWD\experiments\jvmprobe\build\<Name>" "$PWD\experiments\jvmprobe\<Name>.rapc" "-import=$PWD\tools\jde71_full\net_rim_api.jar" -quiet -nodebug "$PWD\experiments\jvmprobe\<Name>.java"`
  (the `-import` value **must be an absolute path**, else rapc reports
  `Import file not found: …\net_rim_api`).
- (Optional) Recover the exact `secureIndex`→key order: locate `net_rim_api.csl`
  (not shipped in our JDE trees) — the `.csl`/`.cso` mapping experiment here was
  inconclusive because a bare reference did not register a requirement.

## Artifacts (this session)

- `recon/device/eventlog6.txt` (3641 lines), `recon/device/eventlog7.txt` — raw device
  event logs covering the JvmProbe/JvmProbe2/JvmProbe3/JvmProbe4 load + run tests.
- `recon/device/screen3.bmp` / `screen3.png` — Home screen after JvmProbe3's crash
  (640x480, captured via `JavaLoader -u screenshot`). `screen4.bmp` / `screen4.png` —
  same for JvmProbe5 after its `CodeSigningKey.get` fault.
- `recon/device/eventlog8.txt` — JvmProbe5 load+run log (names the faulting method `n5`).
- `recon/device/eventlog9.txt` — JvmProbe6 log; carries the `RESULT …` string.
- `experiments/jvmprobe/JvmProbe5.java` + `.rapc` (+ `build/JvmProbe5.cod` 3952 B).
- `experiments/jvmprobe/JvmProbe6.java` + `.rapc` (+ `build/JvmProbe6.cod` 3588 B).
