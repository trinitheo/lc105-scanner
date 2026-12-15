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
import android.os.PowerManager;

/**
 * Keeps a drive log recording when the phone is locked or another app is in front.
 *
 * Without it Android treats the app as idle once it leaves the screen: GPS updates stop at once
 * and about a minute later the app is frozen, so the log goes blank or stops (seen on every log
 * of 14 Dec 2026). A foreground service with a notification tells Android the app is working
 * for the driver. The Bluetooth reads and GPS stay in MainActivity; this service only holds the
 * app in the foreground state and keeps the processor awake while a log runs.
 */
public final class LogService extends Service {
    private static final String CHANNEL = "logging";
    private static final int NOTE_ID = 1;
    private static final long MAX_HOLD_MS = 10L * 60 * 60 * 1000;

    private PowerManager.WakeLock wake;

    /** UI thread, while the app is on screen (Android 12+ refuses to start one from the background). */
    static void start(Context c) {
        Intent i = new Intent(c, LogService.class);
        try {
            if (Build.VERSION.SDK_INT >= 26) {
                c.startForegroundService(i);
            } else {
                c.startService(i);
            }
        } catch (RuntimeException e) {
            // Not allowed right now: the log still runs, just as it did before this service existed.
        }
    }

    static void stop(Context c) {
        c.stopService(new Intent(c, LogService.class));
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        Notification n = note();
        if (!goForeground(n)) {
            stopSelf();
            return START_NOT_STICKY;
        }
        if (wake == null) {
            PowerManager pm = (PowerManager) getSystemService(Context.POWER_SERVICE);
            if (pm != null) {
                wake = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Rocinante:log");
                wake.setReferenceCounted(false);
                wake.acquire(MAX_HOLD_MS);
            }
        }
        // If Android ever kills the app, don't restart this service on its own: the log is gone.
        return START_NOT_STICKY;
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
            startForeground(NOTE_ID, n, bt); // the log keeps going, without GPS when off screen
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private Notification note() {
        Notification.Builder b;
        if (Build.VERSION.SDK_INT >= 26) {
            NotificationManager nm = (NotificationManager) getSystemService(Context.NOTIFICATION_SERVICE);
            if (nm != null && nm.getNotificationChannel(CHANNEL) == null) {
                NotificationChannel ch = new NotificationChannel(CHANNEL, "Drive log", NotificationManager.IMPORTANCE_LOW);
                ch.setDescription("Shown while Rocinante OS records a drive.");
                nm.createNotificationChannel(ch);
            }
            b = new Notification.Builder(this, CHANNEL);
        } else {
            b = new Notification.Builder(this);
        }
        Intent open = new Intent(this, MainActivity.class).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pi = PendingIntent.getActivity(this, 0, open, PendingIntent.FLAG_IMMUTABLE);
        return b.setSmallIcon(android.R.drawable.stat_sys_data_bluetooth)
                .setContentTitle("Rocinante OS is logging the drive")
                .setContentText("Keeps recording with the screen off. Open the app to stop.")
                .setContentIntent(pi)
                .setOngoing(true)
                .build();
    }

    @Override
    public void onDestroy() {
        if (wake != null && wake.isHeld()) {
            wake.release();
        }
        wake = null;
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
