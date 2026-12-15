package com.trinitheo.lc105;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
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
import android.os.SystemClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.trinitheo.lc105.core.DemoLink;
import com.trinitheo.lc105.core.DriveLog;
import com.trinitheo.lc105.core.Economy;
import com.trinitheo.lc105.core.LastDrive;
import com.trinitheo.lc105.core.Dtc;
import com.trinitheo.lc105.core.Elm;
import com.trinitheo.lc105.core.Link;
import com.trinitheo.lc105.core.Motion;
import com.trinitheo.lc105.core.Pids;
import com.trinitheo.lc105.core.Scanner;
import com.trinitheo.lc105.core.Summary;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * Rocinante OS: live readings, fault codes and drive logs for Karl's 1999 Land Cruiser
 * (1FZ-FE, K-line). Read-only apart from "Clear codes", which asks first and refuses while
 * the engine is turning. All adapter work happens on one background thread.
 */
public class MainActivity extends Activity {
    private static final int REQ_BT_PERMISSION = 1;
    private static final int REQ_BT_ENABLE = 2;
    private static final int REQ_OPEN_LOG = 3;
    private static final String PREFS = "lc105";
    private static final String PREF_DEVICE = "device";
    private static final String PREF_DASH = "dash";
    private static final long GPS_FRESH_MS = 4000;

    // colours
    private static final int BG = 0xFF101316;
    private static final int CARD = 0xFF1B2025;
    private static final int CARD_HI = 0xFF262D34;
    private static final int TEXT = 0xFFE8EAED;
    private static final int DIM = 0xFF98A0A8;
    private static final int ACCENT = 0xFFF2A93B;
    private static final int RED = 0xFFE5534B;
    private static final int GREEN = 0xFF57AB5A;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread workerThread;
    private Handler worker;

    // Touched only on the worker thread (volatile so the UI can read them for button states).
    private volatile Scanner scanner;
    private volatile Link link;
    private volatile DemoLink demo;
    private volatile DriveLog log;
    /** UI thread: LogService is running for the current log. */
    private boolean serviceOn;
    private volatile int tab = 0;
    private int liveCycle = 0;
    private int errors = 0;
    private final Map<String, Double> latest = new HashMap<String, Double>();
    private final Motion motion = new Motion();
    /** Fuel economy since connecting, or since the log started. */
    private final Economy economy = new Economy();
    private volatile Double kmplNow;
    /** Latest value of each reading, for the widget (volts come every few rows). */
    private final Map<String, Double> widgetVals = new HashMap<String, Double>();
    /** Set when the widget asked for a log and the adapter is still being connected. */
    private volatile long startLogRequestedMs;
    // GPS speed from the phone (main thread writes, worker reads)
    private volatile double gpsKmh = -1;
    private volatile long gpsAtMs = 0;
    private LocationManager locationManager;
    private boolean gpsOn = false;
    private final ArrayDeque<String> trace = new ArrayDeque<String>();

    private Uri logUri;
    private String logPlace;
    private long logStartMs;

    // views
    private TextView status;
    private View statusDot;
    private Button connectBtn, demoBtn, disconnectBtn;
    private final Button[] tabButtons = new Button[3];
    private final View[] pages = new View[3];
    private WebView dash;
    private boolean dashReady = false;
    private TextView codesOut;
    private CheckBox demoEngineOff;
    private TextView logStatus, logSummary;
    private Button logButton, shareButton;

    // ------------------------------------------------------------------ lifecycle
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        workerThread = new HandlerThread("adapter");
        workerThread.start();
        worker = new Handler(workerThread.getLooper());
        setContentView(buildUi());
        showTab(0);
        setStatus("Not connected. Ignition ON, adapter in the port under the dash, then Connect.", DIM);
        refreshButtons();
        handleWidgetIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleWidgetIntent(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (dash != null) {
            dash.onResume();
        }
        dashVisible();
    }

    @Override
    protected void onPause() {
        if (dash != null) {
            dash.evaluateJavascript("window.lc105&&lc105.setVisible(false)", null);
            dash.onPause();
        }
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopGps();
        LogService.stop(this);
        RocinanteWidget.setLive(this, false, false, null, null, null, true);
        if (dash != null) {
            dash.destroy();
        }
        worker.removeCallbacksAndMessages(null);
        worker.post(new Runnable() {
            @Override
            public void run() {
                closeSession(null);
            }
        });
        workerThread.quitSafely();
        super.onDestroy();
    }

