package com.trinitheo.lc105;

import android.Manifest;
import android.app.AlarmManager;
import android.app.PendingIntent;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.PowerManager;
import android.os.SystemClock;
import android.provider.MediaStore;

import com.trinitheo.lc105.core.AutoConnect;
import com.trinitheo.lc105.core.DemoLink;
import com.trinitheo.lc105.core.DriveLog;
import com.trinitheo.lc105.core.Economy;
import com.trinitheo.lc105.core.Elm;
import com.trinitheo.lc105.core.LastDrive;
import com.trinitheo.lc105.core.Link;
import com.trinitheo.lc105.core.Motion;
import com.trinitheo.lc105.core.Pids;
import com.trinitheo.lc105.core.Scanner;
import com.trinitheo.lc105.core.Summary;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Everything that talks to the truck: the Bluetooth link, the engine computer, live polling,
 * drive logs, GPS speed, fuel economy and auto-connect. One per app process, kept running by
 * {@link TruckService}, so it carries on with the screen closed. MainActivity only shows it.
 *
 * Auto-connect: the adapter has battery power all the time, so while the phone is in range it
 * holds the Bluetooth link, wakes the engine computer when the ignition comes on, logs every
 * drive and saves the log at switch-off. {@link AutoConnect} decides when; this does it.
 *
 * Read-only: nothing here writes to the engine computer. Clear codes stays in MainActivity,
 * behind its confirm dialog, and Scanner refuses it with the engine turning.
 */
final class TruckSession {
    static final int DIM = 0xFF98A0A8;
    static final int ACCENT = 0xFFF2A93B;
    static final int RED = 0xFFE5534B;
    static final int GREEN = 0xFF57AB5A;
    static final String PREFS = "lc105";
    static final String PREF_DEVICE = "device";
    static final String PREF_AUTO = "autoConnect";
    static final String ACTION_TICK = "com.trinitheo.lc105.TICK";
    private static final long GPS_FRESH_MS = 4000;

    /** What the screen shows. Every call comes on the main thread. */
    interface Screen {
        void onStatus(String text, int color);

        void onStateChanged();

        void onDash(String js);

        void onLogProgress(String text);

        void onLogSaved(String place, String summary);

        void onMessage(String text);
    }

    private static TruckSession instance;

    static synchronized TruckSession get(Context c) {
        if (instance == null) {
            instance = new TruckSession(c.getApplicationContext());
        }
        return instance;
    }

    final Context app;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final Handler worker;
    private volatile Screen screen;
    private volatile boolean screenOpen, screenLive;

    // Touched on the worker thread; volatile so the screen can read them.
    private volatile Link link;
    private volatile Elm elm;
    private volatile Scanner scanner;
    private volatile DemoLink demo;
    private volatile DriveLog log;
    private volatile boolean logStartedItself;
    private volatile Double adapterVolts;
    private int liveCycle, errors;
    private final Map<String, Double> latest = new HashMap<String, Double>();
    private final Motion motion = new Motion();
    private final Economy economy = new Economy();
    private volatile Double kmplNow;
    private final Map<String, Double> widgetVals = new HashMap<String, Double>();
    private final ArrayDeque<String> trace = new ArrayDeque<String>();
    private final AutoConnect auto = new AutoConnect();
    private volatile boolean autoOn;
    private volatile long startLogRequestedMs;

    private volatile Uri logUri;
    private volatile String logPlace;
    private volatile long logStartMs;
    private volatile String statusText = "Not connected. Ignition ON, adapter in the port under the dash, then Connect.";
    private volatile int statusColor = DIM;
    private volatile String lastSummary;
    private volatile long lastNoteMinute = -1;

    // GPS (main thread writes, worker reads)
    private LocationManager locationManager;
    private boolean gpsOn;
    private volatile double gpsKmh = -1;
    private volatile long gpsAtMs;

    private PowerManager.WakeLock driveWake, tickWake;

