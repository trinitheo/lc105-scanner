"""Decoding tests using real replies from the truck (Car Scanner logs, Jul 2025 to Nov 2026)."""
from lc105 import dtc, pids
from lc105.kwp import build_frame, parse_line
from lc105.safety import check_raw


def test_supported_mask_from_real_reply():
    f = parse_line("86F11341009E3E800027")
    assert f.source == 0x13 and f.target == 0xF1 and f.checksum_ok
    assert f.data[:2] == bytes([0x41, 0x00])
    assert pids.supported_from_mask(f.data[2:6]) == {0x01, 0x04, 0x05, 0x06, 0x07, 0x0B, 0x0C, 0x0D, 0x0E, 0x0F, 0x11}


def test_live_values_from_real_replies():
    def val(line):
        f = parse_line(line)
        assert f.checksum_ok
        p = pids.PIDS[f.data[1]]
        return p.decode(f.data[2:])

    assert val("83F113410B6336") == 99      # MAP, key on engine off
    assert val("83F113410B1BEE") == 27      # MAP at idle
    assert val("83F11341057A47") == 82      # coolant warm
    assert val("84F113410C0A4120") == 656   # idle rpm
    assert val("83F113410E8A60") == 5.0     # timing at idle
    assert val("83F113410600CE") is None    # fuel trim: no O2 sensor


def test_monitor_status_single_byte():
    f = parse_line("83F1134101824B")
    assert pids.decode_monitor_status(f.data[2:]) == {"mil_on": True, "dtc_count": 2}


def test_codes_from_real_kwp_replies():
    raw = b""
    for line in ["87F1135301101300131025", "87F1135313200000000011"]:
        f = parse_line(line)
        assert f.checksum_ok and f.data[0] == 0x53
        raw += f.data[1:]
    assert dtc.decode_list(raw) == ["P0110", "P1300", "P1310", "P1320"]
    assert dtc.decode_list(parse_line("87F11353050000000000E3").data[1:]) == ["P0500"]
    assert dtc.decode_list(parse_line("87F11353000000000000DE").data[1:]) == []


def test_build_frame_round_trip():
    assert build_frame(bytes.fromhex("41009E3E8000")) == "86F11341009E3E800027"


def test_bad_checksum_flagged():
    assert parse_line("83F113410B6337").checksum_ok is False


def test_fuel_estimate_idle_is_sane():
    lph = pids.fuel_rate_lph(rpm=650, map_kpa=27, iat_c=35)
    assert 1.0 < lph < 3.0
    # IAT dropout falls back to a sensible temperature instead of -40
    assert pids.fuel_rate_lph(650, 27, -40) == pids.fuel_rate_lph(650, 27, pids.FALLBACK_IAT_C)


def test_raw_allowlist():
    assert check_raw("010C") is None
    assert check_raw("13FF00") is None
    assert check_raw("ATRV") is None
    assert check_raw("04") is not None        # clear codes: use the clear command
    assert check_raw("14FF00") is not None
    assert check_raw("3101") is not None      # routines
    assert check_raw("ATPP0ESV7F") is not None


def test_long_frame_with_length_byte():
    from lc105.kwp import parse_line
    data = bytes([0x5A, 0x87]) + b"89661-60A10"
    head = bytes([0x80, 0xF1, 0x13, len(data)]) + data
    line = (head + bytes([sum(head) & 0xFF])).hex().upper()
    f = parse_line(line)
    assert f.checksum_ok and f.source == 0x13 and f.data == data


def test_ecu_info_from_scripted_replies():
    from lc105.elm import Elm327
    from lc105.kwp import build_frame
    from lc105.scanner import Scanner

    vin = b"JTEHT05J9X0012345"[:17]
    pieces = [b"\x00\x00\x00" + vin[:1]] + [vin[i:i + 4] for i in range(1, 17, 4)]
    replies = {
        "0900": [build_frame(bytes.fromhex("49000154000000"))],  # 02, 04, 06 supported
        "0902": [build_frame(bytes([0x49, 0x02, n + 1]) + p) for n, p in enumerate(pieces)],
        "0904": [build_frame(bytes([0x49, 0x04, n + 1]) + p)
                 for n, p in enumerate([b"3486", b"0000", b"\x00\x00\x00\x00", b"\x00\x00\x00\x00"])],
        "0906": [build_frame(bytes([0x49, 0x06, 0x01, 0x1A, 0x2B, 0x3C, 0x4D]))],
        "1A87": [build_frame(b"\x5A\x87" + b"89661-60A10")],
    }

    class Scripted:
        def write(self, data):
            self.cmd = data.decode().strip()
        def read_until_prompt(self, timeout):
            lines = replies.get(self.cmd)
            if lines is None:
                lines = [build_frame(bytes([0x7F, 0x1A, 0x12]))] if self.cmd.startswith("1A") else ["NO DATA"]
            return "\r".join(lines) + "\r\r>"
        def close(self):
            pass

    info = Scanner(Elm327(Scripted())).read_ecu_info()
    got = {i["label"]: i["value"] for i in info["items"]}
    assert got["VIN"] == vin.decode()
    assert got["Calibration ID"] == "34860000"
    assert got["Calibration check number"].startswith("1A2B3C4D")
    assert got["Toyota part number"] == "89661-60A10"
    assert info["note"] is None


def test_ecu_info_demo_says_read_the_label():
    from lc105.demo import DemoTransport
    from lc105.elm import Elm327
    from lc105.scanner import Scanner
    sc = Scanner(Elm327(DemoTransport()))
    sc.connect()
    info = sc.read_ecu_info()
    assert info["items"] == [] and "label" in info["note"]


def test_fuel_cut_on_closed_throttle_above_idle():
    # Coasting with the throttle shut above idle: the ECU cuts fuel, so the estimate is zero.
    assert pids.fuel_rate_lph(2400, 12, 36, throttle_pct=11.8) == 0.0
    # Same rpm with the throttle open is still an estimate.
    assert pids.fuel_rate_lph(2400, 40, 36, throttle_pct=30.0) > 0
    # Warm idle (throttle shut, below the cut rpm) is still estimated.
    assert pids.fuel_rate_lph(800, 25, 36, throttle_pct=11.8) > 0


def test_every_known_code_has_a_manual_note_and_page_link():
    from lc105 import dtc
    for code, entry in dtc.FZ1_CODES.items():
        d = dtc.describe(code)
        assert d["manual_note"], code
        assert d["manual_url"] == dtc.MANUAL_BASE + "m_di_" + entry[4].split("-")[1].zfill(4) + ".pdf"
    assert dtc.describe("P0500")["manual_url"] == "https://lc100e.github.io/pdf/rm/rm619e/m_di_0056.pdf"
    assert dtc.describe("P0171")["manual_url"] == ""
