---
name: first-connection
description: Get the laptop talking to the truck the first time, or when the connection stops working. Use when Karl sets up the adapter, gets BUS INIT ERROR, or no COM port.
---

# First connection

1. **Try the demo first** so you know the software works: `python -m lc105 --demo check`.
2. **Pair the adapter.** Adapter in the DLC3 under the dash, ignition ON (push start: press the
   button twice, foot off the brake). Windows Settings → Bluetooth → Add device → "OBDII",
   PIN `1234` (or `0000`). Windows makes two COM ports for it.
3. **Find the port:** `python -m lc105 ports`. Use the one marked "ELM327 answered here".
   If none answers, try each "Standard Serial over Bluetooth link" port with
   `python -m lc105 --port COMx check`; it's usually the lower-numbered (outgoing) one.
4. **Check:** `python -m lc105 --port COM5 check`. Expect ELM327 v1.5, ~12.3 V engine off
   (~14.0 V running) and the eleven readings listed in `docs/protocol.md`.
5. Tell Karl to set `LC105_PORT` so he can drop `--port`:
   `setx LC105_PORT COM5`, then open a new terminal.

## When it fails

| Symptom | Likely cause | Do |
|---|---|---|
| `BUS INIT ERROR` | Ignition off | Ignition ON with the button (twice, no brake), wait 2 s, retry |
| Port won't open | Car Scanner on the phone is still connected | Close Car Scanner or turn off phone Bluetooth |
| `?` after an AT command | Not an ELM327-compatible adapter | Different adapter |
| Works, then stops after a while | Adapter asleep or truck battery low | Unplug/replug adapter; check `ATRV` |
| Garbled text | USB cable at the wrong speed | `--baud 38400` or `--baud 9600` |

Record a trace for anything odd: add `--trace logs/trace.txt` and read it.
