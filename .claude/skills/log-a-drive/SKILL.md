---
name: log-a-drive
description: Record a drive to CSV and explain what it shows. Use when Karl wants to log a trip, check how the engine behaves, or look at an existing log in logs/.
---

# Log a drive

## Before driving (parked)

1. Engine running or ignition ON, laptop on the seat or a phone hotspot nearby, adapter paired.
2. `python -m lc105 --port COM5 log` (add `--minutes 30` to stop by itself).
   It prints a line a second and saves to `logs/drive_YYYYMMDD_HHMMSS.csv`.
3. Then drive. **Karl doesn't touch the laptop while moving.** Stop with Ctrl+C when parked.

## After

1. `python -m lc105 summary logs/drive_....csv` (or `--json`).
2. Explain in plain words:
   - Warm-up: how long to reach 80 °C; max coolant (should settle about 82–84 °C).
   - Idle: rpm and MAP when warm (about 650–700 rpm, 27–31 kPa).
   - Charging: 14.0–14.1 V running. Below 13.2 or above 14.8 is worth a look.
   - The notes: P0110 dropouts and the P0500 "working but 0 km/h" share. Say whether they got
     better or worse than the last log.
   - Fuel: estimated litres and L/h. Say it's an estimate (see `fuel-use`).
3. For anything odd, open the CSV around that time (the `elapsed_s` column) and look at the
   rows. Coolant and IAT are read every 5th row, so their cells are blank in between; that's normal.

The CSV columns: time, elapsed_s, rpm, speed_kmh, map_kpa, load_pct, throttle_pct, coolant_c,
iat_c, timing_deg, volts, fuel_lph_est.
