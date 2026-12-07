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
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.FrameLayout;
import android.widget.GridLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import com.trinitheo.lc105.core.DemoLink;
import com.trinitheo.lc105.core.DriveLog;
import com.trinitheo.lc105.core.Dtc;
import com.trinitheo.lc105.core.Elm;
import com.trinitheo.lc105.core.Link;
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

/**
 * LC105 Scanner: live readings, fault codes and drive logs for Karl's 1999 Land Cruiser
 * (1FZ-FE, K-line). Read-only apart from "Clear codes", which asks first and refuses while
 * the engine is turning. All adapter work happens on one background thread.
 */
public class MainActivity extends Activity {
    private static final int REQ_BT_PERMISSION = 1;
    private static final int REQ_BT_ENABLE = 2;
    private static final int REQ_OPEN_LOG = 3;
    private static final String PREFS = "lc105";
    private static final String PREF_DEVICE = "device";

    // colours
    private static final int BG = 0xFF101316;
    private static final int CARD = 0xFF1B2025;
    private static final int CARD_HI = 0xFF262D34;
    private static final int TEXT = 0xFFE8EAED;
    private static final int DIM = 0xFF98A0A8;
    private static final int ACCENT = 0xFFF2A93B;
    private static final int RED = 0xFFE5534B;
    private static final int GREEN = 0xFF57AB5A;

    private static final String[][] TILES = {
        // key, label, unit, decimals
        {"rpm", "Engine speed", "rpm", "0"},
        {"speed_kmh", "Speed (ECU)", "km/h", "0"},
        {"coolant_c", "Coolant", "°C", "0"},
        {"iat_c", "Intake air", "°C", "0"},
        {"map_kpa", "Manifold pressure", "kPa", "0"},
        {"load_pct", "Engine load", "%", "0"},
        {"throttle_pct", "Throttle", "%", "1"},
        {"timing_deg", "Timing advance", "°", "1"},
        {"volts", "Battery", "V", "1"},
        {"fuel_lph_est", "Fuel (estimate)", "L/h", "1"},
    };

    private final Handler ui = new Handler(Looper.getMainLooper());
    private HandlerThread workerThread;
    private Handler worker;

