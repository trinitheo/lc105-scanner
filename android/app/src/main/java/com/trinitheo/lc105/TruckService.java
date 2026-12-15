package com.trinitheo.lc105;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

/**
 * Keeps {@link TruckSession} alive with the screen off or the app closed: while auto-connect
 * is on, while the adapter is connected, and while a log runs. Android allows that only with a
 * notification, which shows what the session is doing ("Waiting for the truck", "Logging the
 * drive · 12 min").
 *
 * Without it (before build 10) Android cut GPS as soon as the app left the screen and froze it
 * about a minute later: the 14 Dec 2026 logs have 20-minute holes.
 */
public final class TruckService extends Service {
    private static final String CHANNEL = "logging";
    private static final int NOTE_ID = 1;
    static volatile boolean running;

    /**
     * Android 14+ only lets a "connected device" service start with the Bluetooth permission.
     * A service that starts and then can't go to the foreground crashes the app, so it is only
     * started when this holds.
     */
    static boolean canRun(Context c) {
        return Build.VERSION.SDK_INT < 31
                || c.checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED;
    }

    /** Main thread: start or stop the service to match the session. */
    static void sync(Context c) {
        TruckSession s = TruckSession.get(c);
        if (s.wantsService() && !running && canRun(c)) {
            Intent i = new Intent(c, TruckService.class);
            try {
                if (Build.VERSION.SDK_INT >= 26) {
                    c.startForegroundService(i);
                } else {
                    c.startService(i);
                }
            } catch (RuntimeException e) {
                // Android 12+ refuses from the background; the next time the app is opened it starts
            }
        } else if (!s.wantsService() && running) {
            c.stopService(new Intent(c, TruckService.class));
        }
    }

    /** Main thread, with the app on screen: start it again so it picks up the GPS permission. */
    static void refresh(Context c) {
        if (running && Build.VERSION.SDK_INT >= 26 && canRun(c)) {
            try {
                c.startForegroundService(new Intent(c, TruckService.class));
            } catch (RuntimeException e) {
                // fine: it keeps running as it was
            }
        } else {
            sync(c);
        }
    }

    /** Main thread: redraw the notification with the session's latest line. */
    static void update(Context c) {
        if (!running) {
            return;
        }
        NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm != null) {
            nm.notify(NOTE_ID, note(c, TruckSession.get(c).notificationText()));
        }
    }

    @Override
    public void onCreate() {
        super.onCreate();
        running = true;
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        TruckSession s = TruckSession.get(this);
        if (!goForeground(note(this, s.notificationText()))) {
            stopSelf();
            return START_NOT_STICKY;
        }
        s.serviceStarted();
        // With auto-connect on, Android brings it back if it ever has to stop the app.
        return s.isAuto() ? START_STICKY : START_NOT_STICKY;
    }

    private boolean goForeground(Notification n) {
        if (Build.VERSION.SDK_INT < 29) {
            startForeground(NOTE_ID, n);
            return true;
        }
        int bt = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE;
        boolean gps = checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
        try {
            // The location type keeps GPS speed coming while the app is off screen.
            startForeground(NOTE_ID, n, gps ? bt | ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION : bt);
            return true;
        } catch (RuntimeException e) {
            if (!gps) {
                return false;
            }
        }
        try {
            // Started from the background (after a reboot, say): Bluetooth only. GPS still works if
            // location is allowed all the time; otherwise it comes back once the app is opened.
            startForeground(NOTE_ID, n, bt);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    static Notification note(Context c, String text) {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) c.getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "Truck connection", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Shown while Rocinante OS waits for the truck, is connected, or logs a drive.");
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(c, CHANNEL);
        } else {
            b = new Notification.Builder(c);
        }
        Intent open = new Intent(c, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(c, 0, open, PendingIntent.FLAG_IMMUTABLE);
        return b.setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("Rocinante OS")
                .setContentText(text)
                .setContentIntent(pi)
                .setOngoing(true)
                .setOnlyAlertOnce(true)
                .build();
    }

    @Override
    public void onDestroy() {
        running = false;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
