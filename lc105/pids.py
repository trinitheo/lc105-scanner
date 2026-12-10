"""The live readings this truck's ECU answers, and how to turn their bytes into numbers.

The ECU's own list (from 0100, reply 9E 3E 80 00) is: 01 04 05 06 07 0B 0C 0D 0E 0F 11.
No MAF sensor (this engine uses a MAP / "vacuum" sensor) and no O2 sensors, so the fuel
trims are always raw 00. Formulas are SAE J1979.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Callable


@dataclass(frozen=True)
class Pid:
    pid: int
    key: str
    name: str
    unit: str
    nbytes: int
    decode: Callable[[bytes], float | None]


def _trim(b: bytes) -> float | None:
    # Raw 00 would mean -100 %. On this truck it is always 00 because there is no O2 sensor
    # to trim against, so report "not used" instead of a misleading -100 %.
    return None if b[0] == 0 else round((b[0] - 128) * 100 / 128, 1)


PIDS: dict[int, Pid] = {
    0x04: Pid(0x04, "load_pct", "Engine load", "%", 1, lambda b: round(b[0] * 100 / 255, 1)),
    0x05: Pid(0x05, "coolant_c", "Coolant temperature", "°C", 1, lambda b: b[0] - 40),
    0x06: Pid(0x06, "stft_pct", "Short-term fuel trim", "%", 1, _trim),
    0x07: Pid(0x07, "ltft_pct", "Long-term fuel trim", "%", 1, _trim),
    0x0B: Pid(0x0B, "map_kpa", "Manifold pressure (MAP)", "kPa", 1, lambda b: b[0]),
    0x0C: Pid(0x0C, "rpm", "Engine speed", "rpm", 2, lambda b: round((b[0] * 256 + b[1]) / 4)),
    0x0D: Pid(0x0D, "speed_kmh", "Vehicle speed (ECU's view)", "km/h", 1, lambda b: b[0]),
    0x0E: Pid(0x0E, "timing_deg", "Ignition timing advance", "°", 1, lambda b: b[0] / 2 - 64),
    0x0F: Pid(0x0F, "iat_c", "Intake air temperature", "°C", 1, lambda b: b[0] - 40),
    0x11: Pid(0x11, "throttle_pct", "Throttle position", "%", 1, lambda b: round(b[0] * 100 / 255, 1)),
}

BY_KEY = {p.key: p for p in PIDS.values()}


def name_of(pid: int) -> str:
    if pid == 0x01:
        return "Check engine light and code count"
    return PIDS[pid].name if pid in PIDS else f"PID {pid:02X}"

# Read every cycle when logging; the rest every few cycles (the K-line is slow, ~0.1 s a request).
FAST = [0x0C, 0x0B, 0x0D, 0x04, 0x11]
SLOW = [0x05, 0x0F, 0x0E]


def supported_from_mask(mask: bytes, base: int = 0) -> set[int]:
    """Decode a 4-byte 'PIDs supported' mask (reply to 0100) into PID numbers."""
    out = set()
    for i in range(32):
        if mask[i // 8] & (0x80 >> (i % 8)):
            out.add(base + i + 1)
    return out


def decode_monitor_status(b: bytes) -> dict:
    """PID 01: check-engine light and how many codes are stored."""
    return {"mil_on": bool(b[0] & 0x80), "dtc_count": b[0] & 0x7F}


# --- Fuel estimate -------------------------------------------------------------------
# No MAF and no fuel-rate PID, so estimate air mass the "speed-density" way from
# RPM, MAP and intake temperature, then fuel from the air-fuel ratio.
DISPLACEMENT_L = 4.477  # 1FZ-FE
FUEL_DENSITY_KG_L = 0.745  # petrol
FALLBACK_IAT_C = 30.0  # used when the intake air sensor drops out (P0110)
# Deceleration fuel cut: with the throttle shut (the idle switch reads 11.8 % here) and the
# engine above idle, the ECU stops injecting. 1200 rpm is a starting guess, not measured.
CLOSED_THROTTLE_PCT = 12.5
FUEL_CUT_RPM = 1200


def iat_is_fault(iat_c: float | None) -> bool:
    """-40 °C means an open circuit, 140 °C or more a short (Toyota manual DI-28)."""
    return iat_c is None or iat_c <= -40 or iat_c >= 140


def fuel_rate_lph(
    rpm: float | None,
    map_kpa: float | None,
    iat_c: float | None,
    ve: float = 0.80,
    afr: float = 14.7,
    scale: float = 1.0,
    throttle_pct: float | None = None,
) -> float | None:
    """Estimated fuel use in litres per hour. `scale` is set by calibrating against fill-ups.
    Pass `throttle_pct` to zero the estimate during deceleration fuel cut."""
    if not rpm or map_kpa is None:
        return None
    if throttle_pct is not None and throttle_pct <= CLOSED_THROTTLE_PCT and rpm >= FUEL_CUT_RPM:
        return 0.0
    if iat_is_fault(iat_c):
        iat_c = FALLBACK_IAT_C
    air_density = (map_kpa * 1000) / (287.05 * (iat_c + 273.15))  # kg/m3
    swept_m3_per_s = (DISPLACEMENT_L / 1000) / 2 * (rpm / 60)  # 4-stroke: half the engine per rev
    air_g_s = air_density * swept_m3_per_s * ve * 1000
    fuel_g_s = air_g_s / afr
    return round(fuel_g_s * 3600 / (FUEL_DENSITY_KG_L * 1000) * scale, 2)