    private TruckSession(Context app) {
        this.app = app;
        HandlerThread t = new HandlerThread("adapter");
        t.start();
        worker = new Handler(t.getLooper());
        autoOn = prefs().getBoolean(PREF_AUTO, false);
        auto.autoLog = autoOn;
        PowerManager pm = (PowerManager) app.getSystemService(Context.POWER_SERVICE);
        if (pm != null) {
            driveWake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Rocinante:drive");
            driveWake.setReferenceCounted(false);
            tickWake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Rocinante:tick");
            tickWake.setReferenceCounted(false);
        }
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static double now() {
        return SystemClock.elapsedRealtime() / 1000.0;
    }

    // ------------------------------------------------------------------ what the screen reads
    Scanner scanner() {
        return scanner;
    }

    DemoLink demo() {
        return demo;
    }

    boolean hasLink() {
        return link != null;
    }

    boolean isLogging() {
        return log != null;
    }

    boolean isAuto() {
        return autoOn;
    }

    Uri logUri() {
        return logUri;
    }

    String lastSummary() {
        return lastSummary;
    }

    /** Run something that uses the scanner on the adapter thread (codes, freeze frame...). */
    void post(Runnable r) {
        worker.post(r);
    }

    String traceText() {
        StringBuilder sb = new StringBuilder();
        synchronized (trace) {
            for (String s : trace) {
                sb.append(s).append('\n');
            }
        }
        return sb.toString();
    }

    int traceSize() {
        synchronized (trace) {
            return trace.size();
        }
    }

    /** Main thread. The screen attaches when it opens and detaches (null) when it closes. */
    void setScreen(Screen s) {
        screen = s;
        if (s != null) {
            s.onStatus(statusText, statusColor);
            s.onStateChanged();
            if (scanner == null) {
                pushDash(null);
            }
        }
    }

    /** Main thread: whether the app is on screen, and whether it shows the Live tab. */
    void setScreenState(boolean open, boolean live) {
        boolean opened = open && !screenOpen;
        screenOpen = open;
        screenLive = open && live;
        if (opened && autoOn && scanner == null) {
            // try straight away while the person is looking
            worker.post(() -> {
                if (link == null) {
                    auto.adapterLost(now() - 5);
                }
            });
            kick();
        }
    }

    // ------------------------------------------------------------------ status and state
    private void status(final String text, final int color) {
        if (text.equals(statusText) && color == statusColor) {
            return;
        }
        statusText = text;
        statusColor = color;
        ui.post(() -> {
            Screen s = screen;
            if (s != null) {
                s.onStatus(text, color);
            }
            TruckService.update(app);
        });
    }

    private void message(final String text) {
        ui.post(() -> {
            Screen s = screen;
            if (s != null) {
                s.onMessage(text);
            }
        });
    }

    /** Any thread: buttons, the background service, the wake lock and the widget follow the state. */
    private void stateChanged() {
        ui.post(() -> {
            Screen s = screen;
            if (s != null) {
                s.onStateChanged();
            }
            TruckService.sync(app);
            TruckService.update(app);
            holdWakeWhileDriving();
            pushWidget(true);
        });
    }

    /** The service runs while there is anything to keep alive. */
    boolean wantsService() {
        return autoOn || link != null || log != null;
    }

    /** One line for the notification. */
    String notificationText() {
        if (log != null) {
            long min = (System.currentTimeMillis() - logStartMs) / 60000;
            return "Logging the drive · " + min + " min";
        }
        if (scanner != null) {
            if (demo != null) {
                return "Demo truck connected";
            }
            Double rpm;
            synchronized (widgetVals) {
                rpm = widgetVals.get("rpm");
            }
            return rpm != null && rpm > AutoConnect.RUNNING_RPM ? "Connected · engine running" : "Connected · engine off";
        }
        if (link != null) {
            Double v = adapterVolts;
            return "Adapter connected · ignition off" + (v == null ? "" : String.format(Locale.ROOT, " · %.1f V", v));
        }
        return autoOn ? "Waiting for the truck" : "Ready";
    }

    /** Main thread. The processor stays awake while the engine computer is live or a log runs. */
    private void holdWakeWhileDriving() {
        if (driveWake == null) {
            return;
        }
        boolean want = scanner != null || log != null;
        if (want && !driveWake.isHeld()) {
            driveWake.acquire(10L * 60 * 60 * 1000);
        } else if (!want && driveWake.isHeld()) {
            driveWake.release();
        }
    }

    // ------------------------------------------------------------------ auto-connect
    /** Main thread. */
    void setAuto(boolean on) {
        autoOn = on;
        prefs().edit().putBoolean(PREF_AUTO, on).apply();
        worker.post(() -> {
            auto.autoLog = on;
            if (on) {
                auto.adapterLost(now() - 5); // try now
            } else {
                cancelAlarm();
                if (scanner == null && log == null && demo == null) {
                    closeLink();
                    status("Auto-connect off. Tap Connect when you want live data.", DIM);
                    stateChanged();
                }
            }
        });
        if (on) {
            kick();
        }
        stateChanged();
    }

    /** Any thread: run the auto-connect step now, keeping the phone awake while it does. */
    void kick() {
        if (tickWake != null) {
            tickWake.acquire(45_000);
        }
        worker.removeCallbacks(autoTick);
        worker.post(autoTick);
    }

    /** Main thread: the service (re)started; with auto-connect on, get going. */
    void serviceStarted() {
        if (autoOn) {
            kick();
        }
    }

    private final Runnable autoTick = this::autoStep;

    /** Worker thread: the next step of auto-connect, then schedule the one after. */
    private void autoStep() {
        try {
            if (!autoOn || demo != null || scanner != null) {
                return; // off, or a live session is running its own loop
            }
            double t = now();
            if (link == null) {
                if (!auto.shouldTryAdapter(t)) {
                    schedule(AutoConnect.ADAPTER_RETRY_S);
                    return;
                }
                BluetoothDevice d = rememberedAdapter();
                if (d == null) {
                    auto.adapterFailed(t);
                    schedule(AutoConnect.ADAPTER_RETRY_S);
                    return;
                }
                try {
                    openLink(BtLink.open(d), null);
                    auto.adapterOpened(now());
                    status("Adapter connected · ignition off", ACCENT);
                    stateChanged();
                    schedule(0.2);
                } catch (IOException e) {
                    auto.adapterFailed(now());
                    if (!statusText.startsWith("Waiting")) {
                        status("Waiting for the truck: auto-connect is on.", DIM);
                        stateChanged();
                    }
                    schedule(AutoConnect.ADAPTER_RETRY_S);
                }
                return;
            }
            // Adapter connected, engine computer asleep (ignition off) or not tried yet.
            Double v;
            try {
                v = elm.voltage();
            } catch (IOException e) {
                linkLost();
                return;
            }
            adapterVolts = v;
            if (auto.shouldWakeEcu(t, v, screenOpen)) {
                auto.ecuTried(t);
                try {
                    startScanner();
                    return; // live: the polling loop takes over
                } catch (Elm.ElmException e) {
                    // the engine computer didn't answer: ignition off
                } catch (IOException e) {
                    linkLost();
                    return;
                }
            }
            status("Adapter connected · ignition off" + (v == null ? "" : String.format(Locale.ROOT, " · %.1f V", v)), ACCENT);
            schedule(auto.checkEvery(t, screenOpen));
        } finally {
            if (tickWake != null && tickWake.isHeld()) {
                tickWake.release();
            }
        }
    }

    /** Worker thread. Soon: a timer; later or with the phone asleep: an alarm too. */
    private void schedule(double seconds) {
        worker.removeCallbacks(autoTick);
        worker.postDelayed(autoTick, (long) (seconds * 1000));
        if (seconds >= 10) {
            setAlarm(seconds);
        }
    }

    private PendingIntent tickIntent() {
        Intent i = new Intent(app, TruckReceiver.class).setAction(ACTION_TICK);
        return PendingIntent.getBroadcast(app, 7, i, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void setAlarm(double seconds) {
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (am == null) {
            return;
        }
        long at = SystemClock.elapsedRealtime() + (long) (seconds * 1000);
        try {
            // Inexact and allowed in Doze: on time while the phone is in use or moving, at most every
            // ~9 minutes while it lies still. The screen turning on wakes it up anyway.
            am.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, at, tickIntent());
        } catch (RuntimeException e) {
            // alarm refused: the timer still runs while the phone is awake
        }
    }

    private void cancelAlarm() {
        AlarmManager am = (AlarmManager) app.getSystemService(Context.ALARM_SERVICE);
        if (am != null) {
            am.cancel(tickIntent());
        }
    }

    /** Worker thread: the adapter chosen last time, if Bluetooth is on and the app may use it. */
    @SuppressWarnings("MissingPermission")
    private BluetoothDevice rememberedAdapter() {
        if (Build.VERSION.SDK_INT >= 31
                && app.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            status("Auto-connect needs the Nearby devices permission: open the app and tap Connect.", RED);
            return null;
        }
        BluetoothManager bm = (BluetoothManager) app.getSystemService(Context.BLUETOOTH_SERVICE);
        BluetoothAdapter a = bm == null ? null : bm.getAdapter();
        if (a == null || !a.isEnabled()) {
            status("Auto-connect is waiting for Bluetooth to be turned on.", DIM);
            return null;
        }
        String last = prefs().getString(PREF_DEVICE, "");
        Set<BluetoothDevice> bonded = a.getBondedDevices();
        if (bonded != null) {
            for (BluetoothDevice d : bonded) {
                if (d.getAddress().equals(last)) {
                    return d;
                }
            }
        }
        status("Auto-connect needs to know your adapter: tap Connect once and choose it.", ACCENT);
        return null;
    }

    // ------------------------------------------------------------------ connecting by hand
    /** Main thread: Connect pressed and an adapter chosen. */
    void connect(final BluetoothDevice device) {
        prefs().edit().putString(PREF_DEVICE, device.getAddress()).apply();
        status("Connecting… waking the engine computer takes a few seconds.", ACCENT);
        worker.post(() -> {
            try {
                if (link == null || demo != null) {
                    closeLink();
                    openLink(BtLink.open(device), null);
                    if (autoOn) {
                        auto.adapterOpened(now());
                    }
                }
                startScanner();
            } catch (Elm.ElmException e) {
                failConnect(e.getMessage());
            } catch (IOException e) {
                startLogRequestedMs = 0;
                closeSession(e.getMessage());
            }
        });
    }

    /** Worker thread: the adapter is there but the engine computer didn't answer. */
    private void failConnect(String why) {
        startLogRequestedMs = 0;
        if (autoOn) {
            status(why, RED);
            stateChanged();
            schedule(AutoConnect.ECU_RETRY_FAST_S); // keep the adapter and keep trying
        } else {
            closeSession(why);
        }
    }

    /** Main thread: the widget's Start log. Connects to the last adapter if needed. */
    void requestLogWhenConnected() {
        startLogRequestedMs = SystemClock.elapsedRealtime();
        stateChanged();
    }

    /** Main thread: auto-connect already holds the adapter; wake the engine computer now. */
    void wakeNow() {
        worker.post(() -> {
            if (link == null || scanner != null) {
                return;
            }
            auto.ecuTried(now());
            try {
                startScanner();
            } catch (Elm.ElmException e) {
                failConnect(e.getMessage());
            } catch (IOException e) {
                linkLost();
            }
        });
    }

    /** Main thread. */
    void startDemo() {
        status("Starting the demo truck…", ACCENT);
        worker.post(() -> {
            closeLink();
            DemoLink d = new DemoLink(1.0, 110, System.currentTimeMillis());
            openLink(d, d);
            try {
                startScanner();
            } catch (IOException e) {
                closeSession(e.getMessage());
            }
        });
    }

    /** Main thread: Disconnect. With auto-connect on, that turns it off too. */
    void disconnect() {
        if (autoOn && demo == null) {
            setAuto(false);
            message("Auto-connect is off. Tick it again to have Rocinante OS connect by itself.");
        }
        worker.post(() -> closeSession("Disconnected."));
    }

    /** Worker thread. */
    private void openLink(Link l, DemoLink d) {
        link = l;
        demo = d;
        adapterVolts = null;
        Elm e = new Elm(l);
        e.trace = (cmd, reply) -> {
            synchronized (trace) {
                trace.add(">" + cmd + "\n" + reply);
                while (trace.size() > 400) {
                    trace.removeFirst();
                }
            }
        };
        elm = e;
    }

    /** Worker thread. */
    private void closeLink() {
        Link l = link;
        link = null;
        elm = null;
        demo = null;
        adapterVolts = null;
        if (l != null) {
            l.close();
        }
    }

    /** Worker thread: wake the engine computer over the open link. Throws if it doesn't answer. */
    private void startScanner() throws IOException {
        Elm e = elm;
        if (e == null) {
            throw new IOException("Not connected to the adapter.");
        }
        DemoLink d = demo;
        Scanner s = new Scanner(e);
        if (d != null) {
            s.clock = d.clock;
        }
        Scanner.ConnectInfo info = s.connect();
        latest.clear();
        synchronized (widgetVals) {
            widgetVals.clear();
        }
        economy.reset();
        kmplNow = null;
        liveCycle = 0;
        errors = 0;
        auto.ecuLive(now());
        scanner = s;
        if (d == null) {
            ui.post(this::startGps);
        }
        String volts = info.volts == null ? "" : String.format(Locale.ROOT, " · %.1f V", info.volts);
        status((d != null ? "Demo truck · " : "Connected · ") + info.adapter + volts + " · "
                + info.supported.size() + " readings", GREEN);
        stateChanged();
        worker.removeCallbacks(autoTick);
        worker.removeCallbacks(loop);
        worker.post(loop);
        long asked = startLogRequestedMs;
        startLogRequestedMs = 0;
        if (asked != 0 && SystemClock.elapsedRealtime() - asked < 120_000 && log == null) {
            startLogNow(false);
        }
    }

    /** Worker thread: the engine computer stopped answering (ignition off). */
    private void ecuGone() {
        scanner = null;
        motion.update(0, null, null, null, null);
        pushDash(null);
        ui.post(this::stopGps);
        if (autoOn && demo == null) {
            status("Ignition off. The adapter stays connected and the next drive logs by itself.", ACCENT);
            stateChanged();
            schedule(AutoConnect.ECU_MIN_GAP_S);
        } else {
            closeSession("Ignition off: disconnected.");
        }
    }

    /** Worker thread: the Bluetooth link broke (out of range, adapter unplugged). */
    private void linkLost() {
        if (log != null) {
            finishLog();
        }
        scanner = null;
        closeLink();
        motion.update(0, null, null, null, null);
        pushDash(null);
        ui.post(this::stopGps);
        auto.adapterLost(now());
        status(autoOn ? "Waiting for the truck: auto-connect is on." : "Lost the adapter.", DIM);
        stateChanged();
        if (autoOn) {
            schedule(5);
        }
    }

    /** Worker thread. */
    private void closeSession(String message) {
        startLogRequestedMs = 0;
        worker.removeCallbacks(loop);
        if (log != null) {
            finishLog();
        }
        scanner = null;
        closeLink();
        motion.update(0, null, null, null, null);
        pushDash(null);
        ui.post(this::stopGps);
        if (message != null) {
            status(message, message.equals("Disconnected.") ? DIM : RED);
        }
        stateChanged();
        if (autoOn) {
            auto.adapterLost(now());
            schedule(5);
        }
    }

    // ------------------------------------------------------------------ polling loop
    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            Scanner s = scanner;
            if (s == null) {
                return;
            }
            long delay = 0;
            Double rpm;
            try {
                DriveLog l = log;
                if (l != null) {
                    Map<String, Double> vals = l.step();
                    rpm = vals.get("rpm");
                    showLive(vals);
                    logProgress(l);
                } else if (screenLive || autoOn || demo != null) {
                    Map<String, Double> vals = s.readMany(Pids.FAST);
                    if (liveCycle % 5 == 0) {
                        vals.putAll(s.readMany(Pids.SLOW));
                        vals.put("volts", s.elm().voltage());
                    }
                    liveCycle++;
                    latest.putAll(vals);
                    latest.put("fuel_lph_est", Pids.fuelRateLph(latest.get("rpm"), latest.get("map_kpa"),
                            latest.get("iat_c"), latest.get("throttle_pct")));
                    rpm = vals.get("rpm");
                    showLive(new HashMap<String, Double>(latest));
                    if (!screenLive) {
                        delay = 500; // nobody watching: enough to catch the engine starting
                    }
                } else {
                    auto.ecuLive(now()); // not polling (Codes tab open): don't count this as silence
                    worker.postDelayed(this, 300);
                    return;
                }
                errors = 0;
            } catch (Elm.ElmException e) {
                rpm = null; // BUS INIT ERROR / STOPPED: the engine computer has gone quiet
            } catch (IOException e) {
                errors++;
                if (errors >= 3) {
                    if (autoOn && demo == null) {
                        linkLost();
                    } else {
                        closeSession("Lost the adapter: " + e.getMessage());
                    }
                    return;
                }
                status("No reply (" + e.getMessage() + "), retrying…", ACCENT);
                worker.postDelayed(this, 300);
                return;
            }
            if (demo == null) {
                AutoConnect.Decision d = auto.onReading(now(), rpm, log != null);
                if (d == AutoConnect.Decision.START_LOG) {
                    startLogNow(true);
                } else if (d == AutoConnect.Decision.STOP_LOG) {
                    finishLog();
                    if (rpm == null) {
                        ecuGone();
                        return;
                    }
                } else if (d == AutoConnect.Decision.ECU_GONE) {
                    ecuGone();
                    return;
                }
            }
            if (scanner != null) {
                worker.postDelayed(this, delay);
            }
        }
    };

