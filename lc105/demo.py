"""A pretend Land Cruiser, so everything can be tried at a desk.

It answers like the real truck did in the Car Scanner logs: the same setup replies, the same
supported-PID mask, 03 gives NO DATA, codes come back on 13FF00. It runs a drive that loops:
cold idle, warm-up, then stop-start driving. It also acts out the truck's two known faults:
- P0500: the ECU's speed reading is mostly 0 while moving (the speedometer itself works).
- P0110: the intake air temperature now and then drops to -40 °C (open circuit).
"""
from __future__ import annotations

import math
import random
import time

from lc105.kwp import build_frame
from lc105.transport import Transport

SUPPORTED_MASK = bytes.fromhex("9E3E8000")


def _code_bytes(code: str) -> bytes:
    letter = "PCBU".index(code[0])
    hi = (letter << 6) | (int(code[1]) << 4) | int(code[2], 16)
    return bytes([hi, int(code[3:5], 16)])


class DemoTruck:
    # Each request on the real K-line takes about 0.11 s. The demo keeps its own clock that
    # moves on by that much per request (times `speedup`), so logs look like a real drive.
    REQUEST_S = 0.11

    def __init__(self, speedup: float = 1.0, seed: int = 7, codes: tuple[str, ...] = ("P0110", "P0500")):
        self.vt = 0.0
        self.speedup = speedup
        self.rng = random.Random(seed)
        self.codes = list(codes)
        self.engine_running = True

    def t(self) -> float:
        return self.vt

    def tick(self) -> None:
        self.vt += self.REQUEST_S * self.speedup

    def state(self) -> dict:
        t = self.t()
        r = self.rng
        coolant = min(86, 35 + t * 0.12)
        if t < 90:  # cold idle
            rpm, speed, mp, thr = 950 - t * 2.5, 0.0, 31.0, 11.8
        else:
            ph = (t - 90) % 150
            if ph < 15:  # pull away
                rpm, speed, mp, thr = 1100 + ph * 110, ph * 3.6, 55 + ph, 25 + ph * 2
            elif ph < 90:  # cruise
                rpm = 2150 + 120 * math.sin(ph / 7)
                speed, mp, thr = 62 + 6 * math.sin(ph / 9), 58 + 6 * math.sin(ph / 5), 24.0
            elif ph < 110:  # slow down
                k = (ph - 90) / 20
                rpm, speed, mp, thr = 2150 - 1450 * k, 62 * (1 - k), 22.0, 11.8
            else:  # stopped at idle
                rpm, speed, mp, thr = 680.0, 0.0, 28.0, 11.8
        rpm += r.uniform(-15, 15)
        mp += r.uniform(-1, 1)
        load = min(100.0, max(18.0, mp * 0.9))
        iat = 33 + 4 * math.sin(t / 200) + r.uniform(-0.5, 0.5)
        if "P0110" in self.codes and r.random() < 0.04:
            iat = -40  # sensor drops out
        ecu_speed = speed
        if "P0500" in self.codes and r.random() < 0.85:
            ecu_speed = 0  # speed signal not reaching the ECU
        timing = 5 + (rpm - 650) / 120 if speed > 0 else 5
        return {
            "rpm": max(0, rpm), "speed": max(0, ecu_speed), "map": mp, "load": load,
            "thr": thr, "coolant": coolant, "iat": iat, "timing": timing,
            "volts": 14.0 + r.uniform(-0.05, 0.1),
        }

    def pid_bytes(self, pid: int) -> bytes | None:
        s = self.state()
        if pid == 0x00:
            return SUPPORTED_MASK
        if pid == 0x01:
            # This ECU sends just the first byte of PID 01 (e.g. 41 01 82 = light on, 2 codes).
            return bytes([(0x80 if self.codes else 0) | len(self.codes)])
        table = {
            0x04: lambda: [round(s["load"] * 255 / 100)],
            0x05: lambda: [round(s["coolant"]) + 40],
            0x06: lambda: [0],
            0x07: lambda: [0],
            0x0B: lambda: [round(s["map"])],
            0x0C: lambda: divmod(round(s["rpm"] * 4), 256),
            0x0D: lambda: [round(s["speed"])],
            0x0E: lambda: [round((s["timing"] + 64) * 2)],
            0x0F: lambda: [max(0, round(s["iat"]) + 40)],
            0x11: lambda: [round(s["thr"] * 255 / 100)],
        }
        f = table.get(pid)
        return bytes(int(x) & 0xFF for x in f()) if f else None


class DemoTransport(Transport):
    """Acts like an ELM327 v1.5 plugged into the demo truck."""

    def __init__(self, truck: DemoTruck | None = None, delay: float = 0.0):
        self.truck = truck or DemoTruck()
        self.delay = delay
        self.bus_up = False
        self._out = ""

    def write(self, data: bytes) -> None:
        cmd = data.decode("ascii").strip().upper().replace(" ", "")
        self.truck.tick()
        self._out = self._answer(cmd)

    def read_until_prompt(self, timeout: float) -> str:
        if self.delay:
            time.sleep(self.delay)
        return self._out + "\r\r>"

    def _answer(self, cmd: str) -> str:
        if cmd.startswith("AT"):
            if cmd in ("ATZ", "ATI"):
                self.bus_up = False
                return "\r\rELM327 v1.5"
            if cmd == "ATRV":
                return f"{self.truck.state()['volts']:.1f}V"
            if cmd == "ATDP":
                return "ISO 14230-4 (KWP 5BAUD)"
            return "OK"
        prefix = ""
        if not self.bus_up:
            self.bus_up = True
            prefix = "BUS INIT: ...OK\r"
        return prefix + "\r".join(self._obd(cmd))

    def _obd(self, cmd: str) -> list[str]:
        tr = self.truck
        if cmd.startswith("01") and len(cmd) in (4, 5):
            pid = int(cmd[2:4], 16)
            b = tr.pid_bytes(pid)
            return [build_frame(bytes([0x41, pid]) + b)] if b is not None else ["NO DATA"]
        if cmd == "13FF00":
            raw = b"".join(_code_bytes(c) for c in tr.codes)
            raw += b"\x00" * ((-len(raw)) % 6 or (6 if not raw else 0))
            return [build_frame(b"\x53" + raw[i : i + 6]) for i in range(0, len(raw), 6)]
        if cmd == "03":
            return ["NO DATA"]
        if cmd.startswith("09"):
            return ["NO DATA"]  # like a 1999 ECU: no mode 09
        if cmd.startswith("1A"):
            return [build_frame(bytes([0x7F, 0x1A, 0x11]))]  # service not supported
        if cmd.startswith("02") and len(cmd) == 6:
            pid = int(cmd[2:4], 16)
            if not tr.codes:
                return ["NO DATA"]
            if pid == 0x00:
                return [build_frame(bytes.fromhex("420000") + bytes.fromhex("5E3A0000"))]
            if pid == 0x02:
                return [build_frame(bytes.fromhex("420200") + _code_bytes(tr.codes[0]))]
            b = tr.pid_bytes(pid)
            return [build_frame(bytes([0x42, pid, 0]) + b)] if b is not None else ["NO DATA"]
        if cmd in ("14FF00", "04"):
            tr.codes = []
            return [build_frame(b"\x54\xff\x00" if cmd == "14FF00" else b"\x44")]
        return ["NO DATA"]
