package com.trinitheo.lc105;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.SystemClock;
import android.view.View;
import android.widget.RemoteViews;

import com.trinitheo.lc105.core.LastDrive;

import java.util.Locale;

/**
 * Home-screen widget: a start/stop log button, live readings while connected, and the last
 * saved drive's distance and fuel economy. Resizable: a short widget shows one line under the
 * header, a tall one shows everything.
 *
 * The button opens the app with {@link #ACTION_TOGGLE_LOG}; the app connects to the last
 * adapter if needed and starts or stops the log (LogService then keeps it going in the
 * background). The app pushes what to show with {@link #setLive}: nothing is polled.
 */
public final class RocinanteWidget extends AppWidgetProvider {
    static final String ACTION_TOGGLE_LOG = "com.trinitheo.lc105.TOGGLE_LOG";
    static final String PREFS = "lc105";
    static final String PREF_LAST_DRIVE = "lastDrive";
    private static final long MIN_PUSH_MS = 3000;

    // What the app last pushed; reset if Android restarts the app.
    private static volatile boolean connected, logging;
    private static volatile String status, readings, economy;
    private static long lastPushMs;

    /** Any thread. Throttled to one redraw every 3 s unless force. */
    static void setLive(Context c, boolean isConnected, boolean isLogging, String statusText,
            String readingsText, String economyText, boolean force) {
        boolean changed = isConnected != connected || isLogging != logging;
        connected = isConnected;
        logging = isLogging;
        status = statusText;
        readings = readingsText;
        economy = economyText;
        long now = SystemClock.elapsedRealtime();
        synchronized (RocinanteWidget.class) {
            if (!force && !changed && now - lastPushMs < MIN_PUSH_MS) {
                return;
            }
            lastPushMs = now;
        }
        refresh(c);
    }

    static void refresh(Context c) {
        try {
            AppWidgetManager m = AppWidgetManager.getInstance(c);
            int[] ids = m.getAppWidgetIds(new ComponentName(c, RocinanteWidget.class));
            for (int id : ids) {
                m.updateAppWidget(id, views(c, m.getAppWidgetOptions(id)));
            }
        } catch (RuntimeException e) {
            // no widget host (or none placed): nothing to draw
        }
    }

    @Override
    public void onUpdate(Context c, AppWidgetManager m, int[] ids) {
        for (int id : ids) {
            m.updateAppWidget(id, views(c, m.getAppWidgetOptions(id)));
        }
    }

    @Override
    public void onAppWidgetOptionsChanged(Context c, AppWidgetManager m, int id, Bundle options) {
        m.updateAppWidget(id, views(c, options));
    }

    private static RemoteViews views(Context c, Bundle options) {
        // Portrait size in dp: the narrowest width and the tallest height the launcher gives it.
        int w = options == null ? 250 : options.getInt(AppWidgetManager.OPTION_APPWIDGET_MIN_WIDTH, 250);
        int h = options == null ? 110 : options.getInt(AppWidgetManager.OPTION_APPWIDGET_MAX_HEIGHT, 110);
        boolean tall = h >= 100;
        boolean wide = w >= 220;

        RemoteViews v = new RemoteViews(c.getPackageName(), R.layout.widget);
        boolean on = connected;
        boolean rec = logging;
        v.setTextViewText(R.id.w_status, status != null ? status : c.getString(R.string.widget_idle));
        v.setTextViewText(R.id.w_button, rec ? (wide ? "■ Stop log" : "■ Stop") : (wide ? "▶ Start log" : "▶ Log"));
        v.setInt(R.id.w_button, "setBackgroundResource", rec ? R.drawable.widget_btn_stop : R.drawable.widget_btn);

        boolean showReadings = on && readings != null && (tall || wide);
        v.setViewVisibility(R.id.w_readings, showReadings ? View.VISIBLE : View.GONE);
        if (showReadings) {
            v.setTextViewText(R.id.w_readings, readings);
        }
        boolean showEconomy = on && economy != null && tall;
        v.setViewVisibility(R.id.w_economy, showEconomy ? View.VISIBLE : View.GONE);
        if (showEconomy) {
            v.setTextViewText(R.id.w_economy, economy);
        }
        // The last drive fills the space when not connected, and sits at the bottom when tall.
        boolean showLast = tall || (!on && wide);
        v.setViewVisibility(R.id.w_last, showLast ? View.VISIBLE : View.GONE);
        if (showLast) {
            LastDrive d = LastDrive.decode(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString(PREF_LAST_DRIVE, null));
            v.setTextViewText(R.id.w_last, d == null ? c.getString(R.string.widget_no_drives)
                    : "Last drive · " + d.line(Locale.getDefault()));
        }

        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.w_root,
                PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        Intent toggle = new Intent(c, MainActivity.class).setAction(ACTION_TOGGLE_LOG)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        v.setOnClickPendingIntent(R.id.w_button,
                PendingIntent.getActivity(c, 1, toggle, PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT));
        return v;
    }
}
