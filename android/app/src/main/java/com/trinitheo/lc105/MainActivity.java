package com.trinitheo.lc105;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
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
import android.text.method.LinkMovementMethod;
import android.text.util.Linkify;
import android.widget.TextView;
import android.widget.Toast;

import com.trinitheo.lc105.core.DemoLink;
import com.trinitheo.lc105.core.Dtc;
import com.trinitheo.lc105.core.Pids;
import com.trinitheo.lc105.core.Scanner;
import com.trinitheo.lc105.core.Summary;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Rocinante OS: the screen. Live readings (3D dashboard), fault codes and drive logs for Karl's
 * 1999 Land Cruiser (1FZ-FE, K-line). The connection itself lives in {@link TruckSession}, kept
 * running by {@link TruckService}, so logging and auto-connect carry on with this closed.
 * Read-only apart from "Clear codes", which asks first and refuses while the engine is turning.
 */
public class MainActivity extends Activity {
    private static final int REQ_BT_PERMISSION = 1;
    private static final int REQ_BT_ENABLE = 2;
    private static final int REQ_OPEN_LOG = 3;
    private static final int REQ_AUTO_PERMISSION = 4;
    private static final int REQ_BACKGROUND_LOCATION = 5;
    private static final String PREFS = TruckSession.PREFS;
    private static final String PREF_DEVICE = TruckSession.PREF_DEVICE;
    private static final String PREF_DASH = "dash";

    // colours
    private static final int BG = 0xFF101316;
    private static final int CARD = 0xFF1B2025;
    private static final int CARD_HI = 0xFF262D34;
    private static final int TEXT = 0xFFE8EAED;
    private static final int DIM = TruckSession.DIM;
    private static final int ACCENT = TruckSession.ACCENT;
    private static final int RED = TruckSession.RED;
    private static final int GREEN = TruckSession.GREEN;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private TruckSession session;
    private volatile int tab = 0;
    private boolean resumed;

    // views
    private TextView status;
    private View statusDot;
    private Button connectBtn, demoBtn, disconnectBtn;
    private CheckBox autoBox;
    private boolean settingAutoBox;
    private final Button[] tabButtons = new Button[3];
    private final View[] pages = new View[3];
    private WebView dash;
    private boolean dashReady = false;
    private TextView codesOut;
    private CheckBox demoEngineOff;
    private TextView logStatus, logSummary;
    private Button logButton, shareButton;

    /** What the session tells the screen; every call comes on the main thread. */
    private final TruckSession.Screen screen = new TruckSession.Screen() {
        @Override
        public void onStatus(String text, int color) {
            status.setText(text);
            statusDot.setBackground(rounded(color, 6));
        }

        @Override
        public void onStateChanged() {
            refreshButtons();
        }

        @Override
        public void onDash(String js) {
            if (dash != null && dashReady) {
                dash.evaluateJavascript(js, null);
            }
        }

        @Override
        public void onLogProgress(String text) {
            logStatus.setText(text);
            logStatus.setTextColor(TEXT);
        }

        @Override
        public void onLogSaved(String place, String summary) {
            logStatus.setText("Saved: " + place);
            logStatus.setTextColor(DIM);
            logSummary.setText(summary);
        }

        @Override
        public void onMessage(String text) {
            Toast.makeText(MainActivity.this, text, Toast.LENGTH_LONG).show();
        }
    };

