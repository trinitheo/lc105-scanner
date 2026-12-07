"""Talk to the ELM327 adapter: send a command, get back clean text lines."""
from __future__ import annotations

from typing import TextIO

from lc105.transport import Transport

# Replies that are status chatter, not data.
_CHATTER = ("SEARCHING", "BUS INIT", "STOPPED")


class ElmError(Exception):
    """The adapter or the truck refused or failed a request."""


class BusInitError(ElmError):
    """The adapter could not wake the engine ECU on the K-line."""


class Elm327:
    def __init__(self, transport: Transport, trace: TextIO | None = None):
        self.t = transport
        self.trace = trace

    def send(self, cmd: str, timeout: float = 4.0) -> list[str]:
        """Send one command and return the reply lines, without echo, prompt or chatter.

        Returns ["NO DATA"] style status lines as-is so callers can tell them apart.
        Raises BusInitError when the K-line wake-up fails.
        """
        self.t.write((cmd + "\r").encode("ascii"))
        raw = self.t.read_until_prompt(timeout)
        if self.trace:
            self.trace.write(f">{cmd}\n{raw.strip()}\n")
            self.trace.flush()
        text = raw.replace("\r", "\n").replace(">", "\n")
        lines = []
        bus_error = False
        for line in (x.strip() for x in text.split("\n")):
            if not line or line.replace(" ", "") == cmd.replace(" ", ""):
                continue
            up = line.upper()
            if up.startswith("BUS INIT") and ("ERROR" in up or "STOPPED" in up):
                bus_error = True
                continue
            if any(up.startswith(c) for c in _CHATTER):
                continue
            lines.append(line)
        if bus_error and not lines:
            raise BusInitError(
                "The adapter could not wake the engine computer (BUS INIT ERROR). "
                "Is the ignition ON? With the push start: press the button twice without the brake."
            )
        return lines

    def reset(self) -> str:
        """Reset the adapter and return its version text, e.g. 'ELM327 v1.5'."""
        lines = self.send("ATZ", timeout=5.0)
        version = next((l for l in lines if "ELM" in l.upper()), "")
        self.send("ATE0")  # echo off (some clones echo this one command)
        return version

    def voltage(self) -> float | None:
        """Battery voltage measured at the DLC3 (pin 16)."""
        for line in self.send("ATRV"):
            s = line.upper().rstrip("V").strip()
            try:
                return float(s)
            except ValueError:
                continue
        return None
