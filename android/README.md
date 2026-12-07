# LC105 Scanner for Android

The same scanner as the desktop `lc105` tool, as a phone app. It talks to the
truck's Bluetooth ELM327 adapter (the one that shows up as **OBDII**).

## What it does

- **Live**: engine speed, ECU speed, coolant, intake air, manifold pressure, load,
  throttle, timing, battery and a fuel estimate. It flags the truck's two known
  faults as they happen: intake air reading -40 °C (P0110) and the ECU seeing
  0 km/h while you drive (P0500).
- **Codes**: reads stored codes with the Toyota request that this ECU answers
  (13 FF 00), explains each one from the 1FZ-FE manual, reads the freeze frame,
  and clears codes after asking. It refuses to clear while the engine is turning.
  "Copy adapter trace" copies every command and reply, to paste to Claude.
- **Log**: records a drive to `Downloads/LC105/drive_….csv` (same format as the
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

## Logging a drive

Start the log before you set off and leave the app on screen; the phone stays
awake while it records. Android may stop the app if you switch away for a long
time. Don't use the phone while driving.

## Building the APK

**GitHub (no setup):** pushing to `main` runs `.github/workflows/android.yml`,
which runs the tests, builds the APK and publishes it under the repository's
Releases. Open the latest release on the phone and tap `lc105-scanner.apk`.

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
- `MainActivity` is the whole UI, built in code (no layout files, no AndroidX).
  All adapter work runs on one background thread.

minSdk 24 (Android 7), targetSdk 34.
