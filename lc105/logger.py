"""Record a drive to CSV, one row about every second on the real truck."""
from __future__ import annotations

import csv
import time
from datetime import datetime
from pathlib import Path

from lc105 import pids
from lc105.scanner import Scanner

COLUMNS = ["time", "elapsed_s", "rpm", "speed_kmh", "map_kpa", "load_pct", "throttle_pct",
           "coolant_c", "iat_c", "timing_deg", "volts", "fuel_lph_est", "gps_kmh"]
# gps_kmh is filled in by the phone app (the laptop has no GPS); it stays empty here.


def default_log_path(folder: str = "logs") -> Path:
    Path(folder).mkdir(parents=True, exist_ok=True)
    return Path(folder) / f"drive_{datetime.now():%Y%m%d_%H%M%S}.csv"


def record(scanner: Scanner, out: Path, minutes: float | None = None, interval: float = 0.0,
           slow_every: int = 5, echo=print, max_rows: int | None = None,
           stop_event=None, on_row=None) -> int:
    """Log until Ctrl+C, `minutes`, `max_rows` or `stop_event` is set. Returns rows written.

    `on_row(latest)` is called after each row with the latest value of every reading
    (used by the MCP server to answer "what's the truck doing" while a log runs).
    """
    fast = [p for p in pids.FAST if p in scanner.supported or not scanner.supported]
    slow = [p for p in pids.SLOW if p in scanner.supported or not scanner.supported]
    clock = getattr(scanner, "clock", time.monotonic)  # the demo truck has its own clock
    start = clock()
    last: dict = {}
    rows = 0
    with open(out, "w", newline="", encoding="utf-8") as fh:
        w = csv.DictWriter(fh, fieldnames=COLUMNS)
        w.writeheader()
        try:
            while True:
                elapsed = clock() - start
                if minutes is not None and elapsed >= minutes * 60:
                    break
                if max_rows is not None and rows >= max_rows:
                    break
                if stop_event is not None and stop_event.is_set():
                    break
                vals = scanner.read_many(fast)
                if rows % slow_every == 0:
                    vals.update(scanner.read_many(slow))
                    vals["volts"] = scanner.elm.voltage()
                last.update(vals)
                vals["fuel_lph_est"] = pids.fuel_rate_lph(last.get("rpm"), last.get("map_kpa"), last.get("iat_c"),
                                                          throttle_pct=last.get("throttle_pct"))
                # Slow readings are written only on the rows where they were read, so a
                # summary counts each real reading once.
                row = {"time": datetime.now().isoformat(timespec="seconds"), "elapsed_s": round(elapsed, 1)}
                row.update({k: vals.get(k) for k in COLUMNS[2:]})
                w.writerow(row)
                fh.flush()
                rows += 1
                if on_row:
                    on_row({**last, "fuel_lph_est": vals["fuel_lph_est"], "elapsed_s": row["elapsed_s"]})
                if echo:
                    echo(f"{row['elapsed_s']:>7}s  rpm {row['rpm']}  speed {row['speed_kmh']}  "
                         f"MAP {row['map_kpa']}  coolant {last.get('coolant_c')}  IAT {last.get('iat_c')}  "
                         f"fuel~{row['fuel_lph_est']} L/h")
                if interval:
                    time.sleep(interval)
        except KeyboardInterrupt:
            pass
    return rows