    // Touched only on the worker thread (volatile so the UI can read them for button states).
    private volatile Scanner scanner;
    private volatile Link link;
    private volatile DemoLink demo;
    private volatile DriveLog log;
    private volatile int tab = 0;
    private int liveCycle = 0;
    private int errors = 0;
    private final Map<String, Double> latest = new HashMap<String, Double>();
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
    private GridLayout grid;
    private final Map<String, View[]> tiles = new HashMap<String, View[]>();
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
    }

    @Override
    protected void onDestroy() {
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
        layoutGrid();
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

        TextView title = text("LC105 Scanner", 22, TEXT);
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

    private View buildLive() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        grid = new GridLayout(this);
        for (String[] t : TILES) {
            LinearLayout card = new LinearLayout(this);
            card.setOrientation(LinearLayout.VERTICAL);
            card.setBackground(rounded(CARD, 12));
            card.setPadding(dp(12), dp(10), dp(12), dp(10));
            TextView label = text(t[1], 13, DIM);
            TextView value = text("–", 30, TEXT);
            value.setTypeface(Typeface.DEFAULT_BOLD);
            TextView note = text(t[2], 12, DIM);
            card.addView(label);
            card.addView(value);
            card.addView(note);
            tiles.put(t[0], new View[]{card, value, note});
        }
        layoutGrid();
        col.addView(grid);
        TextView foot = text("Fuel trims: n/a — this truck has no oxygen sensors.\n"
                + "Speed (ECU) is the signal the engine computer gets from the cluster; it reads 0 "
                + "while P0500 is present even though the speedometer works.\n"
                + "Fuel is estimated from rpm, manifold pressure and intake temperature.", 12, DIM);
        foot.setPadding(dp(4), dp(10), dp(4), dp(10));
        col.addView(foot);
        return scroll(col);
    }

    private void layoutGrid() {
        if (grid == null) {
            return;
        }
        float widthDp = getResources().getConfiguration().screenWidthDp;
        int cols = Math.max(2, Math.min(5, (int) (widthDp / 170)));
        grid.removeAllViews();
        grid.setColumnCount(cols);
        for (String[] t : TILES) {
            View card = tiles.get(t[0])[0];
            GridLayout.LayoutParams p = new GridLayout.LayoutParams(
                    GridLayout.spec(GridLayout.UNDEFINED, 1f), GridLayout.spec(GridLayout.UNDEFINED, 1f));
            p.width = 0;
            p.setMargins(dp(4), dp(4), dp(4), dp(4));
            grid.addView(card, p);
        }
    }

    private View buildCodes() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        col.addView(row(button("Read codes", v -> readCodes()), button("Freeze frame", v -> readFreezeFrame())));
        col.addView(row(button("Clear codes…", v -> confirmClear()), button("Copy adapter trace", v -> copyTrace())));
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
            boolean canShare = logUri != null && "content".equals(logUri.getScheme()) && !logging;
            shareButton.setEnabled(canShare);
            shareButton.setAlpha(canShare ? 1f : 0.4f);
        });
    }

    // ------------------------------------------------------------------ connecting
    private void onConnectClicked() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT_PERMISSION);
            return;
        }
        pickDevice();
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] perms, int[] results) {
        super.onRequestPermissionsResult(req, perms, results);
        if (req == REQ_BT_PERMISSION) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
                pickDevice();
            } else {
                setStatus("The app needs the Nearby devices permission to talk to the Bluetooth adapter.", RED);
            }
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
                setStatus(e.getMessage(), RED);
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
            latest.clear();
            liveCycle = 0;
            errors = 0;
            String volts = info.volts == null ? "" : String.format(Locale.ROOT, " · %.1f V", info.volts);
            setStatus((d != null ? "Demo truck · " : "Connected · ") + info.adapter + volts + " · "
                    + info.supported.size() + " readings", GREEN);
            refreshButtons();
            worker.removeCallbacks(loop);
            worker.post(loop);
        } catch (IOException e) {
            closeSession(e.getMessage());
        }
    }

    private void disconnect() {
        worker.post(() -> closeSession("Disconnected."));
    }

    /** Worker thread. */
    private void closeSession(String message) {
        worker.removeCallbacks(loop);
        if (log != null) {
            finishLog();
        }
        scanner = null;
        Link l = link;
        link = null;
        demo = null;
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
                    latest.put("fuel_lph_est", Pids.fuelRateLph(latest.get("rpm"), latest.get("map_kpa"), latest.get("iat_c")));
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

    private void showLive(final Map<String, Double> vals) {
        ui.post(() -> {
            Double rpm = vals.get("rpm");
            for (String[] t : TILES) {
                View[] tile = tiles.get(t[0]);
                TextView value = (TextView) tile[1];
                TextView note = (TextView) tile[2];
                Double v = vals.get(t[0]);
                value.setText(fmt(v, t[3]));
                int color = TEXT;
                String n = t[2];
                if (t[0].equals("iat_c") && v != null && Pids.iatIsFault(v)) {
                    color = RED;
                    n = "°C · sensor dropout (P0110)";
                } else if (t[0].equals("speed_kmh") && v != null && v == 0 && rpm != null && rpm > 1500
                        && vals.get("load_pct") != null && vals.get("load_pct") > 35) {
                    color = ACCENT;
                    n = "km/h · 0 while driving (P0500)";
                } else if (t[0].equals("coolant_c") && v != null && v >= 105) {
                    color = RED;
                    n = "°C · hot";
                } else if (t[0].equals("volts") && v != null) {
                    boolean running = rpm != null && rpm > 0;
                    if (v > 14.8) {
                        color = RED;
                        n = "V · high";
                    } else if (running ? v < 13.2 : v < 12.2) {
                        color = ACCENT;
                        n = running ? "V · low for a running engine" : "V · battery low";
                    }
                }
                value.setTextColor(color);
                note.setText(n);
            }
        });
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
        cm.setPrimaryClip(ClipData.newPlainText("LC105 adapter trace", sb.toString()));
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
                v.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/LC105");
                ContentResolver cr = getContentResolver();
                logUri = cr.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, v);
                if (logUri == null) {
                    throw new IOException("Android would not create the file.");
                }
                os = cr.openOutputStream(logUri);
                logPlace = "Downloads/LC105/" + name;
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
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        logSummary.setText("");
        worker.post(() -> {
            try {
                log = new DriveLog(scanner, new OutputStreamWriter(os, "UTF-8"));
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
        ui.post(() -> {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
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
