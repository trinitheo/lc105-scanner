"""Command line: python -m lc105 [connection] <command>

Connection (pick one, or set LC105_PORT):
  --port COM5            Bluetooth or USB adapter (Windows COM port, or /dev/rfcomm0 on Linux)
  --tcp 192.168.0.10:35000   Wi-Fi adapter
  --demo                 the pretend truck, no hardware needed
"""
from __future__ import annotations

import argparse
import json
import os
import sys
import time
from pathlib import Path

from lc105 import __version__, logger, pids, summary
from lc105.elm import Elm327, ElmError
from lc105.safety import check_raw
from lc105.scanner import Scanner


def _open(args) -> Scanner:
    trace = open(args.trace, "a", encoding="utf-8") if args.trace else None
    if args.demo:
        from lc105.demo import DemoTransport, DemoTruck

        truck = DemoTruck(speedup=args.demo_speed)
        sc = Scanner(Elm327(DemoTransport(truck), trace=trace))
        sc.clock = truck.t
        return sc
    elif args.tcp:
        from lc105.transport import TcpTransport

        host, _, port = args.tcp.partition(":")
        t = TcpTransport(host, int(port or 35000))
    else:
        port = args.port or os.environ.get("LC105_PORT")
        if not port:
            raise SystemExit("No adapter given. Use --port COM5 (see `python -m lc105 ports`), --tcp, or --demo.")
        from lc105.transport import SerialTransport

        t = SerialTransport(port, args.baud)
    return Scanner(Elm327(t, trace=trace))


def _print(obj, as_json: bool) -> None:
    if as_json:
        print(json.dumps(obj, indent=2, ensure_ascii=False))


def _fmt(v, unit=""):
    if v is None:
        return "n/a"
    if isinstance(v, float):
        v = round(v, 1)
    return f"{v} {unit}".strip()


def cmd_ports(args) -> int:
    from lc105.transport import find_elm_ports

    ports = find_elm_ports(args.baud)
    if not ports:
        print("No serial ports found. Pair the adapter in Bluetooth settings first (PIN 1234 or 0000).")
        return 1
    for dev, desc, is_elm in ports:
        print(f"{dev:10} {'<- ELM327 answered here' if is_elm else '':26} {desc}")
    return 0


def cmd_check(args) -> int:
    sc = _open(args)
    info = sc.connect()
    if args.json:
        _print(info, True)
        return 0
    print(f"Adapter:   {info['adapter'] or 'unknown'}")
    print(f"Battery:   {_fmt(info['battery_v'], 'V')}")
    print(f"Protocol:  {info['protocol']}")
    names = [pids.name_of(int(p, 16)) for p in info["supported_pids"]]
    print("Engine computer answers:")
    for n in names:
        print(f"  - {n}")
    return 0


def cmd_info(args) -> int:
    sc = _open(args)
    sc.connect()
    info = sc.read_ecu_info()
    if args.json:
        _print(info, True)
        return 0
    print(f"Adapter:   {info['adapter'] or 'unknown'}")
    for it in info["items"]:
        print(f"{it['label']}: {it['value']}   ({it['source']})")
    if info["note"]:
        print(info["note"])
    return 0


def cmd_codes(args) -> int:
    sc = _open(args)
    sc.connect()
    res = sc.read_codes()
    ff = sc.read_freeze_frame() if res["codes"] else None
    res["freeze_frame"] = ff
    if args.json:
        _print(res, True)
        return 0
    light = res["check_engine_light"]
    print(f"Check engine light: {'ON' if light else 'off' if light is not None else 'unknown'}"
          f"   (ECU says {res['count_reported_by_ecu']} code(s) stored)")
    if not res["codes"]:
        print("No stored fault codes.")
    for c in res["codes"]:
        print(f"\n{c['code']}  {c['meaning']}")
        if c["check"]:
            print(f"   Check: {c['check']}")
        if c["manual_page"]:
            print(f"   Manual: RM619E {c['manual_page']}   Blink code: {c['blink_code']}")
        if c.get("manual_note"):
            print(f"   Manual says: {c['manual_note']}")
        if c.get("manual_url"):
            print(f"   Page: {c['manual_url']}")
    if ff:
        print(f"\nFreeze frame (saved when {ff['set_by']} was set):")
        for k, v in ff["values"].items():
            p = pids.BY_KEY.get(k)
            print(f"   {p.name if p else k}: {_fmt(v, p.unit if p else '')}")
    return 0


def cmd_clear(args) -> int:
    if not args.yes:
        print("This erases the stored codes and freeze frame, which are evidence for diagnosis.\n"
              "Engine OFF, ignition ON, truck parked. Run again with --yes to confirm.")
        return 2
    sc = _open(args)
    sc.connect()
    ok = sc.clear_codes()
    print("Codes cleared." if ok else "The ECU did not confirm the clear. Codes may still be stored.")
    return 0 if ok else 1


