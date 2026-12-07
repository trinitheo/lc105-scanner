"""Fault codes: decoding the two-byte form and what each one means on the 1FZ-FE.

Meanings and trouble areas are from Toyota's repair manual supplement RM619E (1FZ-FE),
DTC chart DI-16/17. The number after the slash is the blink code (TC-CG method).
"""
from __future__ import annotations

_LETTER = "PCBU"


def decode(hi: int, lo: int) -> str | None:
    """Two bytes to a code like 'P0110'. 00 00 is padding and returns None."""
    if hi == 0 and lo == 0:
        return None
    return f"{_LETTER[hi >> 6]}{(hi >> 4) & 0x3}{hi & 0xF:X}{lo:02X}"


def decode_list(data: bytes) -> list[str]:
    codes = []
    for i in range(0, len(data) - 1, 2):
        c = decode(data[i], data[i + 1])
        if c and c not in codes:
            codes.append(c)
    return codes


# code: (blink code, what it is, where to look, lights CHK ENG?, manual page)
FZ1_CODES: dict[str, tuple[str, str, str, bool, str]] = {
    "P0105": ("31", "Vacuum (MAP) sensor circuit", "Vacuum sensor, its wiring, engine ECU", True, "DI-23"),
    "P0110": ("24", "Intake air temperature circuit",
              "IAT sensor in the air cleaner lid, its plug, wires Y-B (THA) and BR-W (E2), engine ECU", False, "DI-28"),
    "P0115": ("22", "Coolant temperature circuit", "Water temp. sensor, its wiring, engine ECU", True, "DI-35"),
    "P0120": ("41", "Throttle position sensor circuit", "Throttle position sensor, its wiring, engine ECU", False, "DI-41"),
    "P0325": ("52", "Knock sensor 1 circuit", "Knock sensor 1 (looseness), its wiring, engine ECU", True, "DI-47"),
    "P0330": ("55", "Knock sensor 2 circuit", "Knock sensor 2 (looseness), its wiring, engine ECU", True, "DI-47"),
    "P0335": ("12, 13", "Crankshaft position sensor circuit", "Crank sensor, its wiring, starter, engine ECU", True, "DI-50"),
    "P0340": ("12", "Camshaft position sensor circuit", "Cam sensor, its wiring, starter, engine ECU", True, "DI-53"),
    "P0500": ("42", "Vehicle speed sensor circuit",
              "Speed signal from the combination meter (cluster C16 pin 19) to the engine ECU (E14 pin 9, SPD, violet wire); meter; ECU",
              False, "DI-56"),
    "P0505": ("33", "Idle control system", "ISC valve, its wiring, engine ECU", True, "DI-59"),
    "P1200": ("78", "Fuel pump relay / ECU circuit", "Fuel pump relay, its wiring, engine ECU", False, "DI-65"),
    "P1300": ("14", "Igniter circuit No.1", "IGF or IGT1 wiring, ignition coil No.1 (with igniter), engine ECU", True, "DI-68"),
    "P1310": ("15", "Igniter circuit No.2", "IGF or IGT2 wiring, ignition coil No.2 (with igniter), engine ECU", True, "DI-68"),
    "P1320": ("14", "Igniter circuit No.3", "IGF or IGT3 wiring, ignition coil No.3 (with igniter), engine ECU", True, "DI-68"),
    "P1335": ("13", "Crankshaft position sensor (during idling)", "Crank sensor, its wiring, starter, engine ECU", False, "DI-74"),
}


def describe(code: str) -> dict:
    if code in FZ1_CODES:
        blink, what, where, mil, page = FZ1_CODES[code]
        return {"code": code, "meaning": what, "check": where, "lights_chk_eng": mil,
                "blink_code": blink, "manual_page": page, "known_for_this_engine": True}
    return {"code": code, "meaning": "Not in the 1FZ-FE chart; look up the generic meaning",
            "check": "", "lights_chk_eng": None, "blink_code": "", "manual_page": "",
            "known_for_this_engine": False}
