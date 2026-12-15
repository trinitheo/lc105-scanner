"""End-to-end against the demo truck: the same code paths the real truck uses."""
from lc105 import summary
from lc105.cli import main
from lc105.demo import DemoTransport, DemoTruck
from lc105.elm import Elm327
from lc105.logger import record
from lc105.scanner import Scanner


def make():
    truck = DemoTruck(seed=3)
    sc = Scanner(Elm327(DemoTransport(truck)))
    sc.clock = truck.t
    return sc, truck


def test_connect_and_codes():
    sc, _ = make()
    info = sc.connect()
    assert info["adapter"] == "ELM327 v1.5"
    assert "0C" in info["supported_pids"]
    res = sc.read_codes()
    assert [c["code"] for c in res["codes"]] == ["P0110", "P0500"]
    assert res["method"] == "KWP 13FF00"
    assert res["check_engine_light"] is True
    ff = sc.read_freeze_frame()
    assert ff["set_by"] == "P0110" and "rpm" in ff["values"]


def test_clear_codes():
    sc, truck = make()
    sc.connect()
    assert sc.clear_codes()
    assert sc.read_codes()["codes"] == []


def test_log_and_summary_spot_both_faults(tmp_path):
    sc, _ = make()
    sc.connect()
    out = tmp_path / "drive.csv"
    assert record(sc, out, echo=None, max_rows=1500) == 1500
    res = summary.summarise(summary.load(out))
    assert res["iat_dropouts"] > 0
    assert res["driving_rows_with_zero_speed"] > 0.3 * res["driving_rows"]
    assert 0.5 < res["fuel_used_l_est"] < 10
    joined = " ".join(res["notes"])
    assert "P0110" in joined and "P0500" in joined


def test_cli_commands_run(capsys):
    assert main(["--demo", "check"]) == 0
    assert main(["--demo", "codes"]) == 0
    assert main(["--demo", "live", "--once"]) == 0
    assert main(["--demo", "clear"]) == 2          # refuses without --yes
    assert main(["--demo", "raw", "04"]) == 2      # refused by the allowlist
    assert main(["--demo", "raw", "010C"]) == 0
    out = capsys.readouterr().out
    assert "P0500" in out and "Refused" in out


def test_summary_uses_gps_when_the_phone_logged_it():
    from lc105.summary import summarise
    rows = []
    for i in range(120):
        moving = 20 <= i < 100
        rows.append({"time": "", "elapsed_s": float(i), "rpm": 2100.0 if moving else 700.0,
                     "speed_kmh": 0.0, "map_kpa": 55.0, "load_pct": 45.0 if moving else 27.0,
                     "throttle_pct": 20.0, "coolant_c": 85.0, "iat_c": 34.0, "timing_deg": 15.0,
                     "volts": 14.1, "fuel_lph_est": 9.0 if moving else 2.0, "gps_kmh": 60.0 if moving else 0.0})
    res = summarise(rows)
    assert res["gps_moving_rows"] == 80
    assert res["gps_moving_rows_ecu_zero"] == 80
    assert res["distance_km_gps"] == round(60 * 80 / 3600, 1)
    assert res["km_per_litre_est"] > 0
    assert any("While GPS showed the truck moving" in n for n in res["notes"])


def test_resting_battery_after_switch_off_is_not_a_charging_fault():
    from lc105.summary import summarise
    rows = [{"time": "", "elapsed_s": float(i), "rpm": 800.0, "speed_kmh": 0.0, "map_kpa": 24.0, "load_pct": 25.0,
             "throttle_pct": 11.8, "coolant_c": 85.0, "iat_c": 33.0, "timing_deg": 17.0, "volts": 14.1,
             "fuel_lph_est": 2.1, "gps_kmh": 0.0} for i in range(10)]
    rows.append({"time": "", "elapsed_s": 14.0, "rpm": None, "speed_kmh": None, "map_kpa": None, "load_pct": None,
                 "throttle_pct": None, "coolant_c": None, "iat_c": None, "timing_deg": None, "volts": 12.7,
                 "fuel_lph_est": None, "gps_kmh": 0.0})
    res = summarise(rows)
    assert res["volts_running_min"] == 14.1
    assert not any("Voltage dipped" in n for n in res["notes"])


def test_a_logging_gap_adds_no_distance_or_fuel():
    # 14 Dec 2026: the app went to the background at 14:29 and the next row came 20 minutes later
    # at 78 km/h. Integrating across that step invented 27 km and 0.7 L.
    from lc105.summary import summarise
    rows = [{"time": "", "elapsed_s": float(i), "rpm": 2000.0, "speed_kmh": 0.0, "map_kpa": 50.0,
             "load_pct": 50.0, "throttle_pct": 20.0, "coolant_c": 84.0, "iat_c": 40.0, "timing_deg": 20.0,
             "volts": 14.1, "fuel_lph_est": 12.0, "gps_kmh": 36.0} for i in range(60)]
    rows.append(dict(rows[-1], elapsed_s=60.0, gps_kmh=78.4))
    rows += [dict(rows[0], elapsed_s=1300.0 + i) for i in range(60)]
    res = summarise(rows)
    assert res["gaps"] == 1
    assert res["gap_min"] == round(1240 / 60, 1)
    # 119 one-second steps at 36 km/h; the 1240 s step is skipped.
    assert res["distance_km_gps"] == round(36 * 119 / 3600, 1)
    assert res["fuel_used_l_est"] == round(12 * 119 / 3600, 2)
    assert any("gap" in n for n in res["notes"])


def test_lugging_below_idle_is_not_a_charging_fault():
    # 14 Dec 2026 21:47: 496 rpm in 4th at 13 km/h with the headlights on read 12.7 V.
    from lc105.summary import summarise
    rows = [{"time": "", "elapsed_s": float(i), "rpm": 1500.0, "speed_kmh": 0.0, "map_kpa": 40.0,
             "load_pct": 40.0, "throttle_pct": 16.0, "coolant_c": 83.0, "iat_c": 37.0, "timing_deg": 18.0,
             "volts": 14.0, "fuel_lph_est": 6.0, "gps_kmh": 30.0} for i in range(10)]
    rows.append(dict(rows[0], elapsed_s=10.0, rpm=496.0, volts=12.7, gps_kmh=13.0))
    res = summarise(rows)
    assert res["volts_running_min"] == 14.0
    assert not any("Voltage dipped" in n for n in res["notes"])
