# The truck

- 1999 Toyota Land Cruiser **FZJ105** (model plate FZJ105 GNMNK), general / Middle East spec.
- **1FZ-FE** 4.5 L straight-six petrol, MAP-based EFI, three ignition coils with igniters, no O2 sensors.
- 5-speed **manual**, transfer case H2/H4/N/L4. Right-hand drive.
- BANVIE keyless kit: push start, alarm, remote locks. Key cylinder removed; no transponder chip,
  so no immobiliser. **No clutch switch in the start circuit yet.**
- Instrument cluster reads MPH first with km/h inside.

## Reference manuals

Toyota repair manual RM619E (1FZ-FE supplement) and wiring diagram EWD342E, hosted at
https://lc100e.github.io. Every page has its own PDF: DI-28 is
https://lc100e.github.io/pdf/rm/rm619e/m_di_0028.pdf (`dtc.manual_url`). The `codes` command and
the app show that link and a short note of the page's key values for each code. Useful pages:
- DI-4 pre-check, DTC check, blink codes
- DI-16/17 DTC chart
- DI-28 P0110 intake air temperature circuit (sensor resistance: 2–3 kΩ at 20 °C, 0.2–0.4 kΩ at 80 °C)
- DI-56 P0500 vehicle speed sensor (SPD at E14 should read 9–14 V with ignition on, connector off)
- DI-68 P1300/P1310/P1320 igniter circuits

## Known faults

| Fault | Status | Where to look |
|---|---|---|
| P0110 IAT circuit | Intermittent | Plug on the air cleaner lid; Y-B (THA) and BR-W (E2) |
| P0500 speed signal | Present; speedometer works | Cluster C16 pin 19 → IU1 pin 18 → engine ECU E14 pin 9 (SPD, violet). Plug behind the glovebox |
| P1300/1310/1320 igniters | Seen once, Jul 2025 | Cleared since; watch for return |
| Fuel gauge | Sender float sticks | Sender under the back seat; cluster tilt sensor was loose, now refitted |
| Oil pressure gauge | Dead | Sender suspected |
| Odometer LCD | Unreadable | Polarizer film cooked; screen likely fine |
| Fuel use high | Unknown | Log drives and calibrate the estimate |
