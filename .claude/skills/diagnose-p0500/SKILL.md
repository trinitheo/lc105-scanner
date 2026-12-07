---
name: diagnose-p0500
description: Find why the engine ECU loses the vehicle speed signal (P0500) while the speedometer works. Use when P0500 is stored or the ECU's speed reads 0 while driving.
---

# P0500: vehicle speed signal

The speed sensor feeds the **combination meter**, and the meter passes a speed signal on to the
engine ECU. The speedometer works, so the sensor is fine; the loss is on the meter → ECU leg:
**cluster C16 pin 19 → junction IU1 pin 18 → engine ECU E14 pin 9 (SPD), violet wire** (EWD342E,
RM619E DI-56).

## 1. Confirm with a log (needs a short drive)

1. `python -m lc105 --port COM5 log --minutes 10` before driving; drive normally.
2. `summary` the log. The note gives the share of "engine working but 0 km/h" rows.
   Near 100 % = no signal at all; some = intermittent (connection, chafed wire).

## 2. Voltage at the ECU (parked, meter)

Glovebox door off, unplug **E14** from the engine ECU, ignition ON.
Measure E14 pin 9 (SPD) to body ground: **9–14 V = OK** (the meter's pull-up is reaching the ECU).
- OK → the wiring is fine; plug E14 back, check its pins, then suspect the ECU input.
- No voltage → open between the meter and the ECU: go to step 3.

## 3. The wire (ignition OFF)

- Continuity C16 pin 19 to E14 pin 9: near 0 Ω. Open → find the break (IU1 junction, old splices
  under the dash from the previous alarm install are prime suspects).
- E14 pin 9 to ground: must be open (1 MΩ or more). Continuity → a short to ground; find it.

## 4. The cluster

If the wire is good but E14 pin 9 still has no voltage with the cluster connected, suspect the
cluster's speed output: its plug C16 (green corrosion, pushed-back pin 19) or its board. It reads
MPH first, which is unusual for a Middle East truck, so it's worth checking its part number
against the FZJ105 one in case it was swapped at some point.

## After

Clear only if Karl asks, drive twice, and confirm in a log that `speed_kmh` follows the speedometer.
Once it works, the fuel summary can give km/L.
