"""Who is the engine computer? Part numbers, calibration ID and VIN, if it says.

Two ways to ask, both read-only:
- OBD mode 09 (vehicle information): 0900 lists what's supported, then 0902 VIN,
  0904 calibration ID, 0906 calibration check number. On the K-line each answer comes
  in numbered pieces: 49 <info type> <piece number> <4 bytes>.
- KWP2000 service 1A (read ECU identification): 1A <option> answers 5A <option> <data>,
  or 7F 1A <reason> when the ECU doesn't have it (reason 11: it doesn't do 1A at all).

A 1999 ECU may answer neither; then the part number (89661-60xxx) is on its label.
"""
from __future__ import annotations

MODE09 = [
    (0x02, "VIN", "text"),
    (0x04, "Calibration ID", "text"),
    (0x06, "Calibration check number", "hex"),
]

KWP_1A = [
    (0x87, "Toyota part number"),
    (0x8A, "Supplier"),
    (0x90, "VIN (KWP)"),
    (0x91, "ECU hardware number"),
    (0x92, "Supplier hardware number"),
    (0x94, "Supplier software number"),
    (0x97, "System name"),
]

NO_IDENTITY_NOTE = ("The engine computer didn't answer the identification requests. That's common on "
                    "1999 Toyotas: read the part number (89661-60…) off the label on the ECU itself.")


def text_or_hex(b: bytes) -> str:
    """ASCII if it looks like text (padding stripped), otherwise spaced hex."""
    t = bytes(b).strip(b"\x00\xff ")
    if t and all(32 <= c < 127 for c in t):
        return t.decode("ascii")
    return " ".join(f"{c:02X}" for c in b)


def assemble_mode09(datas: list[bytes], kind: str) -> str | None:
    """Join the numbered pieces of a mode 09 answer (each 49 <type> <n> <4 bytes>)."""
    pieces = sorted((d[2], d[3:]) for d in datas if len(d) >= 4)
    if not pieces:
        return None
    raw = b"".join(p for _, p in pieces)
    if kind == "hex":
        return raw.hex().upper()
    return text_or_hex(raw) or None