    // ------------------------------------------------------------------ lifecycle
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        session = TruckSession.get(this);
        setContentView(buildUi());
        showTab(0);
        String last = session.lastSummary();
        if (last != null) {
            logSummary.setText(last);
        }
        session.setScreen(screen);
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
        resumed = true;
        if (dash != null) {
            dash.onResume();
        }
        dashVisible();
        session.setScreenState(true, tab == 0);
        TruckService.refresh(this); // on screen: the service may take the GPS type now
    }

    @Override
    protected void onPause() {
        resumed = false;
        if (dash != null) {
            dash.evaluateJavascript("window.lc105&&lc105.setVisible(false)", null);
            dash.onPause();
        }
        session.setScreenState(false, false);
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        session.setScreen(null);
        if (dash != null) {
            dash.destroy();
        }
        // With auto-connect off and no log running, closing the app ends the connection as before.
        if (!session.isAuto() && !session.isLogging() && (session.scanner() != null || session.hasLink())) {
            session.disconnect();
        }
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
        demoBtn = button("Demo truck", v -> session.startDemo());
        disconnectBtn = button("Disconnect", v -> session.disconnect());
        root.addView(row(connectBtn, demoBtn, disconnectBtn));

        autoBox = new CheckBox(this);
        autoBox.setText("Auto-connect: connect by itself and log every drive");
        autoBox.setTextColor(TEXT);
        autoBox.setChecked(session.isAuto());
        autoBox.setOnCheckedChangeListener((b, checked) -> {
            if (settingAutoBox) {
                return;
            }
            if (checked) {
                enableAuto();
            } else {
                session.setAuto(false);
            }
        });
        root.addView(autoBox);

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
                if (session.scanner() == null) {
                    dash.evaluateJavascript("window.lc105&&lc105.update({\"conn\":\"none\"})", null);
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
        demoEngineOff.setOnCheckedChangeListener((b, checked) -> session.post(() -> {
            DemoLink d = session.demo();
            if (d != null) {
                d.engineOff = checked;
            }
        }));
        col.addView(demoEngineOff);
        codesOut = text("Read codes asks the engine computer for stored fault codes "
                + "(it answers the Toyota KWP request 13 FF 00, not the usual mode 03).", 15, TEXT);
        codesOut.setTextIsSelectable(true);
        // Manual page links in the codes text open in the browser when tapped.
        codesOut.setAutoLinkMask(Linkify.WEB_URLS);
        codesOut.setMovementMethod(LinkMovementMethod.getInstance());
        codesOut.setPadding(dp(6), dp(10), dp(6), dp(10));
        codesOut.setLineSpacing(0, 1.15f);
        col.addView(codesOut);
        return scroll(col);
    }

    private View buildLog() {
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        logButton = button("Start log", v -> session.toggleLog());
        shareButton = button("Share last log", v -> shareLog());
        col.addView(row(logButton, button("Summarise a saved log", v -> openLog())));
        col.addView(row(shareButton));
        logStatus = text("With auto-connect on, every drive logs by itself. Or start a log here before you set off. "
                + "It keeps recording with the screen off or another app open. Don't use the phone while driving.", 14, DIM);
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
        if (resumed) {
            session.setScreenState(true, tab == 0);
        }
    }

    private void toast(final String s) {
        ui.post(() -> Toast.makeText(MainActivity.this, s, Toast.LENGTH_LONG).show());
    }

    /** Main thread. */
    private void refreshButtons() {
        boolean on = session.scanner() != null;
        boolean linked = session.hasLink();
        boolean demo = session.demo() != null;
        // With auto-connect holding the adapter, Connect wakes the engine computer straight away.
        connectBtn.setEnabled(!on);
        demoBtn.setEnabled(!on);
        disconnectBtn.setEnabled(on || linked);
        connectBtn.setAlpha(on ? 0.4f : 1f);
        demoBtn.setAlpha(on ? 0.4f : 1f);
        disconnectBtn.setAlpha(on || linked ? 1f : 0.4f);
        demoEngineOff.setVisibility(demo ? View.VISIBLE : View.GONE);
        boolean logging = session.isLogging();
        logButton.setText(logging ? "Stop log" : "Start log");
        logButton.setBackground(rounded(logging ? RED : CARD_HI, 10));
        settingAutoBox = true;
        autoBox.setChecked(session.isAuto());
        settingAutoBox = false;
        if (on || logging) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        } else {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        }
        Uri u = session.logUri();
        boolean canShare = u != null && "content".equals(u.getScheme()) && !logging;
        shareButton.setEnabled(canShare);
        shareButton.setAlpha(canShare ? 1f : 0.4f);
    }

    // ------------------------------------------------------------------ home-screen widget
    /** The widget's Start/Stop log button opens the app with this action. */
    private void handleWidgetIntent(Intent i) {
        if (i == null || !RocinanteWidget.ACTION_TOGGLE_LOG.equals(i.getAction())) {
            return;
        }
        i.setAction(null); // handled: don't run again if the activity is recreated
        ui.post(() -> {
            showTab(2);
            if (session.isLogging() || session.scanner() != null) {
                session.toggleLog();
            } else {
                session.requestLogWhenConnected();
                if (session.hasLink() && session.demo() == null) {
                    session.wakeNow();
                } else {
                    connectLast();
                }
            }
        });
    }

    /** Connect straight to the adapter used last time, or fall back to the picker. */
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
                    session.connect(d);
                    return;
                }
            }
        }
        onConnectClicked();
    }

    // ------------------------------------------------------------------ auto-connect
    /** The Auto-connect box was ticked: permissions first, then switch it on. */
    private void enableAuto() {
        if (getSharedPreferences(PREFS, MODE_PRIVATE).getString(PREF_DEVICE, "").isEmpty()) {
            settingAutoBox = true;
            autoBox.setChecked(false);
            settingAutoBox = false;
            new AlertDialog.Builder(this)
                    .setTitle("Choose your adapter first")
                    .setMessage("Tap Connect once and pick the OBD adapter (OBDII). Then tick Auto-connect, "
                            + "and Rocinante OS will connect to it by itself whenever you're near the truck.")
                    .setPositiveButton("OK", null)
                    .show();
            return;
        }
        List<String> need = basicPermissionsNeeded(true);
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_AUTO_PERMISSION);
            return;
        }
        finishEnablingAuto();
    }

    private void finishEnablingAuto() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            settingAutoBox = true;
            autoBox.setChecked(false);
            settingAutoBox = false;
            toast("Auto-connect needs the Nearby devices permission to reach the adapter.");
            return;
        }
        session.setAuto(true);
        askBackgroundLocation();
    }

    /**
     * Drives that start with the app closed (after the phone restarts, say) only get GPS speed
     * with location allowed all the time. Asked once, with the reason first.
     */
    private void askBackgroundLocation() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (Build.VERSION.SDK_INT < 29
                || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
                || p.getBoolean("askedBackgroundLocation", false)) {
            askBatteryExemption();
            return;
        }
        p.edit().putBoolean("askedBackgroundLocation", true).apply();
        new AlertDialog.Builder(this)
                .setTitle("GPS for drives that log by themselves")
                .setMessage("The engine computer can't see your speed (P0500), so logs use the phone's GPS. "
                        + "For drives that start while the app is closed, set Location to \"Allow all the time\" "
                        + "on the next screen.")
                .setPositiveButton("Continue", (d, w) -> requestPermissions(
                        new String[]{Manifest.permission.ACCESS_BACKGROUND_LOCATION}, REQ_BACKGROUND_LOCATION))
                .setNegativeButton("Not now", (d, w) -> askBatteryExemption())
                .show();
    }

    /** Asked once: lets auto-connect's once-a-minute check run on time while the phone sleeps. */
    private void askBatteryExemption() {
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        if (pm == null || pm.isIgnoringBatteryOptimizations(getPackageName()) || p.getBoolean("askedBattery", false)) {
            return;
        }
        p.edit().putBoolean("askedBattery", true).apply();
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (RuntimeException e) {
            // no such screen on this phone
        }
    }

    // ------------------------------------------------------------------ connecting
    /** Permissions Connect needs; the location and notification ones are asked once only. */
    private List<String> basicPermissionsNeeded(boolean forAuto) {
        List<String> need = new ArrayList<String>();
        SharedPreferences p = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.BLUETOOTH_CONNECT);
        }
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED
                && (forAuto || !p.getBoolean("askedLocation", false))) {
            need.add(Manifest.permission.ACCESS_FINE_LOCATION);
            need.add(Manifest.permission.ACCESS_COARSE_LOCATION);
            p.edit().putBoolean("askedLocation", true).apply();
        }
        // Android 13+: the "logging" notification only shows with this. Asked at Connect (parked),
        // never when a log starts.
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
                && (forAuto || !p.getBoolean("askedNotify", false))) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
            p.edit().putBoolean("askedNotify", true).apply();
        }
        return need;
    }

    private void onConnectClicked() {
        List<String> need = basicPermissionsNeeded(false);
        if (!need.isEmpty()) {
            requestPermissions(need.toArray(new String[0]), REQ_BT_PERMISSION);
            return;
        }
        if (session.hasLink() && session.demo() == null) {
            session.wakeNow(); // auto-connect already holds the adapter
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
                screen.onStatus("The app needs the Nearby devices permission to talk to the Bluetooth adapter.", RED);
                return;
            }
            if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
                toast("Without precise location the app can't get your speed from GPS; "
                        + "it will judge driving from the engine instead.");
            }
            pickDevice();
        } else if (req == REQ_AUTO_PERMISSION) {
            finishEnablingAuto();
        } else if (req == REQ_BACKGROUND_LOCATION) {
            askBatteryExemption();
        }
    }

    @SuppressWarnings("MissingPermission")
    private void pickDevice() {
        BluetoothManager bm = getSystemService(BluetoothManager.class);
        BluetoothAdapter adapter = bm == null ? null : bm.getAdapter();
        if (adapter == null) {
            screen.onStatus("This phone has no Bluetooth.", RED);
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
                .setItems(labels, (dialog, which) -> session.connect(list.get(which)))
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

    private static String fmt(Double v, String decimals) {
        if (v == null) {
            return "–";
        }
        return "0".equals(decimals) ? String.valueOf(Math.round(v)) : String.format(Locale.ROOT, "%.1f", v);
    }

    // ------------------------------------------------------------------ codes
    private Scanner needScanner() {
        Scanner s = session.scanner();
        if (s == null) {
            toast("Connect first (or try the demo truck).");
        }
        return s;
    }

    private void showCodes(final String s) {
        ui.post(() -> codesOut.setText(s));
    }

    private void readCodes() {
        final Scanner scanner = needScanner();
        if (scanner == null) {
            return;
        }
        showCodes("Reading codes…");
        session.post(() -> {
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
                        if (!i.note.isEmpty()) {
                            sb.append("Manual says: ").append(i.note).append('\n');
                        }
                        if (!i.url.isEmpty()) {
                            sb.append("Open the page: ").append(i.url).append('\n');
                        }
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
        final Scanner scanner = needScanner();
        if (scanner == null) {
            return;
        }
        showCodes("Reading the freeze frame…");
        session.post(() -> {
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
        final Scanner s = needScanner();
        if (s == null) {
            return;
        }
        showCodes("Asking the engine computer who it is…");
        session.post(() -> {
            try {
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
        if (needScanner() == null) {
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
        final Scanner scanner = needScanner();
        if (scanner == null) {
            return;
        }
        showCodes("Clearing…");
        session.post(() -> {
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
        String t = session.traceText();
        if (t.isEmpty()) {
            toast("Nothing yet. Connect first.");
            return;
        }
        ClipboardManager cm = getSystemService(ClipboardManager.class);
        cm.setPrimaryClip(ClipData.newPlainText("Rocinante OS adapter trace", t));
        toast("Adapter trace copied (" + session.traceSize() + " exchanges). Paste it to Claude.");
    }

    // ------------------------------------------------------------------ drive log
    private void shareLog() {
        Uri u = session.logUri();
        if (u == null) {
            return;
        }
        Intent send = new Intent(Intent.ACTION_SEND);
        send.setType("text/csv");
        send.putExtra(Intent.EXTRA_STREAM, u);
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
