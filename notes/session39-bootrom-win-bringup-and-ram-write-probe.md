# Session 39 - BootROM via WinUSB on Windows: protocol decoded, WRITE_RAM works, signed-loader wall

Date: 2026-12-16
Device: BlackBerry Bold 9930 (Montana), MSM8655, BBOS 7.1.0.1066, PID `0x05001204` (HWID `0x05001204`, serial `D71FD222C5B89768F713901F6BDD313509AAF275`).
Host: Windows 11, Python 3.11 + pyusb 1.3.1 + libusb_package.

## 1. Reliable BootROM entry (new method)

Hold the EDL cable button, plug in, release when the red LED shows (battery **in**).
`0FCA:0001` enumerates for ~10 s; once the host completes `SetMode(1)` + password
exchange the device stays in BootLoader mode and keeps servicing USB until reset.

- Earlier session07 blocker was not the BootROM: the battery-out entry wedged
  after one command. This entry is stable and multi-command.
- `0x0B` = `LoadTransferredData` (Sachesi boot.cpp: "loads the usb bootloader or
  reboots"): reply `0x0C`, then the device resets and comes back as BBOS
  `0FCA:8004`. Not a payload transfer.
- `0xF003` (channel1) halts the endpoint (pipe error); device resets/comes back.
- Pull battery to exit BootLoader mode.

## 2. Windows driver binding

The RIM driver (`RimUsb`) refuses libusb (`CLAIM FAILED: Operation not supported`).
Fix used: WinUSB INF for `USB\VID_0FCA&PID_0001` with `DriverVer = 12/16/2026`
(newer than RimUsb), catalog re-signed with the existing `Cert:\LocalMachine\My`
cert `CN=libwdi BlackBerry Research`, installed with `pnputil /add-driver /install`
(elevated). Result: instance `6&45c18df&0&2` binds `WinUSB` (class USBDevice,
friendly name "BlackBerry"); `&0&1` still shows `RimUsb` in the registry.
The very first arrival can still be grabbed by RimUsb while WinUSB finishes
loading - if `claim` fails once, retry after the device is present.
Scripts: `%TEMP%\opencode\bootrom_prep.ps1`, `bootrom_winusb_v2\`.

## 3. Channel0 (confirmed / additions)

- `GetVar(1)` -> 28 bytes: `14 00 01 00` + 20-byte device serial
  (`D71FD222...AAF275`).
- `GetVar(2)` -> 740 bytes (BRMetrics): HWID `0x05001204` at offset 16; strings
  `RIM BlackBerry Device`, `ec_agent`, `Jul  7 2011`, `14:31:57` (BootROM
  5.1.0.699 build date). Saved at `%TEMP%\opencode\getvar_02.bin`.
- Other GetVar IDs -> empty success; bufsize ignored (0/2048/0xFFFF identical);
  malformed/short/reversed args -> empty success. No length bug found.
- `GetPasswordInfo (0x0A)` -> `0x10` SendPasswordCorrect: **no device password set**.
- Unknown commands 0x00,0x02,0x04,0x06,0x08,0x09 -> no reply.
- `SetMode(1)` "RIM-BootLoader" -> `0x08`; device mode becomes `0x01`.

## 4. Channel1 protocol (corrected)

- **CRC is standard zlib CRC-32** (`zlib.crc32`), not the custom crc32 in
  `bblink.py`. Wrong CRC -> `status 0x80000002` fixed 24-byte reply.
- Packet: wire `[01 00][len+4][crc32(4)][size(4)][pkt(2)][data]`
  (same layout as bb10mt `TBBTransport.Channel1`).
- Response 24-byte form: wire `[01 00][24]`, payload `crc(4) size=0x14(4) pkt(2)`
  then 10-byte header: `[op_lo][0xFF][val u32][status u32]`.
- `status 0x80000000` = OK (`val=6`). Error statuses observed:
  - `0x80000001` unknown op
  - `0x80000002` bad CRC
  - `0x80000004` bad length / alignment / range overflow
  - `0x80000005` bad address
  - `0x80000007` bad sequence / no write state
  - `0x80000008` EXECUTE_RAM rejected
  - `0x8000000A` WRITE_RAM_VERIFY failed

### Opcode map
| op | result |
|---|---|
| `0xF000` | OK, no data |
| `0xF001` | metrics: 752-byte payload (same BRMetrics block) |
| `0xF002` | OK, no data |
| `0xF003` | endpoint halt / device reset |
| `0xF004` | WRITE_RAM (p32 addr, p32 len, data) |
| `0xF005` | EXECUTE_RAM (p32 addr) |
| `0xF009` | WRITE_RAM_SETUP (p32 addr, p32 len) |
| `0xF00A` | WRITE_RAM_VERIFY |

### WRITE_RAM results
- Valid RAM window: **0x40000000 - 0x7FFFFFFF** (0x48000000/0x50000000/0x80000000
  etc -> `0x05`).
- At `0x40000000`: SETUP -> OK, WRITE data (64 bytes `b .`) -> OK.
- `0xF00A` verify -> **`0x8000000A`**; `0xF005` execute -> **`0x80000008`**.
  An unsigned payload is refused (signed-loader check per bb-usbdl README).
- Same result for a loader-shaped 1024-byte blob (`D7D32D1F` @4, addr @8,
  `D7C82D1F` @end-8).
- Boundary fuzz of SETUP: `len=0` -> 0x05; odd/overflowing len
  (`0x3FFFFFFF+1`, `0x40000000+0xFFFFFFFF`, `0x40000000+0x7FFFFFFF`,
  `0x7FFFFFFF+1`) -> `0x04`; addresses outside window -> `0x05`. No wrap-around.

## 5. Next

- Obtain a **RIM-signed 9930/9900 RAM loader** (deviceID `0x05001204`).
  Not in `rim0x05001204.sfi` (no `D7D32D1F` magic). Lead: RIM factory
  `CFP.exe` embeds RAM loaders in its PE `.data` section - bb10mt
  `uextractloaders.pas` finds them by the pattern `04 0B 00 04` + count +
  `TLoaderHdr2{deviceID,...}` (loaders are ECDSA P-521 signed).
- If a signed loader is obtained: `connect -> send loader -> run -> RAMLoader
  (PID 8001) -> Channel2 (B4 flash regions, E5 CREAD raw read, F7/F8 write ...)`
  gives the eMMC dump primitive.
- Scripts/logs: `%TEMP%\opencode\bb_probe*.py`, `bootrom_probe*.log`.

## 6. Why the device has stayed in BootROM for so long

The "BootROM window" is only an enumeration timeout, not a session timeout.

- On power-up the BootROM enumerates `0FCA:0001` and waits roughly 10-12 s
  (observed ~9.3 s from the first Windows arrival event to disappearance) for
  a host to claim it and send a mode command. If nothing happens it continues
  the normal boot (BBOS -> `0FCA:8004`).
- As soon as the host completes the handshake - `GetVar(2)` / `SetMode(1)` ->
  `0x08` / `GetPasswordInfo` -> `0x10` (accepted) / switch to channel1 ->
  `0x13 ReadyForDataTransfer` - the device aborts the normal boot and parks in
  the interactive BootLoader loop. That loop has no timeout: it keeps
  servicing channel0/channel1 commands (weeks of uptime are common; ours has
  been held for tens of minutes at a stretch, across dozens of probe scripts
  and fresh USB handles) until a host resets it or the battery is pulled.
- The `0xF005 EXECUTE_RAM` rejection, `0xF003` endpoint halt and `0x0B`
  `LoadTransferredData` (which deliberately reboots) are the only things seen
  that end that state; simply closing/reopening the libusb handle, releasing
  the interface, or leaving it idle does not. `0x0B` -> `0x0C` was followed by
  the device resetting back into BBOS `0FCA:8004`.
- Why Windows keeps letting us claim it: the custom WinUSB INF for
  `USB\VID_0FCA&PID_0001` with a `DriverVer` newer than `RimUsb` wins driver
  ranking every time the device enumerates (`6&45c18df&0&2` binds `WinUSB`,
  class `USBDevice`, friendly name "BlackBerry"). Without it the device binds
  `RimUsb` and libusb cannot claim it (`NotImplementedError: Operation not
  supported`). The driver re-rank therefore also removed the old "only while
  the window is open" race.
- Note: if the host ever closes the device without `SetMode(1)`/password the
  BootROM simply times out and resumes booting BBOS; holding BootROM open is a
  deliberate state entered by the handshake, not luck.

## 7. Loader.exe RE leads (AppLoader 2015-05-20, Loader Files 7.1.0.163)

- AppLoader installed from the 7.1.0.163 Sprint package into
  `C:\Program Files (x86)\Common Files\Research In Motion\`; package contains
  no separate loader/bootrom file (only ALX + COD + `CDMA\rim0x05001204.sfi`).
- `Loader.exe` strings/xrefs: `Loading OS image to device.` (0x5d2700),
  `Error while copying OS data into combined object.` (0x5d2790),
  `Error while allocating LDRAppended OS buffer.` (0x5d285c),
  `Bootrom failed to validate uploaded image. CRC or RSA signature may be
  invalid.` (0x5fb8ed), `UploadRamImage got non-DWORD aligned base address`
  (0x5fb477).
- Flow: gate `0x5f4630(img)` -> `0x5bfb80(img) == 0x05000F04` and
  `0x5bff10(img)` valid -> `0x5fbed0` copies OS data into combined object
  (slot 4 of `OSFileImage` vtable `0x96aa68`) -> size + size of object at
  `[+0x38ec]` -> `0x5f8a70` allocates combined buffer -> bootrom upload.
- Images are `RIM_CFP` classes: `OSFileImage`, `OSExtFileImage`,
  `DSPOSFileImage`, `FileSystemImage`, `RamImageMetrics`; their secondary
  vtables share slot `+0x1c` = `0x5f93d0` (serialize/file method), invoked for
  `*-LDRAppend.bin` / `.ump` names at `0x60c8ea`.
- Next: disassemble `0x5f93d0` (read vs write), xrefs to `OSFileImage` vtable
  `0x96aa68` for the ctor/data source, zlib-stream scan of the PE, and USBPcap
  capture of a real Loader.exe upload attempt.
