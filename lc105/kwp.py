"""Turn ELM327 text replies into frames.

With headers on (ATH1) the truck answers like this, one frame per line:

    83 F1 13 41 0B 30 03
    |  |  |  |________| `- checksum (sum of all bytes before it, low byte)
    |  |  |  `- data: service reply 41, PID 0B, value 30
    |  |  `- source: 13 = engine ECU
    |  `- target: F1 = the scan tool
    `- format byte: 0x80 + number of data bytes

With headers off the line is just the data ("410B30"). Both are handled.
"""
from __future__ import annotations

from dataclasses import dataclass
from string import hexdigits

_HEX = set(hexdigits)


@dataclass(frozen=True)
class Frame:
    data: bytes  # service byte first, e.g. 41 0C 0A 41
    source: int | None = None
    target: int | None = None
    checksum_ok: bool | None = None


def parse_line(line: str) -> Frame | None:
    s = line.strip().replace(" ", "")
    if not s or len(s) % 2 or not set(s) <= _HEX:
        return None
    b = bytes.fromhex(s)
    fmt = b[0]
    if fmt == 0x80 and len(b) >= 5 and len(b) == 4 + b[3] + 1:
        # long frame: the length is in its own byte after the addresses
        ok = (sum(b[:-1]) & 0xFF) == b[-1]
        return Frame(b[4:-1], source=b[2], target=b[1], checksum_ok=ok)
    if fmt & 0xC0 == 0x80 and len(b) >= 4:
        n = fmt & 0x3F
        if n and len(b) == 3 + n + 1:
            ok = (sum(b[:-1]) & 0xFF) == b[-1]
            return Frame(b[3 : 3 + n], source=b[2], target=b[1], checksum_ok=ok)
        if n and len(b) == 3 + n:
            return Frame(b[3:], source=b[2], target=b[1])
    return Frame(b)


def parse(lines: list[str]) -> list[Frame]:
    frames = []
    for line in lines:
        f = parse_line(line)
        if f is not None:
            frames.append(f)
    return frames


def build_frame(data: bytes, source: int = 0x13, target: int = 0xF1) -> str:
    """Build a frame the way the truck sends it (used by the demo truck and tests)."""
    head = bytes([0x80 | len(data), target, source]) + bytes(data)
    return (head + bytes([sum(head) & 0xFF])).hex().upper()
