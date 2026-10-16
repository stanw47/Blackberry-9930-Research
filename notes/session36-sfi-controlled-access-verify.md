# Session 36 — Track A: the SFI VM controlled-access gate

Objective: locate, in the native VM inside the SFI, the "secure API" gate that the JVM
track proved exists, and judge whether it is reachable/patchable from software.

Image: `rom\os9930\LoaderFiles\CDMA\rim0x05001204.sfi` (78,314,612 B, HWID `05001204`),
ARMv7 (MSM8655). Mapping **VA = 0x40000000 + file_offset** holds for the low code/strings
region (verified against known strings). Strings are referenced **PC-relative**
(`add rX, pc, #imm`, pc = va+8) — *not* literal pools and *not* `movw/movt` — so xrefs are
found by scanning for `add/sub rX,pc,#imm` whose target equals the string VA.

## 1. The class-reference gate

`"module %d cannot reference %s"` @ `0x401a1e5c`, loaded by `add r0,pc,#0x40` @
**`0x401a1e14`**. The enclosing function **`0x401a1d08`** is the reference checker:

```
0x401a1d08  push {r4-r8,sb,sl,lr}; sub sp,#0x188        ; args: r0=module ctx, r1=ref-rec
0x401a1d34  r5=[r1+8]; r1=[r1+4]                        ; class ptr / class-id
0x401a1d40  if (r5==0) { return 0; }                    ; nothing to check
0x401a1d5c  sb=[r4+0xc]; sl=name(r5,sb)                 ; format class name into stack buf
0x401a1de4  bl 0x401adcc8                               ; <-- the real policy check
0x401a1dec  if (ret != 0) return 1                      ; allowed
0x401a1dfc  snprintf(namebuf,...)
0x401a1e14  r0 = "module %d cannot reference %s"
0x401a1e18  bl 0x401a5b4c                               ; printf/log
0x401a1e24  return 0                                    ; denied
```
Thin callers: `0x401a1e78` (single ref) and `0x401a1ed8` (loops a ref list, calling
`0x40191150`/`0x40192558` then `0x401a1d08` until a failure). This is what the JVM's
module add/link consults for **every** cross-module class reference — hence the observed
**module-wide, eager** `VerifyError` (JvmProbe4: the ref did not even have to be executed).

## 2. The policy check = `Ce_CodeSigning_verify`

Function **`0x401adcc8`** (this is the real body of "Ce_CodeSigning_verify"):

```
0x401adcc8  prologue; fp = arg1 (module ctx); sb = keyid (arg2)
...         a long switch on `sb` (keyid) selecting a permission mask:
              keyid 0x33        -> mask 0x800
              keyid 0x414252    -> mask 0x8000      ("RBA")
              keyid 0x424252    -> mask 0x8
              keyid 0x00494449  -> mask 0x4000
              keyid 0x42444b57  -> mask 0x80000
              ...               -> 4, 0x10, 0x40, 0x100, 0x200, 0x400, 0x1000,
                                   0x10000, 0x20000, 0x40000
0x401adf74  r7 = *(0x4730466c)                          ; ctx = 0x4730466c (see 0x401a9bfc)
0x401adf7c  r8 = 0x40194838(fp)                         ; module index
0x401adf90  if (r6 != [sp+0x180] || r5 != sl)           ; keyid/name mismatch
0x401adfac      log "%s Ce_CodeSigning_verify failed (keyid 0x%x mismatch...)"  @0x401ae214
0x401adfb8  if (r8 != 0):
0x401adfc0      if (*(ctx+0x108))[r8] & mask != 0 -> ALLOW        (0x401ae1b0)
0x401adfd0      if (*(ctx+0x10c))[r8] & mask != 0 -> ALLOW        (0x401ae208)
0x401adfe0  else fall through to the extra checks / DENY
```
So controlled access is implemented as **two per-module `u32` permission bitmaps** at
`[ctx+0x108]` and `[ctx+0x10c]`, indexed by **module index**; each keyid maps to one bit
(mask). The bitmaps are populated from module signatures at load; an unsigned module has
no bits set, so every gated reference fails.

Direct evidence the JVM consumes this: the sibling string
`"Module '%s' attempts to access a secure API."` @ `0x401e7cac` and
`"'%s' may not call a native method"` @ `0x401e7c3c` are the user-visible messages emitted
once the gate returns "denied".

## 3. Assessment (does this give a software bypass?)

No. The decision is a pure in-memory `tst <bitmap>[module], <mask>` built from the
module's signatures — there is no "insecure mode" flag, no debug switch, and the value is
not attacker-writable from unsigned Java (it is produced by the loader from the signature
check). Neutralising it would require **patching the SFI** (`0x401adcc8`, or the
`bne 0x401adfb8/0x401ae1b0` targets) and then **re-flashing that SFI**, which the boot
chain re-verifies against the RIM root (`Ce_CodeSigning_verify` is itself the verifier for
module signatures). So the gate is a firm software wall, consistent with the JVM-track
conclusion.

## 4. Tie-in to the JVM access-control map (session 35)

- Class `secureIndex != 255` ⇒ the loader walks refs through `0x401a1ed8`/`0x401a1d08`
  → `Ce_CodeSigning_verify(0x401adcc8)` → module has no bit → deny → module-wide
  `VerifyError`. (Not per-member: the COD has no per-member field.)
- `CodeSigningKey.get` is the one *runtime* denial because it is a `secureIndex==255`
  class method whose native implementation itself calls the same
  `Ce_CodeSigning_verify` with a key the unsigned module lacks — hence the uncatchable
  `IllegalArgumentException`. `EventLogger`/`ControlledAccess` methods do not make that
  call, so they work (register=true; verifySignatures returns false).

## 5. Addresses at a glance

| VA | what |
|---|---|
| `0x401a1d08` | class-reference gate (prints "module %d cannot reference %s") |
| `0x401a1e78`, `0x401a1ed8` | callers (single / list) |
| `0x401a1e5c` | "module %d cannot reference %s" |
| `0x401a1e14` | `add r0,pc,#0x40` load of that string |
| `0x401adcc8` | **Ce_CodeSigning_verify** (keyid→mask switch + bitmap test) |
| `0x401ae214` | "…Ce_CodeSigning_verify failed (keyid 0x%x mismatch…)" |
| `0x4730466c` | ctx struct (`*ctx` = base); +0x108/+0x10c = per-module permission bitmaps |
| `0x401a9bfc` | ctx getter (returns `0x4730466c`) |
| `0x401e7cac` | "Module '%s' attempts to access a secure API." |
| `0x401e7c3c` | "'%s' may not call a native method" |
| `0x401a5b4c` | printf/log used by the gate |

## 6. Artifacts

- `recon/sfi-scripts/gate_dis.py` — annotated ARM disassembler (resolves `[pc,` literals
  and `add/sub pc` string refs) — `py -3.11 gate_dis.py <start> <end>`.
- `recon/sfi-scripts/gate_pcrel.py` — find PC-relative xrefs to a string.
- `recon/sfi-scripts/gate_classref.py`, `gate_movw.py`, `gate_more.py`, `gate_tail.py` —
  string/xref/table scans used above.
