package com.trinitheo.lc105.core;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.Reader;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Read a drive log and say what it shows, including the truck's two known faults. */
public final class Summary {
    public int rows;
    public Double durationMin, rpmMax;
    public Double coolantStart, coolantMax, coolantEnd, warmupTo80Min;
    public Double voltsMin, voltsMax;
    public Double idleRpmMedian, idleMapMedian;
    public int iatReadings, iatDropouts;
    public int drivingRows, drivingRowsZeroSpeed;
    public double fuelUsedL, distanceKmFromEcu;
    /** From the phone's GPS speed, when the log has it. */
    public Double distanceKmGps, kmPerLitre;
    public int gpsMovingRows, gpsMovingRowsEcuZero;
    public Double fuelAvgLph;
    /** Engine rpm per km/h from GPS speed, median over moving rows: fixed for one gear. */
    public Double rpmPerKmhMedian;
    public int rpmPerKmhRows;
    /** Time with readings, and stretches longer than GAP_S with none (logging stopped). */
    public double loggedMin, gapMin;
    public int gaps;
    public final List<String> notes = new ArrayList<String>();

    /** A longer step between rows means logging stopped for a while. */
    public static final double GAP_S = 15.0;
    /** Bottom of the manual's idle range. */
    public static final double RUNNING_RPM = 600;

    /** Rows from a CSV in the DriveLog format (the desktop tool's logs work too). */
    public static List<Map<String, Double>> parseCsv(Reader r) throws IOException {
        BufferedReader br = new BufferedReader(r);
        List<Map<String, Double>> out = new ArrayList<Map<String, Double>>();
        String header = br.readLine();
        if (header == null) {
            return out;
        }
        String[] cols = header.trim().split(",", -1);
        String line;
        while ((line = br.readLine()) != null) {
            if (line.trim().isEmpty()) {
                continue;
            }
            String[] f = line.split(",", -1);
            Map<String, Double> row = new LinkedHashMap<String, Double>();
            for (int i = 0; i < cols.length && i < f.length; i++) {
                if (cols[i].equals("time")) {
                    continue;
                }
                Double v = null;
                try {
                    v = f[i].isEmpty() ? null : Double.valueOf(f[i]);
                } catch (NumberFormatException ignored) {
                    // leave empty
                }
                row.put(cols[i], v);
            }
            out.add(row);
        }
        return out;
    }

    private static double v(Map<String, Double> r, String k) {
        Double x = r.get(k);
        return x == null ? 0 : x;
    }

    private static List<Double> col(List<Map<String, Double>> rows, String k) {
        List<Double> out = new ArrayList<Double>();
        for (Map<String, Double> r : rows) {
            if (r.get(k) != null) {
                out.add(r.get(k));
            }
        }
        return out;
    }

    private static double median(List<Double> xs) {
        List<Double> s = new ArrayList<Double>(xs);
        Collections.sort(s);
        int n = s.size();
        return n % 2 == 1 ? s.get(n / 2) : (s.get(n / 2 - 1) + s.get(n / 2)) / 2;
    }

    private static double r1(double x) {
        return Math.round(x * 10) / 10.0;
    }

    private static double r2(double x) {
        return Math.round(x * 100) / 100.0;
    }

