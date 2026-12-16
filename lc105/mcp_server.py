"""MCP server: lets Claude, or any app that speaks MCP, read the truck.

Run it:  python -m lc105.mcp_server --port COM5     (or --demo, --tcp host:port)
It speaks MCP over stdio, so an app such as Claude Desktop or Claude Code starts it for you.

Read-only on purpose. It can read codes, live data and logs, and start or stop a drive log.
It cannot clear codes, run actuator tests or write anything to the engine computer.
Controls (locks, lights) come later, through the ESP32 box, with a tap on the phone to confirm.
"""
from __future__ import annotations

import argparse
import os
import threading
from datetime import datetime
from pathlib import Path

from lc105 import logger, pids
from lc105 import summary as summ
from lc105.elm import Elm327, ElmError
from lc105.safety import check_raw
from lc105.scanner import Scanner

try:  # mcp 2.x
    from mcp.server.mcpserver import MCPServer as _Server
    from mcp.server.mcpserver.exceptions import ToolError
except ImportError:  # mcp 1.x
    from mcp.server.fastmcp import FastMCP as _Server
    from mcp.server.fastmcp.exceptions import ToolError
try:
    from mcp.types import ToolAnnotations
except ImportError:  # very old mcp
    ToolAnnotations = None

REPO_LOGS = Path(__file__).resolve().parent.parent / "logs"

INSTRUCTIONS = """\
Tools for Karl's 1999 Toyota Land Cruiser 105: 1FZ-FE 4.5 L petrol, 5-speed manual, right-hand
drive, push-button start. Read-only: you can read fault codes, live data and drive logs; you cannot
clear codes or control anything.

- Call truck_status first. If 'source' is 'demo truck', say the numbers are pretend.
- Ignition must be ON for the truck to answer (push start: press the button twice, foot off the brake).
- No O2 sensors: fuel trims are always 'not used'. That is normal for this truck.
- Known faults: P0110 intake air temperature (intermittent; -40 °C reading = open circuit) and
  P0500 speed signal (the ECU reads 0 km/h while driving; the speedometer works). Distance from the
  ECU is wrong while P0500 is present.
- Fuel use is an estimate from RPM, MAP and intake temperature (no MAF), not a measurement.
- Never ask Karl to look at a screen or answer questions while he is driving. Start a log before
  he drives; summarise it after.
- Explain what a reading means for this truck and give the next practical check.
"""

READINGS = {**{p.key: (p.name, p.unit) for p in pids.PIDS.values()},
            "volts": ("Battery voltage", "V"), "fuel_lph_est": ("Fuel use (estimate)", "L/h")}


def _labelled(values: dict) -> dict:
    out = {}
    for k, v in values.items():
        if k not in READINGS:
            continue
        name, unit = READINGS[k]
        note = None
        if k in ("stft_pct", "ltft_pct") and v is None:
            note = "not used: no O2 sensor on this truck"
        elif k == "iat_c" and pids.iat_is_fault(v):
            note = "sensor circuit fault reading (P0110)"
        out[k] = {"name": name, "value": v, "unit": unit, **({"note": note} if note else {})}
    return out


class Truck:
    """One connection to the adapter, shared by all tools, reconnecting after errors."""

    def __init__(self, opener, source: str, logs_dir: Path):
        self.opener = opener
        self.source = source
        self.logs_dir = logs_dir
        self.sc: Scanner | None = None
        self.info: dict = {}
        self.lock = threading.RLock()
        self.log_thread: threading.Thread | None = None
        self.log_stop = threading.Event()
        self.log_path: Path | None = None
        self.log_rows = 0
        self.latest: dict = {}

    def scanner(self) -> Scanner:
        if self.sc is None:
            sc = self.opener()
            self.info = sc.connect()
            self.sc = sc
        return self.sc

    def run(self, fn):
        if self.logging:
            raise ToolError("A drive log is running and is using the adapter. Stop it first "
                               "(stop_drive_log), or use live_readings, which reads from the log.")
        with self.lock:
            try:
                return fn(self.scanner())
            except (ElmError, OSError) as e:
                self.drop()
                raise ToolError(str(e)) from e

    def drop(self):
        try:
            if self.sc is not None:
                self.sc.elm.t.close()
        except Exception:
            pass
        self.sc = None

    @property
    def logging(self) -> bool:
        return self.log_thread is not None and self.log_thread.is_alive()