    /** The phone's GPS speed if the last fix is recent; the demo truck supplies its own. */
    Double gpsNow() {
        DemoLink d = demo;
        if (d != null) {
            return d.trueSpeedKmh();
        }
        if (gpsKmh < 0 || SystemClock.elapsedRealtime() - gpsAtMs > GPS_FRESH_MS) {
            return null;
        }
        return gpsKmh;
    }

    /** Worker thread: work out off / idling / driving, economy, then tell the screen and widget. */
    private void showLive(final Map<String, Double> vals) {
        Double gps = vals.containsKey("gps_kmh") ? vals.get("gps_kmh") : gpsNow();
        vals.put("gps_kmh", gps);
        motion.update(now(), vals.get("rpm"), vals.get("load_pct"), vals.get("speed_kmh"), gps);
        Double lph = vals.get("fuel_lph_est");
        economy.add(now(), gps, lph);
        kmplNow = Economy.now(gps, lph);
        synchronized (widgetVals) {
            for (Map.Entry<String, Double> e : vals.entrySet()) {
                if (e.getValue() != null) {
                    widgetVals.put(e.getKey(), e.getValue());
                }
            }
        }
        pushDash(vals);
        pushWidget(false);
    }

    /** Send the readings to the 3D dashboard page; null means not connected. */
    private void pushDash(Map<String, Double> vals) {
        final String js;
        try {
            JSONObject o = new JSONObject();
            if (vals == null || scanner == null) {
                o.put("conn", "none");
            } else {
                o.put("conn", demo != null ? "demo" : "truck");
                Motion.State st = motion.state();
                o.put("motion", st == Motion.State.DRIVING ? "driving" : st == Motion.State.IDLE ? "idle" : "off");
                Double sp = motion.speedKmh();
                if (sp != null) {
                    o.put("speed", sp.doubleValue());
                }
                o.put("speedSrc", motion.source());
                Double nowK = kmplNow, trip = economy.kmPerLitre();
                if (nowK != null) {
                    o.put("kmpl_now", nowK.doubleValue());
                }
                if (trip != null) {
                    o.put("kmpl_trip", trip.doubleValue());
                }
                o.put("trip_km", economy.km());
                for (Map.Entry<String, Double> e : vals.entrySet()) {
                    Double v = e.getValue();
                    if (v != null && !v.isNaN() && !v.isInfinite()) {
                        o.put(e.getKey(), v.doubleValue());
                    }
                }
            }
            js = "window.lc105&&lc105.update(" + o.toString() + ")";
        } catch (JSONException e) {
            return;
        }
        ui.post(() -> {
            Screen s = screen;
            if (s != null) {
                s.onDash(js);
            }
        });
    }

