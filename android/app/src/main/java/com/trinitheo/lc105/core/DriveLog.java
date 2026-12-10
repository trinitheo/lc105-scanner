package com.trinitheo.lc105.core;

import java.io.IOException;
import java.io.Writer;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Record a drive to CSV, about one row a second on the real truck. Same columns as the
 * desktop tool (plus the phone's GPS speed), so `lc105 summary` and the app read each other's logs.
 *
 * Call step() in a loop on a background thread; each call reads the fast PIDs, and every
 * fifth call also the slow ones and the battery voltage. Slow readings are written only on
 * the rows where they were read, so the summary counts each real reading once.
 */
public class DriveLog {
    public static final String[] COLUMNS = {
        "time", "elapsed_s", "rpm", "speed_kmh", "map_kpa", "load_pct", "throttle_pct",
        "coolant_c", "iat_c", "timing_deg", "volts", "fuel_lph_est", "gps_kmh",
    };

    /** The phone's GPS speed, or null with no recent fix. */
    public interface Gps {
        Double kmh();
    }

    public volatile Gps gps;

    private final Scanner scanner;
    private final Writer out;
    private final int slowEvery;
    private final double start;
    private final SimpleDateFormat iso = new SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.ROOT);
    public final Map<String, Double> latest = new HashMap<String, Double>();
    public final List<Map<String, Double>> rows = new ArrayList<Map<String, Double>>();
    private int n = 0;

    public DriveLog(Scanner scanner, Writer out, int slowEvery) throws IOException {
        this.scanner = scanner;
        this.out = out;
        this.slowEvery = slowEvery;
        this.start = scanner.clock.seconds();
        out.write(join(COLUMNS) + "\n");
        out.flush();
    }

    public DriveLog(Scanner scanner, Writer out) throws IOException {
        this(scanner, out, 5);
    }

    public int rowCount() {
        return n;
    }

    /** One row. Returns the latest value of every reading (for the screen). */
    public Map<String, Double> step() throws IOException {
        double elapsed = Math.round((scanner.clock.seconds() - start) * 10) / 10.0;
        Map<String, Double> vals = scanner.readMany(Pids.FAST);
        if (n % slowEvery == 0) {
            vals.putAll(scanner.readMany(Pids.SLOW));
            vals.put("volts", scanner.elm().voltage());
        }
        latest.putAll(vals);
        Double fuel = Pids.fuelRateLph(latest.get("rpm"), latest.get("map_kpa"), latest.get("iat_c"),
                latest.get("throttle_pct"));
        vals.put("fuel_lph_est", fuel);
        vals.put("elapsed_s", elapsed);
        Gps g = gps;
        Double gpsKmh = g == null ? null : g.kmh();
        if (gpsKmh != null) {
            gpsKmh = Math.round(gpsKmh * 10) / 10.0;
        }
        vals.put("gps_kmh", gpsKmh);
        latest.put("gps_kmh", gpsKmh);
        latest.put("fuel_lph_est", fuel);
        latest.put("elapsed_s", elapsed);

        StringBuilder sb = new StringBuilder();
        sb.append(iso.format(new Date())).append(',').append(fmt(elapsed));
        for (int i = 2; i < COLUMNS.length; i++) {
            sb.append(',').append(fmt(vals.get(COLUMNS[i])));
        }
        out.write(sb.append('\n').toString());
        out.flush();
        Map<String, Double> row = new LinkedHashMap<String, Double>();
        for (int i = 1; i < COLUMNS.length; i++) {
            row.put(COLUMNS[i], vals.get(COLUMNS[i]));
        }
        rows.add(row);
        n++;
        return new HashMap<String, Double>(latest);
    }

    public void close() {
        try {
            out.close();
        } catch (IOException ignored) {
            // nothing to do
        }
    }

    static String fmt(Double v) {
        if (v == null) {
            return "";
        }
        if (v == Math.rint(v) && Math.abs(v) < 1e9) {
            return String.valueOf(v.longValue());
        }
        return String.valueOf(v);
    }

    private static String join(String[] parts) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.length; i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(parts[i]);
        }
        return sb.toString();
    }
}