def build(truck: Truck) -> _Server:
    server = _Server(name="rocinante-os", instructions=INSTRUCTIONS)

    def tool(read_only: bool = True):
        kwargs = {}
        if ToolAnnotations is not None:
            kwargs["annotations"] = ToolAnnotations(readOnlyHint=read_only, destructiveHint=False,
                                                    openWorldHint=False)
        try:
            return server.tool(**kwargs)
        except TypeError:
            return server.tool()

    @tool()
    def truck_status() -> dict:
        """Connect to the truck (if not already) and report the adapter, battery voltage, what the
        engine computer answers, and whether a drive log is running. Call this first."""
        status = {"source": truck.source, "logging": truck.logging,
                  "log_file": truck.log_path.name if truck.log_path else None,
                  "log_rows": truck.log_rows}
        if truck.logging:
            return {**status, **truck.info}
        info = truck.run(lambda sc: dict(truck.info, battery_v=sc.elm.voltage()))
        info["supported_readings"] = [pids.name_of(int(p, 16)) for p in info.pop("supported_pids", [])]
        return {**status, **info}

    @tool()
    def read_fault_codes(include_freeze_frame: bool = True) -> dict:
        """Read stored fault codes with what each means on this engine (Toyota manual RM619E), the
        check engine light state, and the freeze frame (engine conditions when the code was set).
        Each known code carries manual_note (when the ECU sets it and the key test values) and
        manual_url (a direct link to that manual page)."""
        def go(sc: Scanner):
            res = sc.read_codes()
            if include_freeze_frame and res["codes"]:
                ff = sc.read_freeze_frame()
                if ff:
                    ff["values"] = _labelled(ff["values"])
                res["freeze_frame"] = ff
            return res
        return {"source": truck.source, **truck.run(go)}

    @tool()
    def live_readings() -> dict:
        """One snapshot of every live reading: rpm, speed, manifold pressure, load, throttle,
        coolant and intake temperature, timing, battery voltage and estimated fuel use. While a drive
        log is running, returns the latest logged values instead of using the adapter."""
        if truck.logging:
            return {"source": truck.source, "from_running_log": True,
                    "elapsed_s": truck.latest.get("elapsed_s"), "readings": _labelled(truck.latest)}
        snap = truck.run(lambda sc: sc.snapshot())
        return {"source": truck.source, "from_running_log": False, "readings": _labelled(snap)}

    @tool(read_only=False)
    def start_drive_log(minutes: float | None = None) -> dict:
        """Start recording a drive to a CSV file in the background (about one row a second on the
        real truck). Start it while parked; it runs hands-free. Stops by itself after `minutes` if
        given, otherwise when stop_drive_log is called."""
        if truck.logging:
            return {"started": False, "reason": "A log is already running.", "log_file": truck.log_path.name}
        with truck.lock:
            try:
                sc = truck.scanner()
            except (ElmError, OSError) as e:
                truck.drop()
                raise ToolError(str(e)) from e
            truck.logs_dir.mkdir(parents=True, exist_ok=True)
            truck.log_path = truck.logs_dir / f"drive_{datetime.now():%Y%m%d_%H%M%S}.csv"
            truck.log_stop.clear()
            truck.log_rows = 0
            truck.latest = {}

            def on_row(latest):
                truck.latest = latest
                truck.log_rows += 1

            def worker():
                with truck.lock:
                    try:
                        logger.record(sc, truck.log_path, minutes=minutes, echo=None,
                                      stop_event=truck.log_stop, on_row=on_row)
                    except (ElmError, OSError):
                        truck.drop()

            truck.log_thread = threading.Thread(target=worker, daemon=True)
            truck.log_thread.start()
        return {"started": True, "log_file": truck.log_path.name, "minutes": minutes}

    @tool(read_only=False)
    def stop_drive_log() -> dict:
        """Stop the running drive log and return its summary."""
        if not truck.logging:
            return {"stopped": False, "reason": "No log is running.",
                    "last_log_file": truck.log_path.name if truck.log_path else None}
        truck.log_stop.set()
        truck.log_thread.join(timeout=15)
        res = summ.summarise(summ.load(truck.log_path))
        return {"stopped": True, "log_file": truck.log_path.name, "summary": res}

    @tool()
    def list_drive_logs() -> list[dict]:
        """List saved drive logs, newest first."""
        files = sorted(truck.logs_dir.glob("*.csv"), key=lambda p: p.stat().st_mtime, reverse=True)
        return [{"file": p.name, "size_kb": round(p.stat().st_size / 1024, 1),
                 "modified": datetime.fromtimestamp(p.stat().st_mtime).isoformat(timespec="minutes")}
                for p in files]

    @tool()
    def summarize_drive_log(file_name: str, fuel_scale: float = 1.0) -> dict:
        """Summarise a saved drive log: warm-up, idle, charging voltage, estimated fuel used, and
        checks for the known faults (P0110 intake temperature dropouts, P0500 lost speed signal).
        `fuel_scale` is the calibration from fill-ups (1.0 until calibrated)."""
        path = (truck.logs_dir / Path(file_name).name).resolve()
        if path.parent != truck.logs_dir.resolve() or not path.is_file():
            raise ToolError(f"No log called {file_name!r}. Use list_drive_logs.")
        return {"file": path.name, **summ.summarise(summ.load(path), fuel_scale=fuel_scale)}

    @tool()
    def send_read_only_request(command: str) -> dict:
        """Send one raw read-only request to the engine computer (e.g. '010C', '13FF00', 'ATRV') and
        return the adapter's reply lines. Writing, control and clearing requests are refused."""
        why = check_raw(command)
        if why:
            return {"refused": True, "reason": why}
        cmd = command.replace(" ", "").upper()
        return {"command": cmd, "reply": truck.run(lambda sc: sc.elm.send(cmd, timeout=6.0))}

    return server


