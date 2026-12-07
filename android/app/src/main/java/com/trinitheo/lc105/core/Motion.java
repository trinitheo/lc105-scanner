package com.trinitheo.lc105.core;

/**
 * Is the truck off, idling or driving, and how fast is it going?
 *
 * The ECU's own speed can't be trusted while P0500 is present (it reads 0 on the move), so
 * the phone's GPS speed comes first. With no GPS fix, a non-zero ECU speed is believed; with
 * neither, the engine decides: high rpm under load means driving, low rpm and light load
 * means idling. Changes are debounced so a stop at a junction or a GPS wobble doesn't flicker.
 */
public final class Motion {
    public enum State { OFF, IDLE, DRIVING }

    /** Below this the engine isn't running (cranking is about 200 rpm). */
    static final double RUNNING_RPM = 250;
    static final double MOVING_KMH = 3.0;
    static final double STOPPED_KMH = 1.5;
    static final double SURE_KMH = 8.0;
    static final double TO_DRIVING_S = 2.0;
    static final double TO_IDLE_S = 4.0;

    private State state = State.OFF;
    private State pending;
    private double pendingSince;
    private Double speed;
    private String source = "";

    public State state() {
        return state;
    }

    /** km/h while driving (null when moving with no speed source), 0 when stopped. */
    public Double speedKmh() {
        return state == State.DRIVING ? speed : (state == State.IDLE ? Double.valueOf(0) : null);
    }

    /** "GPS", "ECU" or "" (no speed source). */
    public String source() {
        return state == State.DRIVING ? source : "";
    }

    /**
     * @param t      seconds, any steady clock
     * @param gpsKmh GPS speed from a fix in the last few seconds, or null
     */
    public State update(double t, Double rpm, Double load, Double ecuKmh, Double gpsKmh) {
        if (rpm == null || rpm < RUNNING_RPM) {
            state = State.OFF;
            pending = null;
            speed = null;
            source = "";
            return state;
        }
        if (state == State.OFF) {
            state = State.IDLE; // engine just started
        }
        State want;
        boolean sure = false;
        if (gpsKmh != null) {
            speed = gpsKmh;
            source = "GPS";
            if (gpsKmh >= MOVING_KMH) {
                want = State.DRIVING;
                sure = gpsKmh >= SURE_KMH;
            } else if (gpsKmh <= STOPPED_KMH) {
                want = State.IDLE;
            } else {
                want = state;
            }
        } else if (ecuKmh != null && ecuKmh > 2) {
            speed = ecuKmh;
            source = "ECU";
            want = State.DRIVING;
            sure = true;
        } else {
            speed = null;
            source = "";
            double l = load == null ? 0 : load;
            if (rpm > 1300 && l > 30) {
                want = State.DRIVING;
            } else if (rpm < 1100 && l < 32) {
                want = State.IDLE;
            } else {
                want = state;
            }
        }

        if (want == state) {
            pending = null;
        } else if (sure && want == State.DRIVING) {
            state = want;
            pending = null;
        } else {
            if (pending != want) {
                pending = want;
                pendingSince = t;
            }
            double wait = want == State.DRIVING ? TO_DRIVING_S : TO_IDLE_S;
            if (t - pendingSince >= wait) {
                state = want;
                pending = null;
            }
        }
        return state;
    }
}