    public static Summary of(List<Map<String, Double>> rows) {
        Summary s = new Summary();
        s.rows = rows.size();
        if (rows.isEmpty()) {
            s.notes.add("The log is empty.");
            return s;
        }
        double t0 = v(rows.get(0), "elapsed_s");
        double t1 = v(rows.get(rows.size() - 1), "elapsed_s");
        s.durationMin = r1((t1 - t0) / 60);

        List<Double> rpm = col(rows, "rpm"), cool = col(rows, "coolant_c"), volts = col(rows, "volts");
        if (!rpm.isEmpty()) {
            s.rpmMax = Collections.max(rpm);
        }
        if (!cool.isEmpty()) {
            s.coolantStart = cool.get(0);
            s.coolantMax = Collections.max(cool);
            s.coolantEnd = cool.get(cool.size() - 1);
            for (Map<String, Double> r : rows) {
                if (v(r, "coolant_c") >= 80) {
                    s.warmupTo80Min = r1((v(r, "elapsed_s") - t0) / 60);
                    break;
                }
            }
        }
        if (!volts.isEmpty()) {
            s.voltsMin = Collections.min(volts);
            s.voltsMax = Collections.max(volts);
        }

        List<Double> idleRpm = new ArrayList<Double>(), idleMap = new ArrayList<Double>();
        for (Map<String, Double> r : rows) {
            if (r.get("rpm") != null && v(r, "rpm") > 0 && v(r, "rpm") < 1000 && v(r, "throttle_pct") < 15) {
                idleRpm.add(v(r, "rpm"));
                if (r.get("map_kpa") != null) {
                    idleMap.add(v(r, "map_kpa"));
                }
            }
        }
        if (!idleRpm.isEmpty()) {
            s.idleRpmMedian = (double) Math.round(median(idleRpm));
        }
        if (!idleMap.isEmpty()) {
            s.idleMapMedian = (double) Math.round(median(idleMap));
        }

        // P0110: intake air temperature dropping out (-40 open circuit, 140+ short).
        for (Map<String, Double> r : rows) {
            if (r.get("iat_c") != null) {
                s.iatReadings++;
                if (Pids.iatIsFault(r.get("iat_c"))) {
                    s.iatDropouts++;
                }
            }
        }
        if (s.iatDropouts > 0) {
            s.notes.add("Intake air temp read -40/140+ " + s.iatDropouts + " times out of " + s.iatReadings
                    + ": the IAT circuit is opening or shorting (P0110). Wiggle-test the sensor plug.");
        }

        // P0500 with GPS: the phone says the truck is moving, the ECU says 0 km/h.
        for (Map<String, Double> r : rows) {
            if (r.get("gps_kmh") != null && v(r, "gps_kmh") > 10) {
                s.gpsMovingRows++;
                if (r.get("speed_kmh") != null && v(r, "speed_kmh") == 0) {
                    s.gpsMovingRowsEcuZero++;
                }
            }
        }
        if (s.gpsMovingRows > 0 && (double) s.gpsMovingRowsEcuZero / s.gpsMovingRows > 0.3) {
            long pct = Math.round(100.0 * s.gpsMovingRowsEcuZero / s.gpsMovingRows);
            s.notes.add("While GPS showed the truck moving (" + s.gpsMovingRows + " rows), the ECU saw 0 km/h " + pct
                    + "% of the time: the speed signal from the cluster is not reaching it (P0500).");
        }

        // P0500 without GPS: engine clearly driving the truck but the ECU sees 0 km/h.
        for (Map<String, Double> r : rows) {
            if (v(r, "rpm") > 1500 && v(r, "load_pct") > 35) {
                s.drivingRows++;
                if (v(r, "speed_kmh") == 0) {
                    s.drivingRowsZeroSpeed++;
                }
            }
        }
        if (s.gpsMovingRows == 0 && s.drivingRows > 0 && (double) s.drivingRowsZeroSpeed / s.drivingRows > 0.3) {
            long pct = Math.round(100.0 * s.drivingRowsZeroSpeed / s.drivingRows);
            s.notes.add("While the engine was working (" + s.drivingRows + " rows), the ECU saw 0 km/h " + pct
                    + "% of the time: the speed signal from the cluster is not reaching it (P0500).");
        }

        // Gear: rpm per km/h from GPS speed (the ECU reads 0 on P0500), median over moving rows.
        List<Double> ratios = new ArrayList<Double>();
        for (Map<String, Double> r : rows) {
            Double engRpm = r.get("rpm"), gpsSpeed = r.get("gps_kmh");
            if (engRpm != null && gpsSpeed != null && engRpm >= 900 && gpsSpeed >= 15) {
                ratios.add(engRpm / gpsSpeed);
            }
        }
        if (!ratios.isEmpty()) {
            s.rpmPerKmhMedian = r1(median(ratios));
            s.rpmPerKmhRows = ratios.size();
        }

        // Fuel and distance: integrate over time, but only across normal steps. A step longer than
        // GAP_S means the phone stopped logging for a while (app in the background, Bluetooth stall):
        // nothing is known about that stretch, so it is left out and reported as a gap.
        double litres = 0, km = 0, gpsKm = 0, loggedS = 0, gapS = 0;
        boolean hasGps = false;
        for (Map<String, Double> r : rows) {
            if (r.get("gps_kmh") != null) {
                hasGps = true;
                break;
            }
        }
        for (int i = 0; i + 1 < rows.size(); i++) {
            Map<String, Double> a = rows.get(i), b = rows.get(i + 1);
            if (a.get("elapsed_s") == null || b.get("elapsed_s") == null) {
                continue;
            }
            double dt = v(b, "elapsed_s") - v(a, "elapsed_s");
            if (dt <= 0) {
                continue;
            }
            if (dt > GAP_S) {
                s.gaps++;
                gapS += dt;
                continue;
            }
            loggedS += dt;
            if (a.get("fuel_lph_est") != null) {
                litres += v(a, "fuel_lph_est") * dt / 3600;
            }
            km += v(a, "speed_kmh") * dt / 3600;
            gpsKm += v(a, "gps_kmh") * dt / 3600;
        }
        s.loggedMin = r1(loggedS / 60);
        s.gapMin = r1(gapS / 60);
        if (s.gaps > 0) {
            s.notes.add(String.format(Locale.ROOT, "The log has %d gap(s) totalling %.1f min with no readings (the phone "
                    + "stopped logging, usually because the app went to the background): distance and fuel cover only "
                    + "the logged part.", s.gaps, gapS / 60));
        }
        if (hasGps) {
            s.distanceKmGps = r1(gpsKm);
            if (litres > 0.05 && gpsKm > 0.5) {
                s.kmPerLitre = r1(gpsKm / litres);
            }
        }
        s.fuelUsedL = r2(litres);
        double hours = loggedS / 3600;
        s.fuelAvgLph = hours > 0 ? r2(litres / hours) : null;
        s.distanceKmFromEcu = r1(km);
        if (!hasGps && s.drivingRowsZeroSpeed > 0) {
            s.notes.add("Distance and km/L from the ECU are not reliable while P0500 is present; "
                    + "log with the phone app so GPS gives the distance.");
        }
        // Only readings taken with the engine running at idle speed or above count: after switch-off
        // the adapter still reads the battery (12.4-12.8 V at rest is healthy), and when the engine is
        // lugged below idle (500 rpm with the lights on) the alternator turns too slowly to charge fully.
        Double runMin = null;
        for (Map<String, Double> row : rows) {
            if (row.get("volts") != null && v(row, "rpm") >= RUNNING_RPM && (runMin == null || row.get("volts") < runMin)) {
                runMin = row.get("volts");
            }
        }
        if (runMin != null && runMin < 13.2) {
            s.notes.add("Voltage dipped to " + runMin + " V with the engine running: check the alternator and battery.");
        }
        if (s.voltsMax != null && s.voltsMax > 14.8) {
            s.notes.add("Voltage reached " + s.voltsMax + " V: possible overcharging.");
        }
        return s;
    }

