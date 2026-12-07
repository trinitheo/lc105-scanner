"""What the `raw` command may send. Read-only requests only.

Nothing here can change the engine computer: no clearing, no actuator tests, no writing
(KWP services 2E/2F/30/31/3B/3D, OBD mode 08), and no adapter settings that persist (ATPP, ATBRD).
Clearing codes has its own command that asks first.
"""
from __future__ import annotations

READ_SERVICES = {"01", "02", "03", "07", "09", "13", "17", "18", "1A", "21", "22"}
SAFE_AT = {"ATI", "AT@1", "ATRV", "ATDP", "ATDPN", "ATH0", "ATH1", "ATS0", "ATS1", "ATE0", "ATL0"}


def check_raw(cmd: str) -> str | None:
    """Return None if `cmd` is allowed, else the reason it is refused."""
    c = cmd.strip().upper().replace(" ", "")
    if not c:
        return "Empty command."
    if c.startswith("AT"):
        return None if c in SAFE_AT else f"{c} is not on the read-only list of adapter commands."
    if len(c) % 2 or any(ch not in "0123456789ABCDEF" for ch in c):
        return "Send hex bytes, like 010C or 13FF00."
    if c[:2] not in READ_SERVICES:
        return f"Service {c[:2]} is not a read-only request; refused."
    return None
