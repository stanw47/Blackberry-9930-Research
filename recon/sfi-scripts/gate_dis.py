import struct, capstone, sys

f = r"C:\Users\Stanley Williamson\Desktop\Blackberry 9930 Research\rom\os9930\LoaderFiles\CDMA\rim0x05001204.sfi"
data = open(f, 'rb').read()
BASE = 0x40000000
N = len(data)
md = capstone.Cs(capstone.CS_ARCH_ARM, capstone.CS_MODE_ARM)


def rd(va):
    return struct.unpack('<I', data[va - BASE:va - BASE + 4])[0]


def cstr(va, n=64):
    try:
        s = data[va - BASE:va - BASE + n].split(b'\x00')[0]
        if 2 <= len(s) and all(32 <= c < 127 for c in s):
            return s.decode('latin1')
    except Exception:
        pass
    return None


def annot(va, i):
    ex = ""
    op = i.op_str
    if "[pc," in op:
        try:
            imm = int(op.split('#')[1].split(']')[0].strip(), 16)
            lit = va + 8 + imm
            v = rd(lit)
            s = cstr(v, 40)
            ex = f"  ; [{lit:08x}]={v:08x}" + (f' "{s}"' if s else "")
        except Exception:
            pass
    elif i.mnemonic in ("add", "sub") and "pc" in op:
        try:
            imm = int(op.split('#')[1].split('}')[0].strip(), 16)
            t = va + 8 + imm if i.mnemonic == "add" else va + 8 - imm
            s = cstr(t, 48)
            if s:
                ex = f'  ; str@{t:08x}="{s}"'
            else:
                ex = f"  ; ->{t:08x}"
        except Exception:
            pass
    return ex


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


if __name__ == "__main__":
    if len(sys.argv) >= 3:
        dis(int(sys.argv[1], 16), int(sys.argv[2], 16))
    else:
        dis(0x401a1d60, 0x401a1e60)
