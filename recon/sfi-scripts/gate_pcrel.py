import struct

f = r"C:\Users\Stanley Williamson\Desktop\Blackberry 9930 Research\rom\os9930\LoaderFiles\CDMA\rim0x05001204.sfi"
data = open(f, 'rb').read()
BASE = 0x40000000
N = len(data)

targets = {
    "module %d cannot reference %s": 0x401a1e5c,
    "attempts to access a secure API": 0x401e7cb8,
    "no sig from": 0x401ae295,
    "bootstrap module not signed by RIM": None,
}


def find_pcrel(t):
    """find 'add/sub rX, pc, #imm' whose target == t (pc = va+8)."""
    hits = []
    for off in range(0, N - 4, 4):
        w = struct.unpack('<I', data[off:off + 4])[0]
        op = w & 0xFFFFF000
        if op == 0xE28F0000:            # add rd, pc, #imm12
            imm = w & 0xFFF
            rd = (w >> 12) & 0xF
            if BASE + off + 8 + imm == t:
                hits.append((BASE + off, 'add', rd, imm))
        elif op == 0xE24F0000:          # sub rd, pc, #imm12
            imm = w & 0xFFF
            rd = (w >> 12) & 0xF
            if BASE + off + 8 - imm == t:
                hits.append((BASE + off, 'sub', rd, imm))
    return hits


for name, t in targets.items():
    if t is None:
        # locate the string first
        i = data.find(name.encode())
        if i < 0:
            print(f"{name}: NOTFOUND")
            continue
        t = BASE + i
        print(f"(located {name!r} at {t:#x})")
    hits = find_pcrel(t)
    print(f"\n#### '{name}' target={t:#010x} pcrel-hits={len(hits)}")
    for a, k, rd, imm in hits:
        print(f"   {k} r{rd}, pc, #{imm:#x}   @ {a:#x}")
