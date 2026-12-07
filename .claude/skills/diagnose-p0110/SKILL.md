---
name: diagnose-p0110
description: Track down the intermittent intake air temperature fault (P0110) with live data and a meter. Use when P0110 is stored or the IAT reading drops to -40 or jumps.
---

# P0110: intake air temperature circuit

The sensor is in the air cleaner lid. Its plug has two wires: **Y-B** to ECU terminal THA and
**BR-W** to E2 (sensor ground). The ECU sets P0110 when the circuit is open or shorted for 0.5 s
and then assumes 20 °C (RM619E DI-28). On the live reading: **−40 °C = open, 140 °C or more = short.**

## 1. Wiggle test (5 minutes, engine idling, parked)

1. `python -m lc105 --port COM5 live --interval 0.5` and watch "Intake air temperature".
2. Karl wiggles the plug at the air cleaner lid, then the harness a little further back.
3. If it jumps to −40 (or 140+) while wiggling, the fault is right there: plug, terminals or
   the wire at that spot.

## 2. If the wiggle finds it: the plug

Engine off. Unplug, look for green corrosion, a pushed-back pin or a cracked latch. Clean with
contact cleaner, gently tighten the female terminals, plug back until it clicks. Repeat the wiggle test.

## 3. Sensor itself (meter, plug off)

Resistance across the sensor's two pins: **2–3 kΩ at 20 °C, 0.2–0.4 kΩ at 80 °C**. In Trinidad heat
(~30–35 °C) expect roughly 1.3–2 kΩ. Way off or open → replace the sensor.

## 4. Wiring to the ECU (if sensor and plug are fine)

- Plug off, ignition ON, bridge the two harness-side pins with a paper clip: live IAT should read
  **140 °C or more**. If it does, the wiring and ECU are fine and the fault was the sensor/plug.
- If not: check continuity Y-B and BR-W from the plug to the ECU (E12 connector behind the
  glovebox: THA and E2). Look for chafing where the harness runs over the engine.

## After

Clear only if Karl asks (see `read-codes`), then log two drives and check `iat_dropouts` is 0.
