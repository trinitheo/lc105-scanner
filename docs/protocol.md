# How the 1FZ-FE engine computer talks

Everything here was seen working on this truck in Car Scanner's logs (Jul 2025 to Nov 2026).

## The link

| | |
|---|---|
| Connector | DLC3 under the dash. Pin 7 K-line (SIL), pin 4 chassis ground (CG), pin 5 signal ground, pin 16 battery +12 V. Pin 13 is TC (blink codes). |
| Protocol | ISO 14230-4 (KWP2000), 5-baud wake-up |
| Wake-up address | 0x13 (`ATIIA13`) |
| K-line speed | 9600 baud (`ATIB96`), not the usual 10400 |
| Header | `81 13 F1`: to the engine ECU (13) from the tool (F1) (`ATSH8113F1`) |
| Adapter | ELM327 v1.5 clone, Bluetooth Classic, shows as "OBDII" |

The first request after setup triggers the wake-up. The adapter prints `BUS INIT: ...OK` and
it takes 2–3 s. `BUS INIT: ...ERROR` almost always means the ignition is off.

## Reply format (headers on)

```
86 F1 13 41 00 9E 3E 80 00 27
|  |  |  |_______________| `- checksum: low byte of the sum of everything before it
|  |  |  `- data: 41 = reply to mode 01, PID 00, then the supported mask
|  |  `- from 13 (engine ECU)
|  `- to F1 (tool)
`- 0x80 + data length (6)
```

## What it answers

| Request | Reply | Notes |
|---|---|---|
| `0100` | `41 00 9E 3E 80 00` | Supports 01 04 05 06 07 0B 0C 0D 0E 0F 11; nothing above 20 |
| `01xx` | `41 xx A [B]` | Live data, see `readings.md`. Adding `1` (`010C1`) makes the adapter stop after one reply: faster |
| `0101` | `41 01 A` | Only one byte: bit 7 = check engine light, bits 0–6 = number of codes |
| `03` | NO DATA | **Standard code read does not work on this ECU** |
| `13FF00` | `53 h l h l h l` | KWP2000 read codes: up to three 2-byte codes per frame, padded `00 00`; more frames if more codes |
| `020200` | `42 02 00 h l` | Code that stored the freeze frame (`00 00` = none) |
| `020000` | `42 00 00 5E 3A 00 00` | Freeze frame holds 02 04 05 06 07 0B 0C 0D 0F |
| `02xx00` | `42 xx 00 A [B]` | Freeze frame value |
| `ATRV` | `14.0V` | Battery voltage at pin 16 (adapter's own reading) |

Things Car Scanner tried that this ECU ignores (NO DATA): modes 06, 09, 0A; KWP 17, 18, 19,
1A 90, 21xx, 22F190. So there is no VIN, no Toyota enhanced data and no on-board monitor results
through this route.

## Clearing codes

Untested on this truck. The tool sends KWP `14FF00` (ClearDiagnosticInformation) and expects
`54`; if that fails it tries OBD `04` and expects `44`. Removing the EFI fuse for 10 s also clears
them. Only clear when Karl asks.

## Blink codes (no tool at all)

Toyota's fallback: with the ignition ON, bridge DLC3 TC (pin 13) and CG (pin 4); the CHK ENG light
blinks two-digit codes (P0110 = 24, P0500 = 42). See RM619E DI-4.
