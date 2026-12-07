# Rocinante OS

The software side of Karl's 1999 Land Cruiser: a phone app with a 3D dashboard, plus a laptop
tool and an MCP server for AI agents. (It started as `lc105-scanner`; the repo, the Python
package and the `lc105` command keep that short name.)


Read the engine computer of a **1999 Toyota Land Cruiser 105 (1FZ-FE)** from a laptop with a
cheap Bluetooth ELM327, and let an AI agent (Claude Code) do the reading and the explaining.

It reads fault codes the way this ECU actually answers (KWP2000 `13FF00`, since the standard
request gets NO DATA), shows live data, logs drives to CSV, estimates fuel use with no MAF
sensor, and spots the truck's two known faults (P0110 intake air temperature dropouts and
P0500 lost speed signal) in a log. A demo truck lets you try everything without the vehicle.

Inspired by [xj-scanner](https://github.com/MZULALI/xj-scanner) for the 1991–95 Jeep. Written
from scratch for the Toyota; none of its code is used.

## Setup (Windows)

1. Install Python 3.10 or newer from python.org (tick "Add python.exe to PATH").
2. In this folder:
   ```
   python -m venv .venv
   .venv\Scripts\activate
   pip install -e ".[test]"
   ```
3. Try the demo: `python -m lc105 --demo codes`
4. In the truck: adapter in the DLC3, ignition ON (push start: press twice, no brake).
   Pair "OBDII" in Windows Bluetooth settings (PIN 1234 or 0000). Close Car Scanner on your phone.
5. `python -m lc105 ports` to find the COM port, then `python -m lc105 --port COM5 check`.
6. Optional: `setx LC105_PORT COM5` (new terminal afterwards) so you can leave out `--port`.

On Linux or a Raspberry Pi: bind the adapter with `rfcomm` and use `--port /dev/rfcomm0`.
Wi-Fi adapters: `--tcp 192.168.0.10:35000`.

## Commands

| Command | What it does |
|---|---|
| `ports` | List serial ports and find the one the adapter answers on |
| `check` | Connect; show adapter, battery voltage and what the ECU answers |
| `codes` | Stored fault codes with meanings for this engine, plus the freeze frame |
| `clear --yes` | Erase codes (engine off, parked). Refuses without `--yes` |
| `live [--once] [--seconds N]` | Live readings, every second |
| `log [--minutes N]` | Record a drive to `logs/drive_*.csv` (Ctrl+C to stop) |
| `summary FILE [--fuel-scale X]` | Warm-up, idle, charging, fuel estimate, P0110/P0500 checks |
| `raw CMD` | One read-only request, e.g. `raw 010C` (writing services are refused) |

Put the connection and `--json` before the command: `python -m lc105 --port COM5 --json codes`.

## On the phone (Android app)

`android/` is the same scanner as an Android app: a 3D model of the truck that drives, idles or
sits parked to match it (speed from the phone's GPS, since P0500 hides it from the ECU), live readings with the two faults flagged,
fault codes with meanings, freeze frame, clear (asks first, refuses with the engine running),
drive logs to `Downloads/Rocinante` with a summary, and the demo truck. GitHub builds the APK on
every push to `main` and puts it under Releases. Details: [android/README.md](android/README.md).

## With Claude Code

Open this folder in Claude Code. `CLAUDE.md` tells it about the truck, the protocol and the
safety rules; `.claude/skills/` has playbooks: first connection, reading codes, logging a drive,
diagnosing P0110 and P0500, and fuel use. Ask things like "read my codes and tell me what to
check" or "summarise yesterday's drive".

## Let any AI app read the truck (MCP)

`python -m lc105.mcp_server --port COM5` is an MCP server, so Claude Desktop, Claude Code or
any other MCP-capable app can call the truck directly: status, fault codes, live readings, drive
logs and summaries. It is read-only: no clearing codes, no controls. Setup for Claude Desktop and
Claude Code: [docs/mcp.md](docs/mcp.md). Try it with `--demo` first.

## Safety

Read-only by default. The tool never sends actuator tests, routines or writes, and only clears
codes when you run `clear --yes` yourself; the MCP server can't clear them at all. Don't operate the laptop while driving: start `log` before
you set off.

## Tests

`python -m pytest -q`. The decoding tests use real replies captured from the truck.

## Licence

MIT (see LICENSE). Change it if you like; it's your code.
