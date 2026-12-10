package com.trinitheo.lc105.core;

import java.util.HashSet;
import java.util.Set;

/**
 * The live readings this truck's ECU answers (reply to 0100: 9E 3E 80 00 =
 * 01 04 05 06 07 0B 0C 0D 0E 0F 11) and how to decode them (SAE J1979).
 * No MAF (MAP-based engine) and no O2 sensors, so fuel trims are always raw 00.
 */
public final class Pids {
    private Pids() {}

    /** Display order on the Live screen. */
    public static final int[] ALL = {0x0C, 0x0D, 0x05, 0x0B, 0x0F, 0x04, 0x11, 0x0E, 0x06, 0x07};
    /** Read every logging cycle. */
    public static final int[] FAST = {0x0C, 0x0B, 0x0D, 0x04, 0x11};
    /** Read every fifth cycle (the K-line is slow, ~0.1 s a request). */
    public static final int[] SLOW = {0x05, 0x0F, 0x0E};

    public static String key(int pid) {
        switch (pid) {
            case 0x04: return "load_pct";
            case 0x05: return "coolant_c";
            case 0x06: return "stft_pct";
            case 0x07: return "ltft_pct";
            case 0x0B: return "map_kpa";
            case 0x0C: return "rpm";
            case 0x0D: return "speed_kmh";
            case 0x0E: return "timing_deg";
            case 0x0F: return "iat_c";
            case 0x11: return "throttle_pct";
            default: return String.format("pid_%02X", pid);
        }
    }

    public static String name(int pid) {
        switch (pid) {
            case 0x01: return "Check engine light and code count";
            case 0x04: return "Engine load";
            case 0x05: return "Coolant";
            case 0x06: return "Short-term fuel trim";
            case 0x07: return "Long-term fuel trim";
            case 0x0B: return "Manifold pressure";
            case 0x0C: return "Engine speed";
            case 0x0D: return "Speed (ECU)";
            case 0x0E: return "Timing advance";
            case 0x0F: return "Intake air";
            case 0x11: return "Throttle";
            default: return String.format("PID %02X", pid);
        }
    }

    public static String unit(int pid) {
        switch (pid) {
            case 0x04: case 0x06: case 0x07: case 0x11: return "%";
            case 0x05: case 0x0F: return "°C";
            case 0x0B: return "kPa";
            case 0x0C: return "rpm";
            case 0x0D: return "km/h";
            case 0x0E: return "°";
            default: return "";
        }
    }

    public static int nbytes(int pid) {
        return pid == 0x0C ? 2 : 1;
    }

    /** Decode a value whose first byte is d[off]. Returns null when there is nothing meaningful. */
    public static Double decode(int pid, byte[] d, int off) {
        if (d.length < off + nbytes(pid)) {
            return null;
        }
        int a = d[off] & 0xFF;
        switch (pid) {
            case 0x04: case 0x11: return round1(a * 100.0 / 255);
            case 0x05: case 0x0F: return (double) (a - 40);
            case 0x06: case 0x07: return a == 0 ? null : round1((a - 128) * 100.0 / 128);
            case 0x0B: case 0x0D: return (double) a;
            case 0x0C: return (double) Math.round((a * 256 + (d[off + 1] & 0xFF)) / 4.0);
            case 0x0E: return a / 2.0 - 64;
            default: return null;
        }
    }

    public static Set<Integer> supportedFromMask(byte[] d, int off) {
        Set<Integer> out = new HashSet<Integer>();
        for (int i = 0; i < 32; i++) {
            if ((d[off + i / 8] & (0x80 >> (i % 8))) != 0) {
                out.add(i + 1);
            }
        }
        return out;
    }

    // ---- fuel estimate: speed-density from RPM, MAP and intake temperature ----
    public static final double DISPLACEMENT_L = 4.477; // 1FZ-FE
    public static final double FUEL_DENSITY_KG_L = 0.745;
    public static final double FALLBACK_IAT_C = 30.0;
    /** Deceleration fuel cut: throttle shut (idle switch reads 11.8 %) and above idle. Same as pids.py. */
    public static final double CLOSED_THROTTLE_PCT = 12.5;
    public static final double FUEL_CUT_RPM = 1200;

    /** -40 °C means an open circuit, 140 °C or more a short (Toyota manual DI-28). */
    public static boolean iatIsFault(Double iat) {
        return iat == null || iat <= -40 || iat >= 140;
    }

    public static Double fuelRateLph(Double rpm, Double mapKpa, Double iatC) {
        return fuelRateLph(rpm, mapKpa, iatC, 0.80, 14.7, 1.0);
    }

    /** Estimate with the throttle reading, so deceleration fuel cut reads zero. */
    public static Double fuelRateLph(Double rpm, Double mapKpa, Double iatC, Double throttlePct) {
        if (rpm != null && throttlePct != null && throttlePct <= CLOSED_THROTTLE_PCT && rpm >= FUEL_CUT_RPM) {
            return 0.0;
        }
        return fuelRateLph(rpm, mapKpa, iatC);
    }

    public static Double fuelRateLph(Double rpm, Double mapKpa, Double iatC, double ve, double afr, double scale) {
        if (rpm == null || rpm == 0 || mapKpa == null) {
            return null;
        }
        double t = iatIsFault(iatC) ? FALLBACK_IAT_C : iatC;
        double airDensity = (mapKpa * 1000) / (287.05 * (t + 273.15));
        double sweptM3PerS = (DISPLACEMENT_L / 1000) / 2 * (rpm / 60);
        double airGs = airDensity * sweptM3PerS * ve * 1000;
        double fuelGs = airGs / afr;
        return Math.round(fuelGs * 3600 / (FUEL_DENSITY_KG_L * 1000) * scale * 100) / 100.0;
    }

    static double round1(double v) {
        return Math.round(v * 10) / 10.0;
    }
}
