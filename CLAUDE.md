# CLAUDE.md: Rocinante OS (repo lc105-scanner)

The project and its phone app are called **Rocinante OS**; the repo, the Python package and the
`lc105` command keep the old short name. You are helping Karl read the engine computer of his 1999 Toyota Land Cruiser 105 through a
Bluetooth ELM327 adapter, using this repo's Python tool. Read this first, then the playbook in
`.claude/skills/` that fits the task.

## The truck

- **FZJ105 Land Cruiser, 1999, 1FZ-FE 4.5 L straight-six, petrol, 5-speed manual, right-hand drive,**
  general / Middle East spec, driven in Trinidad and Tobago.
- **MAP-based fuel injection** ("vacuum sensor"), no MAF. **No oxygen sensors**, so both fuel trims
  always read raw 00. That is normal for this truck, not a fault.
- **Push-button start (BANVIE kit), key cylinder removed.** To get ignition ON without starting:
  press the button twice with the foot off the brake. Starting needs the brake pressed.
- Known faults (as of Dec 2026):
  - **P0110 intake air temperature circuit**, intermittent. Sensor in the air cleaner lid,
    wires Y-B (THA) and BR-W (E2). On a dropout the ECU assumes 20 °C.
  - **P0500 vehicle speed sensor.** The speedometer works, so the signal is lost between the
    combination meter (C16 pin 19) and the engine ECU (E14 pin 9, SPD, violet wire).
  - Fuel gauge sender sticks; oil pressure gauge dead (sender suspected); odometer LCD polarizer
    is cooked. None of these are on the OBD port.
- Code history from the Car Scanner logs: 25 Jul 2025 P0110, P1300, P1310, P1320 (igniter
  circuits); Sep 2025 to Mar 2026 none; 3 Nov 2026 P0500; later report P0110 + P0500.

## How the ECU talks (proven on this truck)

ISO 14230-4 KWP2000 on the K-line (DLC3 pin 7), 5-baud wake-up at address 13, 9600 baud,
header 81 13 F1. The setup is in `lc105/scanner.py` (`TOYOTA_SETUP`). Details: `docs/protocol.md`.

- Live data: standard mode 01. Supported: 01 04 05 06 07 0B 0C 0D 0E 0F 11 and nothing above 20.
- **Fault codes: mode 03 answers NO DATA on this ECU.** Codes come from KWP `13FF00`
  (reply 53 then three 2-byte codes per frame). The tool does this for you.
- Freeze frame: mode 02, frame 0.

## Commands

Run from the repo folder, in the venv. The connection goes before the command.

```
python -m lc105 ports                       # find the Bluetooth COM port
python -m lc105 --port COM5 check           # connect, show what the ECU answers
python -m lc105 --port COM5 codes           # fault codes, meanings, freeze frame
python -m lc105 --port COM5 info            # ECU part number / calibration ID / VIN, if it says
python -m lc105 --port COM5 live --once     # one snapshot of every reading
python -m lc105 --port COM5 log             # record a drive to logs/ (Ctrl+C to stop)
python -m lc105 summary logs/drive_....csv  # what the drive shows
python -m lc105 --port COM5 raw 010C        # one read-only request
python -m lc105 --demo codes                # the pretend truck, no hardware
```

Add `--json` (before the command) for machine-readable output. Set `LC105_PORT=COM5` to skip `--port`.
Add `--trace logs/trace.txt` to record every adapter command and reply when debugging.

## MCP server

`python -m lc105.mcp_server --port COM5` (or `--demo`) exposes the truck as MCP tools:
`truck_status`, `read_fault_codes`, `live_readings`, `start_drive_log`, `stop_drive_log`,
`list_drive_logs`, `summarize_drive_log`, `send_read_only_request`. `.mcp.json` registers it for
Claude Code; setup for other apps is in `docs/mcp.md`. If the tools are available, prefer them to
shelling out to the CLI. If `truck_status` says `source: demo truck`, the numbers are pretend: say so.
Do not add tools that clear codes or control the truck to this server; controls will live on the
ESP32 box with a confirm-on-phone step.

## Rules

1. **Read-only by default.** Never add code that sends writing or control services
   (KWP 2E, 2F, 30, 31, 3B, 3D; OBD 08) or persistent adapter settings (ATPP, ATBRD).
   `raw` only sends what `lc105/safety.py` allows; don't widen that list.
2. **Never clear codes on your own.** Codes and the freeze frame are evidence. Clear only when
   Karl asks in this session, with the engine off and the truck parked. Read and save them first.
3. **Nothing interactive while the truck is moving.** Logging is started before driving and runs
   hands-free. Don't ask Karl to read the screen or answer questions while he drives.
4. **Safety first on the wiring.** The starter wire has no clutch switch yet: any test that
   cranks the engine must be done in neutral, handbrake on, clutch down.
5. Say what a reading means for this truck, not in general. Use `docs/truck.md` and
   `docs/readings.md` for normal ranges, and give the manual page for any check.
6. Logs live in `logs/` and are Karl's data: don't delete them.

## Where things are

- `lc105/`: the tool (`mcp_server.py` MCP tools, `scanner.py` high-level reads, `kwp.py` frame parsing, `pids.py` decoding and
  fuel estimate, `dtc.py` code meanings, `demo.py` pretend truck, `logger.py`, `summary.py`, `cli.py`).
- `android/`: the Android app. `core/` is a plain-Java port of `lc105/` (same protocol, decoding,
  demo truck, log format and summary); keep the two in step when the protocol knowledge changes.
  `TruckSession.java` holds the connection, logs and auto-connect (kept alive by `TruckService`), `MainActivity.java` is the screen, `RocinanteWidget.java` the home-screen widget, `BtLink.java` the Bluetooth link. Tests: `./gradlew testDebugUnitTest`.
  `.github/workflows/android.yml` builds the APK and publishes it as a GitHub release.
- `dashboard/`: the app's 3D Live screen (three.js), bundled into `android/app/src/main/assets/dash`
  by `npm run build`. Its truck model follows the FZJ105's real dimensions; check changes with
  `index.html?sim=drive` (or idle, off, cycle) in a browser.
- `docs/`: truck facts, protocol, normal readings, Windows setup.
- `.claude/skills/`: step-by-step playbooks.
- `tests/`: run `python -m pytest -q`. They use real replies from this truck.
