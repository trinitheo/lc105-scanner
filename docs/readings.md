# Readings and what normal looks like on this truck

Normal values are from Karl's own Car Scanner logs unless marked "manual".

| Reading | PID | Formula | Normal on this truck |
|---|---|---|---|
| Check engine light, code count | 01 | bit 7, bits 0–6 | Light off, 0 codes when healthy |
| Engine load | 04 | A×100/255 % | ~27 % at warm idle |
| Coolant temperature | 05 | A−40 °C | 82–84 °C warm |
| Fuel trims (short, long) | 06, 07 | (A−128)×100/128 % | Always raw 00: **no O2 sensors**, shown as n/a |
| Manifold pressure (MAP) | 0B | A kPa | ~99 kPa key on, engine off (that's the air pressure where it was parked); 27–31 kPa at idle |
| Engine speed | 0C | (256A+B)/4 rpm | Manual: 600–700 at warm idle in neutral, A/C and accessories off (RM619E DI-14). Dec 2026 logs: ~805 warm idle, A/C state unknown; ~900+ cold |
| Vehicle speed (ECU's view) | 0D | A km/h | Mostly 0 while P0500 is present |
| Ignition timing | 0E | A/2−64 ° | Manual: 0–13° BTDC at idle, same conditions (DI-14); 3° with TC–CG bridged. Mar 2026: ~5° at idle. Dec 2026: 16.5–17.5° at warm idle, to be rechecked with A/C off |
| Intake air temperature | 0F | A−40 °C | Around air temperature or a bit above; **−40 = open circuit, 140+ = short (manual DI-28)** |
| Throttle position | 11 | A×100/255 % | 11.8–12.2 % closed; ~78 % wide open |
| Battery (adapter) | ATRV | V | 12.3–12.6 engine off; 14.0–14.1 running |

## The fuel estimate

There is no MAF and no fuel-rate PID, so `fuel_lph_est` is worked out "speed-density" style:
air mass from RPM, MAP and intake temperature (4.477 L, volumetric efficiency 0.80), fuel at
14.7:1, petrol at 0.745 kg/L. Without O2 sensors the real mixture may be richer, so treat it as
an estimate and calibrate it: log a few drives between fill-ups, compare litres bought with
`fuel_used_l_est`, and pass the ratio as `summary --fuel-scale`. When the IAT drops out, the
estimate uses 30 °C instead of −40.

Distance from the ECU's speed is wrong while P0500 is present. Logs from the phone app carry the GPS speed (`gps_kmh`), which the summary uses for distance, km/L and the P0500 check.
