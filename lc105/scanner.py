"""High-level reads from the truck: connect, live readings, fault codes, freeze frame."""
from __future__ import annotations

import time

from lc105 import dtc, ident, pids
from lc105.elm import Elm327, ElmError
from lc105.kwp import Frame, parse

# The setup that Car Scanner used on this truck and that we saw work (log of 13 Nov 2026):
# ISO 14230-4 KWP with 5-baud wake-up, 9600 baud on the K-line, wake-up address 13,
# header 81 13 F1 (to the engine ECU at 13, from the tool at F1).
TOYOTA_SETUP = [
    "ATL0",      # no line feeds
    "ATH1",      # show headers (lets us check the reply came from the engine ECU)
    "ATS0",      # no spaces
    "ATM0",      # don't remember the protocol in the adapter
    "ATAT1",     # adaptive timing
    "ATAL",      # allow long messages
    "ATSP4",     # ISO 14230-4 KWP, 5-baud init
    "ATIB96",    # K-line at 9600 baud
    "ATIIA13",   # wake-up address 13
    "ATSH8113F1",  # header: to ECU 13 from tool F1
    "ATST96",    # reply timeout 600 ms
]

ENGINE_ECU = 0x13


class NotConnected(ElmError):
    pass


class Scanner:
    def __init__(self, elm: Elm327):
        self.elm = elm
        self.adapter = ""
        self.supported: set[int] = set()
        self._one_reply = True  # "010C1" asks the adapter to stop after one reply: faster
        self.clock = time.monotonic

    # -- connection --------------------------------------------------------------
    def connect(self) -> dict:
        self.adapter = self.elm.reset()
        for cmd in TOYOTA_SETUP:
            reply = self.elm.send(cmd)
            if reply and reply[-1] == "?":
                raise ElmError(f"The adapter did not accept {cmd}. Is it a genuine ELM327-compatible adapter?")
        frames = self._request("0100", timeout=12.0)  # first request wakes the K-line (2-3 s)
        mask = self._find(frames, 0x41, 0x00)
        if mask is None:
            raise NotConnected("No answer from the engine computer. Is the ignition ON?")
        self.supported = pids.supported_from_mask(mask[2:6])
        return {
            "adapter": self.adapter,
            "battery_v": self.elm.voltage(),
            "protocol": "ISO 14230-4 KWP (5-baud init, 9600 baud)",
            "supported_pids": [f"{p:02X}" for p in sorted(self.supported)],
        }

    # -- plumbing ----------------------------------------------------------------
    def _request(self, cmd: str, timeout: float = 4.0) -> list[Frame]:
        lines = self.elm.send(cmd, timeout=timeout)
        if any(l.upper().startswith(("NO DATA", "UNABLE TO CONNECT", "?")) for l in lines):
            return []
        return [f for f in parse(lines) if f.source in (None, ENGINE_ECU) and f.checksum_ok is not False]

    @staticmethod
    def _find(frames: list[Frame], service: int, pid: int | None = None) -> bytes | None:
        for f in frames:
            if f.data and f.data[0] == service and (pid is None or (len(f.data) > 1 and f.data[1] == pid)):
                return f.data
        return None

    # -- live data ---------------------------------------------------------------
    def read_pid(self, pid: int) -> float | dict | None:
        cmd = f"01{pid:02X}" + ("1" if self._one_reply else "")
        lines = self.elm.send(cmd)
        if lines and lines[-1] == "?" and self._one_reply:
            self._one_reply = False  # old adapter: no "one reply" shortcut
            return self.read_pid(pid)
        if any(l.upper().startswith("NO DATA") for l in lines):
            return None
        frames = [f for f in parse(lines) if f.source in (None, ENGINE_ECU) and f.checksum_ok is not False]
        data = self._find(frames, 0x41, pid)
        if data is None:
            return None
        if pid == 0x01:
            return pids.decode_monitor_status(data[2:])
        spec = pids.PIDS.get(pid)
        if spec is None or len(data) < 2 + spec.nbytes:
            return None
        return spec.decode(data[2 : 2 + spec.nbytes])

    def read_many(self, pid_list: list[int]) -> dict:
        out = {}
        for pid in pid_list:
            if self.supported and pid not in self.supported:
                continue
            out[pids.PIDS[pid].key] = self.read_pid(pid)
        return out

    def snapshot(self) -> dict:
        """Every supported reading once, plus battery voltage and the fuel estimate."""
        snap = self.read_many([p for p in pids.PIDS if p in self.supported or not self.supported])
        snap["volts"] = self.elm.voltage()
        snap["fuel_lph_est"] = pids.fuel_rate_lph(snap.get("rpm"), snap.get("map_kpa"), snap.get("iat_c"),
                                                   throttle_pct=snap.get("throttle_pct"))
        return snap

    # -- fault codes -------------------------------------------------------------
    def read_codes(self) -> dict:
        """Stored fault codes.

        This ECU does not answer the standard request (03 gives NO DATA). It answers the
        KWP2000 'read codes' service: request 13 FF 00, reply 53 then up to three codes
        per frame, padded with 00 00.
        """
        status = self.read_pid(0x01) if (0x01 in self.supported or not self.supported) else None
        raw = b""
        method = "KWP 13FF00"
        for f in self._request("13FF00", timeout=6.0):
            if f.data and f.data[0] == 0x53:
                raw += f.data[1:]
        if not raw:
            frames = self._request("03", timeout=6.0)
            for f in frames:
                if f.data and f.data[0] == 0x43:
                    raw += f.data[1:]
                    method = "OBD mode 03"
        codes = dtc.decode_list(raw)
        return {
            "check_engine_light": None if status is None else status["mil_on"],
            "count_reported_by_ecu": None if status is None else status["dtc_count"],
            "codes": [dtc.describe(c) for c in codes],
            "method": method,
        }

    def read_freeze_frame(self) -> dict | None:
        """The snapshot the ECU saved when a code was set (mode 02, frame 0)."""
        trig = self._find(self._request("020200"), 0x42, 0x02)
        if trig is None or len(trig) < 5:
            return None
        code = dtc.decode(trig[3], trig[4])
        if code is None:
            return None
        mask_data = self._find(self._request("020000"), 0x42, 0x00)
        frozen = sorted(pids.supported_from_mask(mask_data[3:7])) if mask_data and len(mask_data) >= 7 else list(pids.PIDS)
        values = {}
        for pid in frozen:
            spec = pids.PIDS.get(pid)
            if spec is None:
                continue
            data = self._find(self._request(f"02{pid:02X}00"), 0x42, pid)
            if data is not None and len(data) >= 3 + spec.nbytes:
                values[spec.key] = spec.decode(data[3 : 3 + spec.nbytes])
        return {"set_by": code, "values": values}

    def read_ecu_info(self) -> dict:
        """Part numbers, calibration ID and VIN, if the engine computer gives them (read-only)."""
        items: list[dict] = []
        m = self._find(self._request("0900"), 0x49, 0x00)
        if m is not None:
            mask = m[3:7] if len(m) >= 7 else m[2:6]
            supported = pids.supported_from_mask(mask) if len(mask) == 4 else set()
            for pid, label, kind in ident.MODE09:
                if supported and pid not in supported:
                    continue
                datas = [f.data for f in self._request(f"09{pid:02X}", timeout=5.0)
                         if f.data[:2] == bytes([0x49, pid])]
                value = ident.assemble_mode09(datas, kind)
                if value:
                    items.append({"label": label, "value": value, "source": f"OBD 09{pid:02X}"})
        for opt, label in ident.KWP_1A:
            frames = self._request(f"1A{opt:02X}")
            pos = self._find(frames, 0x5A, opt)
            if pos is not None and len(pos) > 2:
                items.append({"label": label, "value": ident.text_or_hex(pos[2:]), "source": f"KWP 1A{opt:02X}"})
                continue
            neg = self._find(frames, 0x7F, 0x1A)
            if neg is not None and len(neg) >= 3 and neg[2] == 0x11:
                break  # the ECU doesn't do service 1A at all
        return {"adapter": self.adapter, "items": items,
                "note": None if items else ident.NO_IDENTITY_NOTE}

    def clear_codes(self) -> bool:
        """Erase stored codes and freeze frame. Engine OFF, ignition ON. Only when the owner says so."""
        if self._find(self._request("14FF00", timeout=6.0), 0x54) is not None:
            return True
        return self._find(self._request("04", timeout=6.0), 0x44) is not None
