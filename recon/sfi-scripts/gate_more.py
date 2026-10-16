import struct, re, capstone

f = r"C:\Users\Stanley Williamson\Desktop\Blackberry 9930 Research\rom\os9930\LoaderFiles\CDMA\rim0x05001204.sfi"
data = open(f, 'rb').read()
BASE = 0x40000000
N = len(data)
md = capstone.Cs(capstone.CS_ARCH_ARM, capstone.CS_MODE_ARM)


def cstr(va, n=64):
    try:
        s = data[va - BASE:va - BASE + n].split(b'\x00')[0]
        if 2 <= len(s) and all(32 <= c < 127 for c in s):
            return s.decode('latin1')
    except Exception:
        pass
    return None


print("--- strings around 'attempts to access a secure API' ---")
lo, hi = 0x1e7c00, 0x1e7d40
for m in re.finditer(rb'[ -~]{6,}', data[lo:hi]):
    va = BASE + lo + m.start()
    print(f"  {va:#010x} {m.group().decode('latin1')!r}")


def find_pcrel(t):
    hits = []
    for off in range(0, N - 4, 4):
        w = struct.unpack('<I', data[off:off + 4])[0]
        op = w & 0xFFFFF000
        imm = w & 0xFFF
        rd = (w >> 12) & 0xF
        if op == 0xE28F0000 and BASE + off + 8 + imm == t:
            hits.append((BASE + off, 'add', rd))
        elif op == 0xE24F0000 and BASE + off + 8 - imm == t:
            hits.append((BASE + off, 'sub', rd))
    return hits


def find_bl(t):
    hits = []
    for off in range(0, N - 4, 4):
        w = struct.unpack('<I', data[off:off + 4])[0]
        if (w >> 24) in (0xEA, 0xEB):  # B / BL
            imm24 = w & 0xFFFFFF
            if imm24 & 0x800000:
                imm24 -= 0x1000000
            if BASE + off + 8 + imm24 * 4 == t:
                hits.append((BASE + off, 'BL' if (w >> 24) == 0xEB else 'B'))
    return hits


def annot(va, i):
    op = i.op_str
    if "[pc," in op:
        try:
            imm = int(op.split('#')[1].split(']')[0].strip(), 16)
            lit = va + 8 + imm
            v = struct.unpack('<I', data[lit - BASE:lit - BASE + 4])[0]
            s = cstr(v, 40)
            return f"  ; [{lit:08x}]={v:08x}" + (f' "{s}"' if s else "")
        except Exception:
            pass
    if i.mnemonic in ("add", "sub") and "pc" in op:
        try:
            imm = int(op.split('#')[1].split('}')[0].strip(), 16)
            t = va + 8 + imm if i.mnemonic == "add" else va + 8 - imm
            s = cstr(t, 48)
            return f'  ; str@{t:08x}="{s}"' if s else f"  ; ->{t:08x}"
        except Exception:
            pass
    return ""


def dis(a, b):
    print(f"\n=== {a:08x}..{b:08x} ===")
    va = a
    while va < b:
        ins = list(md.disasm(data[va - BASE:va - BASE + 4], va))
        if not ins:
            va += 4
            continue
        for i in ins:
            print(f"  {i.address:08x}: {i.mnemonic:<8} {i.op_str}{annot(va, i)}")
        va += 4


# refs to the secure-API message (search several starts)
print("\n--- pcrel refs into 0x401e7c00..0x401e7d40 ---")
for m in re.finditer(rb'[ -~]{6,}', data[lo:hi]):
    t = BASE + lo + m.start()
    r = find_pcrel(t)
    if r:
        print(f"  {t:#010x} {m.group().decode('latin1')!r}: {[(hex(a),k) for a,k,_ in r]}")

print("\n--- callers (BL/B) of gate fn 0x401a1d08 ---")
print("  ", [(hex(a), k) for a, k in find_bl(0x401a1d08)])
print("--- callers of check fn 0x401adcc8 ---")
print("  ", [(hex(a), k) for a, k in find_bl(0x401adcc8)])

dis(0x401adcc8, 0x401ade20)
