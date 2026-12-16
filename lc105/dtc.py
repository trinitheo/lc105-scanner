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


# What the manual page says, in short: when the ECU sets the code and the key test values.
# Paraphrased from RM619E; open the page (manual_url) for the full procedure and wiring diagram.
MANUAL_NOTES: dict[str, str] = {
    "P0105": "Set when the vacuum sensor circuit is open or shorted for 0.5 s or more. Ignition ON, "
             "engine off: VC-E2 at the ECU 4.5-5.5 V; PIM-E2 3.3-3.9 V.",
    "P0110": "Set on an open or short for 0.5 s or more; the ECU then assumes 20 °C. Live IAT of -40 °C "
             "means open, 140 °C or more means short. Sensor 2-3 kΩ at 20 °C, 0.2-0.4 kΩ at 80 °C. "
             "THA-E2 at the ECU 0.5-3.4 V at 20 °C, 0.2-1.0 V at 60 °C.",
    "P0115": "Set on an open or short in the coolant sensor circuit; the ECU then assumes 80 °C. Sensor "
             "2-3 kΩ cool (20 °C), 0.2-0.4 kΩ hot (80 °C). THW-E2 0.5-3.4 V cool, 0.2-1.0 V hot.",
    "P0120": "Set when the throttle sensor circuit is open or shorted for 0.5 s or more. Ignition ON: "
             "VC 4.5-5.5 V; VTA-E2 0.3-1.0 V throttle closed, 2.7-5.2 V wide open.",
    "P0325": "Front knock sensor: set when there is no knock signal between 1,800 and 5,200 rpm. "
             "KNK1 at the ECU to body ground should read 1 MΩ or more (no short).",
    "P0330": "Rear knock sensor: set when there is no knock signal between 1,800 and 5,200 rpm. "
             "KNK2 at the ECU to body ground should read 1 MΩ or more (no short).",
    "P0335": "Set when there is no crank sensor signal while cranking, or at 600 rpm or more. Check the "
             "sensor's resistance (page IG-1), then the wiring to the ECU.",
    "P0340": "Set when there is no cam sensor signal while cranking, or at 600 rpm or more. Check the "
             "sensor's resistance (page IG-1); the wiring diagram is on DI-50.",
    "P0500": "Set when the ECU gets no speed signal while the truck is driven out of neutral. "
             "Ignition ON: SPD at the ECU (E14 pin 9) to body ground 9-14 V.",
    "P0505": "Open or short in the idle control (ISC) valve circuit. Ignition ON: RSD at the ECU and "
             "ISC valve terminal 2 to body ground 9-14 V each.",
    "P1200": "Open or short in the fuel pump relay circuit. FPR1 at the ECU to body ground 9-14 V.",
    "P1300": "Ignition signals between the ECU and coil No.1 (cylinders 1 and 6). Coils unplugged, "
             "ignition ON: IGF1 4.5-5.5 V; IGT1 between 0.1 and 4.5 V; coil terminal 1 9-14 V.",
    "P1310": "Ignition signals between the ECU and coil No.2 (cylinders 2 and 5). Coils unplugged, "
             "ignition ON: IGF1 4.5-5.5 V; IGT2 between 0.1 and 4.5 V; coil terminal 1 9-14 V.",
    "P1320": "Ignition signals between the ECU and coil No.3 (cylinders 3 and 4). Coils unplugged, "
             "ignition ON: IGF1 4.5-5.5 V; IGT3 between 0.1 and 4.5 V; coil terminal 1 9-14 V.",
    "P1335": "Set when there is no crank sensor signal at 1,000 rpm or more. Checks and wiring are "
             "the same as P0335 (DI-50).",
}

# Each RM619E page is a PDF on the lc100e.github.io manual site; DI-28 -> m_di_0028.pdf.
MANUAL_BASE = "https://lc100e.github.io/pdf/rm/rm619e/"


def manual_url(page: str) -> str:
    """'DI-28' -> the direct link to that page of RM619E. Empty for an empty page."""
    if not page:
        return ""
    section, num = page.split("-")
    return f"{MANUAL_BASE}m_{section.lower()}_{int(num):04d}.pdf"


def describe(code: str) -> dict:
    if code in FZ1_CODES:
        blink, what, where, mil, page = FZ1_CODES[code]
        return {"code": code, "meaning": what, "check": where, "lights_chk_eng": mil,
                "blink_code": blink, "manual_page": page, "manual_url": manual_url(page),
                "manual_note": MANUAL_NOTES.get(code, ""), "known_for_this_engine": True}
    return {"code": code, "meaning": "Not in the 1FZ-FE chart; look up the generic meaning",
            "check": "", "lights_chk_eng": None, "blink_code": "", "manual_page": "",
            "manual_url": "", "manual_note": "", "known_for_this_engine": False}
