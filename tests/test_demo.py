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
