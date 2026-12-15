package com.trinitheo.lc105.core;

/**
 * When to look for the adapter, when to wake the engine computer, and when to start and stop
 * logs on their own. Pure timing logic (seconds on any clock), so it can be tested without a
 * phone; TruckSession does the Bluetooth and K-line work it asks for.
 *
 * The adapter sits in DLC3 with battery power all the time, so it answers over Bluetooth
 * whenever the phone is in range, ignition or not. The engine computer only answers with the
 * ignition ON, and when the ignition goes off it simply stops answering (readings come back
 * empty, not as errors).
 */
public final class AutoConnect {
    /** Out of range or switched off: try the adapter again after this long. */
    public static final double ADAPTER_RETRY_S = 60;
    /** Adapter connected, ignition off: try to wake the engine computer this often at first... */
    public static final double ECU_RETRY_FAST_S = 15;
    /** ...for this long after the adapter connected or the ignition went off; then only on charging. */
    public static final double ECU_FAST_WINDOW_S = 300;
    /** Parked with the phone in range: read the battery voltage this often. */
    public static final double PARKED_CHECK_S = 60;
    /** Battery above this means the alternator is charging, so the engine is running: try now. */
    public static final double CHARGING_VOLTS = 13.3;
    /** Never try to wake it more often than this, whatever the voltage says. */
    public static final double ECU_MIN_GAP_S = 8;
    /** The engine counts as running above this. */
    public static final double RUNNING_RPM = 400;
    /** No rpm at all for this long: the ignition is off. */
    public static final double SILENT_S = 8;
    /** Engine stopped (rpm 0) but ignition still on this long: end a log that started itself. */
    public static final double ENGINE_OFF_S = 120;

    public enum Decision { NONE, START_LOG, STOP_LOG, ECU_GONE }

    public boolean autoLog = true;

    private double nextAdapterTry = 0;
    private double adapterSince = Double.NaN;
    private double lastEcuTry = Double.NEGATIVE_INFINITY;
    private double quietSince = Double.NaN;
    private double lastRpmAt = Double.NaN;
    private double engineOffSince = Double.NaN;
    private boolean autoStartedLog;
    private boolean heldUntilEngineStops;

    // ---- the adapter ----
    public boolean shouldTryAdapter(double now) {
        return now >= nextAdapterTry;
    }

    public void adapterFailed(double now) {
        nextAdapterTry = now + ADAPTER_RETRY_S;
    }

    public void adapterOpened(double now) {
        adapterSince = now;
        quietSince = now;
        lastEcuTry = Double.NEGATIVE_INFINITY;
    }

    /** The Bluetooth link dropped (out of range, adapter unplugged): look again soon. */
    public void adapterLost(double now) {
        adapterSince = Double.NaN;
        nextAdapterTry = now + 5;
    }

    // ---- the engine computer ----
    /**
     * Adapter connected, engine computer not answering yet. volts may be null.
     * Tries every 15 s for the first 5 minutes after the adapter connected or the ignition went
     * off, or while the app is open. After that, parked near the phone (overnight at home), it
     * only tries when the battery shows the alternator charging: the engine has started.
     */
    public boolean shouldWakeEcu(double now, Double volts, boolean appOpen) {
        double since = now - lastEcuTry;
        if (since < ECU_MIN_GAP_S) {
            return false;
        }
        if (volts != null && volts >= CHARGING_VOLTS) {
            return true;
        }
        double quiet = Double.isNaN(quietSince) ? 0 : now - quietSince;
        return (appOpen || quiet < ECU_FAST_WINDOW_S) && since >= ECU_RETRY_FAST_S;
    }

    /** How soon to look again while the adapter is connected and the ignition is off. */
    public double checkEvery(double now, boolean appOpen) {
        double quiet = Double.isNaN(quietSince) ? 0 : now - quietSince;
        return appOpen || quiet < ECU_FAST_WINDOW_S ? ECU_RETRY_FAST_S : PARKED_CHECK_S;
    }

    public void ecuTried(double now) {
        lastEcuTry = now;
    }

    public void ecuLive(double now) {
        lastRpmAt = now;
        engineOffSince = Double.NaN;
    }

    /**
     * One reading while the engine computer is live. rpm null means it didn't answer.
     * logging: a log is running (whoever started it).
     */
    public Decision onReading(double now, Double rpm, boolean logging) {
        if (rpm == null) {
            if (!Double.isNaN(lastRpmAt) && now - lastRpmAt >= SILENT_S) {
                // Ignition off. Any log ends here; the next drive starts a new one.
                quietSince = now;
                lastEcuTry = now;
                lastRpmAt = Double.NaN;
                engineOffSince = Double.NaN;
                boolean was = autoStartedLog;
                autoStartedLog = false;
                heldUntilEngineStops = false;
                return logging || was ? Decision.STOP_LOG : Decision.ECU_GONE;
            }
            return Decision.NONE;
        }
        lastRpmAt = now;
        boolean running = rpm > RUNNING_RPM;
        if (running) {
            engineOffSince = Double.NaN;
            if (!logging && autoLog && !heldUntilEngineStops) {
                autoStartedLog = true;
                return Decision.START_LOG;
            }
            return Decision.NONE;
        }
        heldUntilEngineStops = false;
        if (Double.isNaN(engineOffSince)) {
            engineOffSince = now;
        }
        if (logging && autoStartedLog && now - engineOffSince >= ENGINE_OFF_S) {
            autoStartedLog = false;
            return Decision.STOP_LOG;
        }
        return Decision.NONE;
    }

    /** A log was stopped by hand: don't start another until the engine has stopped. */
    public void logStoppedByHand() {
        autoStartedLog = false;
        heldUntilEngineStops = true;
    }

    public boolean autoStartedLog() {
        return autoStartedLog;
    }
}