    @Override
    public void onConfigurationChanged(Configuration c) {
        super.onConfigurationChanged(c);
    }

    // ------------------------------------------------------------------ UI building
    private int dp(float v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private GradientDrawable rounded(int color, float radiusDp) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(radiusDp));
        return g;
    }

    private TextView text(String s, float sp, int color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
        t.setTextColor(color);
        return t;
    }

    private Button button(String label, View.OnClickListener l) {
        Button b = new Button(this);
        b.setText(label);
        b.setAllCaps(false);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        b.setTextColor(TEXT);
        b.setBackground(rounded(CARD_HI, 10));
        b.setMinHeight(dp(48));
        b.setPadding(dp(12), 0, dp(12), 0);
        b.setOnClickListener(l);
        return b;
    }

    private LinearLayout.LayoutParams weighted() {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        p.setMargins(dp(4), dp(4), dp(4), dp(4));
        return p;
    }

    private LinearLayout row(View... views) {
        LinearLayout r = new LinearLayout(this);
        r.setOrientation(LinearLayout.HORIZONTAL);
        for (View v : views) {
            r.addView(v, weighted());
        }
        return r;
    }

    private View buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(BG);
        root.setPadding(dp(12), dp(12), dp(12), dp(8));

        TextView title = text("Rocinante OS", 22, TEXT);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        root.addView(title);
        TextView sub = text("1999 Land Cruiser · 1FZ-FE · K-line", 13, DIM);
        root.addView(sub);

        LinearLayout statusRow = new LinearLayout(this);
        statusRow.setOrientation(LinearLayout.HORIZONTAL);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        statusRow.setPadding(0, dp(10), 0, dp(6));
        statusDot = new View(this);
        statusDot.setBackground(rounded(DIM, 6));
        statusRow.addView(statusDot, new LinearLayout.LayoutParams(dp(12), dp(12)));
        status = text("", 14, TEXT);
        status.setPadding(dp(10), 0, 0, 0);
        statusRow.addView(status, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        root.addView(statusRow);

        connectBtn = button("Connect", v -> onConnectClicked());
        demoBtn = button("Demo truck", v -> startDemo());
        disconnectBtn = button("Disconnect", v -> disconnect());
        root.addView(row(connectBtn, demoBtn, disconnectBtn));

        String[] names = {"Live", "Codes", "Log"};
        LinearLayout tabRow = new LinearLayout(this);
        tabRow.setPadding(0, dp(6), 0, dp(6));
        for (int i = 0; i < 3; i++) {
            final int idx = i;
            tabButtons[i] = button(names[i], v -> showTab(idx));
            tabRow.addView(tabButtons[i], weighted());
        }
        root.addView(tabRow);

        FrameLayout content = new FrameLayout(this);
        pages[0] = buildLive();
        pages[1] = buildCodes();
        pages[2] = buildLog();
        for (View p : pages) {
            content.addView(p, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        }
        root.addView(content, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        return root;
    }

    private ScrollView scroll(View child) {
        ScrollView s = new ScrollView(this);
        s.setFillViewport(true);
        s.addView(child);
        return s;
    }

    /** Live: the 3D truck and the readings, drawn by assets/dash (three.js) in a WebView. */
    @SuppressWarnings("SetJavaScriptEnabled")
    private View buildLive() {
        dash = new WebView(this);
        dash.setBackgroundColor(BG);
        WebSettings ws = dash.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        dash.addJavascriptInterface(new DashBridge(), "LC105");
        dash.loadUrl("file:///android_asset/dash/index.html");
        return dash;
    }

    /** Called from the dashboard page (on a WebView thread). */
    private final class DashBridge {
        @JavascriptInterface
        public String loadConfig() {
            return getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_DASH, "");
        }

        @JavascriptInterface
        public void saveConfig(String json) {
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_DASH, json).apply();
        }

        @JavascriptInterface
        public void ready() {
            ui.post(() -> {
                dashReady = true;
                dashVisible();
                if (scanner == null) {
                    pushDash(null);
                }
            });
        }
    }

    private void dashVisible() {
        if (dash != null && dashReady) {
            dash.evaluateJavascript("lc105.setVisible(" + (tab == 0) + ")", null);
        }
    }

    private View buildCodes() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(row(button("Read codes", v -> readCodes()), button("Freeze frame", v -> readFreezeFrame())));
        col.addView(row(button("Clear codes…", v -> confirmClear()), button("ECU info", v -> readEcuInfo())));
        col.addView(row(button("Copy adapter trace", v -> copyTrace())));
        demoEngineOff = new CheckBox(this);
        demoEngineOff.setText("Demo truck: engine off, ignition ON");
        demoEngineOff.setTextColor(DIM);
        demoEngineOff.setOnCheckedChangeListener((b, checked) -> worker.post(() -> {
            DemoLink d = demo;
            if (d != null) {
                d.engineOff = checked;
            }
        }));
        col.addView(demoEngineOff);
        codesOut = text("Read codes asks the engine computer for stored fault codes "
                + "(it answers the Toyota KWP request 13 FF 00, not the usual mode 03).", 15, TEXT);
        codesOut.setTextIsSelectable(true);
        codesOut.setPadding(dp(6), dp(10), dp(6), dp(10));
        codesOut.setLineSpacing(0, 1.15f);
        col.addView(codesOut);
        return scroll(col);
    }

    private View buildLog() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        logButton = button("Start log", v -> toggleLog());
        shareButton = button("Share last log", v -> shareLog());
        col.addView(row(logButton, button("Summarise a saved log", v -> openLog())));
        col.addView(row(shareButton));
        logStatus = text("Start the log before you set off and leave this screen open; "
                + "the phone stays awake while it records. Don't use the phone while driving.", 14, DIM);
        logStatus.setPadding(dp(6), dp(10), dp(6), dp(10));
        col.addView(logStatus);
        logSummary = text("", 15, TEXT);
        logSummary.setTextIsSelectable(true);
        logSummary.setPadding(dp(6), dp(4), dp(6), dp(10));
        logSummary.setLineSpacing(0, 1.15f);
        col.addView(logSummary);
        return scroll(col);
    }

    private void showTab(int i) {
        tab = i;
        for (int k = 0; k < 3; k++) {
            pages[k].setVisibility(k == i ? View.VISIBLE : View.GONE);
            tabButtons[k].setBackground(rounded(k == i ? ACCENT : CARD_HI, 10));
            tabButtons[k].setTextColor(k == i ? 0xFF1A1205 : TEXT);
        }
        dashVisible();
    }

    private void setStatus(final String s, final int color) {
        ui.post(() -> {
            status.setText(s);
            statusDot.setBackground(rounded(color, 6));
        });
    }

    private void toast(final String s) {
        ui.post(() -> Toast.makeText(MainActivity.this, s, Toast.LENGTH_LONG).show());
    }

    private void refreshButtons() {
        ui.post(() -> {
            boolean on = scanner != null;
            connectBtn.setEnabled(!on);
            demoBtn.setEnabled(!on);
            disconnectBtn.setEnabled(on || link != null);
            connectBtn.setAlpha(on ? 0.4f : 1f);
            demoBtn.setAlpha(on ? 0.4f : 1f);
            disconnectBtn.setAlpha(on || link != null ? 1f : 0.4f);
            demoEngineOff.setVisibility(demo != null ? View.VISIBLE : View.GONE);
            boolean logging = log != null;
            logButton.setText(logging ? "Stop log" : "Start log");
            logButton.setBackground(rounded(logging ? RED : CARD_HI, 10));
            if (logging != serviceOn) {
                // Keeps the log and GPS going when the phone locks or another app is in front.
                serviceOn = logging;
                if (logging) {
                    LogService.start(MainActivity.this);
                } else {
                    LogService.stop(MainActivity.this);
                }
            }
            if (on || logging) {
                getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            } else {
                getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
            }
            boolean canShare = logUri != null && "content".equals(logUri.getScheme()) && !logging;
            shareButton.setEnabled(canShare);
            shareButton.setAlpha(canShare ? 1f : 0.4f);
            pushWidget(true);
        });
    }

    // ------------------------------------------------------------------ home-screen widget
    /** UI thread. The widget's Start/Stop log button opens the app with this action. */
    private void handleWidgetIntent(Intent i) {
        if (i == null || !RocinanteWidget.ACTION_TOGGLE_LOG.equals(i.getAction())) {
            return;
        }
        i.setAction(null); // handled: don't run again if the activity is recreated
        ui.post(() -> {
            showTab(2);
            if (log != null) {
                worker.post(this::finishLog);
            } else if (scanner != null) {
                toggleLog();
            } else {
                startLogRequestedMs = SystemClock.elapsedRealtime();
                if (link == null) {
                    connectLast();
                }
                pushWidget(true);
            }
        });
    }

    /** UI thread: connect straight to the adapter used last time, or fall back to the picker. */
    @SuppressWarnings("MissingPermission")
    private void connectLast() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            onConnectClicked();
            return;
        }
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            onConnectClicked();
            return;
        }
        String last = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_DEVICE, "");
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded != null) {
            for (BluetoothDevice d : bonded) {
                if (d.getAddress().equals(last)) {
                    connectTo(d);
                    return;
                }
            }
        }
        onConnectClicked();
    }

    /** Any thread: tell the widget what is going on. Throttled unless force. */
    private void pushWidget(boolean force) {
        boolean on = scanner != null;
        boolean logging = log != null;
        String st;
        if (logging) {
            long sec = (System.currentTimeMillis() - logStartMs) / 1000;
            st = String.format(Locale.ROOT, "● Logging %d:%02d", sec / 60, sec % 60);
        } else if (on) {
            st = demo != null ? "Demo truck" : "Connected";
        } else if (link != null || startLogRequestedMs != 0) {
            st = "Connecting…";
        } else {
            st = "Not connected";
        }
        String readings = null, eco = null;
        if (on) {
            Map<String, Double> w;
            synchronized (widgetVals) {
                w = new HashMap<String, Double>(widgetVals);
            }
            readings = fmt(motion.speedKmh(), "0") + " km/h · " + fmt(w.get("rpm"), "0") + " rpm · "
                    + fmt(w.get("coolant_c"), "0") + " °C · " + fmt(w.get("volts"), "1") + " V";
            Double trip = economy.kmPerLitre();
            eco = (logging ? "This log " : "Since connecting ") + (trip == null ? "–" : Economy.text(trip))
                    + String.format(Locale.ROOT, " · %.1f km", economy.km());
        }
        RocinanteWidget.setLive(this, on, logging, st, readings, eco, force);
    }

    // ------------------------------------------------------------------ connecting
    private void onConnectClicked() {
        List<String> need = new ArrayList<String>();
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && !getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("askedLocation", false)) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("askedLocation", true).apply();
        }
        // Android 13+: the "logging" notification only shows with this. Asked once, at Connect
        // (parked), never when a log starts.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && !getSharedPreferences(PREFS, MODE_PRIVATE).getBoolean("askedNotify", false)) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
            getSharedPreferences(PREFS, MODE_PRIVATE).edit().putBoolean("askedNotify", true).apply();
        }
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_BT_PERMISSION);
            return;
        }
        pickDevice();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_BT_PERMISSION) {
            if (Build.VERSION.SDK_INT >= 31
                    && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                setStatus("The app needs the Nearby devices permission to talk to the Bluetooth adapter.", RED);
                return;
            }
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                toast("Without precise location the app can't get your speed from GPS; "
                        + "it will judge driving from the engine instead.");
            }
            pickDevice();
        }
    }

    @SuppressWarnings("MissingPermission")
    private void pickDevice() {
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null) {
            setStatus("This phone has no Bluetooth.", RED);
            return;
        }
        if (!adapter.isEnabled()) {
            startActivityForResult(new Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE), REQ_BT_ENABLE);
            return;
        }
        Set<BluetoothDevice> bonded = adapter.getBondedDevices();
        if (bonded == null || bonded.isEmpty()) {
            new AlertDialog.Builder(this)
                    .setTitle("Pair the adapter first")
                    .setMessage("Open Bluetooth settings and pair the OBD adapter (it shows up as OBDII; "
                            + "the PIN is usually 1234 or 0000). Then come back and tap Connect.")
                    .setPositiveButton("Bluetooth settings",
                            (d, w) -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)))
                    .setNegativeButton("Cancel", null)
                    .show();
            return;
        }
        final String last = getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_DEVICE, "");
        final List<BluetoothDevice> list = new ArrayList<BluetoothDevice>(bonded);
        Collections.sort(list, (a, b) -> Integer.compare(rank(a, last), rank(b, last)));
        String[] labels = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            BluetoothDevice d = list.get(i);
            String name = d.getName() == null ? "(no name)" : d.getName();
            labels[i] = name + "  ·  " + d.getAddress() + (d.getAddress().equals(last) ? "  (last used)" : "");
        }
        new AlertDialog.Builder(this)
                .setTitle("Which adapter?")
                .setItems(labels, (dialog, which) -> {
                    BluetoothDevice d = list.get(which);
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit().putString(PREF_DEVICE, d.getAddress()).apply();
                    connectTo(d);
                })
                .setNeutralButton("Pair a new one", (d, w) -> startActivity(new Intent(Settings.ACTION_BLUETOOTH_SETTINGS)))
                .show();
    }

    @SuppressWarnings("MissingPermission")
    private static int rank(BluetoothDevice d, String last) {
        if (d.getAddress().equals(last)) {
            return 0;
        }
        String n = d.getName() == null ? "" : d.getName().toUpperCase(Locale.ROOT);
        if (n.contains("OBD") || n.contains("ELM") || n.contains("V-LINK") || n.contains("VLINK")
                || n.contains("VGATE") || n.contains("KONNWEI") || n.contains("CAN")) {
            return 1;
        }
        return 2;
    }

    @Override
    protected void onActivityResult(int req, int result, Intent data) {
        super.onActivityResult(req, result, data);
        if (req == REQ_BT_ENABLE && result == RESULT_OK) {
            pickDevice();
        } else if (req == REQ_OPEN_LOG && result == RESULT_OK && data != null && data.getData() != null) {
            summariseUri(data.getData());
        }
    }

    @SuppressWarnings("MissingPermission")
    private void connectTo(final BluetoothDevice device) {
        final String name = device.getName() == null ? device.getAddress() : device.getName();
        setStatus("Connecting to " + name + "… waking the engine computer takes a few seconds.", ACCENT);
        worker.post(() -> {
            try {
                Link l = BtLink.open(device);
                startSession(l, null);
            } catch (IOException e) {
                startLogRequestedMs = 0;
                setStatus(e.getMessage(), RED);
                pushWidget(true);
            }
        });
    }

    private void startDemo() {
        setStatus("Starting the demo truck…", ACCENT);
        worker.post(() -> {
            DemoLink d = new DemoLink(1.0, 110, System.currentTimeMillis());
            startSession(d, d);
        });
    }

    /** Worker thread. */
    private void startSession(Link l, DemoLink d) {
        link = l;
        demo = d;
        refreshButtons();
        try {
            Elm elm = new Elm(l);
            elm.trace = (cmd, reply) -> {
                synchronized (trace) {
                    trace.add(">" + cmd + "\n" + reply);
                    while (trace.size() > 400) {
                        trace.removeFirst();
                    }
                }
            };
            Scanner s = new Scanner(elm);
            if (d != null) {
                s.clock = d.clock;
            }
            Scanner.ConnectInfo info = s.connect();
            scanner = s;
            if (d == null) {
                ui.post(this::startGps);
            }
            latest.clear();
            synchronized (widgetVals) {
                widgetVals.clear();
            }
            economy.reset();
            kmplNow = null;
            liveCycle = 0;
            errors = 0;
            String volts = info.volts == null ? "" : String.format(Locale.ROOT, " · %.1f V", info.volts);
            setStatus((d != null ? "Demo truck · " : "Connected · ") + info.adapter + volts + " · "
                    + info.supported.size() + " readings", GREEN);
            refreshButtons();
            worker.removeCallbacks(loop);
            worker.post(loop);
            long asked = startLogRequestedMs;
            startLogRequestedMs = 0;
            if (asked != 0 && SystemClock.elapsedRealtime() - asked < 120_000) {
                ui.post(() -> {
                    if (log == null && scanner != null) {
                        toggleLog();
                    }
                });
            }
        } catch (IOException e) {
            closeSession(e.getMessage());
        }
    }

    private void disconnect() {
        worker.post(() -> closeSession("Disconnected."));
    }

    /** Worker thread. */
    private void closeSession(String message) {
        startLogRequestedMs = 0;
        worker.removeCallbacks(loop);
        if (log != null) {
            finishLog();
        }
        scanner = null;
        Link l = link;
        link = null;
        demo = null;
        motion.update(0, null, null, null, null);
        pushDash(null);
        ui.post(this::stopGps);
        if (l != null) {
            l.close();
        }
        if (message != null) {
            setStatus(message, message.equals("Disconnected.") ? DIM : RED);
        }
        refreshButtons();
    }

    // ------------------------------------------------------------------ polling loop
    private final Runnable loop = new Runnable() {
        @Override
        public void run() {
            Scanner s = scanner;
            if (s == null) {
                return;
            }
            try {
                DriveLog l = log;
                if (l != null) {
                    Map<String, Double> vals = l.step();
                    showLive(vals);
                    showLogProgress(l);
                } else if (tab == 0) {
                    Map<String, Double> vals = s.readMany(Pids.FAST);
                    if (liveCycle % 5 == 0) {
                        vals.putAll(s.readMany(Pids.SLOW));
                        vals.put("volts", s.elm().voltage());
                    }
                    liveCycle++;
                    latest.putAll(vals);
                    latest.put("fuel_lph_est", Pids.fuelRateLph(latest.get("rpm"), latest.get("map_kpa"), latest.get("iat_c"),
                            latest.get("throttle_pct")));
                    showLive(new HashMap<String, Double>(latest));
                } else {
                    worker.postDelayed(this, 300);
                    return;
                }
                errors = 0;
            } catch (IOException e) {
                errors++;
                if (errors >= 3) {
                    closeSession("Lost the adapter: " + e.getMessage());
                    return;
                }
                setStatus("No reply (" + e.getMessage() + "), retrying…", ACCENT);
            }
            if (scanner != null) {
                worker.post(this);
            }
        }
    };

    private static String fmt(Double v, String decimals) {
        if (v == null) {
            return "–";
        }
        return "0".equals(decimals) ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.1f", v);
    }

    /** The phone's GPS speed if the last fix is recent; the demo truck supplies its own. */
    private Double gpsNow() {
        DemoLink d = demo;
        if (d != null) {
            return d.trueSpeedKmh();
        }
        if (gpsKmh < 0 || SystemClock.elapsedRealtime() - gpsAtMs > GPS_FRESH_MS) {
            return null;
        }
        return gpsKmh;
    }

    /** Worker thread: work out off / idling / driving, then send it all to the 3D dashboard. */
    private void showLive(final Map<String, Double> vals) {
        Double gps = vals.containsKey("gps_kmh") ? vals.get("gps_kmh") : gpsNow();
        vals.put("gps_kmh", gps);
        motion.update(SystemClock.elapsedRealtime() / 1000.0, vals.get("rpm"), vals.get("load_pct"),
                vals.get("speed_kmh"), gps);
        Double lph = vals.get("fuel_lph_est");
        economy.add(SystemClock.elapsedRealtime() / 1000.0, gps, lph);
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

    /** Send the readings to the page; null means not connected. */
    private void pushDash(final Map<String, Double> vals) {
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
                Double now = kmplNow, trip = economy.kmPerLitre();
                if (now != null) {
                    o.put("kmpl_now", now.doubleValue());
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
            if (dash != null && dashReady) {
                dash.evaluateJavascript(js, null);
            }
        });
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

    /** UI thread. GPS gives the real speed while P0500 hides it from the engine computer. */
    @SuppressWarnings("MissingPermission")
    private void startGps() {
        if (gpsOn || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            return;
        }
        locationManager = getSystemService(LocationManager.class);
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

    /** UI thread. */
    private void stopGps() {
        if (gpsOn && locationManager != null) {
            locationManager.removeUpdates(gpsListener);
        }
        gpsOn = false;
        gpsKmh = -1;
    }

    // ------------------------------------------------------------------ codes
    private boolean needScanner() {
        if (scanner == null) {
            toast("Connect first (or try the demo truck).");
            return false;
        }
        return true;
    }

    private void showCodes(final String s) {
        ui.post(() -> codesOut.setText(s));
    }

    private void readCodes() {
        if (!needScanner()) {
            return;
        }
        showCodes("Reading codes…");
        worker.post(() -> {
            try {
                Scanner.Codes c = scanner.readCodes();
                StringBuilder sb = new StringBuilder();
                if (c.checkEngineLight != null) {
                    sb.append("Check engine light: ").append(c.checkEngineLight ? "ON" : "off")
                            .append(" · the ECU reports ").append(c.countReportedByEcu).append(" code(s)\n");
                }
                if (c.codes.isEmpty()) {
                    sb.append("\nNo stored codes.");
                }
                for (String code : c.codes) {
                    Dtc.Info i = Dtc.describe(code);
                    sb.append("\n").append(code).append(" — ").append(i.meaning).append('\n');
                    if (i.known) {
                        sb.append("Blink code ").append(i.blink).append(" · manual ").append(i.page).append('\n');
                        sb.append("Check: ").append(i.check).append('\n');
                    }
                }
                sb.append("\n(read with ").append(c.method).append(")");
                showCodes(sb.toString());
            } catch (IOException e) {
                showCodes("Could not read codes: " + e.getMessage());
            } catch (RuntimeException e) {
                showCodes("Not connected.");
            }
        });
    }

    private static String labelFor(String key) {
        for (int pid : Pids.ALL) {
            if (Pids.key(pid).equals(key)) {
                return Pids.name(pid) + "|" + Pids.unit(pid);
            }
        }
        return key + "|";
    }

    private void readFreezeFrame() {
        if (!needScanner()) {
            return;
        }
        showCodes("Reading the freeze frame…");
        worker.post(() -> {
            try {
                Scanner.FreezeFrame ff = scanner.readFreezeFrame();
                if (ff == null) {
                    showCodes("No freeze frame stored.");
                    return;
                }
                StringBuilder sb = new StringBuilder("Freeze frame — what the engine was doing when ")
                        .append(ff.setBy).append(" was set:\n");
                for (Map.Entry<String, Double> e : ff.values.entrySet()) {
                    String[] lu = labelFor(e.getKey()).split("\\|", -1);
                    String v = e.getValue() == null ? "n/a" : fmt(e.getValue(), e.getKey().equals("timing_deg") ? "1" : "0")
                            + (lu[1].isEmpty() ? "" : " " + lu[1]);
                    sb.append("\n").append(lu[0]).append(": ").append(v);
                }
                showCodes(sb.toString());
            } catch (IOException e) {
                showCodes("Could not read the freeze frame: " + e.getMessage());
            } catch (RuntimeException e) {
                showCodes("Not connected.");
            }
        });
    }

    private void readEcuInfo() {
        if (!needScanner()) {
            return;
        }
        showCodes("Asking the engine computer who it is…");
        worker.post(() -> {
            try {
                Scanner s = scanner;
                List<com.trinitheo.lc105.core.Ident.Item> items = s.readEcuInfo();
                StringBuilder sb = new StringBuilder("ECU info\n");
                sb.append("\nAdapter: ").append(s.adapter.isEmpty() ? "unknown" : s.adapter);
                sb.append("\nAnswers: ").append(s.supported.size()).append(" live readings");
                for (com.trinitheo.lc105.core.Ident.Item it : items) {
                    sb.append("\n").append(it.label).append(": ").append(it.value).append("  (").append(it.source).append(")");
                }
                if (items.isEmpty()) {
                    sb.append("\n\n").append(com.trinitheo.lc105.core.Ident.NO_IDENTITY_NOTE);
                }
                showCodes(sb.toString());
            } catch (IOException e) {
                showCodes("Could not read ECU info: " + e.getMessage());
            } catch (RuntimeException e) {
                showCodes("Not connected.");
            }
        });
    }

    private void confirmClear() {
        if (!needScanner()) {
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("Clear stored codes?")
                .setMessage("Engine OFF, ignition ON.\n\nThis erases the stored codes and the freeze frame "
                        + "and turns the check engine light off. Read and note the codes first. "
                        + "A code that comes back means the fault is still there.")
                .setPositiveButton("Clear", (d, w) -> doClear())
                .setNegativeButton("Cancel", null)
                .show();
    }

    private void doClear() {
        showCodes("Clearing…");
        worker.post(() -> {
            try {
                boolean ok = scanner.clearCodes();
                showCodes(ok ? "Codes cleared. Tap Read codes to confirm."
                        : "The engine computer did not confirm the clear. Ignition ON, engine off, then try again.");
            } catch (Scanner.EngineRunningException e) {
                showCodes(e.getMessage());
            } catch (IOException e) {
                showCodes("Clear failed: " + e.getMessage());
            } catch (RuntimeException e) {
                showCodes("Not connected.");
            }
        });
    }

    private void copyTrace() {
        StringBuilder sb = new StringBuilder();
        synchronized (trace) {
            for (String s : trace) {
                sb.append(s).append('\n');
            }
        }
        if (sb.length() == 0) {
            toast("Nothing yet. Connect first.");
            return;
        }
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText("Rocinante OS adapter trace", sb.toString()));
        toast("Adapter trace copied (" + trace.size() + " exchanges). Paste it to Claude.");
    }

    // ------------------------------------------------------------------ drive log
    private void toggleLog() {
        if (log != null) {
            worker.post(this::finishLog);
            return;
        }
        if (!needScanner()) {
            return;
        }
        final String name = "drive_" + new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.ROOT).format(new Date()) + ".csv";
        final OutputStream os;
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                ContentValues v = new ContentValues();
                v.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                v.put(MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Rocinante");
                ContentResolver cr = getContentResolver();
                logUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (logUri == null) {
                    throw new IOException("Android would not create the file.");
                }
                os = cr.openOutputStream(logUri);
                logPlace = "Downloads/Rocinante/" + name;
            } else {
                File dir = new File(getExternalFilesDir(null), "logs");
                if (!dir.isDirectory() && !dir.mkdirs()) {
                    throw new IOException("Could not make " + dir);
                }
                File f = new File(dir, name);
                os = new FileOutputStream(f);
                logUri = Uri.fromFile(f);
                logPlace = f.getAbsolutePath();
            }
        } catch (IOException e) {
            toast("Could not start the log: " + e.getMessage());
            return;
        }
        logStartMs = System.currentTimeMillis();
        logSummary.setText("");
        worker.post(() -> {
            try {
                DriveLog dl = new DriveLog(scanner, new OutputStreamWriter(os, "UTF-8"));
                dl.gps = this::gpsNow;
                economy.reset();
                log = dl;
                refreshButtons();
            } catch (IOException | RuntimeException e) {
                toast("Could not start the log: " + e.getMessage());
            }
        });
    }

    private void showLogProgress(final DriveLog l) {
        final int rows = l.rowCount();
        if (rows % 3 != 0) {
            return;
        }
        ui.post(() -> {
            long s = (System.currentTimeMillis() - logStartMs) / 1000;
            logStatus.setText(String.format(Locale.ROOT, "Recording · %d:%02d · %d rows\n%s", s / 60, s % 60, rows, logPlace));
            logStatus.setTextColor(TEXT);
        });
    }

    /** Worker thread. */
    private void finishLog() {
        final DriveLog l = log;
        log = null;
        if (l == null) {
            return;
        }
        l.close();
        final Summary s = Summary.of(l.rows);
        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                .putString(RocinanteWidget.PREF_LAST_DRIVE, LastDrive.of(s, System.currentTimeMillis()).encode()).apply();
        ui.post(() -> {
            logStatus.setText("Saved: " + logPlace);
            logStatus.setTextColor(DIM);
            logSummary.setText(s.toText());
        });
        refreshButtons();
    }

    private void shareLog() {
        if (logUri == null) {
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/csv");
        send.putExtra(Intent.EXTRA_STREAM, logUri);
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        startActivity(Intent.createChooser(send, "Share drive log"));
    }

    private void openLog() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        i.addCategory(Intent.CATEGORY_OPENABLE);
        i.setType("*/*");
        i.putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/csv", "text/comma-separated-values", "text/plain",
                "application/csv", "application/octet-stream"});
        startActivityForResult(i, REQ_OPEN_LOG);
    }

    private void summariseUri(final Uri uri) {
        logSummary.setText("Reading…");
        new Thread(() -> {
            String out;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) {
                    throw new IOException("could not open it");
                }
                out = Summary.of(Summary.parseCsv(new InputStreamReader(in, "UTF-8"))).toText();
            } catch (IOException | RuntimeException e) {
                out = "Could not read that log: " + e.getMessage();
            }
            final String text = out;
            ui.post(() -> logSummary.setText(text));
        }).start();
    }
}