    private static String fmt(Double v, int decimals) {
        if (v == null) {
            return "–";
        }
        return decimals == 0 ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** Any thread: tell the home-screen widget what is going on. Throttled unless force. */
    void pushWidget(boolean force) {
        boolean on = scanner != null;
        boolean logging = log != null;
        String st;
        if (logging) {
            long sec = (System.currentTimeMillis() - logStartMs) / 1000;
            st = String.format(Locale.ROOT, "● Logging %d:%02d", sec / 60, sec % 60);
        } else if (on) {
            st = demo != null ? "Demo truck" : "Connected";
        } else if (startLogRequestedMs != 0) {
            st = "Connecting…";
        } else if (link != null) {
            st = "Adapter ready · ignition off";
        } else {
            st = autoOn ? "Waiting for the truck" : "Not connected";
        }
        String readings = null, eco = null;
        if (on) {
            Map<String, Double> w;
            synchronized (widgetVals) {
                w = new HashMap<String, Double>(widgetVals);
            }
            readings = fmt(motion.speedKmh(), 0) + " km/h · " + fmt(w.get("rpm"), 0) + " rpm · "
                    + fmt(w.get("coolant_c"), 0) + " °C · " + fmt(w.get("volts"), 1) + " V";
            Double trip = economy.kmPerLitre();
            eco = (logging ? "This log " : "Since connecting ") + (trip == null ? "–" : Economy.text(trip))
                    + String.format(Locale.ROOT, " · %.1f km", economy.km());
        }
        RocinanteWidget.setLive(app, on, logging, st, readings, eco, force);
    }

    // ------------------------------------------------------------------ GPS
    private final LocationListener gpsListener = new LocationListener() {
        @Override
        public void onLocationChanged(Location l) {
            if (l.hasSpeed()) {
                gpsKmh = l.getSpeed() * 3.6;
                gpsAtMs = SystemClock.elapsedRealtime();
            }
        }

        @Override
        public void onStatusChanged(String provider, int status, Bundle extras) {}

        @Override
        public void onProviderEnabled(String provider) {}

        @Override
        public void onProviderDisabled(String provider) {
            gpsKmh = -1;
        }
    };

    /** Main thread. GPS gives the real speed while P0500 hides it from the engine computer. */
    @SuppressWarnings("MissingPermission")
    private void startGps() {
        if (gpsOn || app.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        locationManager = (LocationManager) app.getSystemService(Context.LOCATION_SERVICE);
        if (locationManager == null) {
            return;
        }
        try {
            locationManager.requestLocationUpdates(LocationManager.GPS_PROVIDER, 1000, 0, gpsListener, Looper.getMainLooper());
            gpsOn = true;
        } catch (RuntimeException e) {
            gpsOn = false; // no GPS on this device
        }
    }

    /** Main thread. */
    private void stopGps() {
        if (gpsOn && locationManager != null) {
            locationManager.removeUpdates(gpsListener);
        }
        gpsOn = false;
        gpsKmh = -1;
    }

    // ------------------------------------------------------------------ drive log
    /** Main thread: the Start log / Stop log button. */
    void toggleLog() {
        if (log != null) {
            worker.post(() -> {
                auto.logStoppedByHand();
                finishLog();
            });
            return;
        }
        if (scanner == null) {
            message("Connect first (or try the demo truck).");
            return;
        }
        worker.post(() -> startLogNow(false));
    }

    /** Worker thread. */
    private void startLogNow(boolean byItself) {
        Scanner s = scanner;
        if (s == null || log != null) {
            return;
        }
        final String name = "drive_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()) + ".csv";
        final OutputStream os;
        Uri uri;
        String place;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Rocinante");
                ContentResolver cr = app.getContentResolver();
                uri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (uri == null) {
                    throw new IOException("Android would not create the file.");
                }
                os = cr.openOutputStream(uri);
                place = "Downloads/Rocinante/" + name;
            } else {
                File dir = new File(app.getExternalFilesDir(null), "logs");
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    throw new IOException("Could not make " + dir);
                }
                File f = new File(dir, name);
                os = new FileOutputStream(f);
                uri = Uri.fromFile(f);
                place = f.getAbsolutePath();
            }
            DriveLog dl = new DriveLog(s, new OutputStreamWriter(os, "UTF-8"));
            dl.gps = this::gpsNow;
            logUri = uri;
            logPlace = place;
            logStartMs = System.currentTimeMillis();
            lastNoteMinute = -1;
            logStartedItself = byItself;
            economy.reset();
            log = dl;
        } catch (IOException | RuntimeException e) {
            message("Could not start the log: " + e.getMessage());
            return;
        }
        ui.post(() -> {
            Screen sc = screen;
            if (sc != null) {
                sc.onLogProgress((byItself ? "The engine started: logging by itself.\n" : "Recording…\n") + logPlace);
            }
        });
        stateChanged();
    }

    /** Worker thread. */
    private void logProgress(final DriveLog l) {
        final int rows = l.rowCount();
        long sec = (System.currentTimeMillis() - logStartMs) / 1000;
        if (sec / 60 != lastNoteMinute) {
            lastNoteMinute = sec / 60;
            ui.post(() -> TruckService.update(app));
        }
        if (rows % 3 != 0) {
            return;
        }
        final String text = String.format(Locale.ROOT, "Recording%s · %d:%02d · %d rows\n%s",
                logStartedItself ? " (started by itself)" : "", sec / 60, sec % 60, rows, logPlace);
        ui.post(() -> {
            Screen sc = screen;
            if (sc != null) {
                sc.onLogProgress(text);
            }
        });
    }

    /** Worker thread. */
    private void finishLog() {
        final DriveLog l = log;
        log = null;
        logStartedItself = false;
        if (l == null) {
            return;
        }
        l.close();
        final Summary s = Summary.of(l.rows);
        prefs().edit().putString(RocinanteWidget.PREF_LAST_DRIVE, LastDrive.of(s, System.currentTimeMillis()).encode()).apply();
        lastSummary = s.toText();
        final String place = logPlace;
        final String text = lastSummary;
        ui.post(() -> {
            Screen sc = screen;
            if (sc != null) {
                sc.onLogSaved(place, text);
            }
        });
        stateChanged();
    }
}
