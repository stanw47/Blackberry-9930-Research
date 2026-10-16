import struct

f = r"C:\Users\Stanley Williamson\Desktop\Blackberry 9930 Research\rom\os9930\LoaderFiles\CDMA\rim0x05001204.sfi"
data = open(f, 'rb').read()
BASE = 0x40000000
N = len(data)

# MOVW: 0xE30 imm4 Rd imm12  -> word = 0xE3000000 | (imm4<<16) | (Rd<<12) | imm12
# MOVT: 0xE34 imm4 Rd imm12  -> word = 0xE3400000 | (imm4<<16) | (Rd<<12) | imm12
MOVW = 0xE3000000
MOVT = 0xE3400000
MASK = 0x0FF00000


def imm16(w):
    return (((w >> 16) & 0xF) << 12) | (w & 0xFFF)


targets = {
    "module %d cannot reference %s": 0x401a1e5c,
    "attempts to access a secure API": 0x401e7cb8,
}
for name, t in targets.items():
    lo, hi = t & 0xFFFF, (t >> 16) & 0xFFFF
    movw_hits = []  # (va, rd)
    movt_hits = []
    for off in range(0, N - 4, 4):
        w = struct.unpack('<I', data[off:off + 4])[0]
        if (w & MASK) == MOVW and imm16(w) == lo:
            movw_hits.append((BASE + off, (w >> 12) & 0xF))
        elif (w & MASK) == MOVT and imm16(w) == hi:
            movt_hits.append((BASE + off, (w >> 12) & 0xF))
    print(f"\n#### {name} target={t:#010x} lo={lo:#06x} hi={hi:#06x}")
    print(f"  movw(low) hits: {[ (hex(a),r) for a,r in movw_hits ]}")
    print(f"  movt(hi)  hits: {[ (hex(a),r) for a,r in movt_hits ]}")
    # pair within 0x40 bytes, same reg
    for ma, mr in movw_hits:
        for ta, tr in movt_hits:
            if mr == tr and 0 <= (ta - ma) <= 0x40:
                print(f"  PAIR reg r{mr}: movw@{ma:#x} movt@{ta:#x}  (code ~{hex(ma)})")
            if mr == tr and 0 <= (ma - ta) <= 0x40:
                print(f"  PAIR reg r{mr}: movt@{ta:#x} movw@{ma:#x}  (code ~{hex(ta)})")