def make_truck(args) -> Truck:
    logs_dir = Path(args.logs).resolve() if args.logs else REPO_LOGS
    if args.demo or os.environ.get("LC105_DEMO") == "1":
        from lc105.demo import DemoTransport, DemoTruck

        def opener():
            t = DemoTruck()
            # Real-time pace, like the K-line (~0.11 s a request), so demo logs look real.
            sc = Scanner(Elm327(DemoTransport(t, delay=DemoTruck.REQUEST_S)))
            sc.clock = t.t
            return sc
        return Truck(opener, "demo truck", logs_dir)
    if args.tcp:
        from lc105.transport import TcpTransport

        host, _, port = args.tcp.partition(":")
        return Truck(lambda: Scanner(Elm327(TcpTransport(host, int(port or 35000)))), f"tcp {args.tcp}", logs_dir)
    port = args.port or os.environ.get("LC105_PORT")
    if not port:
        raise SystemExit("Give --port COM5 (or set LC105_PORT), --tcp host:port, or --demo.")
    from lc105.transport import SerialTransport

    return Truck(lambda: Scanner(Elm327(SerialTransport(port, args.baud))), f"adapter on {port}", logs_dir)


def main(argv: list[str] | None = None) -> None:
    p = argparse.ArgumentParser(prog="python -m lc105.mcp_server", description="Land Cruiser MCP server (stdio)")
    p.add_argument("--port")
    p.add_argument("--baud", type=int, default=38400)
    p.add_argument("--tcp")
    p.add_argument("--demo", action="store_true")
    p.add_argument("--logs", help="folder for drive logs (default: the repo's logs folder)")
    args = p.parse_args(argv)
    build(make_truck(args)).run()


if __name__ == "__main__":
    main()
