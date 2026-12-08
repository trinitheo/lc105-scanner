package com.trinitheo.lc105.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * A pretend Land Cruiser behind a pretend ELM327, so the app can be tried without the truck.
 *
 * It answers like the real truck did in the Car Scanner logs: the same supported-PID mask,
 * 03 gives NO DATA, codes come back on 13FF00. The drive loops: cold idle, then stop-start
 * driving. It acts out the truck's two known faults: P0500 (the ECU's speed is mostly 0 while
 * moving) and P0110 (intake air temperature now and then drops to -40 °C).
 */
public class DemoLink implements Link {
    /** Each request on the real K-line takes about 0.11 s. */
    public static final double REQUEST_S = 0.11;

    private double vt = 0;
    private final double speedup;
    private final long delayMs;
    private final Random rng;
    public final List<String> codes;
    /** Ignition ON, engine off: rpm 0 (lets the demo show clearing codes). */
    public boolean engineOff = false;
    private volatile double trueKmh = 0;
    private boolean busUp = false;
    private String out = "";

    /**
     * @param speedup how far the virtual clock moves per request, as a multiple of REQUEST_S
     * @param delayMs real wait per request (110 in the app so it feels like the truck; 0 in tests)
     */
    public DemoLink(double speedup, long delayMs, long seed) {
        this.speedup = speedup;
        this.delayMs = delayMs;
        this.rng = new Random(seed);
        this.codes = new ArrayList<String>(Arrays.asList("P0110", "P0500"));
    }

    public DemoLink() {
        this(1.0, 0, 7);
    }

    public final Scanner.Clock clock = new Scanner.Clock() {
        @Override
        public double seconds() {
            return vt;
        }
    };

    @Override
    public void write(String text) {
        String cmd = text.trim().toUpperCase(Locale.ROOT).replace(" ", "");
        vt += REQUEST_S * speedup;
        out = answer(cmd);
    }

    @Override
    public String readUntilPrompt(long timeoutMs) {
        if (delayMs > 0) {
            try {
                Thread.sleep(delayMs);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        return out + "\r\r>";
    }

    @Override
    public void close() {}

    /** The pretend truck's real speed, before P0500 hides it from the ECU: the demo's "GPS". */
    public double trueSpeedKmh() {
        return trueKmh;
    }

    // ---- the truck ----
    private double uniform(double a, double b) {
        return a + (b - a) * rng.nextDouble();
    }

    /** rpm, ecu speed, map, load, throttle, coolant, iat, timing, volts */
    double[] state() {
        double t = vt;
        double coolant = Math.min(86, 35 + t * 0.12);
        double rpm, speed, mp, thr;
        if (t < 90) {
            rpm = 950 - t * 2.5; speed = 0; mp = 31; thr = 11.8;
        } else {
            double ph = (t - 90) % 150;
            if (ph < 15) {
                rpm = 1100 + ph * 110; speed = ph * 3.6; mp = 55 + ph; thr = 25 + ph * 2;
            } else if (ph < 90) {
                rpm = 2150 + 120 * Math.sin(ph / 7);
                speed = 62 + 6 * Math.sin(ph / 9); mp = 58 + 6 * Math.sin(ph / 5); thr = 24;
            } else if (ph < 110) {
                double k = (ph - 90) / 20;
                rpm = 2150 - 1450 * k; speed = 62 * (1 - k); mp = 22; thr = 11.8;
            } else {
                rpm = 680; speed = 0; mp = 28; thr = 11.8;
            }
        }
        rpm += uniform(-15, 15);
        mp += uniform(-1, 1);
        if (engineOff) {
            rpm = 0; speed = 0; mp = 100; thr = 11.8;
        }
        double load = Math.min(100, Math.max(18, mp * 0.9));
        double iat = 33 + 4 * Math.sin(t / 200) + uniform(-0.5, 0.5);
        if (codes.contains("P0110") && rng.nextDouble() < 0.04) {
            iat = -40;
        }
        trueKmh = speed;
        double ecuSpeed = speed;
        if (codes.contains("P0500") && rng.nextDouble() < 0.85) {
            ecuSpeed = 0;
        }
        double timing = speed > 0 ? 5 + (rpm - 650) / 120 : 5;
        double volts = 14.0 + uniform(-0.05, 0.1);
        return new double[]{Math.max(0, rpm), Math.max(0, ecuSpeed), mp, load, thr, coolant, iat, timing, volts};
    }

    private static byte b(double v) {
        return (byte) ((int) Math.round(v) & 0xFF);
    }

    byte[] pidBytes(int pid) {
        double[] s = state();
        switch (pid) {
            case 0x00: return Kwp.hex("9E3E8000");
            case 0x01: return new byte[]{(byte) ((codes.isEmpty() ? 0 : 0x80) | codes.size())};
            case 0x04: return new byte[]{b(s[3] * 255 / 100)};
            case 0x05: return new byte[]{b(s[5] + 40)};
            case 0x06: case 0x07: return new byte[]{0};
            case 0x0B: return new byte[]{b(s[2])};
            case 0x0C: {
                int r = (int) Math.round(s[0] * 4);
                return new byte[]{(byte) (r >> 8), (byte) r};
            }
            case 0x0D: return new byte[]{b(s[1])};
            case 0x0E: return new byte[]{b((s[7] + 64) * 2)};
            case 0x0F: return new byte[]{b(Math.max(0, Math.round(s[6]) + 40))};
            case 0x11: return new byte[]{b(s[4] * 255 / 100)};
            default: return null;
        }
    }

    private static byte[] cat(byte[] a, byte[] c) {
        byte[] r = Arrays.copyOf(a, a.length + c.length);
        System.arraycopy(c, 0, r, a.length, c.length);
        return r;
    }

    private String answer(String cmd) {
        if (cmd.startsWith("AT")) {
            if (cmd.equals("ATZ") || cmd.equals("ATI")) {
                busUp = false;
                return "\r\rELM327 v1.5";
            }
            if (cmd.equals("ATRV")) {
                return String.format(Locale.ROOT, "%.1fV", state()[8]);
            }
            if (cmd.equals("ATDP")) {
                return "ISO 14230-4 (KWP 5BAUD)";
            }
            return "OK";
        }
        String prefix = "";
        if (!busUp) {
            busUp = true;
            prefix = "BUS INIT: ...OK\r";
        }
        StringBuilder sb = new StringBuilder(prefix);
        List<String> lines = obd(cmd);
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) {
                sb.append('\r');
            }
            sb.append(lines.get(i));
        }
        return sb.toString();
    }

