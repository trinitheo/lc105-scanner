---
name: read-codes
description: Read and explain the truck's fault codes and freeze frame. Use when Karl asks what codes are stored, why the check engine light is on, or before and after a repair.
---

# Read codes

1. `python -m lc105 --port COM5 --json codes > logs/codes_<date>.json` so there's a record,
   then show Karl the plain-text version (`python -m lc105 --port COM5 codes`).
2. For each code, tell him in one or two lines: what it means **on this engine** (the tool
   gives the RM619E meaning and page), whether it's one of the known faults in `docs/truck.md`,
   and the first thing to check.
3. Read the freeze frame for context: engine cold or warm, idling or driving, speed. For P0500 a
   freeze frame with rpm and load up but 0 km/h confirms the signal loss while driving.
4. Compare with the history in CLAUDE.md. A code that is new, or P1300/P1310/P1320 coming back,
   matters more than the two known ones.

## Notes

- Mode 03 gives NO DATA on this ECU; the tool uses KWP `13FF00`. If `method` in the JSON says
  "OBD mode 03", something changed. Mention it.
- P0110 and P0500 don't light CHK ENG on this engine (manual DI-16), so the light can be off
  with codes stored. The tool reports both.
- **Don't clear codes unless Karl asks.** If he does: save the JSON first, engine off,
  ignition ON, parked, then `python -m lc105 --port COM5 clear --yes`, then read again to confirm.
  After a repair, clear and drive twice (2-trip logic) before calling it fixed.