    private static String n(Double x, String unit) {
        if (x == null) {
            return "–";
        }
        String t = x == Math.rint(x) ? String.valueOf(x.longValue()) : String.valueOf(x);
        return t + unit;
    }

    /** Plain text for the Log screen. */
    public String toText() {
        StringBuilder sb = new StringBuilder();
        sb.append(String.format(Locale.ROOT, "%d rows, %s", rows, n(durationMin, " min")));
        if (gaps > 0) {
            sb.append(String.format(Locale.ROOT, " (%.1f min logged, %.1f min missing)", loggedMin, gapMin));
        }
        sb.append('\n');
        sb.append("Coolant ").append(n(coolantStart, "")).append(" → ").append(n(coolantEnd, " °C"))
                .append(" (max ").append(n(coolantMax, " °C")).append(")");
        if (warmupTo80Min != null) {
            sb.append(", 80 °C after ").append(n(warmupTo80Min, " min"));
        }
        sb.append('\n');
        sb.append("Idle ").append(n(idleRpmMedian, " rpm")).append(" at ").append(n(idleMapMedian, " kPa"))
                .append(";  max ").append(n(rpmMax, " rpm")).append('\n');
        sb.append("Battery ").append(n(voltsMin, "")).append("–").append(n(voltsMax, " V")).append('\n');
        sb.append(String.format(Locale.ROOT, "Fuel ≈ %.2f L", fuelUsedL));
        if (fuelAvgLph != null) {
            sb.append(String.format(Locale.ROOT, " (avg %.2f L/h, estimate)", fuelAvgLph));
        }
        sb.append('\n');
        if (distanceKmGps != null) {
            sb.append(String.format(Locale.ROOT, "Distance (GPS): %.1f km", distanceKmGps));
            if (kmPerLitre != null) {
                sb.append(String.format(Locale.ROOT, " · ≈ %.1f km/L (estimate)", kmPerLitre));
            }
            sb.append('\n');
        }
        sb.append(String.format(Locale.ROOT, "Distance from ECU speed: %.1f km\n", distanceKmFromEcu));
        for (String note : notes) {
            sb.append("\n• ").append(note);
        }
        return sb.toString();
    }
}
