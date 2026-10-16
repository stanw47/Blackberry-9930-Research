import struct, capstone

f = r"C:\Users\Stanley Williamson\Desktop\Blackberry 9930 Research\rom\os9930\LoaderFiles\CDMA\rim0x05001204.sfi"
data = open(f, 'rb').read()
BASE = 0x40000000
md = capstone.Cs(capstone.CS_ARCH_ARM, capstone.CS_MODE_ARM)


def cstr(va, n=48):
    try:
        s = data[va - BASE:va - BASE + n].split(b'\x00')[0]
        if 2 <= len(s) and all(32 <= c < 127 for c in s):
            return s.decode('latin1')
    except Exception:
        pass
    return None


names = [0x40535f45, 0x40535cc5, 0x40535745, 0x40535b45, 0x40535d45,
         0x405357c5, 0x40535bc5, 0x405358c5, 0x40535a45, 0x40535645]
print("--- candidate signer-name pointers ---")
for a in names:
    print(f"  {a:#010x} -> {cstr(a)!r}")

print("\n--- raw strings near 0x40535600..0x40536000 ---")
import re
seg = data[0x535600:0x536000]
for m in re.finditer(rb'[ -~]{3,}', seg):
    print(f"  {BASE+0x535600+m.start():#010x} {m.group().decode('latin1')!r}")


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


dis(0x401ade30, 0x401ae050)
dis(0x401adf74, 0x401ae050)
