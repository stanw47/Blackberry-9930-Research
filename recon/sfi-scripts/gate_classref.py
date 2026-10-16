import struct, capstone

f = r"C:\Users\Stanley Williamson\Desktop\Blackberry 9930 Research\rom\os9930\LoaderFiles\CDMA\rim0x05001204.sfi"
data = open(f, 'rb').read()
BASE = 0x40000000
md = capstone.Cs(capstone.CS_ARCH_ARM, capstone.CS_MODE_ARM)
md.detail = True


def cstr(va, n=64):
    try:
        return data[va - BASE:va - BASE + n].split(b'\x00')[0].decode('latin1')
    except Exception:
        return ""


def refs_to_va(va):
    pat = struct.pack('<I', va)
    out = []
    i = 0
    while True:
        j = data.find(pat, i)
        if j < 0:
            break
        out.append(BASE + j)
        i = j + 1
    return out


def dis_window(start, end, title):
    print(f"\n=== {title}  {start:08x}..{end:08x} ===")
    va = start
    while va < end:
        off = va - BASE
        ins = list(md.disasm(data[off:off + 4], va))
        if not ins:
            va += 4
            continue
        for i in ins:
            extra = ""
            if "[pc," in i.op_str:
                try:
                    imm = int(i.op_str.split('#')[1].split(']')[0].strip(), 16)
                    lit = va + 8 + imm
                    v = struct.unpack('<I', data[lit - BASE:lit - BASE + 4])[0]
                    s = ""
                    if 0x40000000 <= v < 0x40200000:
                        cs = cstr(v, 40)
                        if len(cs) > 2 and all(32 <= ord(c) < 127 for c in cs):
                            s = f' "{cs}"'
                    extra = f"   ; [{lit:08x}]={v:08x}{s}"
                except Exception:
                    pass
            print(f"  {i.address:08x}: {i.mnemonic:<8} {i.op_str}{extra}")
        va += 4


STRINGS = [
    b"module %d cannot reference %s",
    b"cannot reference %s",
    b"attempts to access a secure API",
    b"access a secure API",
    b"secure API",
    b"no sig from",
    b"RIM Runtime API",
    b"RIMAPPSA2",
]
for s in STRINGS:
    i = data.find(s)
    if i < 0:
        print(f"{s!r}: NOTFOUND")
        continue
    va = BASE + i
    r = refs_to_va(va)
    print(f"\n#### {s!r}  fileoff={i:#x} va={va:#010x}  refs={len(r)} {[hex(x) for x in r[:12]]}")
    for rv in r[:6]:
        dis_window(rv - 0x80, rv + 0x10, f"xref to {va:#x} pool")