def cmd_live(args) -> int:
    sc = _open(args)
    sc.connect()
    end = None if args.seconds is None else time.monotonic() + args.seconds
    try:
        while True:
            snap = sc.snapshot()
            if args.json:
                _print(snap, True)
            else:
                print("-" * 46)
                for k, v in snap.items():
                    p = pids.BY_KEY.get(k)
                    label = p.name if p else {"volts": "Battery", "fuel_lph_est": "Fuel use (estimate)"}.get(k, k)
                    unit = p.unit if p else {"volts": "V", "fuel_lph_est": "L/h"}.get(k, "")
                    note = "  (fixed: no O2 sensor)" if k in ("stft_pct", "ltft_pct") and v is None else ""
                    print(f"{label:30} {_fmt(v, unit)}{note}")
            if args.once or (end and time.monotonic() >= end):
                break
            time.sleep(args.interval)
    except KeyboardInterrupt:
        pass
    return 0


def cmd_log(args) -> int:
    sc = _open(args)
    sc.connect()
    out = Path(args.out) if args.out else logger.default_log_path(args.folder)
    print(f"Logging to {out}. Press Ctrl+C to stop.")
    n = logger.record(sc, out, minutes=args.minutes, interval=args.interval,
                      echo=None if args.quiet else print, max_rows=args.rows)
    print(f"Saved {n} rows to {out}")
    return 0


def cmd_summary(args) -> int:
    res = summary.summarise(summary.load(args.path), fuel_scale=args.fuel_scale)
    if args.json:
        _print(res, True)
        return 0
    for k, v in res.items():
        if k != "notes":
            print(f"{k:30} {v}")
    for n in res["notes"]:
        print(f"\n* {n}")
    return 0


def cmd_raw(args) -> int:
    why = check_raw(args.command)
    if why:
        print(f"Refused: {why}")
        return 2
    sc = _open(args)
    sc.connect()
    for line in sc.elm.send(args.command.replace(" ", "").upper(), timeout=6.0):
        print(line)
    return 0


def build_parser() -> argparse.ArgumentParser:
    p = argparse.ArgumentParser(prog="python -m lc105", description="Land Cruiser 105 (1FZ-FE) scanner")
    p.add_argument("--version", action="version", version=__version__)
    p.add_argument("--port", help="serial port, e.g. COM5 (or set LC105_PORT)")
    p.add_argument("--baud", type=int, default=38400)
    p.add_argument("--tcp", help="Wi-Fi adapter host:port")
    p.add_argument("--demo", action="store_true", help="use the pretend truck")
    p.add_argument("--demo-speed", type=float, default=1.0, help="demo clock speed-up")
    p.add_argument("--trace", help="append every adapter command and reply to this file")
    p.add_argument("--json", action="store_true", help="machine-readable output")
    sub = p.add_subparsers(dest="cmd", required=True)

    sub.add_parser("ports", help="list serial ports and find the adapter").set_defaults(fn=cmd_ports)
    sub.add_parser("check", help="connect and show what the engine computer answers").set_defaults(fn=cmd_check)
    sub.add_parser("codes", help="read stored fault codes and freeze frame").set_defaults(fn=cmd_codes)
    sub.add_parser("info", help="ECU part number, calibration ID and VIN, if it gives them").set_defaults(fn=cmd_info)
    c = sub.add_parser("clear", help="erase fault codes (asks first)")
    c.add_argument("--yes", action="store_true")
    c.set_defaults(fn=cmd_clear)
    lv = sub.add_parser("live", help="show live readings")
    lv.add_argument("--once", action="store_true")
    lv.add_argument("--seconds", type=float)
    lv.add_argument("--interval", type=float, default=1.0)
    lv.set_defaults(fn=cmd_live)
    lg = sub.add_parser("log", help="record a drive to CSV")
    lg.add_argument("--minutes", type=float)
    lg.add_argument("--rows", type=int, help="stop after this many rows")
    lg.add_argument("--out")
    lg.add_argument("--folder", default="logs")
    lg.add_argument("--interval", type=float, default=0.0)
    lg.add_argument("--quiet", action="store_true")
    lg.set_defaults(fn=cmd_log)
    sm = sub.add_parser("summary", help="summarise a drive log")
    sm.add_argument("path")
    sm.add_argument("--fuel-scale", type=float, default=1.0, help="calibration from fill-ups")
    sm.set_defaults(fn=cmd_summary)
    r = sub.add_parser("raw", help="send one read-only command")
    r.add_argument("command")
    r.set_defaults(fn=cmd_raw)
    return p


def main(argv: list[str] | None = None) -> int:
    args = build_parser().parse_args(argv)
    try:
        return args.fn(args)
    except ElmError as e:
        print(f"Error: {e}", file=sys.stderr)
        return 1
