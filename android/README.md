# Rocinante OS (Android app)

The same scanner as the desktop `lc105` tool, as a phone app. It talks to the
truck's Bluetooth ELM327 adapter (the one that shows up as **OBDII**).

## What it does

- **Live**: a 3D model of the truck that drives at your real speed, idles with
  exhaust puffs, or sits dark with the engine off, with its lights on after dark.
  Under it: engine speed, ECU speed, coolant, intake air, manifold pressure, load,
  throttle, timing, battery and a fuel estimate. It flags the truck's two known
  faults as they happen: intake air reading -40 °C (P0110) and the ECU seeing
  0 km/h while GPS says you're moving (P0500).
- **Customize** (gear on the 3D view): view (Drive, 3/4, Side, 2D), Rocinante's
  matte olive-grey wrap or the factory paint colours or your own, gloss or matte,
  tyres 31–35", black steel or silver alloy wheels, grey or dark bumpers, steel bar
  and winch, tyre carrier, lift-up or barn back door, bare roof, rails, basket or
  platform with light bar, sunroof, snorkel. It starts as Rocinante; "Match
  Rocinante" puts it back.
- **Codes**: reads stored codes with the Toyota request that this ECU answers
  (13 FF 00), explains each one from the 1FZ-FE manual, reads the freeze frame,
  and clears codes after asking. It refuses to clear while the engine is turning.
  "ECU info" asks the computer for its part number, calibration ID and VIN (OBD
  mode 09 and KWP 1A); a 1999 ECU may not say, and then it's on the ECU's label.
  "Copy adapter trace" copies every command and reply, to paste to Claude.
- **Log**: records a drive to `Downloads/Rocinante/drive_….csv` (same format as the
  desktop tool) and summarises it when you stop: warm-up, idle, battery, fuel
  used, and how often each fault showed up. It can also summarise an older log.
- **Demo truck**: try everything at a desk, no truck needed.

Nothing in the app changes the engine computer apart from "Clear codes".

## First connection

1. Pair the adapter once in Android's Bluetooth settings (PIN 1234 or 0000).
2. Ignition ON. With the push start: press the button twice without the brake.
3. Open the app, tap **Connect**, pick **OBDII**. Waking the engine computer
   takes about 3 seconds.

If it fails, go to Codes, tap **Copy adapter trace** and paste it to Claude.

## Speed and GPS

With P0500 the engine computer reads 0 km/h on the move, so the app uses the
phone's GPS for speed. Allow precise location when it asks. Without a GPS fix it
judges driving from the engine (high rpm under load) and shows no speed number.
Logs get a `gps_kmh` column, so the summary can give real distance, km/L and an
exact P0500 check (GPS moving, ECU at 0).

## Auto-connect: every drive logs by itself

Tick **Auto-connect** under the Connect buttons (after choosing the adapter once with
Connect). The adapter sits in DLC3 with battery power all the time, so from then on:

1. **Near the truck**, the phone connects to the adapter by itself (it looks about once a
   minute; a notification says "Waiting for the truck").
2. **Ignition on**: within about 15 seconds it wakes the engine computer. After the truck has
   been parked near the phone for 5 minutes (overnight at home, say) it only checks the battery
   voltage once a minute, and wakes the engine computer when the alternator starts charging.
3. **Engine running**: a log starts by itself, with GPS.
4. **Switch off**: the engine computer stops answering; after 8 seconds the log is saved and the
   adapter stays connected for the next drive. Engine stopped but ignition left on for two
   minutes also ends a log that started itself.

Stop log by hand and it won't start another until the engine has stopped. Disconnect turns
auto-connect off. It starts again after the phone restarts or the app is updated.

When you tick it, the app asks for: Nearby devices (Bluetooth), precise location, notifications,
location "Allow all the time" (so drives that start with the app closed still get GPS speed:
the engine computer reads 0 km/h with P0500), and to ignore battery optimisation (so the
once-a-minute check runs on time while the phone sleeps).

How it's built: `TruckSession` holds the connection, polling, logs, GPS and auto-connect, and
`TruckService` (a foreground service with the notification) keeps it running with the app
closed. `core/AutoConnect` makes the timing decisions and has unit tests. `MainActivity` is
only the screen.

## Logging a drive by hand

Start log on the Log tab, or on the home-screen widget. It keeps recording with the screen
locked or another app (Maps, music) in front. Some phones still kill background apps to save
battery: set Rocinante OS's battery use to Unrestricted. Don't use the phone while driving.

The summary skips any step longer than 15 s between rows (a gap in the log) and says how many
minutes are missing, so a gap never turns into invented km and litres.

## Home-screen widget

Long-press the home screen, Widgets, Rocinante OS. It resizes from 2 x 1 to 4 x 2 and more.

- **Start log / Stop log**: opens the app, connects to the adapter used last time and starts
  the log (or stops it and shows the summary). Wait for the "logging the drive" notification
  before switching away: the first connection needs the app on screen.
- **Live readings** while connected: speed, rpm, coolant, battery, and fuel economy since the
  log started (GPS km over the estimated litres, in km/L and US mpg).
- **Last drive**: date, distance and km/L of the last saved log.

The app pushes what the widget shows (`RocinanteWidget.setLive`, at most every 3 s); the
widget has no timer of its own. The 3D Live screen has the same fuel-economy tile.

## Building the APK

**GitHub (no setup):** pushing to `main` runs `.github/workflows/android.yml`,
which runs the tests, builds the APK and publishes it under the repository's
Releases. Open the latest release on the phone and tap `rocinante-os.apk`.

**Android Studio:** open this `android` folder, let it sync, then
Build > Build App Bundle(s) / APK(s) > Build APK(s). Or from a terminal:

```
./gradlew assembleDebug        # app/build/outputs/apk/debug/app-debug.apk
./gradlew testDebugUnitTest    # decoding tests with real frames from the truck
```

Every build is signed with `app/lc105.keystore` (kept in the repo on purpose),
so a new build installs over the old one without losing anything. That key is
only for this app.

## Code layout

- `core/` is plain Java with no Android parts, a port of the Python package:
  `Kwp` (frames), `Pids`, `Dtc`, `Elm`, `Scanner`, `DemoLink`, `DriveLog`,
  `Summary`. The tests in `app/src/test` run on any JVM.
- `BtLink` is the Bluetooth Classic serial link (SPP).
- `core/Motion` decides off / idling / driving from GPS, ECU speed and the engine.
- `MainActivity` is the UI, built in code (no layout files, no AndroidX). All
  adapter work runs on one background thread. The Live tab is a WebView showing
  `assets/dash/`, which is built from `../dashboard` (three.js, bundled by esbuild):
  `cd dashboard && npm install && npm run build`. CI rebuilds it on every push.
  Open `assets/dash/index.html?sim=cycle` in a browser to try the dashboard alone.

minSdk 24 (Android 7), targetSdk 34.
