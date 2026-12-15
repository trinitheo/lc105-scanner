"""Read a drive log and say what it shows, including the two known faults."""
from __future__ import annotations

import csv
from pathlib import Path
from statistics import median

from lc105.pids import iat_is_fault

GAP_S = 15.0        # a longer step between rows means logging stopped for a while
RUNNING_RPM = 600   # bottom of the manual's idle range


def _f(v):
    try:
        return float(v)
    except (TypeError, ValueError):
        return None


def load(path: str | Path) -> list[dict]:
    with open(path, newline="", encoding="utf-8") as fh:
        return [{k: (_f(v) if k != "time" else v) for k, v in row.items()} for row in csv.DictReader(fh)]


def summarise(rows: list[dict], fuel_scale: float = 1.0) -> dict:
    if not rows:
        return {"rows": 0, "notes": ["The log is empty."]}
    out: dict = {"rows": len(rows)}
    t = [r["elapsed_s"] or 0 for r in rows]
    out["duration_min"] = round((t[-1] - t[0]) / 60, 1)

    def col(k):
        return [r[k] for r in rows if r.get(k) is not None]

    rpm, cool, volts = col("rpm"), col("coolant_c"), col("volts")
    out["rpm_max"] = max(rpm) if rpm else None
    if cool:
        out["coolant_start_c"], out["coolant_max_c"], out["coolant_end_c"] = cool[0], max(cool), cool[-1]
        warm = next((r["elapsed_s"] for r in rows if (r.get("coolant_c") or 0) >= 80), None)
        out["warmup_to_80c_min"] = None if warm is None else round((warm - t[0]) / 60, 1)
    if volts:
        out["volts_min"], out["volts_max"] = min(volts), max(volts)

    idle = [r for r in rows if r.get("rpm") and r["rpm"] < 1000 and (r.get("throttle_pct") or 0) < 15]
    if idle:
        out["idle_rpm_median"] = round(median(r["rpm"] for r in idle))
        maps = [r["map_kpa"] for r in idle if r.get("map_kpa") is not None]
        out["idle_map_kpa_median"] = round(median(maps)) if maps else None

    notes = []
    # P0110: intake air temperature dropping out (-40 open, 140+ short).
    iat_rows = [r for r in rows if "iat_c" in r and r["iat_c"] is not None]
    bad_iat = [r for r in iat_rows if iat_is_fault(r["iat_c"])]
    out["iat_dropouts"] = len(bad_iat)
    if bad_iat:
        notes.append(f"Intake air temp read -40/140+ {len(bad_iat)} times out of {len(iat_rows)}: "
                     "the IAT circuit is opening or shorting (P0110). Wiggle-test the sensor plug.")

    # P0500 with GPS (logs from the phone app): GPS says moving, the ECU says 0 km/h.
    gps_moving = [r for r in rows if r.get("gps_kmh") is not None and r["gps_kmh"] > 10]
    gps_zero = [r for r in gps_moving if r.get("speed_kmh") is not None and r["speed_kmh"] == 0]
    if gps_moving:
        out["gps_moving_rows"] = len(gps_moving)
        out["gps_moving_rows_ecu_zero"] = len(gps_zero)
        if len(gps_zero) / len(gps_moving) > 0.3:
            pct = round(100 * len(gps_zero) / len(gps_moving))
            notes.append(f"While GPS showed the truck moving ({len(gps_moving)} rows), the ECU saw 0 km/h {pct}% "
                         "of the time: the speed signal from the cluster is not reaching it (P0500).")

    # P0500 without GPS: engine clearly driving the truck but the ECU sees 0 km/h.
    driving = [r for r in rows if (r.get("rpm") or 0) > 1500 and (r.get("load_pct") or 0) > 35]
    zero_speed = [r for r in driving if (r.get("speed_kmh") or 0) == 0]
    out["driving_rows"] = len(driving)
    out["driving_rows_with_zero_speed"] = len(zero_speed)
    if not gps_moving and driving and len(zero_speed) / len(driving) > 0.3:
        pct = round(100 * len(zero_speed) / len(driving))
        notes.append(f"While the engine was working ({len(driving)} rows), the ECU saw 0 km/h {pct}% of the time: "
                     "the speed signal from the cluster is not reaching it (P0500).")

    # Gear: with the GPS speed (the ECU reads 0 on P0500), engine rpm per km/h is fixed for a
    # gear. The median over moving rows gives the ratio of the gear the drive spent most time in.
    ratios = [r["rpm"] / r["gps_kmh"] for r in rows
              if r.get("rpm") and r.get("gps_kmh") and r["rpm"] >= 900 and r["gps_kmh"] >= 15]
    if ratios:
        out["rpm_per_kmh_median"] = round(median(ratios), 1)
        out["rpm_per_kmh_rows"] = len(ratios)

    # Fuel and distance: integrate over time, but only across normal steps. A step longer than
    # GAP_S means the phone stopped logging for a while (app in the background, Bluetooth stall):
    # nothing is known about that stretch, so it is left out and reported as a gap.
    litres = km = gkm = 0.0
    logged_s = gap_s = 0.0
    gaps = 0
    for a, b in zip(rows, rows[1:]):
        if b["elapsed_s"] is None or a["elapsed_s"] is None:
            continue
        dt = b["elapsed_s"] - a["elapsed_s"]
        if dt <= 0:
            continue
        if dt > GAP_S:
            gaps += 1
            gap_s += dt
            continue
        logged_s += dt
        if a.get("fuel_lph_est") is not None:
            litres += a["fuel_lph_est"] * fuel_scale * dt / 3600
        km += (a.get("speed_kmh") or 0) * dt / 3600
        gkm += (a.get("gps_kmh") or 0) * dt / 3600
    out["logged_min"] = round(logged_s / 60, 1)
    out["gaps"] = gaps
    out["gap_min"] = round(gap_s / 60, 1)
    if gaps:
        notes.append(f"The log has {gaps} gap(s) totalling {gap_s / 60:.1f} min with no readings (the phone stopped "
                     "logging, usually because the app went to the background): distance and fuel cover only the "
                     "logged part.")
    out["fuel_used_l_est"] = round(litres, 2)
    hours = logged_s / 3600
    out["fuel_avg_lph_est"] = round(litres / hours, 2) if hours > 0 else None
    out["distance_km_from_ecu"] = round(km, 1)
    has_gps = any(r.get("gps_kmh") is not None for r in rows)
    if has_gps:
        out["distance_km_gps"] = round(gkm, 1)
        if litres > 0.05 and gkm > 0.5:
            out["km_per_litre_est"] = round(gkm / (litres), 1)
    elif zero_speed:
        notes.append("Distance and km/L from the ECU are not reliable while P0500 is present; "
                     "log with the phone app so GPS gives the distance.")
    # Only readings taken with the engine running at idle speed or above count: after switch-off
    # the adapter still reads the battery (12.4-12.8 V at rest is healthy), and when the engine is
    # lugged below idle (500 rpm with the lights on) the alternator turns too slowly to charge fully.
    # Neither is a charging fault. The manual's idle is 600-700 rpm.
    running = [r["volts"] for r in rows if r.get("volts") is not None and (r.get("rpm") or 0) >= RUNNING_RPM]
    if running:
        out["volts_running_min"] = min(running)
    if running and min(running) < 13.2:
        notes.append(f"Voltage dipped to {min(running)} V with the engine running: check the alternator and battery.")
    if volts and max(volts) > 14.8:
        notes.append(f"Voltage reached {max(volts)} V: possible overcharging.")
    out["notes"] = notes
    return out
