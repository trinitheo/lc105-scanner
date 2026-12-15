---
name: fuel-use
description: Estimate and calibrate the truck's fuel use from logs and fill-ups. Use when Karl asks how much fuel he's using, why consumption is high, or wants to track fill-ups.
---

# Fuel use

The ECU reports no fuel rate and there is no MAF, so the tool estimates fuel from RPM, MAP and
intake temperature (see `docs/readings.md`). It needs calibrating against real fill-ups.

## Calibrate

1. Fill the tank (same pump, to the first click). Note it.
2. Log **every** drive until the next fill-up (`log-a-drive`), start to finish. Missing drives
   spoil the number. Check each summary's `gaps` / `gap_min`: a log with gaps (app build 9 and
   older lost logging whenever the phone locked) under-counts both km and litres.
3. Fill to the first click again. Litres bought = fuel used.
4. Add up `fuel_used_l_est` across those logs (`summary --json`). Calibration scale =
   litres bought ÷ estimated litres. Save it in `logs/fuel_scale.txt`.
5. From then on: `python -m lc105 summary <log> --fuel-scale <scale>`.

Karl usually buys by money (TT$80 or TT$150 at about TT$5.97/L in Nov 2026), which is fine:
litres = dollars ÷ price on the pump. The fuel gauge sender sticks, so don't use the gauge.

## Reading high consumption

- Idle burns roughly 2 L/h on this engine; long warm-ups and idling in traffic add up fast.
- Compare cruise L/h between logs. A rise with the same driving points to a fault.
- Check coolant reaches 80 °C: a stuck-open thermostat keeps it rich.
- IAT dropouts (P0110) make the ECU assume 20 °C air, slightly richer in the heat.
- No O2 sensors means the ECU can't correct itself; plugs, injectors, air filter and the MAP
  sensor hose matter more than on newer trucks.
- km/L needs distance: from the odometer or phone GPS until P0500 is fixed.