    private List<String> obd(String cmd) {
        List<String> r = new ArrayList<String>();
        if (cmd.startsWith("01") && (cmd.length() == 4 || cmd.length() == 5)) {
            int pid = Integer.parseInt(cmd.substring(2, 4), 16);
            byte[] v = pidBytes(pid);
            r.add(v == null ? "NO DATA" : Kwp.buildFrame(cat(new byte[]{0x41, (byte) pid}, v)));
        } else if (cmd.equals("13FF00")) {
            byte[] raw = new byte[0];
            for (String c : codes) {
                raw = cat(raw, Dtc.encode(c));
            }
            int pad = raw.length == 0 ? 6 : (6 - raw.length % 6) % 6;
            raw = cat(raw, new byte[pad]);
            for (int i = 0; i < raw.length; i += 6) {
                r.add(Kwp.buildFrame(cat(new byte[]{0x53}, Arrays.copyOfRange(raw, i, i + 6))));
            }
        } else if (cmd.equals("03") || cmd.startsWith("09")) {
            r.add("NO DATA"); // like a 1999 ECU: no mode 03 answer, no mode 09
        } else if (cmd.startsWith("1A")) {
            r.add(Kwp.buildFrame(new byte[]{0x7F, 0x1A, 0x11})); // service not supported
        } else if (cmd.startsWith("02") && cmd.length() == 6) {
            int pid = Integer.parseInt(cmd.substring(2, 4), 16);
            if (codes.isEmpty()) {
                r.add("NO DATA");
            } else if (pid == 0x00) {
                r.add(Kwp.buildFrame(Kwp.hex("4200005E3A0000")));
            } else if (pid == 0x02) {
                r.add(Kwp.buildFrame(cat(Kwp.hex("420200"), Dtc.encode(codes.get(0)))));
            } else {
                byte[] v = pidBytes(pid);
                r.add(v == null ? "NO DATA" : Kwp.buildFrame(cat(new byte[]{0x42, (byte) pid, 0}, v)));
            }
        } else if (cmd.equals("14FF00") || cmd.equals("04")) {
            codes.clear();
            r.add(Kwp.buildFrame(cmd.equals("04") ? new byte[]{0x44} : new byte[]{0x54, (byte) 0xFF, 0x00}));
        } else {
            r.add("NO DATA");
        }
        return r;
    }
}
